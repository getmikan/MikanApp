package com.github.kr328.clash.service.mikan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The examples of the panel contracts (mikan #303 §2, #304 §2), read and written as the panel does. */
class MikanWireTest {
    private val contractState = """
        {"name":"Ivan","brand":"Mikan VPN","support_url":"https://t.me/mikan_support","state":"active",
         "expires_at":"2026-12-31T21:00:00Z","resets_at":"2026-12-15T00:00:00Z",
         "traffic":{"up":104857600,"down":2147483648,"limit":53687091200,"left":51434766336},
         "plan":{"id":2,"name":"Month"},
         "devices":{"binding":true,"limit":3,"mode":"bound",
           "list":[{"id":41,"name":"","os":"Android","os_version":"15","model":"Pixel 8","app":"mihomo/1.19.32 Mikan/1.5.0","shared":false,
                    "created_at":"2026-11-01T10:00:00Z","last_seen":"2026-12-03T09:00:00Z","used":2252341248,"this":true}],
           "unbind":{"limit":1,"days":1,"left":1,"return_hours":24}},
         "balance":{"amount":15000,"currency":"RUB"},
         "renew":{"via":"web","url":"https://vpn.example.com/s3cr3t/AbCdEfGhIjKlMnOpQrStUvWx#shop"},
         "reports":true,"something_new":{"a":1}}
    """.trimIndent()

    @Test
    fun theContractStateReads() {
        val s = MikanWire.state(contractState)!!
        assertEquals("Ivan", s.name)
        assertEquals("https://t.me/mikan_support", s.supportUrl)
        assertEquals(MikanState.Status.Active, s.status)
        assertEquals(1798750800000L, s.expiresAtMillis)
        assertEquals(53687091200L, s.traffic.limit)
        assertEquals(51434766336L, s.traffic.left)
        assertEquals(104857600L + 2147483648L, s.traffic.used)
        assertEquals(MikanPlan(2, "Month"), s.plan)
        val device = s.devices.list.single()
        assertEquals(41L, device.id)
        assertTrue(device.isThis)
        assertEquals(2252341248L, device.usedBytes)
        assertEquals(MikanUnbind(off = false, limit = 1, days = 1, left = 1, afterMillis = null, returnHours = 24), s.devices.unbind)
        assertEquals(MikanBalance(15000, "RUB"), s.balance)
        assertEquals(MikanRenew.Via.Web, s.renew?.via)
        assertNull(s.paymentAccess)
        assertTrue(s.reports)
    }

    @Test
    fun anExpiredStateWithRenewalAccessReads() {
        val s = MikanWire.state(
            """{"name":"","brand":"B","state":"expired","traffic":{"up":0,"down":0,"left":-1},
               "devices":{"binding":false,"limit":0,"mode":"bound","list":[],"unbind":{"off":true,"limit":0,"days":0,"left":0,"return_hours":0}},
               "payment_access":{"until":"2026-12-06T21:00:00Z","left":104857600},"reports":false}""",
        )!!
        assertEquals(MikanState.Status.Expired, s.status)
        assertNull(s.expiresAtMillis)
        assertNull(s.traffic.limit)
        assertEquals(MikanTraffic.UNLIMITED, s.traffic.left)
        assertTrue(s.devices.unbind.off)
        assertEquals(104857600L, s.paymentAccess?.leftBytes)
        assertNull(s.renew)
        assertFalse(s.reports)
    }

    @Test
    fun linksTheAppMayNotOpenAreDropped() {
        val s = MikanWire.state(
            """{"state":"later","support_url":"javascript:alert(1)","renew":{"via":"new","url":"intent://x#Intent;end"}}""",
        )!!
        assertEquals(MikanState.Status.Unknown, s.status)
        assertNull(s.supportUrl)
        assertNull(s.renew)
        assertEquals(MikanRenew.Via.Other, MikanWire.state("""{"renew":{"via":"new","url":"tg://resolve?domain=x"}}""")?.renew?.via)
        assertNull(MikanWire.safeLink("https://a.example/ b"))
    }

    @Test
    fun brokenBodiesAreNoAnswer() {
        assertNull(MikanWire.state("<html>404</html>"))
        assertNull(MikanWire.state("[]"))
        assertNull(MikanWire.changes("""{"changed":true}"""))
        assertNull(MikanWire.reportId("""{"id":0}"""))
        assertEquals("", MikanWire.error("<html></html>").code)
    }

    @Test
    fun changesAndTheirPace() {
        assertEquals(MikanChanges(true, "1043.0f9e8d7c6b5a4932", 0), MikanWire.changes("""{"changed":true,"version":"1043.0f9e8d7c6b5a4932","next":0}"""))
        assertEquals(3600L, MikanWire.changes("""{"changed":false,"version":"1.a","next":999999}""")?.nextSeconds)
        assertEquals(0L, MikanWire.changes("""{"changed":false,"version":"1.a","next":-5}""")?.nextSeconds)
    }

    @Test
    fun refusalsCarryTheirCode() {
        val later = MikanWire.error("""{"code":"report_later","retry_after":3600}""")
        assertEquals("report_later", later.code)
        assertEquals(3600L, later.retryAfter)
        assertEquals("2026-12-04T09:00:00Z", MikanWire.error("""{"code":"unbind_cooldown","unbind_after":"2026-12-04T09:00:00Z"}""").unbindAfter)
    }

    @Test
    fun reachIsWrittenAsThePanelReadsIt() {
        // The panel's own example (device-reports, "Body"): mcc and mnc strings, port and ms whole
        // numbers, profile_at in seconds.
        val body = MikanWire.reachBody(
            MikanReachReport(
                network = MikanNetwork(mcc = "250", mnc = "01", operator = "MTS RUS", country = "RU", region = "RU-MOW"),
                profileAtSeconds = 1796290812,
                results = listOf(
                    MikanReachResult("🇳🇱 VLESS XHTTP", "nl.example.com", 443, "www.example.com", MikanOutcome.Ok, 143),
                    MikanReachResult("🇳🇱 Hysteria2", "nl.example.com", 443, "nl.example.com", MikanOutcome.Timeout, null),
                ),
            ),
        )
        assertEquals(
            """{"network":{"mcc":"250","mnc":"01","operator":"MTS RUS","country":"RU","region":"RU-MOW"},""" +
                """"profile_at":1796290812,""" +
                """"results":[{"proxy":"🇳🇱 VLESS XHTTP","server":"nl.example.com","port":443,"sni":"www.example.com","result":"ok","ms":143},""" +
                """{"proxy":"🇳🇱 Hysteria2","server":"nl.example.com","port":443,"sni":"nl.example.com","result":"timeout"}]}""",
            body,
        )
        // Off a mobile network: no operator's codes, and a server without a TLS name has no sni.
        assertEquals(
            """{"network":{"country":"RU"},"profile_at":1796290812,"results":[{"proxy":"SS","server":"203.0.113.7","port":8388,"result":"reset"}]}""",
            MikanWire.reachBody(
                MikanReachReport(MikanNetwork(country = "RU"), 1796290812, listOf(MikanReachResult("SS", "203.0.113.7", 8388, null, MikanOutcome.Reset, null))),
            ),
        )
        assertEquals(
            MikanReachAnswer(accepted = 7, stale = 1, ignored = 2, counted = true, nextSeconds = 912),
            MikanWire.reachAnswer("""{"accepted":7,"stale":1,"ignored":2,"counted":true,"next":912}"""),
        )
    }

    @Test
    fun aReportIsTextAndLogs() {
        assertEquals("""{"text":"It \"stops\"","logs":"a\nb"}""", MikanWire.reportBody("It \"stops\"", "a\nb"))
        assertEquals(7L, MikanWire.reportId("""{"id":7}"""))
        // Escapes count: what the panel's 512 KiB bound weighs is the body as sent.
        assertEquals("""{"text":"я","logs":"\"\n"}""".toByteArray().size, MikanLimits.reportBodyBytes("я", "\"\n"))
    }
}
