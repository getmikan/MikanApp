package com.github.kr328.clash.service.mikan

import android.app.Service
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.log.LogcatDump
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.bridge.ClashException
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.clash.module.Module
import com.github.kr328.clash.service.mikan.MikanReachEndpoints.Endpoint
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.ProfileComposer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Reach reports (mikan #304, contract 4.3 and 4.4): while the VPN runs, sends what [MikanReach]
 * gathered of the active profile's servers to its panel (`POST app/reach`), at the panel's pace.
 * A batch goes after a delay test, and when a read of the core's dial failures (at most every
 * 5 min with the screen on) found some. Only for a mikan panel's profile, with the switch on, and
 * whose download kept the time the panel made it ([MikanPanel.profileAtSeconds]): every report
 * carries it as `profile_at`, and with it only results checked against that profile
 * ([MikanReachChecks]).
 */
class MikanReachModule(service: Service) : Module<Unit>(service) {
    private enum class Wake { Test, Due, Other }

    /**
     * The subscription's endpoints, as of [modified] (wall clock) of [file], the subscription, and
     * [runningModified] of the config the engine runs, which says what is dialed through a chain.
     * [profileAt] is when the panel made that download (`profile_at`); null: not known.
     */
    private class Endpoints(
        val file: File,
        val modified: Long,
        val runningModified: Long,
        val profileAt: Long?,
        val byName: Map<String, Endpoint>,
    )

    private val store = ServiceStore(service)
    private val network = MikanNetworkReader(service)
    private val checks = MikanReachChecks()

    /** The profile results gather for. */
    private var current: UUID? = null

    /** Dial failures are read from the log from then on (wall clock). */
    private var readSince = 0L

    /** The last read of the dial failures, or the start of this profile's reports (elapsed realtime). */
    private var readAt = 0L

    /** Something new waits to go from then on (elapsed realtime); null: nothing. */
    private var sendAt: Long? = null

    private var endpoints: Endpoints? = null

    private lateinit var profiles: ReceiveChannel<Intent>
    private lateinit var screen: ReceiveChannel<Intent>
    private var interactive = true

    override suspend fun run() {
        val started = receiveBroadcast(capacity = Channel.CONFLATED) { addAction(Intents.ACTION_CLASH_STARTED) }
        // Each of them: a load conflated away by the next change would leave its time unknown.
        profiles = receiveBroadcast {
            addAction(Intents.ACTION_PROFILE_CHANGED)
            addAction(Intents.ACTION_PROFILE_LOADED)
        }
        screen = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // Report through the tunnel, not around it: start once the VPN is up.
        if (!StatusProvider.serviceReady) started.receive()
        // The engine runs the profile it loaded before the VPN came up.
        checks.loaded(System.currentTimeMillis())
        interactive = service.getSystemService<PowerManager>()?.isInteractive ?: true
        MikanReach.tests.tryReceive() // a test of an earlier session
        try {
            while (true) {
                val target = eligible()
                listenFor(target?.uuid)
                if (target == null) awaitWake(RECHECK_MILLIS) else step(target)
            }
        } finally {
            MikanReach.listen(null)
        }
    }

    private suspend fun eligible(): MikanRefreshTarget? {
        if (!store.mikanReachReports) return null
        val target = MikanRefreshTarget.active(service, store) ?: return null
        // A download from before the app kept its time: the panel takes no report without it.
        val profileAt = target.panel.profileAtSeconds ?: return null
        return target.takeUnless { MikanReach.stopped(it.uuid, profileAt) }
    }

    /** Results gather for [uuid] (null: none); a new profile starts with its own log lines and network. */
    private suspend fun listenFor(uuid: UUID?) {
        if (uuid != current) {
            current = uuid
            readSince = System.currentTimeMillis()
            readAt = SystemClock.elapsedRealtime()
            sendAt = null
            if (uuid != null) checks.start(readNetwork(), readSince)
        }
        MikanReach.listen(uuid)
    }

    private suspend fun step(target: MikanRefreshTarget) {
        val pace = MikanReach.paceOf(target.uuid)
        val now = SystemClock.elapsedRealtime()
        val sendIn = sendAt?.let { maxOf(it, pace.nextAllowedAt) - now } ?: Long.MAX_VALUE
        val readIn = nextReadAt(pace)?.let { it - now } ?: Long.MAX_VALUE
        when (awaitWake(minOf(readIn, sendIn))) {
            Wake.Test -> {
                checks.afterTest(readNetwork(), System.currentTimeMillis())
                // Tests of several groups in a row go in one report: settle from this one's end.
                if (sendAt == null) sendAt = SystemClock.elapsedRealtime() + SETTLE_MILLIS
            }
            Wake.Due -> due(target, pace)
            Wake.Other -> Unit
        }
    }

    /**
     * When the log is read for dial failures: with the screen on, every [READ_EVERY_MILLIS], and
     * not before a report may go (the read before it covers the last 10 min). null: no such read,
     * the screen is off or a report waits already (it reads right before it goes).
     */
    private fun nextReadAt(pace: MikanReachPace): Long? {
        if (!interactive || sendAt != null) return null
        return maxOf(readAt + READ_EVERY_MILLIS, pace.nextAllowedAt)
    }

    private suspend fun due(target: MikanRefreshTarget, pace: MikanReachPace) {
        val now = SystemClock.elapsedRealtime()
        val readDue = nextReadAt(pace)?.let { now >= it } ?: false
        if (readDue && readFailures(target)) sendAt = now
        val at = sendAt ?: return
        if (now < maxOf(at, pace.nextAllowedAt)) return
        sendAt = null
        send(target, pace)
    }

    /** Records the dial failures logged since the last read; true when there were any. */
    private suspend fun readFailures(target: MikanRefreshTarget): Boolean {
        readAt = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        checks.beforeLog(readNetwork(), now)
        val since = maxOf(readSince, now - MikanReachBatch.MAX_AGE_MILLIS)
        readSince = now
        val subscription = endpointsOf(target).byName.keys
        val failures = withContext(Dispatchers.IO) {
            val lines = LogcatDump.read(listOf(CORE_WARNINGS), sinceMillis = since, maxLines = MAX_LOG_LINES)
            MikanReachDialFailures.parse(lines, MikanReachCoreNames(subscription), now)
        }
        var found = false
        for (failure in failures) {
            val entry = MikanReachResults.Entry(failure.outcome, null, failure.atMillis)
            found = MikanReach.results.record(failure.proxy, entry) || found
        }
        return found
    }

    private suspend fun send(target: MikanRefreshTarget, pace: MikanReachPace) {
        if (!store.mikanReachReports) {
            // Turned off while the report waited: what gathered goes nowhere.
            listenFor(null)
            return
        }
        if (SystemClock.elapsedRealtime() - readAt > RECENT_READ_MILLIS) readFailures(target)
        val endpoints = endpointsOf(target)
        val profileAt = endpoints.profileAt ?: return
        // null: the engine has not loaded the download held now; what gathered was checked against
        // an older one, and is dropped once it has.
        val since = checks.since(endpoints.modified, endpoints.runningModified) ?: return
        val now = System.currentTimeMillis()
        MikanReach.results.retain { proxy, entry ->
            proxy in endpoints.byName && MikanReachBatch.isFresh(entry, now, since)
        }
        val results = MikanReach.results.snapshot()
        if (results.isEmpty()) return
        val batch = MikanReachBatch.build(results, endpoints.byName, checks.network, profileAt, now, since) ?: return
        answer(target, pace, batch, target.api.reach(batch.report))
    }

    private suspend fun answer(
        target: MikanRefreshTarget,
        pace: MikanReachPace,
        batch: MikanReachBatch.Batch,
        result: MikanResult<MikanReachAnswer>,
    ) {
        val now = SystemClock.elapsedRealtime()
        when (result) {
            is MikanResult.Ok -> {
                MikanReach.results.remove(batch.sent)
                // stale > 0: the panel serves these servers another way now.
                if (pace.answered(result.value, now)) MikanRefresh.refresh(service, target.uuid, "stale")
            }
            is MikanResult.Missing -> {
                // No reports at this panel or its mikan-sub: none until the next download or the app's restart.
                MikanReach.stop(target.uuid, batch.report.profileAtSeconds)
                MikanReach.listen(null)
                Log.i("mikan: the panel takes no reach reports, they stop until the next download")
            }
            is MikanResult.Refused -> if (result.status == 400 || result.status == 413) {
                MikanReach.results.remove(batch.sent)
                // The next report would be refused alike: not before the backoff.
                pace.failed(now)
                Log.w("mikan: a reach report was refused (HTTP ${result.status}), its results are dropped")
            } else {
                retryAfter { pace.failed(now) }
            }
            // A 429, or mikan-sub's 503 when its slots for reports are full: its Retry-After.
            is MikanResult.Later -> retryAfter { pace.later(result.retryAfterSeconds, now) }
            is MikanResult.Failed -> retryAfter { pace.failed(now) }
        }
    }

    /** The results stay: they go once the pace [slowDown] sets lets them, if still fresh. */
    private inline fun retryAfter(slowDown: () -> Unit) {
        slowDown()
        sendAt = SystemClock.elapsedRealtime()
    }

    private suspend fun endpointsOf(target: MikanRefreshTarget): Endpoints = withContext(Dispatchers.IO) {
        // The download's time before its files: one that lands between the reads goes with the time
        // of the download before it, so the panel counts more as stale, never an old check as new.
        val profileAt = MikanPanel.read(target.dir)?.profileAtSeconds
        val file = ProfileComposer.subscriptionFile(target.dir)
        val config = File(target.dir, ProfileComposer.CONFIG_FILE)
        val modified = file.lastModified()
        val runningModified = config.lastModified()
        endpoints?.takeIf {
            it.file == file && it.modified == modified && it.runningModified == runningModified &&
                it.profileAt == profileAt
        }?.let { return@withContext it }
        val byName = try {
            val subscription = proxiesOf(file)
            MikanReachEndpoints.of(subscription, if (config == file) subscription else proxiesOf(config))
        } catch (e: IOException) {
            Log.w("mikan: the profile is not readable for reach reports (${e.javaClass.simpleName})")
            emptyMap()
        } catch (e: ClashException) {
            Log.w("mikan: the engine did not read the profile for reach reports")
            emptyMap()
        } catch (e: SerializationException) {
            Log.w("mikan: the engine's snapshot of the profile is not readable (${e.javaClass.simpleName})")
            emptyMap()
        }
        Endpoints(file, modified, runningModified, profileAt, byName).also { endpoints = it }
    }

    /** The proxies of [file] as the engine reads them, read-only: no YAML is parsed here. */
    private fun proxiesOf(file: File) = Clash.parseProfileSnapshotFromYaml(file.readText()).proxies

    /** The network the checks go over now. */
    private suspend fun readNetwork(): MikanNetwork? = withContext(Dispatchers.IO) { network.read() }

    /** A test that finished, the next read or batch being due, or anything else that may change the target. */
    private suspend fun awaitWake(timeoutMillis: Long): Wake {
        if (timeoutMillis <= 0) return Wake.Due
        return withTimeoutOrNull(timeoutMillis) {
            select<Wake> {
                MikanReach.tests.onReceive { Wake.Test }
                screen.onReceive { interactive = it.action != Intent.ACTION_SCREEN_OFF; Wake.Other }
                profiles.onReceive {
                    if (it.action == Intents.ACTION_PROFILE_LOADED) checks.loaded(System.currentTimeMillis())
                    Wake.Other
                }
            }
        } ?: Wake.Due
    }

    companion object {
        /** The core's warnings, its dial failures among them (the native bridge logs as ClashFest). */
        private const val CORE_WARNINGS = "ClashFest:W"

        private const val READ_EVERY_MILLIS = 5 * 60_000L

        /** A read this fresh is not repeated right before a report. */
        private const val RECENT_READ_MILLIS = 10_000L

        private const val SETTLE_MILLIS = 3_000L

        /** The switch may be turned back on in Settings, which broadcasts nothing. */
        private const val RECHECK_MILLIS = 5 * 60_000L

        /** The newest warning lines one read keeps; the dial failures among them are few. */
        private const val MAX_LOG_LINES = 2_000
    }
}
