package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.common.util.MikanGroups
import com.github.kr328.clash.service.util.FetchHeadersFile
import java.io.File
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * What a subscription's last download says of its panel (mikan #303 item 1). A mikan panel names
 * itself with its X-Mikan-* headers, which it sends to an app that asks for them
 * ([com.github.kr328.clash.common.util.MikanRequestHeaders]); the app endpoints ([MikanApi]) are
 * offered for such subscriptions only. Which of them the panel has, `GET app/state` (a 404: none)
 * and each endpoint's own 404 tell.
 */
data class MikanPanel(
    /**
     * `X-Mikan-Conn`: the connections' version the download got, `GET app/changes`'s `since`.
     * null: the panel predates the app endpoints, or the profile was last downloaded before the
     * app asked for it.
     */
    val connVersion: String?,
    /**
     * When the panel made the downloaded profile, Unix seconds: the `Date` of the answer that
     * brought it, by the panel's clock, or the device's clock when the download began if the
     * answer had none (the Go download keeps one of them). `POST app/reach` sends it as
     * `profile_at`. null: the profile was downloaded before the app kept it.
     */
    val profileAtSeconds: Long?,
) {
    companion object {
        /** The response header, lowercased as `fetch-headers.json` keeps its keys. */
        const val CONN_HEADER = "x-mikan-conn"

        /** The answer's Date as `fetch-headers.json` keeps it. */
        const val DATE_HEADER = "date"

        /** IMF-fixdate, the one form of an HTTP date the Go download writes (`http.TimeFormat`). */
        private const val IMF_FIXDATE = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"

        private val cache = ConcurrentHashMap<String, Pair<Long, MikanPanel?>>()

        /** The panel of the profile kept in [profileDir]; null for another panel, or no download. */
        fun read(profileDir: File): MikanPanel? {
            val file = File(profileDir, FetchHeadersFile.FILE_NAME)
            val stamp = file.lastModified() // 0 for no snapshot
            val key = profileDir.absolutePath
            cache[key]?.let { (at, value) -> if (at == stamp) return value }
            val value = FetchHeadersFile.readFrom(profileDir)?.let(::of)
            cache[key] = stamp to value
            return value
        }

        /** The panel a header snapshot names; null when no X-Mikan-* header came. */
        fun of(headers: FetchHeadersFile): MikanPanel? {
            val conn = headers.get(CONN_HEADER)?.trim()?.takeIf { it.isNotEmpty() }
            val groups = headers.get(MikanGroups.HEADER)
            if (conn == null && groups == null) return null
            return MikanPanel(conn, secondsOf(headers.get(DATE_HEADER)))
        }

        /** Unix seconds of an IMF-fixdate ("Thu, 03 Dec 2026 09:58:12 GMT"); null for anything else. */
        private fun secondsOf(date: String?): Long? {
            val text = date?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // One per call: SimpleDateFormat is not thread-safe.
            val format = SimpleDateFormat(IMF_FIXDATE, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }
            val position = ParsePosition(0)
            val parsed = format.parse(text, position)
            if (parsed == null || position.index != text.length) return null
            return (parsed.time / 1000).takeIf { it > 0 }
        }
    }
}
