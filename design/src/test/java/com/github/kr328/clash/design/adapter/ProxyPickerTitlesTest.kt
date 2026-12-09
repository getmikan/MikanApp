package com.github.kr328.clash.design.adapter

import com.github.kr328.clash.core.model.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The picker finds and sorts the rows by what they show: a mikan panel's section's group goes by
 * the section's name, which differs from the group's when the panel had to rename the group.
 */
class ProxyPickerTitlesTest {
    private fun row(group: String, groupTitle: String, name: String, title: String, configIndex: Int, delayMs: Int = -1) =
        ProxyPickerRow(
            groupName = group,
            groupTitle = groupTitle,
            groupIndex = 0,
            proxy = Proxy(name, "", "", Proxy.Type.Vless, delayMs),
            title = title,
            configIndex = configIndex,
            delayMs = delayMs,
            selected = false,
            provider = null,
        )

    private fun List<ProxyPickerRow>.shown(query: String = "", sort: ProxyPickerSort = ProxyPickerSort.Config) =
        applyProxyPickerControls(this, query, sort, ProxyPickerFilter.All, currentGroupIndex = 0, manualOrders = emptyMap())

    @Test
    fun aSectionIsFoundByItsName() {
        // The group of the section «Fast» is «Speed» in the profile; the main group holds it.
        val rows = listOf(
            row("Speed", "Fast", "🇳🇱 Vision", "🇳🇱 Vision", 0),
            row("VPN", "VPN", "Speed", "Fast", 1),
            row("VPN", "VPN", "Auto", "Auto", 2),
        )
        assertEquals(listOf(0, 1), rows.shown(query = "fast").map { it.configIndex })
        assertEquals(listOf(0, 1), rows.shown(query = "speed").map { it.configIndex }, "and by the group's own")
    }

    @Test
    fun theNameSortGoesByTheShownNames() {
        val rows = listOf(row("VPN", "VPN", "Speed", "Fast", 0), row("VPN", "VPN", "Auto", "Auto", 1), row("VPN", "VPN", "Medium", "Medium", 2))
        assertEquals(listOf("Auto", "Fast", "Medium"), rows.shown(sort = ProxyPickerSort.Name).map { it.title })
    }

    @Test
    fun equalDelaysGoByTheShownGroupNames() {
        val rows = listOf(row("Beta", "Beta", "b", "b", 0, delayMs = 50), row("Zeta", "Alpha", "z", "z", 1, delayMs = 50))
        assertEquals(listOf("z", "b"), rows.shown(sort = ProxyPickerSort.Delay).map { it.title })
    }
}
