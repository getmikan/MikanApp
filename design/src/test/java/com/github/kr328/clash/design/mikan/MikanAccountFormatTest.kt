package com.github.kr328.clash.design.mikan

import com.github.kr328.clash.design.R
import com.github.kr328.clash.service.mikan.MikanBalance
import com.github.kr328.clash.service.mikan.MikanDevice
import com.github.kr328.clash.service.mikan.MikanRenew
import com.github.kr328.clash.service.mikan.MikanTraffic
import com.github.kr328.clash.service.mikan.MikanUnbind
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MikanAccountFormatTest {
    private val now = 1_764_756_000_000L

    private fun device(name: String = "", model: String = "", os: String = "", osVersion: String = "", app: String = "") =
        MikanDevice(41, name, os, osVersion, model, app, shared = false, createdAtMillis = null, lastSeenMillis = null, usedBytes = 0, isThis = false)

    private fun unbind(off: Boolean = false, limit: Int = 0, left: Int = MikanUnbind.NO_LIMIT, afterMillis: Long? = null) =
        MikanUnbind(off, limit, days = 7, left = left, afterMillis = afterMillis, returnHours = 24)

    @Test
    fun aDeviceGoesByItsNameElseItsModelElseItsSystem() {
        assertEquals("My phone", device(name = " My phone ", model = "Pixel 8").title())
        assertEquals("Pixel 8", device(name = " ", model = "Pixel 8", os = "Android", osVersion = "15").title())
        assertEquals("Android 15", device(os = "Android", osVersion = "15").title())
        assertEquals("Windows", device(os = "Windows").title())
        assertEquals("mihomo/1.19.32", device(app = "mihomo/1.19.32").title())
    }

    @Test
    fun unbindingOffWinsOverEverything() {
        assertEquals(MikanDevicesUnbind.Off, mikanDevicesUnbind(unbind(off = true, limit = 1, left = 0, afterMillis = now + 1), now))
    }

    @Test
    fun unbindingWaitsForATimeAhead() {
        assertEquals(MikanDevicesUnbind.After(now + 60_000), mikanDevicesUnbind(unbind(limit = 1, left = 0, afterMillis = now + 60_000), now))
    }

    @Test
    fun unbindingCoolsDownWithNoneLeft() {
        assertEquals(MikanDevicesUnbind.Cooldown, mikanDevicesUnbind(unbind(limit = 2, left = 0), now))
        assertEquals(MikanDevicesUnbind.Cooldown, mikanDevicesUnbind(unbind(limit = 2, left = 0, afterMillis = now - 1), now))
    }

    @Test
    fun unbindingIsOpenOtherwise() {
        assertEquals(MikanDevicesUnbind.Open(left = 1, limit = 2, days = 7), mikanDevicesUnbind(unbind(limit = 2, left = 1), now))
        assertEquals(MikanDevicesUnbind.Open(left = null, limit = 0, days = 7), mikanDevicesUnbind(unbind(), now))
        assertEquals(MikanDevicesUnbind.Open(left = null, limit = 2, days = 7), mikanDevicesUnbind(unbind(limit = 2), now))
    }

    @Test
    fun renewSaysWhereItLeads() {
        assertEquals(R.string.mikan_account_renew, mikanRenewLabel(MikanRenew.Via.Web))
        assertEquals(R.string.mikan_account_renew_telegram, mikanRenewLabel(MikanRenew.Via.Telegram))
        assertEquals(R.string.mikan_account_renew_support, mikanRenewLabel(MikanRenew.Via.Support))
        assertEquals(R.string.mikan_account_renew, mikanRenewLabel(MikanRenew.Via.Other))
    }

    @Test
    fun rublesInRussianHaveKopecks() {
        val text = formatMikanBalance(MikanBalance(15000, "RUB"), Locale.forLanguageTag("ru-RU"))
        assertTrue(text.contains("150,00"), text)
        assertTrue(text.contains("₽"), text)
    }

    @Test
    fun yenHaveNoMinorUnits() {
        val text = formatMikanBalance(MikanBalance(1500, "JPY"), Locale.US)
        assertTrue(text.contains("1,500"), text)
        assertFalse(text.contains("15.00"), text)
    }

    @Test
    fun anUnknownCodeGetsTwoDigitsAndStaysAsGiven() {
        assertEquals("12.34 USDT", formatMikanBalance(MikanBalance(1234, "USDT"), Locale.US))
        assertEquals("-0.05 ton", formatMikanBalance(MikanBalance(-5, " ton "), Locale.US))
    }

    @Test
    fun aLimitShowsUsedOfItWithWhatIsLeft() {
        assertEquals(
            MikanAccountTraffic.Limited(used = 500, limit = 1000, left = 700, extra = 200, permille = 500),
            mikanAccountTraffic(MikanTraffic(up = 100, down = 400, limit = 1000, extra = 200, left = 700)),
        )
        assertEquals(
            MikanAccountTraffic.Limited(used = 1500, limit = 1000, left = null, extra = 0, permille = 1000),
            mikanAccountTraffic(MikanTraffic(up = 500, down = 1000, limit = 1000, extra = 0, left = MikanTraffic.UNLIMITED)),
        )
    }

    @Test
    fun noLimitShowsWhatWasUsed() {
        assertEquals(
            MikanAccountTraffic.Unlimited(used = 500),
            mikanAccountTraffic(MikanTraffic(up = 100, down = 400, limit = null, extra = 0, left = MikanTraffic.UNLIMITED)),
        )
    }

    @Test
    fun waitsAreWholeMinutesUnderAnHourThenWholeHours() {
        assertEquals(MikanAccountWait(1, hours = false), mikanAccountWait(null))
        assertEquals(MikanAccountWait(1, hours = false), mikanAccountWait(0))
        assertEquals(MikanAccountWait(2, hours = false), mikanAccountWait(61))
        assertEquals(MikanAccountWait(1, hours = true), mikanAccountWait(3599))
        assertEquals(MikanAccountWait(2, hours = true), mikanAccountWait(5400))
        assertEquals(MikanAccountWait(24, hours = true), mikanAccountWait(86_400))
    }
}
