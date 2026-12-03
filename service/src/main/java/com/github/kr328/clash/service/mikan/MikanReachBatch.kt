package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.service.mikan.MikanReachEndpoints.Endpoint
import com.github.kr328.clash.service.mikan.MikanReachResults.Entry

/**
 * One `POST app/reach` out of the results that gathered (contract 4.4): the newest result of each
 * proxy of the subscription, at most [MikanLimits.REACH_RESULTS], none older than [MAX_AGE_MILLIS],
 * in a body the panel reads whole ([MAX_BODY_BYTES]).
 */
internal object MikanReachBatch {
    /** A result older than this tells nothing of the network now. */
    const val MAX_AGE_MILLIS = 10 * 60 * 1000L

    /** The panel reads this much of a report's body and answers 413 past it (mikan #304 §2). */
    const val MAX_BODY_BYTES = 64 * 1024

    /** The longest latency the panel takes, in ms. */
    private const val MAX_MS = 60_000

    /** The panel ignores a result whose name is longer, in UTF-8 bytes. */
    private const val MAX_NAME_BYTES = 256

    /** The report and the results it carries, to forget once the panel took them. */
    data class Batch(val report: MikanReachReport, val sent: Map<String, Entry>)

    /**
     * [results] by proxy name, [endpoints] of the subscription by name, checked over [network]
     * against the profile the panel made at [profileAtSeconds]; [since] drops results checked
     * before that profile ran, or on another network. The oldest results stay for a later report
     * when all of them would not fit in the body. null when nothing is left to send.
     */
    fun build(
        results: Map<String, Entry>,
        endpoints: Map<String, Endpoint>,
        network: MikanNetwork?,
        profileAtSeconds: Long,
        now: Long,
        since: Long = 0,
    ): Batch? {
        val fresh = results.entries
            .filter { (proxy, entry) -> isFresh(entry, now, since) && proxy in endpoints && nameFits(proxy) }
            .sortedByDescending { it.value.atMillis }
            .take(MikanLimits.REACH_RESULTS)
        if (fresh.isEmpty()) return null
        val checked = fresh.map { (proxy, entry) -> resultOf(proxy, endpoints.getValue(proxy), entry) }
        val all = MikanReachReport(network, profileAtSeconds, checked)
        val count = fittingCount(all)
        val sent = fresh.take(count).associate { it.key to it.value }
        return Batch(all.copy(results = checked.take(count)), sent)
    }

    /** The bytes of `POST app/reach`'s body for [report], as [MikanApi.reach] sends it. */
    fun bodyBytes(report: MikanReachReport): Int = MikanWire.reachBody(report).toByteArray(Charsets.UTF_8).size

    /** The most results of [all], newest first, whose body stays within [MAX_BODY_BYTES]; at least one. */
    private fun fittingCount(all: MikanReachReport): Int {
        val results = all.results
        fun fits(count: Int) = bodyBytes(all.copy(results = results.take(count))) <= MAX_BODY_BYTES
        if (fits(results.size)) return results.size
        // A longer prefix never weighs less: halving finds the longest that fits.
        var low = 1
        var high = results.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (fits(mid)) low = mid else high = mid - 1
        }
        return low
    }

    private fun nameFits(proxy: String): Boolean = proxy.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES

    /** Whether [entry] may still go out: checked within the last [MAX_AGE_MILLIS] and not before [since]. */
    fun isFresh(entry: Entry, now: Long, since: Long = 0): Boolean =
        entry.atMillis >= since && now - entry.atMillis <= MAX_AGE_MILLIS

    private fun resultOf(proxy: String, endpoint: Endpoint, entry: Entry) = MikanReachResult(
        proxy = proxy,
        server = endpoint.server,
        port = endpoint.port,
        sni = endpoint.sni,
        outcome = entry.outcome,
        ms = entry.ms?.takeIf { entry.outcome == MikanOutcome.Ok && it in 1..MAX_MS },
    )
}
