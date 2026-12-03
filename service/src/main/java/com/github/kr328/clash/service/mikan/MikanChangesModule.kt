package com.github.kr328.clash.service.mikan

import android.app.Service
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.clash.module.Module
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Connection changed (mikan #303 item 5, contract 4.1): while the VPN runs and the screen is on,
 * asks the active profile's panel `GET app/changes` and, on a change, downloads the subscription
 * again and applies it at once ([MikanRefresh]). One held request about every 20 s straight to
 * the panel, one every 30 s through mikan-sub, none with the screen off. Idle while automatic
 * updates are off, for a profile that is not a mikan panel's, and after a 404.
 */
class MikanChangesModule(service: Service) : Module<Unit>(service) {
    private val store = ServiceStore(service)
    private var pace = MikanChangesPace()
    private var paceOf: UUID? = null

    /** No call before then (elapsed realtime): the last answer's pace. */
    private var askAt = 0L

    /** The profile whose panel answered 404: none of its calls until it changes or the VPN reconnects. */
    private var missing: UUID? = null

    /** Refreshes kept missing the version the panel announced: no calls while the target stays this. */
    private var stopped: MikanRefreshTarget.Key? = null

    private lateinit var profiles: ReceiveChannel<Intent>
    private lateinit var screen: ReceiveChannel<Intent>
    private var interactive = true

    override suspend fun run() {
        val started = receiveBroadcast(capacity = Channel.CONFLATED) { addAction(Intents.ACTION_CLASH_STARTED) }
        profiles = receiveBroadcast(capacity = Channel.CONFLATED) {
            addAction(Intents.ACTION_PROFILE_CHANGED)
            addAction(Intents.ACTION_PROFILE_LOADED)
        }
        screen = receiveBroadcast(false, Channel.CONFLATED) {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // Ask through the tunnel, not around it: start once the VPN is up.
        if (!StatusProvider.serviceReady) started.receive()
        interactive = service.getSystemService<PowerManager>()?.isInteractive ?: true
        while (true) {
            val target = if (interactive) MikanRefreshTarget.active(service, store) else null
            if (target == null || !mayAsk(target)) {
                awaitEvent(if (interactive && !store.subscriptionAutoUpdate) RECHECK_MILLIS else null)
                continue
            }
            ask(target)
        }
    }

    private fun mayAsk(target: MikanRefreshTarget): Boolean {
        if (!store.subscriptionAutoUpdate) return false
        if (missing != null && missing != target.uuid) missing = null
        if (stopped != null && stopped != target.key) stopped = null
        return missing == null && stopped == null
    }

    private suspend fun ask(target: MikanRefreshTarget) {
        if (paceOf != target.uuid) {
            pace = MikanChangesPace()
            paceOf = target.uuid
            askAt = 0
        }
        val wait = askAt - SystemClock.elapsedRealtime()
        if (wait > 0 && race(target.key) { delay(wait) } == null) return
        val startedAt = SystemClock.elapsedRealtime()
        val downloaded = target.panel.connVersion
        val since = pace.since(downloaded)
        val result = race(target.key) { target.api.changes(since, MikanLimits.CHANGES_WAIT_SECONDS) } ?: return
        val next = when (result) {
            is MikanResult.Ok -> if (result.value.changed) {
                onChanged(target, result.value, downloaded)
            } else {
                pace.unchanged(result.value.nextSeconds, result.value.version, downloaded)
            }
            is MikanResult.Missing -> 0L.also { missing = target.uuid }
            is MikanResult.Later -> pace.later(result.retryAfterSeconds)
            is MikanResult.Refused -> pace.refused()
            is MikanResult.Failed -> onFailed(target)
        }
        // A panel that answers at once with `next: 0` (it should hold) is not asked in a tight loop.
        askAt = maxOf(SystemClock.elapsedRealtime() + next, startedAt + MIN_CALL_GAP_MILLIS)
    }

    /**
     * The servers moved since [downloaded], the version the call was asked against: the
     * subscription is downloaded again; the wait before the next call.
     */
    private suspend fun onChanged(target: MikanRefreshTarget, changes: MikanChanges, downloaded: String?): Long {
        pace.changed()
        // A refresh just ran (two moves in a row): download once its gap is over, not never.
        val gap = MikanRefresh.waitMillis(target.uuid)
        if (gap > 0 && race(target.key) { delay(gap) } == null) return 0
        // Automatic updates turned off meanwhile: the loop idles, nothing missed the version.
        if (!MikanRefresh.refresh(service, target.uuid, "changes") && !store.subscriptionAutoUpdate) return 0
        val held = MikanPanel.read(target.dir)?.connVersion
        val next = pace.refreshed(changes.version, downloaded, held, changes.nextSeconds)
        if (next != null) return next
        stopped = target.key.copy(connVersion = held)
        Log.w("mikan: the downloaded profile keeps missing the panel's version, connection changes stop for it")
        return 0
    }

    private suspend fun onFailed(target: MikanRefreshTarget): Long {
        val failure = pace.failed(SystemClock.elapsedRealtime())
        // The active server may be blocked and the tunnel dead with it: the native download has
        // its own way around (the profile's route preference and its fallback).
        if (failure.refresh) MikanRefresh.refresh(service, target.uuid, "unreachable")
        return failure.waitMillis
    }

    /**
     * Runs [block] to its end, unless the screen goes off or the active profile is no longer [key]
     * first: then [block] is cancelled and the answer is null.
     */
    private suspend fun <T> race(key: MikanRefreshTarget.Key, block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        try {
            while (!work.isCompleted) {
                val stop = select<Boolean> {
                    work.onJoin { false }
                    screen.onReceive { onScreen(it); !interactive }
                    profiles.onReceive { MikanRefreshTarget.active(service, store)?.key != key }
                }
                if (stop) return@coroutineScope null
            }
            work.await()
        } finally {
            work.cancel()
        }
    }

    /** Until the screen turns on or off, a profile changes or loads, or [timeoutMillis] passes. */
    private suspend fun awaitEvent(timeoutMillis: Long?) {
        withTimeoutOrNull(timeoutMillis ?: Long.MAX_VALUE) {
            select<Unit> {
                screen.onReceive { onScreen(it) }
                profiles.onReceive { }
            }
        }
    }

    private fun onScreen(intent: Intent) {
        interactive = intent.action != Intent.ACTION_SCREEN_OFF
    }

    companion object {
        /** Automatic updates may be turned back on in Settings, which broadcasts nothing. */
        private const val RECHECK_MILLIS = 5 * 60_000L

        private const val MIN_CALL_GAP_MILLIS = 5_000L
    }
}
