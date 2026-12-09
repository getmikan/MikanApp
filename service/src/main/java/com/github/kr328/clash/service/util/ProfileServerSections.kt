package com.github.kr328.clash.service.util

import com.github.kr328.clash.common.util.MikanSections
import java.io.File

/**
 * A subscription's server sections ([MikanSections]) as the headers of its last download
 * ([FetchHeadersFile]) gave them: the download is the only request that carries them, and the
 * hourly update of a mikan subscription keeps them current.
 */
object ProfileServerSections {
    private val cache = FetchHeadersCache(::of)

    /** The sections of the profile kept in [profileDir]; null without any (or another panel). */
    fun read(profileDir: File): MikanSections? = cache.read(profileDir)

    /** The sections in a header snapshot; null when it has none. */
    fun of(headers: FetchHeadersFile): MikanSections? =
        MikanSections.parse(headers.get(MikanSections.HEADER))?.takeIf { it.sections.isNotEmpty() }
}
