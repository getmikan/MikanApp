package com.github.kr328.clash.common.log

import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogcatDumpTest {
    private val utc = TimeZone.getTimeZone("UTC")

    // 2026-12-03T12:00:00Z
    private val now = 1796299200000L

    @Test
    fun threadtimeLinesAreRead() {
        val line = LogcatDump.parse(
            "12-03 10:00:00.123  1234  5678 W ClashFest: [TCP] dial A (match Match/) 1.2.3.4:5 --> x:443 error: i/o timeout",
            now, utc,
        )!!
        assertEquals(1796292000123L, line.epochMillis)
        assertEquals(1234, line.pid)
        assertEquals('W', line.priority)
        assertEquals("ClashFest", line.tag)
        assertEquals("[TCP] dial A (match Match/) 1.2.3.4:5 --> x:443 error: i/o timeout", line.message)

        val crash = LogcatDump.parse("12-03 11:59:59.000    77    78 E AndroidRuntime: FATAL EXCEPTION: main", now, utc)!!
        assertEquals("AndroidRuntime", crash.tag)
        assertEquals("FATAL EXCEPTION: main", crash.message)

        assertEquals("", LogcatDump.parse("12-03 10:00:00.000  1  1 I ClashFest: ", now, utc)!!.message)
    }

    @Test
    fun aDateAheadIsLastYears() {
        // Read on 3 December, a line of 31 December is from the year before.
        assertEquals(1767182400000L, LogcatDump.parse("12-31 12:00:00.000  1  1 W ClashFest: x", now, utc)!!.epochMillis)
    }

    @Test
    fun otherLinesAreNot() {
        assertNull(LogcatDump.parse("--------- beginning of main", now, utc))
        assertNull(LogcatDump.parse("", now, utc))
        assertNull(LogcatDump.parse("1733212345.678  1234  5678 W ClashFest: epoch format", now, utc))
    }
}
