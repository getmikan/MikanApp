package com.github.kr328.clash.service.util

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * What [parse] makes of a profile's `fetch-headers.json` ([FetchHeadersFile]), parsed again only
 * once a new download rewrote the file: the Home refresh asks for every profile's often.
 */
class FetchHeadersCache<T : Any>(private val parse: (FetchHeadersFile) -> T?) {
    private val cache = ConcurrentHashMap<String, Pair<Long, T?>>()

    /** The value of the profile kept in [profileDir]; null without a download or without the value. */
    fun read(profileDir: File): T? {
        val stamp = File(profileDir, FetchHeadersFile.FILE_NAME).lastModified() // 0 for no snapshot
        val key = profileDir.absolutePath
        cache[key]?.let { (at, value) -> if (at == stamp) return value }
        val value = FetchHeadersFile.readFrom(profileDir)?.let(parse)
        cache[key] = stamp to value
        return value
    }
}
