package com.github.kr328.clash.mikan

import com.github.kr328.clash.service.mikan.MikanLimits
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MikanReportLogsTest {
    private val logsLimit = MikanLimits.REPORT_LOGS_BYTES

    private fun utf8(text: String) = text.toByteArray(Charsets.UTF_8).size

    /** [kept] is the end of [all], from the start of one of its lines. */
    private fun assertTail(all: String, kept: String) {
        assertTrue(all.endsWith(kept), "not the end of the logs")
        val start = all.length - kept.length
        assertTrue(start == 0 || all[start - 1] == '\n', "does not start at a line")
    }

    /** The line of [all] right before [kept]. */
    private fun lineBefore(all: String, kept: String): String {
        val start = all.length - kept.length
        return all.substring(all.lastIndexOf('\n', start - 2) + 1, start - 1)
    }

    @Test
    fun leavesWhatFitsAsItIs() {
        assertEquals("words" to "a\nb", MikanReportLogs.fit("  words \n", "a\nb"))
    }

    @Test
    fun keepsTheNewestWholeLinesWithinTheLogsLimit() {
        val logs = (1..5000).joinToString("\n") { "2026-12-03 10:00:00.000 W ClashFest: line $it ${"x".repeat(60)}" }
        val (_, kept) = MikanReportLogs.fit("text", logs)
        assertTrue(utf8(kept) <= logsLimit)
        assertTail(logs, kept)
        assertTrue(kept.endsWith("line 5000 " + "x".repeat(60)))
        assertTrue(utf8(lineBefore(logs, kept) + "\n" + kept) > logsLimit, "dropped a line that fits")
    }

    @Test
    fun countsTheLogsLimitInUtf8Bytes() {
        val logs = (1..6000).joinToString("\n") { "строка $it: соединение разорвано 🙂" }
        val (_, kept) = MikanReportLogs.fit("", logs)
        assertTrue(utf8(kept) <= logsLimit)
        assertTrue(kept.length < utf8(kept), "the lines are not multi-byte")
        assertTail(logs, kept)
        assertTrue(utf8(lineBefore(logs, kept) + "\n" + kept) > logsLimit, "dropped a line that fits")
    }

    @Test
    fun cutsTheTextByCodePointsWithoutSplittingAPair() {
        val (text, _) = MikanReportLogs.fit("  " + "🙂".repeat(MikanLimits.REPORT_TEXT_CHARS + 5) + "  ", "")
        assertEquals("🙂".repeat(MikanLimits.REPORT_TEXT_CHARS), text)
        assertEquals(MikanLimits.REPORT_TEXT_CHARS, text.codePointCount(0, text.length))
    }

    @Test
    fun dropsTheOldestLinesUntilTheBodyFits() {
        // Quotes and backslashes weigh twice in JSON: these logs fit their own limit, not the body's.
        val logs = (1..4000).joinToString("\n") { "\"q\"\\\"" + "\"".repeat(60) }
        val (text, kept) = MikanReportLogs.fit("\"".repeat(MikanLimits.REPORT_TEXT_CHARS), logs)
        assertTrue(MikanLimits.reportBodyBytes(text, kept) <= MikanLimits.REPORT_BODY_BYTES)
        assertTrue(kept.isNotEmpty())
        assertTail(logs, kept)
        val oneMore = lineBefore(logs, kept) + "\n" + kept
        assertTrue(utf8(oneMore) <= logsLimit, "the logs limit alone would have cut here")
        assertTrue(MikanLimits.reportBodyBytes(text, oneMore) > MikanLimits.REPORT_BODY_BYTES, "dropped a line that fits")
    }

    @Test
    fun formatsEntriesInLocalTimeOnePerLine() {
        val utc = TimeZone.getTimeZone("UTC")
        val entries = listOf(
            MikanReportLogs.Entry(1_764_756_000_123L, 'W', "ClashFest", "dial failed"),
            MikanReportLogs.Entry(1_764_756_001_000L, 'E', "Core", "second"),
        )
        assertEquals(
            "2025-12-03 10:00:00.123 W ClashFest: dial failed\n2025-12-03 10:00:01.000 E Core: second",
            MikanReportLogs.format(entries, utc),
        )
    }
}
