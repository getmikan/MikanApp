package com.github.kr328.clash.service.util

import java.io.File
import java.nio.file.Files

/** A profile directory whose last download kept [headers] in `fetch-headers.json`; null: no download. */
internal fun fetchHeadersDir(headers: Map<String, String>?): File {
    val dir = Files.createTempDirectory("fetch-headers").toFile()
    if (headers != null) {
        val body = headers.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"$v\"" }
        File(dir, FetchHeadersFile.FILE_NAME).writeText(body)
    }
    return dir
}
