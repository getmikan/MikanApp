package com.github.kr328.clash.service.mikan

/**
 * What the reach results that gathered were checked against (mikan #304): the profile the engine
 * ran, whose `profile_at` a report carries, and the network the checks went over, its `network`.
 * A report has one of each, so the results checked before the engine loaded the download held now,
 * or on another network than the one read last, stay out of it. Times are the wall clock, in ms.
 * Not thread-safe: one sender.
 */
internal class MikanReachChecks {
    /** The network the results gathered on, as read last: the next report's. */
    var network: MikanNetwork? = null
        private set

    /** When the engine last loaded a profile. */
    private var loadedAt = 0L

    /** When [network] was read last. */
    private var networkReadAt = 0L

    /** Results checked before then may be of another network than [network]. */
    private var networkSince = 0L

    /** The engine loaded a profile at [now]: before it, it ran another config, maybe an older download. */
    fun loaded(now: Long) {
        loadedAt = now
    }

    /** Results begin to gather at [now], on the network [read]. */
    fun start(read: MikanNetwork?, now: Long) {
        network = read
        networkReadAt = now
        networkSince = now
    }

    /**
     * The network [read] at [now], right after a delay test: the test's results were checked
     * since the read before, on this network unless it changed while the test ran. Those of the
     * tests before may be of the old one.
     */
    fun afterTest(read: MikanNetwork?, now: Long) = networkRead(read, now, boundary = networkReadAt)

    /**
     * The network [read] at [now], right before the core's log is read for the dial failures since
     * the last read: when the network changed in between, nothing of that span counts.
     */
    fun beforeLog(read: MikanNetwork?, now: Long) = networkRead(read, now, boundary = now)

    private fun networkRead(read: MikanNetwork?, now: Long, boundary: Long) {
        if (read != network) {
            network = read
            networkSince = maxOf(networkSince, boundary)
        }
        networkReadAt = now
    }

    /**
     * Since when results count for the download written at [modified], with the config the engine
     * runs written at [runningModified]. null while the engine has not loaded that download yet:
     * what gathered was checked against an older profile, and must not go with the newer one's
     * time, which would pass the old way's failures off as the new way's.
     */
    fun since(modified: Long, runningModified: Long): Long? {
        if (loadedAt < modified) return null
        return maxOf(runningModified, loadedAt, networkSince)
    }
}
