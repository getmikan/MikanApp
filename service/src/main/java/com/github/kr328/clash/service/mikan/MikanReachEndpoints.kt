package com.github.kr328.clash.service.mikan

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Where each proxy of the subscription dials, as a reach result names it (mikan #304 §2): its
 * server, its port and, with TLS, its server name. The proxies come from the engine's snapshot of
 * the subscription as downloaded (`Clash.parseProfileSnapshotFromYaml(...).proxies`), so a proxy
 * the user added, or one of a provider, has no endpoint and is never reported.
 */
internal object MikanReachEndpoints {
    data class Endpoint(val server: String, val port: Int, val sni: String?)

    /** Types that always speak TLS (or QUIC with TLS) without a `tls: true` of their own. */
    private val tlsTypes = setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls")

    private const val DIALER_PROXY = "dialer-proxy"

    /**
     * Each named proxy of [proxies] with a server and a port; the first of a name wins. A proxy
     * that [running], the proxies of the config the engine runs, dials through another one
     * (`dialer-proxy`: the user's proxy chain, a script, the subscription's own) has none: its
     * checks measure the chain, not whether this network reaches the panel's server.
     */
    fun of(proxies: List<JsonObject>, running: List<JsonObject> = proxies): Map<String, Endpoint> {
        val chained = running.filter { it.text(DIALER_PROXY) != null }.mapNotNullTo(HashSet()) { it.text("name") }
        val out = LinkedHashMap<String, Endpoint>()
        for (proxy in proxies) {
            val name = proxy.text("name") ?: continue
            if (name in out || name in chained) continue
            endpointOf(proxy)?.let { out[name] = it }
        }
        return out
    }

    /** null for a proxy without a server or a valid port. */
    fun endpointOf(proxy: JsonObject): Endpoint? {
        val server = proxy.text("server") ?: return null
        val port = proxy.text("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val sni = if (hasTls(proxy)) proxy.text("sni") ?: proxy.text("servername") else null
        return Endpoint(server, port, sni)
    }

    private fun hasTls(proxy: JsonObject): Boolean {
        val tls = proxy["tls"] as? JsonPrimitive
        if (tls?.booleanOrNull == true || tls?.content.equals("true", ignoreCase = true)) return true
        if (proxy["reality-opts"].let { it != null && it != JsonNull }) return true
        return proxy.text("type")?.lowercase() in tlsTypes
    }

    /** A string or number field as trimmed text; null when absent, empty or not a scalar. */
    private fun JsonObject.text(key: String): String? {
        val value: JsonElement = this[key] ?: return null
        if (value !is JsonPrimitive || value is JsonNull) return null
        return value.content.trim().takeIf { it.isNotEmpty() }
    }
}
