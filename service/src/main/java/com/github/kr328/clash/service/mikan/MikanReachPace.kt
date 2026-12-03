package com.github.kr328.clash.service.mikan

import kotlin.random.Random

/**
 * When the next reach report of one profile may go (contract 4.4): no sooner than the panel's
 * `next` after its last answer, the Retry-After of a 429 or of a busy mikan-sub's 503, a backoff
 * of 60 s doubling to 15 min after a failure. Times are the caller's monotonic clock, in ms. Not
 * thread-safe: one sender.
 */
internal class MikanReachPace(private val random: Random = Random.Default) {
    /** No report before then. */
    var nextAllowedAt: Long = 0
        private set

    private var failures = 0
    private var staleRefreshAt: Long? = null

    fun allows(now: Long): Boolean = now >= nextAllowedAt

    /** The panel took a report. True when its `stale` asks for a refresh that is due now. */
    fun answered(answer: MikanReachAnswer, now: Long): Boolean {
        failures = 0
        nextAllowedAt = now + answer.nextSeconds * 1000
        if (answer.stale <= 0) return false
        val last = staleRefreshAt
        if (last != null && now - last < STALE_REFRESH_EVERY_MILLIS) return false
        staleRefreshAt = now
        return true
    }

    /**
     * A 429, or a 503 of mikan-sub with no slot for reports: back no sooner than
     * [retryAfterSeconds] (from [LATER_MIN_SECONDS] to [LATER_MAX_SECONDS]), or
     * [LATER_DEFAULT_SECONDS] when not said.
     */
    fun later(retryAfterSeconds: Long?, now: Long) {
        val seconds = (retryAfterSeconds ?: LATER_DEFAULT_SECONDS).coerceIn(LATER_MIN_SECONDS, LATER_MAX_SECONDS)
        nextAllowedAt = now + seconds * 1000
    }

    /** No usable answer: wait longer each time in a row, with a jitter of ±10 %. */
    fun failed(now: Long) {
        val base = (BACKOFF_FIRST_MILLIS shl failures.coerceAtMost(BACKOFF_STEPS)).coerceAtMost(BACKOFF_MAX_MILLIS)
        failures++
        nextAllowedAt = now + (base * (1 - JITTER + 2 * JITTER * random.nextDouble())).toLong()
    }

    companion object {
        const val LATER_DEFAULT_SECONDS = 600L

        /**
         * mikan-sub's wait when its slots for reports are full, and the panel's waits are longer:
         * a shorter Retry-After (0, say) would send the report again in a loop.
         */
        const val LATER_MIN_SECONDS = 60L

        /** A Retry-After past this is a broken one: the longest `next` the app takes of the panel. */
        const val LATER_MAX_SECONDS = 86_400L
        const val BACKOFF_FIRST_MILLIS = 60_000L
        const val BACKOFF_MAX_MILLIS = 15 * 60_000L
        const val JITTER = 0.1
        const val STALE_REFRESH_EVERY_MILLIS = 30 * 60_000L

        /** Doublings past which the backoff stays at its maximum (60 s · 2⁴ > 15 min). */
        private const val BACKOFF_STEPS = 4
    }
}
