package com.github.kr328.clash.util

import com.github.kr328.clash.common.util.MikanSections
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class SectionRouteTest {
    private val sections = MikanSections("VPN", listOf(MikanSections.Section(3, "Быстрые", "Быстрые", null)))

    /** The engine of a test: what each group holds, and the main groups it was asked to point. */
    private class Engine(private val groups: Map<String, List<String>>, private val accepts: Boolean = true) {
        val pointed = mutableListOf<String>()

        fun route(group: String, sections: MikanSections?): ProxyPickResult = runBlocking {
            routeMainToSection(sections, group, mainMembers = { groups[it] }) { main ->
                pointed += main
                accepts
            }
        }
    }

    @Test
    fun aServerOfASectionPointsTheMainGroupAtItsGroup() {
        val engine = Engine(mapOf("VPN" to listOf("Авто", "Быстрые")))
        assertEquals(ProxyPickResult.Picked(routedMain = "VPN"), engine.route("Быстрые", sections))
        assertEquals(listOf("VPN"), engine.pointed)
    }

    @Test
    fun aMainGroupThatDoesNotHoldTheSectionIsNeverPointed() {
        // A pick the engine refuses drops the main group's saved choice: it is not even tried.
        val without = Engine(mapOf("VPN" to listOf("Авто")))
        assertEquals(ProxyPickResult.Picked(routedMain = null), without.route("Быстрые", sections))
        assertEquals(emptyList(), without.pointed)
        val noMain = Engine(emptyMap())
        assertEquals(ProxyPickResult.Picked(routedMain = null), noMain.route("Быстрые", sections))
        assertEquals(emptyList(), noMain.pointed)
    }

    @Test
    fun anOrdinaryPickLeavesTheMainGroupAlone() {
        val engine = Engine(mapOf("VPN" to listOf("Авто", "Быстрые")))
        assertEquals(ProxyPickResult.Picked(routedMain = null), engine.route("Авто", sections))
        assertEquals(ProxyPickResult.Picked(routedMain = null), engine.route("Быстрые", sections = null), "no sections")
        assertEquals(emptyList(), engine.pointed)
    }

    @Test
    fun aRefusedRouteIsTold() {
        val engine = Engine(mapOf("VPN" to listOf("Быстрые")), accepts = false)
        assertEquals(ProxyPickResult.NotRouted("VPN"), engine.route("Быстрые", sections))
    }
}
