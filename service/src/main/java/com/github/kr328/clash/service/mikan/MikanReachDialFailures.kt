package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.common.log.LogcatDump

/**
 * The connections the core failed to open, from the warnings it logs (contract 4.3):
 * `[TCP] dial <proxy or group> (match <rule>/<payload>) <source> --> <target> error: <error>`,
 * also `[UDP]` and without the `(match …)` part. Of a line only the proxy of the subscription it
 * went through and how it ended are kept: never the target, the source or the app.
 */
internal object MikanReachDialFailures {
    /** The newest lines taken from one read. */
    const val MAX_PER_READ = 64

    /** Select groups followed from a line's name to a proxy at most. */
    const val MAX_SELECTOR_HOPS = 4

    private val prefixes = listOf("[TCP] dial ", "[UDP] dial ")
    private const val ARROW = " --> "
    private const val ERROR = " error: "

    /** What the core's names stand for now. */
    interface Names {
        /** Every proxy and group name of the running profile. */
        val all: Collection<String>

        /** [name] is a proxy of the subscription, one a report may name. */
        fun isSubscriptionProxy(name: String): Boolean

        /** The member select group [name] uses now; null when [name] is no select group. */
        fun selected(name: String): String?
    }

    /** One failed connection through [proxy], logged at [atMillis]. */
    data class Failure(val proxy: String, val outcome: MikanOutcome, val atMillis: Long)

    /**
     * The failures of [lines] logged within the last [MikanReachBatch.MAX_AGE_MILLIS] of [now], the
     * newest [MAX_PER_READ] lines, the newest failure of each proxy. A line through a group other
     * than a select group is dropped: an automatic group may have moved since.
     */
    fun parse(lines: List<LogcatDump.Line>, names: Names, now: Long): List<Failure> {
        val dials = lines
            .filter { now - it.epochMillis <= MikanReachBatch.MAX_AGE_MILLIS && dialOf(it.message) != null }
            .takeLast(MAX_PER_READ)
        if (dials.isEmpty()) return emptyList()
        val longestFirst = names.all.sortedByDescending { it.length }
        val newest = LinkedHashMap<String, Failure>()
        for (line in dials) {
            val failure = failureOf(line, longestFirst, names) ?: continue
            val known = newest[failure.proxy]
            if (known == null || known.atMillis <= failure.atMillis) newest[failure.proxy] = failure
        }
        return newest.values.toList()
    }

    /** The proxy of the subscription [name] dials through now; null for anything else. */
    fun resolve(name: String, names: Names): String? {
        var current = name
        for (hop in 0..MAX_SELECTOR_HOPS) {
            if (names.isSubscriptionProxy(current)) return current
            if (hop == MAX_SELECTOR_HOPS) break
            current = names.selected(current) ?: return null
        }
        return null
    }

    private fun failureOf(line: LogcatDump.Line, longestFirst: List<String>, names: Names): Failure? {
        val dial = dialOf(line.message) ?: return null
        val name = longestFirst.firstOrNull { dial.startsWith(it) && dial.length > it.length && dial[it.length] == ' ' }
            ?: return null
        val tail = dial.substring(name.length)
        val arrow = tail.indexOf(ARROW)
        if (arrow < 0) return null
        val errorAt = tail.indexOf(ERROR, arrow + ARROW.length)
        if (errorAt < 0) return null
        val error = tail.substring(errorAt + ERROR.length)
        if (MikanReachOutcome.cancelled(error)) return null
        val proxy = resolve(name, names) ?: return null
        val outcome = if (error.isBlank()) MikanOutcome.Other else MikanReachOutcome.of(error)
        return Failure(proxy, outcome, line.epochMillis)
    }

    /** The text after "dial " of a dial failure line; null for any other line. */
    private fun dialOf(message: String): String? =
        prefixes.firstOrNull { message.startsWith(it) }?.let { message.substring(it.length) }
}
