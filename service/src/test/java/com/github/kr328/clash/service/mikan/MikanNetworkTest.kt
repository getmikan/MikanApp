package com.github.kr328.clash.service.mikan

import android.net.NetworkCapabilities.TRANSPORT_BLUETOOTH
import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_ETHERNET
import android.net.NetworkCapabilities.TRANSPORT_VPN
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import com.github.kr328.clash.service.mikan.MikanNetworkMapping.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MikanNetworkTest {
    @Test
    fun theMobileNetworkOnlyWhenTheActiveOneIsCellular() {
        val none = { error("the other networks are asked only for a VPN without its transports") }
        // This app's active network is its own VPN, with the transports of the network under it.
        assertEquals(Transport.Cellular, MikanNetworkMapping.transportOf(setOf(TRANSPORT_VPN, TRANSPORT_CELLULAR), none))
        assertEquals(Transport.Wifi, MikanNetworkMapping.transportOf(setOf(TRANSPORT_VPN, TRANSPORT_WIFI), none))
        assertEquals(Transport.Wifi, MikanNetworkMapping.transportOf(setOf(TRANSPORT_VPN, TRANSPORT_ETHERNET), none))
        assertEquals(Transport.Cellular, MikanNetworkMapping.transportOf(setOf(TRANSPORT_CELLULAR), none))
        // Two networks under the VPN, or one that is neither: no telling which carried the checks.
        assertEquals(Transport.Wifi, MikanNetworkMapping.transportOf(setOf(TRANSPORT_VPN, TRANSPORT_CELLULAR, TRANSPORT_WIFI), none))
        assertEquals(Transport.Unknown, MikanNetworkMapping.transportOf(setOf(TRANSPORT_VPN, TRANSPORT_CELLULAR, TRANSPORT_BLUETOOTH), none))
        assertEquals(Transport.Unknown, MikanNetworkMapping.transportOf(setOf(TRANSPORT_BLUETOOTH), none))
        assertEquals(Transport.Unknown, MikanNetworkMapping.transportOf(emptySet(), none))
    }

    @Test
    fun aVpnWithoutTheTransportsUnderItCountsAMobileNetworkOnlyAlone() {
        val vpn = setOf(TRANSPORT_VPN)
        assertEquals(Transport.Cellular, MikanNetworkMapping.transportOf(vpn) { listOf(setOf(TRANSPORT_CELLULAR)) })
        // A Wi-Fi beside it, validated or not, may carry the checks: getNetworkOperator() names the SIM's network all the same.
        assertEquals(Transport.Wifi, MikanNetworkMapping.transportOf(vpn) { listOf(setOf(TRANSPORT_CELLULAR), setOf(TRANSPORT_WIFI)) })
        assertEquals(Transport.Unknown, MikanNetworkMapping.transportOf(vpn) { listOf(setOf(TRANSPORT_CELLULAR), setOf(TRANSPORT_BLUETOOTH)) })
        assertEquals(Transport.Unknown, MikanNetworkMapping.transportOf(vpn) { emptyList() })
    }

    @Test
    fun theOperatorCodeSplitsIntoMccAndMnc() {
        assertEquals("250" to "01", MikanNetworkMapping.codeOf("25001"))
        assertEquals("310" to "260", MikanNetworkMapping.codeOf("310260"))
        assertEquals(
            MikanNetwork(mcc = "250", mnc = "01", operator = "MTS RUS", country = "RU"),
            MikanNetworkMapping.of(Transport.Cellular, "25001", " MTS RUS ", "ru"),
        )
    }

    @Test
    fun badCodesGiveNoMccOrMnc() {
        for (code in listOf(null, "", "2500", "2500123", "25O01", "250 01", "-25001")) {
            assertNull(MikanNetworkMapping.codeOf(code), code)
        }
        assertEquals(
            MikanNetwork(operator = "Beeline"),
            MikanNetworkMapping.of(Transport.Cellular, "abc", "Beeline", ""),
        )
    }

    @Test
    fun theCountryIsTwoLettersUppercased() {
        assertEquals("KZ", MikanNetworkMapping.of(Transport.Cellular, null, null, "kz")?.country)
        assertEquals("DE", MikanNetworkMapping.of(Transport.Wifi, null, null, " De ")?.country)
        assertNull(MikanNetworkMapping.of(Transport.Cellular, null, null, "rus"))
        assertNull(MikanNetworkMapping.of(Transport.Cellular, null, null, "r1"))
    }

    @Test
    fun theOperatorNameIsTrimmedAndCut() {
        val long = "Оператор".repeat(10) // 80 letters
        val name = MikanNetworkMapping.of(Transport.Cellular, null, long, null)?.operator
        assertEquals(64, name?.length)
        val emoji = "📶".repeat(70) // 70 code points, never split in half
        assertEquals(64, MikanNetworkMapping.of(Transport.Cellular, null, emoji, null)?.operator?.codePointCount(0, 128))
        assertNull(MikanNetworkMapping.of(Transport.Cellular, null, " \u0007 ", null))
    }

    @Test
    fun wifiGivesOnlyTheCountry() {
        assertEquals(MikanNetwork(country = "RU"), MikanNetworkMapping.of(Transport.Wifi, "25001", "MTS RUS", "ru"))
        assertEquals(MikanNetwork(country = "RU"), MikanNetworkMapping.of(Transport.Unknown, "25001", "MTS RUS", "RU"))
    }

    @Test
    fun nothingKnownIsNull() {
        assertNull(MikanNetworkMapping.of(Transport.Unknown, null, null, null))
        assertNull(MikanNetworkMapping.of(Transport.Wifi, "25001", "MTS RUS", ""))
        assertNull(MikanNetworkMapping.of(Transport.Cellular, "", "  ", ""))
    }
}
