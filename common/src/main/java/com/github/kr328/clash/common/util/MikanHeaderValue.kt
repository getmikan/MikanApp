package com.github.kr328.clash.common.util

import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * What the JSON headers of a mikan panel ([MikanGroups], [MikanSections]) have in common: the
 * value is `base64:` and the JSON, or the JSON itself, of at most 64 KiB; fields the app does
 * not know are skipped; a name is shown without control characters and cut to 64 characters.
 */
internal object MikanHeaderValue {
    private const val MAX_RAW = 64 * 1024
    private const val MAX_NAME = 64
    private const val BASE64_PREFIX = "base64:"

    val json = Json { ignoreUnknownKeys = true }

    /** The JSON text of a header's value; null for anything else. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decode(raw: String?): String? {
        val value = raw?.trim()?.trim('"')?.takeIf { it.isNotEmpty() && it.length <= MAX_RAW } ?: return null
        return when {
            value.startsWith("{") -> value
            value.startsWith(BASE64_PREFIX, ignoreCase = true) -> runCatching {
                Base64.Default.decode(value.substring(BASE64_PREFIX.length).trim()).decodeToString()
            }.getOrNull()
            else -> null
        }
    }

    /** [raw] as the app shows a name; null when nothing is left of it. */
    fun name(raw: String): String? {
        val s = raw.filterNot { it.isISOControl() }.trim()
        if (s.isEmpty()) return null
        return if (s.codePointCount(0, s.length) <= MAX_NAME) s else s.substring(0, s.offsetByCodePoints(0, MAX_NAME))
    }
}
