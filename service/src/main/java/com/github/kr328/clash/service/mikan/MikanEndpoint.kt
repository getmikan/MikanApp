package com.github.kr328.clash.service.mikan

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where one subscription's app endpoints live: its link without the query and the fragment, then
 * `/app/<name>` (mikan #303 §2: `/<sub_path>/<token>/app/<name>`, through mikan-sub `/<token>/app/<name>`).
 * Whatever the path: a link of the panel a client was imported from (Marzban, PasarGuard,
 * Remnawave) keeps its own, a client type after the token included (`/sub/<token>/clash`), and the
 * panel serves the endpoints under it too. Whether the link is a mikan panel's, its download tells
 * ([MikanPanel]). The link carries the token: never log a URL of it.
 */
class MikanEndpoint private constructor(
    private val base: HttpUrl,
    /** The link's own `?format=`, which `app/changes` passes on; null without one. */
    val format: String?,
) {
    /** `<link>/app/<name>`, [name] being slash-separated segments ("devices/41/unbind"). */
    fun url(name: String, query: Map<String, String> = emptyMap()): HttpUrl =
        base.newBuilder().addPathSegment("app").addPathSegments(name).apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

    /** Tells endpoints apart in memory (the link without query and fragment): not for logs. */
    internal val key: String get() = base.toString()

    companion object {
        /** The endpoints of the subscription link [source]; null when it is no HTTP(S) link. */
        fun of(source: String): MikanEndpoint? {
            val url = source.trim().toHttpUrlOrNull() ?: return null
            // The path as the link writes it, without a slash at its end: the panel and mikan-sub
            // refuse a path with "//" before app/.
            val path = url.encodedPath.trimEnd('/')
            val base = url.newBuilder().query(null).fragment(null).encodedPath(path.ifEmpty { "/" }).build()
            val format = url.queryParameter("format")?.trim()?.takeIf { it.isNotEmpty() }
            return MikanEndpoint(base, format)
        }
    }
}
