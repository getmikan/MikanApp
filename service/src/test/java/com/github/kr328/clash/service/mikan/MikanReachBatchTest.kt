package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.service.mikan.MikanReachEndpoints.Endpoint
import com.github.kr328.clash.service.mikan.MikanReachResults.Entry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MikanReachBatchTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val network = MikanNetwork(mcc = "250", mnc = "01", operator = "MTS RUS", country = "RU")

    /** When the panel made the profile the results were checked against. */
    private val profileAt = 1_799_999_400L

    private fun endpoints(vararg names: String) = names.associateWith { Endpoint("$it.example.com", 443, null) }

    @Test
    fun theLatestResultOfANameWins() {
        val results = MikanReachResults()
        assertTrue(results.record("A", Entry(MikanOutcome.Timeout, null, now - 2 * minute)))
        assertTrue(results.record("A", Entry(MikanOutcome.Ok, 140, now - minute)))
        // An older result (a log line read late) does not replace a newer one.
        assertFalse(results.record("A", Entry(MikanOutcome.Reset, null, now - 3 * minute)))
        val batch = MikanReachBatch.build(results.snapshot(), endpoints("A"), network, profileAt, now)!!
        assertEquals(
            listOf(MikanReachResult("A", "A.example.com", 443, null, MikanOutcome.Ok, 140)),
            batch.report.results,
        )
        assertEquals(network, batch.report.network)
        assertEquals(profileAt, batch.report.profileAtSeconds)
    }

    @Test
    fun eachNameOnceNewestFirstAtMost256() {
        val results = MikanReachResults()
        val names = (0 until 300).map { "p$it" }
        names.forEachIndexed { i, name -> results.record(name, Entry(MikanOutcome.Ok, 100, now - 300 + i)) }
        val batch = MikanReachBatch.build(results.snapshot(), endpoints(*names.toTypedArray()), null, profileAt, now)!!
        val sent = batch.report.results.map { it.proxy }
        assertEquals(MikanLimits.REACH_RESULTS, sent.size)
        assertEquals(sent.size, sent.toSet().size)
        assertEquals("p299", sent.first())
        assertEquals("p44", sent.last())
        assertNull(batch.report.network)
    }

    @Test
    fun theBodyStaysWithinWhatThePanelReads() {
        val results = MikanReachResults()
        // 256 long names and addresses weigh about 120 KiB: past the panel's 64 KiB.
        val names = (0 until 256).map { "🇳🇱 ".repeat(20) + "server $it" }
        names.forEachIndexed { i, name -> results.record(name, Entry(MikanOutcome.Timeout, null, now - 256 + i)) }
        val all = names.associateWith { Endpoint("${"x".repeat(180)}.example.com", 443, "www.example.com") }
        val batch = MikanReachBatch.build(results.snapshot(), all, network, profileAt, now)!!
        val sent = batch.report.results
        assertTrue(MikanReachBatch.bodyBytes(batch.report) <= MikanReachBatch.MAX_BODY_BYTES)
        assertTrue(sent.size in 1 until names.size)
        assertEquals(names.last(), sent.first().proxy)
        assertEquals(sent.map { it.proxy }.toSet(), batch.sent.keys)
        // Only the fewest oldest went: one more would not fit.
        val next = names[names.size - 1 - sent.size]
        val more = batch.report.copy(results = sent + sent.last().copy(proxy = next))
        assertTrue(MikanReachBatch.bodyBytes(more) > MikanReachBatch.MAX_BODY_BYTES)
    }

    @Test
    fun aNameLongerThanThePanelReadsStaysOut() {
        val long = "n".repeat(257)
        val results = mapOf(long to Entry(MikanOutcome.Ok, 90, now), "short" to Entry(MikanOutcome.Ok, 90, now))
        val sent = MikanReachBatch.build(results, endpoints(long, "short"), null, profileAt, now)!!.report.results
        assertEquals(listOf("short"), sent.map { it.proxy })
    }

    @Test
    fun theStoreKeepsAtMost512Names() {
        val results = MikanReachResults()
        repeat(600) { results.record("p$it", Entry(MikanOutcome.Ok, 1, now + it)) }
        val kept = results.snapshot()
        assertEquals(MikanReachResults.CAPACITY, kept.size)
        assertTrue("p599" in kept && "p88" in kept && "p87" !in kept)
    }

    @Test
    fun resultsOlderThan10MinOrThanTheProfileStay() {
        val results = mapOf(
            "old" to Entry(MikanOutcome.Timeout, null, now - 10 * minute - 1),
            "edge" to Entry(MikanOutcome.Timeout, null, now - 10 * minute),
            "fresh" to Entry(MikanOutcome.Ok, 90, now - minute),
        )
        val all = endpoints("old", "edge", "fresh")
        assertEquals(listOf("fresh", "edge"), MikanReachBatch.build(results, all, null, profileAt, now)!!.report.results.map { it.proxy })
        assertEquals(listOf("fresh"), MikanReachBatch.build(results, all, null, profileAt, now, since = now - 5 * minute)!!.report.results.map { it.proxy })
        assertNull(MikanReachBatch.build(results, all, null, profileAt, now + 11 * minute))
    }

    @Test
    fun namesOutsideTheSubscriptionAndOddLatenciesStayOut() {
        val results = mapOf(
            "mine" to Entry(MikanOutcome.Ok, 0, now),
            "slow" to Entry(MikanOutcome.Ok, 60_001, now),
            "failed" to Entry(MikanOutcome.Tls, 300, now),
            "user added" to Entry(MikanOutcome.Ok, 80, now),
        )
        val sent = MikanReachBatch.build(results, endpoints("mine", "slow", "failed"), null, profileAt, now)!!.report.results
        assertEquals(setOf("mine", "slow", "failed"), sent.map { it.proxy }.toSet())
        assertTrue(sent.all { it.ms == null })
        assertNull(MikanReachBatch.build(mapOf("user added" to Entry(MikanOutcome.Ok, 80, now)), endpoints("mine"), null, profileAt, now))
    }

    @Test
    fun whatWasSentIsForgottenUnlessRecordedAgain() {
        val results = MikanReachResults()
        results.record("A", Entry(MikanOutcome.Ok, 100, now))
        results.record("B", Entry(MikanOutcome.Ok, 100, now))
        val batch = MikanReachBatch.build(results.snapshot(), endpoints("A", "B"), null, profileAt, now)!!
        results.record("B", Entry(MikanOutcome.Timeout, null, now + 1))
        results.remove(batch.sent)
        assertEquals(mapOf("B" to Entry(MikanOutcome.Timeout, null, now + 1)), results.snapshot())
    }

    @Test
    fun thePaceFollowsNext() {
        val pace = MikanReachPace()
        assertTrue(pace.allows(0))
        assertFalse(pace.answered(MikanReachAnswer(3, 0, 0, true, 912), now))
        assertEquals(now + 912_000, pace.nextAllowedAt)
        assertFalse(pace.allows(now + 911_999))
        assertTrue(pace.allows(now + 912_000))
    }

    @Test
    fun aStaleAnswerRefreshesAtMostEvery30Min() {
        val pace = MikanReachPace()
        val stale = MikanReachAnswer(2, 1, 0, true, 900)
        assertTrue(pace.answered(stale, now))
        assertFalse(pace.answered(stale, now + 29 * minute))
        assertTrue(pace.answered(stale, now + 30 * minute))
    }

    @Test
    fun theRetryAfterOfA429() {
        val pace = MikanReachPace()
        pace.later(120, now)
        assertEquals(now + 120_000, pace.nextAllowedAt)
        pace.later(null, now)
        assertEquals(now + 600_000, pace.nextAllowedAt)
        pace.later(Long.MAX_VALUE, now)
        assertEquals(now + 86_400_000, pace.nextAllowedAt)
    }

    @Test
    fun aBusyEdgesRetryAfterAndNoShorterOne() {
        val pace = MikanReachPace()
        // mikan-sub's 503 when its slots for reports are full.
        pace.later(60, now)
        assertEquals(now + 60_000, pace.nextAllowedAt)
        // A Retry-After of 0 or 1 would post the report again in a loop.
        for (seconds in listOf(0L, 1L)) {
            pace.later(seconds, now)
            assertEquals(now + 60_000, pace.nextAllowedAt)
        }
    }

    @Test
    fun failuresBackOffFrom60sTo15Min() {
        val pace = MikanReachPace(Random(7))
        for (expected in listOf(60_000L, 120_000, 240_000, 480_000, 900_000, 900_000)) {
            pace.failed(now)
            val wait = pace.nextAllowedAt - now
            assertTrue(wait in (expected * 0.9).toLong()..(expected * 1.1).toLong(), "$wait for $expected")
        }
        pace.answered(MikanReachAnswer(1, 0, 0, true, 30), now)
        pace.failed(now)
        assertTrue(pace.nextAllowedAt - now in 54_000L..66_000L)
    }
}
