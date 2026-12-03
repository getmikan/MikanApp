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
        val quoted = proxy("""{"name":"v","type":"vmess","server":"203.0.113.7","port":80,"tls":"False","servername":"x.example.com"}""")
        assertEquals(Endpoint("203.0.113.7", 80, null), MikanReachEndpoints.endpointOf(quoted))
    }

    @Test
    fun everyTlsNameTheProfileGivesGoesAlong() {
        // The panel writes sni wherever its server has a TLS name and skips a result without it:
        // TrustTunnel and ShadowQUIC speak TLS with no tls: true of their own.
        for (type in listOf("trusttunnel", "shadowquic", "tuic", "anytls", "hysteria2", "trojan")) {
            val entry = proxy("""{"name":"x","type":"$type","server":"nl.example.com","port":443,"password":"p","sni":"www.example.com"}""")
            assertEquals(Endpoint("nl.example.com", 443, "www.example.com"), MikanReachEndpoints.endpointOf(entry), type)
        }
        // A VLESS entry without the flag still names its TLS server.
        val vless = proxy("""{"name":"x","type":"vless","server":"nl.example.com","port":443,"servername":"cdn.example.com"}""")
        assertEquals(Endpoint("nl.example.com", 443, "cdn.example.com"), MikanReachEndpoints.endpointOf(vless))
        // No name, none to send: a TLS proxy without one dials by its address.
        val bare = proxy("""{"name":"x","type":"trusttunnel","server":"nl.example.com","port":443,"sni":" "}""")
        assertEquals(Endpoint("nl.example.com", 443, null), MikanReachEndpoints.endpointOf(bare))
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

    @Test
    fun aProxyTheRunningConfigDialsThroughAChainHasNoEndpoint() {
        val subscription = listOf(
            proxy("""{"name":"🇳🇱 NL (main)","type":"trojan","server":"nl.example.com","port":443,"sni":"nl.example.com"}"""),
            proxy("""{"name":"DE","type":"ss","server":"de.example.com","port":8388}"""),
            proxy("""{"name":"FI","type":"ss","server":"fi.example.com","port":8388}"""),
        )
        // The user's proxy chain dials NL through their own relay; DE's dialer is blank.
        val running = listOf(
            proxy("""{"name":"🇳🇱 NL (main)","type":"trojan","server":"nl.example.com","port":443,"dialer-proxy":"My relay"}"""),
            proxy("""{"name":"DE","type":"ss","server":"de.example.com","port":8388,"dialer-proxy":" "}"""),
            proxy("""{"name":"FI","type":"ss","server":"fi.example.com","port":8388}"""),
            proxy("""{"name":"My relay","type":"socks5","server":"relay.example.net","port":1080}"""),
        )
        assertEquals(
            mapOf("DE" to Endpoint("de.example.com", 8388, null), "FI" to Endpoint("fi.example.com", 8388, null)),
            MikanReachEndpoints.of(subscription, running),
        )
        // With no config of its own, the subscription's own dialer-proxy counts alike.
        val chainedBySubscription = subscription +
            proxy("""{"name":"RU via NL","type":"ss","server":"ru.example.com","port":8388,"dialer-proxy":"🇳🇱 NL (main)"}""")
        assertEquals(listOf("🇳🇱 NL (main)", "DE", "FI"), MikanReachEndpoints.of(chainedBySubscription).keys.toList())
    }
}
