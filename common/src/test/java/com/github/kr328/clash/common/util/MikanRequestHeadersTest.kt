package com.github.kr328.clash.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The panel reads X-Mikan-App with `apps.ParseOwn` and X-Mikan-Features with `wantsFeature`. */
class MikanRequestHeadersTest {
    // internal/sub/apps/own.go: ownValue after strings.ToLower(strings.TrimSpace(v)).
    private val parseOwn = Regex("^(mikan|kabosu)/([0-9][0-9a-z.+-]{0,31})$")

    @Test
    fun appValueIsWhatThePanelAccepts() {
        assertEquals("mikan/0.2.0", MikanRequestHeaders.appValue("0.2.0"))
        assertEquals("mikan/0.2.0.debug", MikanRequestHeaders.appValue("0.2.0.debug"))
        assertEquals("mikan/1.5.0-rc.1", MikanRequestHeaders.appValue(" 1.5.0-RC.1 "))
        assertEquals("mikan/1.2.3", MikanRequestHeaders.appValue("1.2.3 (beta)"))
        assertEquals("mikan/0", MikanRequestHeaders.appValue("Alpha-1.0"))
        assertEquals("mikan/0", MikanRequestHeaders.appValue(""))
        val long = MikanRequestHeaders.appValue("1." + "2".repeat(40))
        assertEquals(32, long.substringAfter('/').length)
        for (name in listOf("0.2.0", "0.2.0.debug", "1.5.0-RC.1", "x", "", "1." + "2".repeat(40), "2.0+build.7")) {
            assertTrue(parseOwn.matches(MikanRequestHeaders.appValue(name)), name)
        }
    }

    @Test
    fun featuresListGroupsConnAndSections() {
        val map = MikanRequestHeaders.map("0.2.0")
        assertEquals("mikan/0.2.0", map[MikanRequestHeaders.APP])
        // wantsFeature: comma-separated, each trimmed, any case.
        val features = map.getValue(MikanRequestHeaders.FEATURES).split(",").map { it.trim() }
        assertEquals(listOf("groups", "conn", "sections"), features)
    }
}
