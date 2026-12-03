package com.github.kr328.clash.service.mikan

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MikanReachTest {
    @Test
    fun a404StopsTheReportsOfThatDownloadAlone() {
        val profile = UUID.randomUUID()
        val other = UUID.randomUUID()
        assertFalse(MikanReach.stopped(profile, 1796290812))
        MikanReach.stop(profile, 1796290812)
        // A reconnect holds the same download: still none.
        assertTrue(MikanReach.stopped(profile, 1796290812))
        assertFalse(MikanReach.stopped(other, 1796290812))
        // The next download may come from a panel that takes them now.
        assertFalse(MikanReach.stopped(profile, 1796294412))
        assertFalse(MikanReach.stopped(profile, 1796290812))
    }
}
