package com.github.kr328.clash.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Rfc3339Test {
    @Test
    fun timesAsGoMarshalsThem() {
        assertEquals(1792540800123L, Rfc3339.parseMillis("2026-10-21T00:00:00.123456789Z"))
        assertEquals(1792540800123L, Rfc3339.parseMillis("2026-10-21T03:00:00.123+03:00"))
        assertEquals(1792540800000L, Rfc3339.parseMillis("2026-10-20T19:00:00-05:00"))
        assertEquals(1798750800000L, Rfc3339.parseMillis("2026-12-31T21:00:00Z"))
    }

    @Test
    fun anythingElseIsNoTime() {
        assertNull(Rfc3339.parseMillis(null))
        assertNull(Rfc3339.parseMillis(""))
        assertNull(Rfc3339.parseMillis("yesterday"))
        assertNull(Rfc3339.parseMillis("2026-12-31"))
    }
}
