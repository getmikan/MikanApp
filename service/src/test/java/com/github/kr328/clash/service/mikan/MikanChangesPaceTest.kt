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

    /** A change the panel announced against [downloaded], and a version of other servers at its counter. */
    private val announced = "11.1111111111111111"
    private val disagreeing = "11.2222222222222222"

    private fun assertAround(expected: Long, actual: Long) {
        val low = (expected * 0.9).toLong()
        val high = (expected * 1.1).toLong()
        assertTrue(actual in low..high, "$actual is not within $low..$high")
    }

    /** A `changed: true` and the refresh after it: the profile holds [held] now. */
    private fun MikanChangesPace.refresh(
        held: String?,
        before: String? = downloaded,
        announced: String = this@MikanChangesPaceTest.announced,
    ): Long? {
        changed()
        return refreshed(announced, before, held, nextSeconds = 0)
    }

    @Test
    fun theNextOfTheAnswer() {
        val pace = MikanChangesPace()
        assertEquals(0, pace.unchanged(0, quiet, downloaded))
        assertEquals(30_000, pace.unchanged(30, quiet, downloaded))
        pace.changed()
        assertEquals(0, pace.refreshed(announced, downloaded, announced, nextSeconds = 0))
        pace.changed()
        assertEquals(30_000, pace.refreshed(announced, downloaded, announced, nextSeconds = 30))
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
        // The download holds other servers than the panel announced at the same counter.
        assertEquals(0, pace.refresh(disagreeing))
        assertNull(pace.refresh(disagreeing))
    }

    @Test
    fun aMatchOrAQuietAnswerBreaksTheRow() {
        val pace = MikanChangesPace()
        assertNotNull(pace.refresh(disagreeing))
        assertNotNull(pace.refresh(announced))
        assertNotNull(pace.refresh(disagreeing))
        pace.unchanged(0, quiet, downloaded)
        assertNotNull(pace.refresh(disagreeing))
    }

    @Test
    fun aCounterMovedByAnotherEditIsNoMiss() {
        val pace = MikanChangesPace()
        // An edit elsewhere on the panel moved its counter before the download: the same servers.
        repeat(5) { assertNotNull(pace.refresh("12.1111111111111111")) }
    }

    @Test
    fun serversThatMovedAgainBeforeTheDownloadAreNoMiss() {
        val pace = MikanChangesPace()
        // Edits of these servers in a row: each download is newer than the change it answers.
        assertNotNull(pace.refresh("12.2222222222222222"))
        assertNotNull(pace.refresh("14.4444444444444444", before = "12.2222222222222222", announced = "13.3333333333333333"))
        assertNotNull(pace.refresh("16.6666666666666666", before = "14.4444444444444444", announced = "15.5555555555555555"))
    }

    @Test
    fun aNewerDownloadThatKeptTheOldServersMisses() {
        val pace = MikanChangesPace()
        // The panel keeps announcing servers its download never brings, while its counter moves.
        assertNotNull(pace.refresh("12.0f9e8d7c6b5a4932"))
        assertNull(pace.refresh("14.0f9e8d7c6b5a4932", before = "12.0f9e8d7c6b5a4932", announced = "13.1111111111111111"))
    }

    @Test
    fun anOlderDownloadOfOtherServersMisses() {
        val pace = MikanChangesPace()
        // A saved profile an edge served: older than the change, and other servers.
        assertNotNull(pace.refresh("9.3333333333333333"))
        assertNull(pace.refresh("9.3333333333333333"))
    }

    @Test
    fun aDownloadWithoutTheVersionMisses() {
        val pace = MikanChangesPace()
        assertNotNull(pace.refresh(null))
        assertNull(pace.refresh(null))
    }

    @Test
    fun aVersionOfAnotherFormIsComparedAsItIs() {
        val pace = MikanChangesPace()
        assertNotNull(pace.refresh("v2:abc", announced = "v2:abc"))
        assertNotNull(pace.refresh("v2:abd", announced = "v2:abc"))
        assertNull(pace.refresh("12.1111111111111111", announced = "v2:abc"))
    }

    @Test
    fun aVersionIsReadAsThePanelWritesIt() {
        assertEquals(MikanChangesVersion(1043, "0f9e8d7c6b5a4932"), MikanChangesVersion.parse("1043.0f9e8d7c6b5a4932"))
        assertEquals(MikanChangesVersion(0, "0f9e8d7c6b5a4932"), MikanChangesVersion.parse("0.0f9e8d7c6b5a4932"))
        for (raw in listOf(null, "", "01.0f9e8d7c6b5a4932", "-1.0f9e8d7c6b5a4932", "1043.0F9E8D7C6B5A4932", "1043.0f9e", "1043")) {
            assertNull(MikanChangesVersion.parse(raw), raw)
        }
    }

    @Test
    fun aMillisecondCounterIsReadWhole() {
        // The panel's counter is a clock in milliseconds: 13 digits today, up to 19 (int64).
        assertEquals(MikanChangesVersion(1796256000123, "0f9e8d7c6b5a4932"), MikanChangesVersion.parse("1796256000123.0f9e8d7c6b5a4932"))
        assertEquals(MikanChangesVersion(Long.MAX_VALUE, "0f9e8d7c6b5a4932"), MikanChangesVersion.parse("9223372036854775807.0f9e8d7c6b5a4932"))
        // Past int64 the panel reads none either (serve.ParseConnVersion): compared as it is.
        assertNull(MikanChangesVersion.parse("9223372036854775808.0f9e8d7c6b5a4932"))
        assertNull(MikanChangesVersion.parse("10000000000000000000.0f9e8d7c6b5a4932"))
    }

    @Test
    fun millisecondCountersCompareAsNumbersAndGoBackWhole() {
        val pace = MikanChangesPace()
        val before = "9999999999999.0f9e8d7c6b5a4932"
        // A counter of one digit more is newer, though "1…" sorts before "9…" as text.
        assertNotNull(pace.refresh("10000000000000.2222222222222222", before = before, announced = "9999999999999.1111111111111111"))
        // The next since is the quiet answer's version, whole.
        pace.unchanged(30, "9223372036854775807.2222222222222222", before)
        assertEquals("9223372036854775807.2222222222222222", pace.since(before))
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
