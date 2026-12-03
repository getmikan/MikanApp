package com.github.kr328.clash.mikan

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.log.LogcatDump
import com.github.kr328.clash.core.model.LogMessage
import com.github.kr328.clash.design.model.LogFile
import com.github.kr328.clash.log.LogcatReader
import com.github.kr328.clash.service.mikan.MikanLimits
import com.github.kr328.clash.util.logsDir
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The logs a problem report carries (mikan #303 item 4): the app's own lines of the Android log
 * (both processes, the core's warnings and errors among them) and the newest log recording of the
 * last day, without debug lines, merged by time and redacted ([collect]), then cut to what the
 * panel takes ([fit]).
 */
object MikanReportLogs {
    internal data class Entry(val atMillis: Long, val priority: Char, val tag: String, val message: String)

    /** The recording holds the core's own log: its lines go under this tag. */
    private const val RECORDING_TAG = "Core"

    /**
     * The tag of the app's log and of the core's lines in the Android log. Its debug lines stay
     * out of a report, as do the recording's: there the core names every site it looks up.
     */
    private const val LOG_TAG = "ClashFest"

    private const val RECORDING_MAX_AGE_MILLIS = 24 * 60 * 60 * 1000L

    /** A longer recording is left out: it would be read into memory whole. */
    private const val RECORDING_MAX_BYTES = 16L shl 20

    /** The most lines read of each source: the panel keeps far fewer. */
    private const val MAX_LINES = 20_000

    /** What goes through redaction: more than the panel keeps, since redaction shortens. */
    private const val REDACTED_MAX_BYTES = 4 * MikanLimits.REPORT_LOGS_BYTES

    /** The logs as the user sees them and the report sends them, before [fit]. Runs on IO. */
    suspend fun collect(context: Context): String = withContext(Dispatchers.IO) {
        val app = LogcatDump.read(LogcatDump.APP_TAGS.map { if (it == LOG_TAG) "$it:I" else "$it:V" })
            .map { Entry(it.epochMillis, it.priority, it.tag, it.message) }
        val entries = (app + readRecording(context, System.currentTimeMillis()))
            .sortedBy { it.atMillis }
            .takeLast(MAX_LINES)
        val text = newestLines(format(entries, TimeZone.getDefault()), REDACTED_MAX_BYTES)
        MikanReportRedactor.redact(text, MikanReportRedactor.secretsOf(context))
    }

    /**
     * [text] and [logs] as `POST app/report` takes them: the text trimmed and cut to
     * [MikanLimits.REPORT_TEXT_CHARS] code points; the logs' newest whole lines within
     * [MikanLimits.REPORT_LOGS_BYTES] of UTF-8, less the oldest of them while the body would
     * weigh more than [MikanLimits.REPORT_BODY_BYTES].
     */
    fun fit(text: String, logs: String): Pair<String, String> {
        val words = cutCodePoints(text.trim(), MikanLimits.REPORT_TEXT_CHARS)
        return words to dropUntilBodyFits(words, newestLines(logs, MikanLimits.REPORT_LOGS_BYTES))
    }

    /** One line per entry: `yyyy-MM-dd HH:mm:ss.SSS <P> <tag>: <message>` in [zone]. */
    internal fun format(entries: List<Entry>, zone: TimeZone): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { timeZone = zone }
        return entries.joinToString("\n") { "${time.format(Date(it.atMillis))} ${it.priority} ${it.tag}: ${it.message}" }
    }

    /** The end of [logs] from the start of a line, at most [maxBytes] of UTF-8. */
    private fun newestLines(logs: String, maxBytes: Int): String {
        var size = utf8Length(logs, 0, logs.length)
        var start = 0
        while (size > maxBytes) {
            val end = logs.indexOf('\n', start)
            if (end < 0) return ""
            size -= utf8Length(logs, start, end + 1)
            start = end + 1
        }
        return logs.substring(start)
    }

    /** [logs] less the fewest oldest lines that bring the report's body within the panel's limit. */
    private fun dropUntilBodyFits(text: String, logs: String): String {
        fun fits(tail: String) = MikanLimits.reportBodyBytes(text, tail) <= MikanLimits.REPORT_BODY_BYTES
        if (fits(logs)) return logs
        // starts[k]: where the logs begin with k lines dropped. Dropping more never weighs more,
        // so the fewest is found by halving; all of them (starts.size) leaves the text alone.
        val starts = listOf(0) + logs.indices.filter { logs[it] == '\n' }.map { it + 1 }
        var low = 1
        var high = starts.size
        while (low < high) {
            val mid = (low + high) / 2
            if (fits(logs.substring(starts[mid]))) high = mid else low = mid + 1
        }
        return if (low == starts.size) "" else logs.substring(starts[low])
    }

    private fun cutCodePoints(text: String, max: Int): String {
        if (text.codePointCount(0, text.length) <= max) return text
        return text.substring(0, text.offsetByCodePoints(0, max))
    }

    /** The UTF-8 bytes of [text] from [from] to [to], as `toByteArray` counts them. */
    private fun utf8Length(text: String, from: Int, to: Int): Int {
        var bytes = 0
        var i = from
        while (i < to) {
            val c = text[i]
            bytes += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                c.isHighSurrogate() && i + 1 < to && text[i + 1].isLowSurrogate() -> 4.also { i++ }
                c.isSurrogate() -> 1 // a lone half is written as '?'
                else -> 3
            }
            i++
        }
        return bytes
    }

    /** The newest log recording of the last day (LogcatService); none when there is no such. */
    private fun readRecording(context: Context, now: Long): List<Entry> {
        val (file, name) = context.logsDir.listFiles().orEmpty()
            .mapNotNull { file -> LogFile.parseFromFileName(file.name)?.let { file to it } }
            .maxByOrNull { it.first.lastModified() }
            ?.takeIf { now - it.first.lastModified() <= RECORDING_MAX_AGE_MILLIS }
            ?: return emptyList()
        if (file.length() > RECORDING_MAX_BYTES) {
            Log.w("report: the log recording is too long to attach (${file.length() shr 20} MiB)")
            return emptyList()
        }
        val messages = try {
            LogcatReader(context, name).use { it.readAll() }
        } catch (e: IOException) {
            return unreadable(e)
        } catch (e: IllegalArgumentException) { // a line of an unknown level
            return unreadable(e)
        } catch (e: IndexOutOfBoundsException) { // a line cut short
            return unreadable(e)
        }
        return messages.filter { it.level != LogMessage.Level.Debug }
            .takeLast(MAX_LINES)
            .map { Entry(it.time.time, it.level.letter, RECORDING_TAG, it.message) }
    }

    private fun unreadable(e: Exception): List<Entry> {
        Log.w("report: the log recording is unreadable (${e.javaClass.simpleName})")
        return emptyList()
    }

    private val LogMessage.Level.letter: Char
        get() = when (this) {
            LogMessage.Level.Debug -> 'D'
            LogMessage.Level.Info -> 'I'
            LogMessage.Level.Warning -> 'W'
            LogMessage.Level.Error -> 'E'
            LogMessage.Level.Silent, LogMessage.Level.Unknown -> 'V'
        }
}
