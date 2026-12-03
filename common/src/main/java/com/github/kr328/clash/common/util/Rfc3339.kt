package com.github.kr328.clash.common.util

import java.util.Calendar
import java.util.TimeZone

/** RFC 3339 timestamps as Go's `time.Time` marshals them. Hand-rolled: `java.time` needs API 26. */
object Rfc3339 {
    private val pattern = Regex(
        "^(\\d{4})-(\\d{2})-(\\d{2})[Tt ](\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?([Zz]|[+-]\\d{2}:\\d{2})$",
    )

    /** Unix milliseconds of [raw]; null when it is absent or not RFC 3339. */
    fun parseMillis(raw: String?): Long? {
        val m = raw?.let { pattern.matchEntire(it.trim()) } ?: return null
        val g = m.groupValues
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
        }
        val fraction = g[7].takeIf { it.isNotEmpty() }?.padEnd(3, '0')?.substring(0, 3)?.toLong() ?: 0L
        val zone = g[8]
        val offsetMinutes = if (zone.equals("Z", ignoreCase = true)) {
            0
        } else {
            val sign = if (zone[0] == '-') -1 else 1
            sign * (zone.substring(1, 3).toInt() * 60 + zone.substring(4, 6).toInt())
        }
        return (calendar.timeInMillis + fraction - offsetMinutes * 60_000L).coerceAtLeast(0L)
    }
}
