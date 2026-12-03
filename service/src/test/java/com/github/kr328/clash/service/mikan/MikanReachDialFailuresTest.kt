package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.common.log.LogcatDump
import com.github.kr328.clash.service.mikan.MikanReachDialFailures.Failure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dial failures as the core logs them (tunnel.logMetadataErr) → the subscription's proxies. */
class MikanReachDialFailuresTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    /** A running profile: its proxies, its groups by type, and what each select group uses now. */
    private class FakeNames(
        private val subscription: Set<String>,
        private val selectors: Map<String, String>,
        others: Set<String> = emptySet(),
    ) : MikanReachDialFailures.Names {
        val asked = mutableListOf<String>()
        override val all: Collection<String> = subscription + selectors.keys + others
        override fun isSubscriptionProxy(name: String) = name in subscription
        override fun selected(name: String): String? {
            asked += name
            return selectors[name]
        }
    }

    private val names = FakeNames(
        subscription = setOf("🇳🇱 NL", "🇳🇱 NL (fast) 2", "DE 1", "Hysteria2 FI"),
        selectors = mapOf("PROXY" to "DE 1", "Streaming" to "PROXY", "Auto pick" to "Auto"),
        others = setOf("Auto", "DIRECT", "REJECT", "my own"),
    )

    private fun line(message: String, at: Long = now - minute) =
        LogcatDump.Line(epochMillis = at, pid = 4242, priority = 'W', tag = "ClashFest", message = message)

    @Test
    fun theLongestNameWinsWithSpacesEmojiAndParentheses() {
        val lines = listOf(
            line("[TCP] dial 🇳🇱 NL (fast) 2 (match DomainSuffix/example.com) 172.19.0.1:41234(com.android.chrome, uid=10123) --> example.com:443 error: dial tcp 203.0.113.7:443: i/o timeout"),
            line("[TCP] dial 🇳🇱 NL (match GeoSite/youtube) 172.19.0.1:41235 --> youtube.com:443 error: connect: connection refused"),
        )
        assertEquals(
            listOf(
                Failure("🇳🇱 NL (fast) 2", MikanOutcome.Timeout, now - minute),
                Failure("🇳🇱 NL", MikanOutcome.Refused, now - minute),
            ),
            MikanReachDialFailures.parse(lines, names, now),
        )
    }

    @Test
    fun selectGroupsAreFollowedToTheirProxy() {
        val lines = listOf(
            line("[TCP] dial PROXY (match Match/) 172.19.0.1:41236 --> example.org:443 error: EOF"),
            line("[TCP] dial Streaming (match RuleSet/netflix) 172.19.0.1:41237 --> netflix.com:443 error: tls: handshake failure", now),
        )
        // Both reach DE 1; the newer line wins.
        assertEquals(listOf(Failure("DE 1", MikanOutcome.Tls, now)), MikanReachDialFailures.parse(lines, names, now))
    }

    @Test
    fun selectorsAreFollowedAtMostFourHops() {
        val chain = FakeNames(
            subscription = setOf("leaf"),
            selectors = mapOf("s1" to "s2", "s2" to "s3", "s3" to "s4", "s4" to "leaf", "s0" to "s1"),
        )
        assertEquals("leaf", MikanReachDialFailures.resolve("s1", chain))
        assertNull(MikanReachDialFailures.resolve("s0", chain))
        val loop = FakeNames(subscription = emptySet(), selectors = mapOf("a" to "b", "b" to "a"))
        assertNull(MikanReachDialFailures.resolve("a", loop))
        assertEquals(4, loop.asked.size)
    }

    @Test
    fun otherGroupsAndNamesAreDropped() {
        val lines = listOf(
            line("[TCP] dial Auto pick (match Match/) 172.19.0.1:41238 --> example.org:443 error: EOF"),
            line("[TCP] dial Auto (match Match/) 172.19.0.1:41239 --> example.org:443 error: EOF"),
            line("[TCP] dial DIRECT (match GeoIP/private) 172.19.0.1:41240 --> 192.168.1.1:80 error: connect: no route to host"),
            line("[TCP] dial my own (match Match/) 172.19.0.1:41241 --> example.org:443 error: EOF"),
            line("[TCP] dial Unknown group (match Match/) 172.19.0.1:41242 --> example.org:443 error: EOF"),
        )
        assertTrue(MikanReachDialFailures.parse(lines, names, now).isEmpty())
    }

    @Test
    fun udpLinesAndLinesWithoutTheMatchPart() {
        val lines = listOf(
            line("[UDP] dial Hysteria2 FI (match Match/) 172.19.0.1:5353 --> 8.8.8.8:53 error: timeout: no recent network activity"),
            line("[TCP] dial DE 1 172.19.0.1:41243(com.example) --> example.net:443 (sni.example.net) error: read: connection reset by peer"),
        )
        assertEquals(
            listOf(
                Failure("Hysteria2 FI", MikanOutcome.Timeout, now - minute),
                Failure("DE 1", MikanOutcome.Reset, now - minute),
            ),
            MikanReachDialFailures.parse(lines, names, now),
        )
    }

    @Test
    fun otherLinesAreIgnored() {
        val lines = listOf(
            line("[TCP] 172.19.0.1:41244 --> example.org:443 match Match using DE 1"),
            line("[UDP] 172.19.0.1:5353 --> 1.1.1.1:53 sniffed as quic, match RuleSet(ads) using REJECT, dropped"),
            line("mikan: app/reach failed: SocketTimeoutException"),
            line("[TCP] dial DE 1 (match Match/) 172.19.0.1:41245 without an arrow error: EOF"),
            line("[TCP] dial DE 1 (match Match/) 172.19.0.1:41246 --> example.org:443 and no error"),
            line("[TCP] dial DE 1"),
            line("[Metadata] parse failed: dial DE 1"),
            line("[TCP] dial DE 1 (match Match/) 172.19.0.1:41248 --> example.org:443 error: context canceled"),
        )
        assertTrue(MikanReachDialFailures.parse(lines, names, now).isEmpty())
    }

    @Test
    fun anEmptyErrorIsOther() {
        val lines = listOf(line("[TCP] dial DE 1 (match Match/) 172.19.0.1:41247 --> example.org:443 error: "))
        assertEquals(listOf(Failure("DE 1", MikanOutcome.Other, now - minute)), MikanReachDialFailures.parse(lines, names, now))
    }

    @Test
    fun onlyTheLast10MinAndTheNewest64Lines() {
        val old = line("[TCP] dial 🇳🇱 NL 172.19.0.1:1 --> a.example:443 error: EOF", now - 11 * minute)
        val flood = (0 until 70).map { line("[TCP] dial DE 1 172.19.0.1:$it --> a.example:443 error: EOF", now - 70 + it) }
        val first = line("[TCP] dial Hysteria2 FI 172.19.0.1:2 --> a.example:443 error: EOF", now - 2 * minute)
        assertEquals(listOf(Failure("DE 1", MikanOutcome.Reset, now - 1)), MikanReachDialFailures.parse(listOf(old, first) + flood, names, now))
    }

    @Test
    fun noDialLineAsksNothingOfTheCore() {
        val untouched = object : MikanReachDialFailures.Names {
            override val all: Collection<String> get() = error("names asked")
            override fun isSubscriptionProxy(name: String) = error("names asked")
            override fun selected(name: String) = error("names asked")
        }
        assertTrue(MikanReachDialFailures.parse(listOf(line("mikan: app/changes later: too_many_requests")), untouched, now).isEmpty())
    }
}
