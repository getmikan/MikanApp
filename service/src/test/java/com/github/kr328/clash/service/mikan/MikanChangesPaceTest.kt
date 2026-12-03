package com.github.kr328.clash.service.mikan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MikanChangesPaceTest {
    private val minute = 60_000L

    /** X-Mikan-Conn of the profile's download, and a later version of the same servers. */
    private val downloaded = "10.0f9e8d7c6b5a4932"
    private val quiet = "12.0f9e8d7c6b5a4932"

    private fun assertAround(expected: Long, actual: Long) {
        val low = (expected * 0.9).toLong()
        val high = (expected * 1.1).toLong()
        assertTrue(actual in low..high, "$actual is not within $low..$high")
    }

    @Test
    fun theNextOfTheAnswer() {
        val pace = MikanChangesPace()
        assertEquals(0, pace.unchanged(0, quiet, downloaded))
        assertEquals(30_000, pace.unchanged(30, quiet, downloaded))
        pace.changed()
        assertEquals(0, pace.refreshed(matches = true, nextSeconds = 0))
    }

    @Test
    fun aQuietAnswersVersionIsTheNextSinceForTheSameDownload() {
        val pace = MikanChangesPace()
        assertEquals(downloaded, pace.since(downloaded))
        assertNull(pace.since(null))
        // The panel's counter moved, the servers did not: its own version is answered at once.
        pace.unchanged(0, quiet, downloaded)
        assertEquals(quiet, pace.since(downloaded))
        // Another download stands for itself.
        assertEquals("13.1111111111111111", pace.since("13.1111111111111111"))
        // A change is never held: the refresh brings its version with the download.
        pace.changed()
        assertEquals(downloaded, pace.since(downloaded))
    }

    @Test
    fun errorsBackOffFrom30sTo15MinWithJitter() {
        for (seed in 0..20) {
            val pace = MikanChangesPace(Random(seed))
            val waits = (1..8).map { if (it % 2 == 0) pace.refused() else pace.failed(it * minute).waitMillis }
            val expected = listOf(30_000L, 60_000, 120_000, 240_000, 480_000, 900_000, 900_000, 900_000)
            expected.zip(waits).forEach { (e, a) -> assertAround(e, a) }
        }
    }

    @Test
    fun anAnswerResetsTheBackoff() {
        val pace = MikanChangesPace(Random(1))
        repeat(4) { pace.failed(it * minute) }
        pace.unchanged(30, quiet, downloaded)
        assertAround(30_000, pace.failed(10 * minute).waitMillis)
        repeat(3) { pace.refused() }
        pace.changed()
        assertAround(30_000, pace.refused())
    }

    @Test
    fun twoRefreshesInARowThatMissTheVersionStop() {
        val pace = MikanChangesPace()
        pace.changed()
        assertEquals(0, pace.refreshed(matches = false, nextSeconds = 0))
        pace.changed()
        assertNull(pace.refreshed(matches = false, nextSeconds = 0))
    }

    @Test
    fun aMatchOrAQuietAnswerBreaksTheRow() {
        val pace = MikanChangesPace()
        pace.changed()
        assertNotNull(pace.refreshed(matches = false, nextSeconds = 0))
        pace.changed()
        assertNotNull(pace.refreshed(matches = true, nextSeconds = 0))
        pace.changed()
        assertNotNull(pace.refreshed(matches = false, nextSeconds = 0))
        pace.unchanged(0, quiet, downloaded)
        pace.changed()
        assertNotNull(pace.refreshed(matches = false, nextSeconds = 0))
    }

    @Test
    fun threeFailuresRefreshOnceThenAtMostEvery30Min() {
        val pace = MikanChangesPace()
        assertFalse(pace.failed(0).refresh)
        assertFalse(pace.failed(1 * minute).refresh)
        assertTrue(pace.failed(2 * minute).refresh)
        assertFalse(pace.failed(5 * minute).refresh)
        assertFalse(pace.failed(31 * minute).refresh)
        assertTrue(pace.failed(32 * minute).refresh)
        assertFalse(pace.failed(40 * minute).refresh)
    }

    @Test
    fun aRefusalOrAnAnswerBreaksTheFailures() {
        val pace = MikanChangesPace()
        pace.failed(0)
        pace.failed(minute)
        pace.refused()
        assertFalse(pace.failed(2 * minute).refresh)
        assertFalse(pace.failed(3 * minute).refresh)
        pace.unchanged(0, quiet, downloaded)
        assertFalse(pace.failed(4 * minute).refresh)
        assertFalse(pace.failed(5 * minute).refresh)
        assertTrue(pace.failed(6 * minute).refresh)
    }

    @Test
    fun aLaterWaitsTheRetryAfter() {
        val pace = MikanChangesPace()
        assertEquals(120_000, pace.later(120))
        assertEquals(60_000, pace.later(null))
        // A broken Retry-After neither parks the loop for years nor overflows into no wait.
        assertEquals(3_600_000, pace.later(Long.MAX_VALUE))
    }
}
