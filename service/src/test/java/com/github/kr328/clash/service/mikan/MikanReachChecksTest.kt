package com.github.kr328.clash.service.mikan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MikanReachChecksTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val mobile = MikanNetwork(mcc = "250", mnc = "01", operator = "MTS RUS", country = "RU")
    private val wifi = MikanNetwork(country = "RU")

    private fun started(network: MikanNetwork? = mobile) = MikanReachChecks().apply {
        loaded(now)
        start(network, now)
    }

    @Test
    fun resultsCountFromTheLoadOfTheDownloadHeld() {
        val checks = started()
        // The download was written at a minute; the engine loaded it at two.
        val written = now + minute
        assertNull(checks.since(written, written))
        checks.loaded(now + 2 * minute)
        assertEquals(now + 2 * minute, checks.since(written, written))
        // The config the engine runs written again since (the user's chain, say): from then.
        assertEquals(now + 3 * minute, checks.since(written, now + 3 * minute))
    }

    @Test
    fun aDownloadTheEngineHasNotLoadedSendsNothing() {
        val checks = started()
        // A download lands while the engine still runs the one before: what gathers since was
        // checked the old way, and must not go with the new download's time.
        assertEquals(now, checks.since(now - minute, now - minute))
        assertNull(checks.since(now + 1, now + 1))
    }

    @Test
    fun theSameNetworkKeepsEveryResult() {
        val checks = started()
        checks.afterTest(mobile, now + minute)
        checks.beforeLog(mobile, now + 2 * minute)
        assertEquals(mobile, checks.network)
        assertEquals(now, checks.since(now, now))
    }

    @Test
    fun aTestAfterANetworkChangeCountsForTheNewNetworkAlone() {
        val checks = started()
        checks.afterTest(mobile, now + minute)
        // The phone went onto Wi-Fi; the next test is read on it.
        checks.afterTest(wifi, now + 5 * minute)
        assertEquals(wifi, checks.network)
        // Its results came after the read before: they count, the earlier test's do not.
        assertEquals(now + minute, checks.since(now, now))
    }

    @Test
    fun theLogOfASpanWithANetworkChangeCountsForNeither() {
        val checks = started(wifi)
        // Dial failures logged while Wi-Fi faded and the mobile network took over: no telling which.
        checks.beforeLog(mobile, now + 5 * minute)
        assertEquals(mobile, checks.network)
        assertEquals(now + 5 * minute, checks.since(now, now))
        // Back on Wi-Fi after a test on the mobile network: only what came after that test counts.
        checks.afterTest(mobile, now + 6 * minute)
        checks.afterTest(wifi, now + 8 * minute)
        assertEquals(now + 6 * minute, checks.since(now, now))
    }

    @Test
    fun aNewProfileStartsAfresh() {
        val checks = started()
        checks.beforeLog(wifi, now + 5 * minute)
        checks.start(mobile, now + 6 * minute)
        assertEquals(mobile, checks.network)
        assertEquals(now + 6 * minute, checks.since(now, now))
        // A test on another network than the start's: its results, after the start, count.
        checks.afterTest(wifi, now + 7 * minute)
        assertEquals(wifi, checks.network)
        assertEquals(now + 6 * minute, checks.since(now, now))
    }
}
