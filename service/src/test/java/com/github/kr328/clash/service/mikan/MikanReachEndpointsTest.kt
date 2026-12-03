package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.service.mikan.MikanReachEndpoints.Endpoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Proxies as the engine's snapshot gives them (YAML keys, scalars as written) → endpoints. */
class MikanReachEndpointsTest {
    private fun proxy(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun vlessWithRealityTakesItsServername() {
        val vless = proxy(
            """{"name":"🇳🇱 VLESS Reality","type":"vless","server":"nl.example.com","port":443,"uuid":"x",
               "network":"tcp","tls":true,"servername":"www.example.com",
               "reality-opts":{"public-key":"k","short-id":"s"},"client-fingerprint":"chrome"}""",
        )
        assertEquals(Endpoint("nl.example.com", 443, "www.example.com"), MikanReachEndpoints.endpointOf(vless))
        val noTlsFlag = proxy(
            """{"name":"r","type":"vless","server":"nl.example.com","port":"8443","servername":"cdn.example.com",
               "reality-opts":{"public-key":"k"}}""",
        )
        assertEquals(Endpoint("nl.example.com", 8443, "cdn.example.com"), MikanReachEndpoints.endpointOf(noTlsFlag))
    }

    @Test
    fun trojanTakesItsSni() {
        val trojan = proxy("""{"name":"t","type":"trojan","server":"de.example.com","port":443,"password":"p","sni":"de.example.com"}""")
        assertEquals(Endpoint("de.example.com", 443, "de.example.com"), MikanReachEndpoints.endpointOf(trojan))
    }

    @Test
    fun hysteria2WithPortsKeepsItsPort() {
        val hy2 = proxy(
            """{"name":"h","type":"hysteria2","server":"fi.example.com","port":443,"ports":"20000-30000",
               "password":"p","sni":"fi.example.com","obfs":"salamander"}""",
        )
        assertEquals(Endpoint("fi.example.com", 443, "fi.example.com"), MikanReachEndpoints.endpointOf(hy2))
    }

    @Test
    fun vmessWithoutTlsHasNoServerName() {
        val vmess = proxy(
            """{"name":"v","type":"vmess","server":"203.0.113.7","port":80,"uuid":"x","alterId":0,
               "cipher":"auto","tls":false,"servername":"ignored.example.com","network":"ws"}""",
        )
        assertEquals(Endpoint("203.0.113.7", 80, null), MikanReachEndpoints.endpointOf(vmess))
    }

    @Test
    fun aProxyWithoutAPortOrServerHasNoEndpoint() {
        assertNull(MikanReachEndpoints.endpointOf(proxy("""{"name":"a","type":"ss","server":"x.example.com"}""")))
        assertNull(MikanReachEndpoints.endpointOf(proxy("""{"name":"b","type":"ss","server":"x.example.com","port":0}""")))
        assertNull(MikanReachEndpoints.endpointOf(proxy("""{"name":"c","type":"ss","server":"x.example.com","port":"none"}""")))
        assertNull(MikanReachEndpoints.endpointOf(proxy("""{"name":"d","type":"ss","port":443}""")))
    }

    @Test
    fun namesMapToEndpointsFirstOneWins() {
        val proxies = listOf(
            proxy("""{"name":"A","type":"ss","server":"a.example.com","port":443}"""),
            proxy("""{"name":"A","type":"ss","server":"other.example.com","port":443}"""),
            proxy("""{"type":"ss","server":"nameless.example.com","port":443}"""),
            proxy("""{"name":"B","type":"direct"}"""),
        )
        assertEquals(mapOf("A" to Endpoint("a.example.com", 443, null)), MikanReachEndpoints.of(proxies))
    }
}
