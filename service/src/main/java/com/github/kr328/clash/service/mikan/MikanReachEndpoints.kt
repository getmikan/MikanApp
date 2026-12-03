package com.github.kr328.clash.service.mikan

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where each proxy of the subscription dials, as a reach result names it (mikan #304 §2): its
 * server, its port and the TLS name the profile gives it. The proxies come from the engine's
 * snapshot of the subscription as downloaded (`Clash.parseProfileSnapshotFromYaml(...).proxies`),
 * so a proxy the user added, or one of a provider, has no endpoint and is never reported.
 */
internal object MikanReachEndpoints {
    data class Endpoint(val server: String, val port: Int, val sni: String?)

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

    /**
     * null for a proxy without a server or a valid port. The TLS name is the entry's `sni`, or
     * VLESS's `servername`, whatever its type: the panel skips the result of a server whose entry
     * gives one when the report does not, and TrustTunnel or ShadowQUIC give one with no
     * `tls: true` of their own. Only a `tls: false` written out leaves a name next to it unsent.
     */
    fun endpointOf(proxy: JsonObject): Endpoint? {
        val server = proxy.text("server") ?: return null
        val port = proxy.text("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val tlsOff = (proxy["tls"] as? JsonPrimitive)?.content.equals("false", ignoreCase = true)
        val sni = if (tlsOff) null else proxy.text("sni") ?: proxy.text("servername")
        return Endpoint(server, port, sni)
    }

    /** A string or number field as trimmed text; null when absent, empty or not a scalar. */
    private fun JsonObject.text(key: String): String? {
        val value: JsonElement = this[key] ?: return null
        if (value !is JsonPrimitive || value is JsonNull) return null
        return value.content.trim().takeIf { it.isNotEmpty() }
    }
}
