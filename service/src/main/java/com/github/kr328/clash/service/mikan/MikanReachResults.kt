package com.github.kr328.clash.service.mikan

/**
 * The newest result of each proxy, waiting for the next reach report: at most [capacity] names,
 * the one updated longest ago making room. Thread-safe: the core's callback threads record into
 * it while the sender takes from it.
 */
internal class MikanReachResults(private val capacity: Int = CAPACITY) {
    /** [ms] is the latency of an [MikanOutcome.Ok] check; [atMillis] when it ended (wall clock). */
    data class Entry(val outcome: MikanOutcome, val ms: Int?, val atMillis: Long)

    // Insertion order is update order: a name recorded again moves to the end.
    private val entries = LinkedHashMap<String, Entry>()

    /** Keeps [entry] unless [proxy] has a newer one; false when it was not kept. */
    @Synchronized
    fun record(proxy: String, entry: Entry): Boolean {
        val known = entries[proxy]
        if (known != null && known.atMillis > entry.atMillis) return false
        entries.remove(proxy)
        if (entries.size >= capacity) entries.remove(entries.keys.first())
        entries[proxy] = entry
        return true
    }

    @Synchronized
    fun snapshot(): Map<String, Entry> = LinkedHashMap(entries)

    /** Forgets [sent], except a name recorded again since: its newer result is still to go. */
    @Synchronized
    fun remove(sent: Map<String, Entry>) {
        for ((proxy, entry) in sent) {
            if (entries[proxy] == entry) entries.remove(proxy)
        }
    }

    /** Forgets every result that [keep] refuses. */
    @Synchronized
    fun retain(keep: (String, Entry) -> Boolean) {
        entries.entries.removeAll { (proxy, entry) -> !keep(proxy, entry) }
    }

    @Synchronized
    fun clear() = entries.clear()

    companion object {
        const val CAPACITY = 512
    }
}
