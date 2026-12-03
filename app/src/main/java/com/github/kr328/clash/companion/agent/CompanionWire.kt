package com.github.kr328.clash.companion.agent

import com.github.kr328.clash.common.util.Rfc3339

/** Conversions from the engine's representations to the wire's integers (PROTOCOL.md §8.6). */
internal object CompanionWire {
    /** Unix milliseconds of a connection's `start` as Go marshals it, or 0 when it cannot be read. */
    fun rfc3339Millis(raw: String): Long = Rfc3339.parseMillis(raw) ?: 0L

    /**
     * The engine's packed traffic value (`upload << 32 | download`, each scaled by
     * `down_scale_traffic` in core/src/main/cpp/bridge_helper.c) back to bytes: a 2-bit unit
     * (B, KiB, MiB, GiB) over a 30-bit value that carries hundredths for the scaled units.
     */
    fun unpackTraffic(packed: Long): Pair<Long, Long> = unscale(packed ushr 32) to unscale(packed and 0xFFFFFFFFL)

    private fun unscale(value: Long): Long {
        val data = value and 0x3FFFFFFFL
        return when ((value ushr 30) and 0x3L) {
            0L -> data
            1L -> data * 1024L / 100L
            2L -> data * 1024L * 1024L / 100L
            else -> data * 1024L * 1024L * 1024L / 100L
        }
    }
}
