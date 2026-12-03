package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.service.mikan.MikanReachEndpoints.Endpoint
import com.github.kr328.clash.service.mikan.MikanReachResults.Entry

/**
 * One `POST app/reach` out of the results that gathered (contract 4.4): the newest result of each
 * proxy of the subscription, at most [MikanLimits.REACH_RESULTS], none older than [MAX_AGE_MILLIS].
 */
internal object MikanReachBatch {
    /** A result older than this tells nothing of the network now. */
    const val MAX_AGE_MILLIS = 10 * 60 * 1000L

    /** The longest latency the panel takes, in ms. */
    private const val MAX_MS = 60_000

    /** The report and the results it carries, to forget once the panel took them. */
    data class Batch(val report: MikanReachReport, val sent: Map<String, Entry>)

    /**
     * [results] by proxy name, [endpoints] of the subscription by name; [since] drops results
     * older than the subscription's file (they were checked against servers it no longer lists).
     * null when nothing is left to send.
     */
    fun build(
        results: Map<String, Entry>,
        endpoints: Map<String, Endpoint>,
        network: MikanNetwork?,
        now: Long,
        since: Long = 0,
    ): Batch? {
        val fresh = results.entries
            .filter { (proxy, entry) -> isFresh(entry, now, since) && proxy in endpoints }
            .sortedByDescending { it.value.atMillis }
            .take(MikanLimits.REACH_RESULTS)
        if (fresh.isEmpty()) return null
        val report = MikanReachReport(
            network = network,
            results = fresh.map { (proxy, entry) -> resultOf(proxy, endpoints.getValue(proxy), entry) },
        )
        return Batch(report, fresh.associate { it.key to it.value })
    }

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
