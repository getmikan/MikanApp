package com.github.kr328.clash.common.log

import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * This app's own lines of the Android log (`logcat -d`). An app reads only its own uid's lines:
 * both of its processes (the UI and `:background`), the core included, which logs as
 * "ClashFest" through the native bridge. Blocking: call it on an IO dispatcher.
 */
object LogcatDump {
    data class Line(
        val epochMillis: Long,
        val pid: Int,
        /** logcat's priority letter: V, D, I, W, E, F or A. */
        val priority: Char,
        val tag: String,
        val message: String,
    )

    /** The tags the app and its core log under: [Log], the native bridge, Go, crashes. */
    val APP_TAGS = listOf("ClashFest", "Go", "AndroidRuntime", "DEBUG", "LwIP")

    /** More lines than this are never kept, whatever the caller asks. */
    private const val MAX_LINES = 20_000

    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

    // `-v threadtime`, which every Android version prints: "12-03 10:00:00.123  1234  5678 W Tag: text".
    private val threadtime =
        Regex("""^(\d{2})-(\d{2})\s+(\d{2}):(\d{2}):(\d{2})\.(\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.*?)\s*: ?(.*)$""")

    /**
     * `logcat -d -v threadtime -s <filters>`: [filters] are logcat's `tag:priority` specs
     * ("ClashFest:W"); [sinceMillis] keeps the lines from then on; [maxLines] keeps the newest.
     * Empty when logcat cannot run; what it printed within [timeoutMillis] otherwise.
     */
    fun read(
        filters: List<String>,
        sinceMillis: Long? = null,
        maxLines: Int = MAX_LINES,
        timeoutMillis: Long = 5_000,
    ): List<Line> {
        val command = listOf("logcat", "-d", "-v", "threadtime", "-s") + filters
        val keep = maxLines.coerceIn(1, MAX_LINES)
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (e: java.io.IOException) {
            Log.w("logcat: cannot run (${e.javaClass.simpleName})")
            return emptyList()
        }
        // Process.waitFor(timeout) needs API 26: a watchdog ends a logcat that does not.
        val done = AtomicBoolean(false)
        val watchdog = Thread {
            try {
                Thread.sleep(timeoutMillis)
                if (!done.get()) process.destroy()
            } catch (_: InterruptedException) {
                // Read in time: nothing to end.
            }
        }.apply {
            isDaemon = true
            start()
        }
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        val lines = ArrayDeque<Line>()
        try {
            process.inputStream.bufferedReader().useLines { raw ->
                raw.forEach { text ->
                    val line = parse(text, now, zone) ?: return@forEach
                    if (sinceMillis != null && line.epochMillis < sinceMillis) return@forEach
                    if (lines.size == keep) lines.removeFirst()
                    lines.addLast(line)
                }
            }
        } catch (e: java.io.IOException) {
            Log.w("logcat: read stopped (${e.javaClass.simpleName})")
        } finally {
            done.set(true)
            watchdog.interrupt()
            process.destroy()
        }
        return lines.toList()
    }

    /**
     * One `-v threadtime` line; null for any other ("--------- beginning of main"). The format
     * has no year: it is [now]'s in [zone], or the year before for a time more than a day ahead.
     */
    fun parse(raw: String, now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Line? {
        val m = threadtime.matchEntire(raw) ?: return null
        val g = m.groupValues
        val calendar = Calendar.getInstance(zone)
        calendar.timeInMillis = now
        val year = calendar.get(Calendar.YEAR)
        calendar.clear()
        calendar.set(year, g[1].toInt() - 1, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt())
        calendar.set(Calendar.MILLISECOND, g[6].toInt())
        if (calendar.timeInMillis > now + DAY_MILLIS) calendar.add(Calendar.YEAR, -1)
        return Line(
            epochMillis = calendar.timeInMillis,
            pid = g[7].toIntOrNull() ?: 0,
            priority = g[9][0],
            tag = g[10],
            message = g[11],
        )
    }
}
