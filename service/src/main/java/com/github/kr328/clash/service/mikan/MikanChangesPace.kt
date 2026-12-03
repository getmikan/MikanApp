package com.github.kr328.clash.service.mikan

import kotlin.random.Random

/**
 * When the changes loop asks the panel again, what it asks with, and what it does in between
 * (contract 4.1): the panel's `next`, its Retry-After, a backoff of 30 s doubling to 15 min with a
 * jitter of ±10 % on errors, a refresh through the native download when the panel stays
 * unreachable, and a stop after refreshes that keep missing the version the panel announced.
 * Times are the caller's monotonic clock, in ms. Not thread-safe: one loop.
 */
internal class MikanChangesPace(private val random: Random = Random.Default) {
    /** What to do after a call that got no usable answer. */
    data class Failure(
        val waitMillis: Long,
        /** Download the subscription again now (the active server may be blocked, the tunnel dead). */
        val refresh: Boolean,
    )

    private var errors = 0
    private var failedInARow = 0
    private var unreachableRefreshAt: Long? = null
    private var mismatches = 0

    /** The version of the last quiet answer, and the download's version it was asked against. */
    private data class Quiet(val version: String, val against: String?)

    private var quiet: Quiet? = null

    /**
     * The next call's `since`: the version of the last quiet answer while the profile still holds
     * the download it was asked against ([downloaded], its X-Mikan-Conn), else that download's.
     * The panel answers its own current version at once; an older one, after its counter moved
     * for servers of other subscriptions, makes it build this profile again on every call
     * (mikan #303 §2.3).
     */
    fun since(downloaded: String?): String? = quiet?.takeIf { it.against == downloaded }?.version ?: downloaded

    /**
     * `changed: false` to a call asked against the download [downloaded]: the panel's [version]
     * stands for the same servers. The wait before the next call.
     */
    fun unchanged(nextSeconds: Long, version: String, downloaded: String?): Long {
        answered()
        quiet = Quiet(version, downloaded)
        // Only refreshes in a row that miss the version can storm; one between quiet answers cannot.
        mismatches = 0
        return nextSeconds.coerceAtLeast(0) * 1000
    }

    /** `changed: true`: the loop refreshes the subscription, then tells [refreshed]. */
    fun changed() {
        answered()
        // The refresh brings the new version with the download; until then the old one stands.
        quiet = null
    }

    /**
     * After the refresh of a change the panel [announced]: [held] is the profile's X-Mikan-Conn
     * now, [before] the one it held when the panel was asked. The wait before the next call, or
     * null when two refreshes in a row missed what the panel announced: the loop stops for this
     * profile until it changes or the VPN reconnects.
     */
    fun refreshed(announced: String, before: String?, held: String?, nextSeconds: Long): Long? {
        mismatches = if (brought(announced, before, held)) 0 else mismatches + 1
        if (mismatches >= MISMATCHES_TO_STOP) return null
        return nextSeconds.coerceAtLeast(0) * 1000
    }

    /**
     * Whether the download brought what the panel announced: the same servers, whatever the
     * counters (an edit anywhere on the panel moves its counter), or newer servers still (a later
     * counter, with servers other than [before]: they moved again before the download, and the
     * next call asks against them). A miss is a download without the header, one that is not
     * newer and holds other servers, or one that kept the old servers while the panel announced
     * others: the panel's answer and its download disagree, and asking on would refetch forever.
     */
    private fun brought(announced: String, before: String?, held: String?): Boolean {
        if (held == null) return false
        val want = MikanChangesVersion.parse(announced)
        val got = MikanChangesVersion.parse(held)
        // A form the app does not read is compared as it is.
        if (want == null || got == null) return held == announced
        if (got.fingerprint == want.fingerprint) return true
        return got.counter > want.counter && got.fingerprint != MikanChangesVersion.parse(before)?.fingerprint
    }

    /** A 429: the wait the panel asked for (at most [LATER_MAX_SECONDS]), or [LATER_DEFAULT_SECONDS]. */
    fun later(retryAfterSeconds: Long?): Long =
        (retryAfterSeconds ?: LATER_DEFAULT_SECONDS).coerceIn(0, LATER_MAX_SECONDS) * 1000

    /** The panel answered with an error: it is reachable, so only the backoff grows. */
    fun refused(): Long {
        failedInARow = 0
        return backoff()
    }

    /**
     * No answer: the backoff grows, and the [UNREACHABLE_AFTER]th failure in a row asks for a
     * refresh, at most once per [UNREACHABLE_REFRESH_EVERY_MILLIS].
     */
    fun failed(now: Long): Failure {
        failedInARow++
        val last = unreachableRefreshAt
        val refresh = failedInARow >= UNREACHABLE_AFTER &&
            (last == null || now - last >= UNREACHABLE_REFRESH_EVERY_MILLIS)
        if (refresh) unreachableRefreshAt = now
        return Failure(backoff(), refresh)
    }

    private fun answered() {
        errors = 0
        failedInARow = 0
    }

    private fun backoff(): Long {
        val base = (BACKOFF_FIRST_MILLIS shl errors.coerceAtMost(BACKOFF_STEPS)).coerceAtMost(BACKOFF_MAX_MILLIS)
        errors++
        return (base * (1 - JITTER + 2 * JITTER * random.nextDouble())).toLong()
    }

    companion object {
        const val LATER_DEFAULT_SECONDS = 60L

        /** A Retry-After past this is a broken one: the longest `next` the app takes of the panel. */
        const val LATER_MAX_SECONDS = 3600L
        const val BACKOFF_FIRST_MILLIS = 30_000L
        const val BACKOFF_MAX_MILLIS = 15 * 60_000L
        const val JITTER = 0.1
        const val MISMATCHES_TO_STOP = 2
        const val UNREACHABLE_AFTER = 3
        const val UNREACHABLE_REFRESH_EVERY_MILLIS = 30 * 60_000L

        /** Doublings past which the backoff stays at its maximum (30 s · 2⁵ > 15 min). */
        private const val BACKOFF_STEPS = 5
    }
}
