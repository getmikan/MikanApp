package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The core's delay tests on their way to `POST app/reach` (mikan #304), in `:background`.
 * [com.github.kr328.clash.service.ClashManager] hands every per-proxy result of a delay test
 * here; [MikanReachModule] sends what gathered while the VPN runs. Results gather only while the
 * module listens for the active profile: a mikan panel's, with the reports switch on. Both calls
 * return at once and never throw: they run on the core's callback threads.
 */
object MikanReach {
    /** The newest result of each proxy of the profile listened for. */
    internal val results = MikanReachResults()

    private val testsDone = Channel<Unit>(Channel.CONFLATED)

    /** A delay test finished while the module listened. */
    internal val tests: ReceiveChannel<Unit> get() = testsDone

    @Volatile
    private var listening: UUID? = null

    /** Per profile and for the whole process: a reconnect does not reset the panel's pace. */
    private val paces = ConcurrentHashMap<UUID, MikanReachPace>()

    /**
     * One proxy's result: [delayMs] when [error] is empty, else the core's error text. [testUrl]
     * is the one-shot target the user typed, blank for the profile's own health-check URL: only
     * the latter is a check of the server the panel can compare.
     */
    fun onDelay(proxy: String, delayMs: Int, error: String, testUrl: String) {
        if (testUrl.isNotBlank() || listening == null) return
        try {
            if (MikanReachOutcome.cancelled(error)) return
            val outcome = MikanReachOutcome.of(error)
            val ms = delayMs.takeIf { outcome == MikanOutcome.Ok }
            val entry = MikanReachResults.Entry(outcome, ms, System.currentTimeMillis())
            // Under the lock listen() takes: a result never lands among another profile's.
            synchronized(results) {
                if (listening != null) results.record(proxy, entry)
            }
        } catch (e: RuntimeException) {
            // The core's callback thread must not die of it; the type is enough to find it.
            Log.w("mikan: a delay result was not kept (${e.javaClass.simpleName})")
        }
    }

    /** A delay test finished: what it gathered may go out. */
    fun onTestDone() {
        if (listening != null) testsDone.trySend(Unit)
    }

    /**
     * The module gathers for profile [uuid] from now on; null: for none. Results of another
     * profile are forgotten: their names mean nothing in this one.
     */
    internal fun listen(uuid: UUID?) = synchronized(results) {
        if (uuid == listening) return@synchronized
        results.clear()
        listening = uuid
    }

    internal fun paceOf(uuid: UUID): MikanReachPace = paces.getOrPut(uuid) { MikanReachPace() }
}
