package com.github.kr328.clash.design.mikan

import android.content.Context
import androidx.annotation.StringRes
import com.github.kr328.clash.common.compat.preferredLocale
import com.github.kr328.clash.design.R
import com.github.kr328.clash.service.mikan.MikanBalance
import com.github.kr328.clash.service.mikan.MikanDevice
import com.github.kr328.clash.service.mikan.MikanRenew
import com.github.kr328.clash.service.mikan.MikanTraffic
import com.github.kr328.clash.service.mikan.MikanUnbind
import java.math.BigDecimal
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Currency
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/*
 * What the account screen of a mikan panel's subscription says (mikan #303 items 2, 3), worked
 * out from GET app/state apart from the views.
 */

/** The name a device goes by: its own, else its model, else its system, else the app it was bound with. */
fun MikanDevice.title(): String =
    name.trim().ifEmpty { model.trim() }.ifEmpty { "$os $osVersion".trim() }.ifEmpty { app.trim() }

/** Whether the devices' Unbind buttons work now, by the subscription's rules. */
sealed interface MikanDevicesUnbind {
    /** Only the administrator unbinds: no buttons. */
    data object Off : MikanDevicesUnbind

    /** Not before [atMillis]: the buttons are disabled. */
    data class After(val atMillis: Long) : MikanDevicesUnbind

    /** None left for now: the buttons are disabled. */
    data object Cooldown : MikanDevicesUnbind

    /** The buttons work; [left] of [limit] in [days] when unbinds are counted, else null. */
    data class Open(val left: Int?, val limit: Int, val days: Int) : MikanDevicesUnbind
}

/** The rule of [unbind] at [now]: the first that applies. */
fun mikanDevicesUnbind(unbind: MikanUnbind, now: Long): MikanDevicesUnbind {
    val after = unbind.afterMillis
    return when {
        unbind.off -> MikanDevicesUnbind.Off
        after != null && after > now -> MikanDevicesUnbind.After(after)
        unbind.limit > 0 && unbind.left == 0 -> MikanDevicesUnbind.Cooldown
        else -> MikanDevicesUnbind.Open(unbind.left.takeIf { unbind.limit > 0 && it >= 0 }, unbind.limit, unbind.days)
    }
}

/** The Renew button's words for where it leads. */
@StringRes
fun mikanRenewLabel(via: MikanRenew.Via): Int = when (via) {
    MikanRenew.Via.Web, MikanRenew.Via.Other -> R.string.mikan_account_renew
    MikanRenew.Via.Telegram -> R.string.mikan_account_renew_telegram
    MikanRenew.Via.Support -> R.string.mikan_account_renew_support
}

/**
 * [balance] in [locale]: its minor units scaled by the currency's own digits; a code the system
 * does not know gets 2 digits and stays as the panel wrote it.
 */
fun formatMikanBalance(balance: MikanBalance, locale: Locale): String {
    val code = balance.currency.trim()
    val currency = currencyOf(code.uppercase(Locale.ROOT))
    val digits = currency?.defaultFractionDigits?.coerceAtLeast(0) ?: UNKNOWN_CURRENCY_DIGITS
    val format = currency?.let { known -> NumberFormat.getCurrencyInstance(locale).also { it.currency = known } }
        ?: NumberFormat.getNumberInstance(locale)
    format.minimumFractionDigits = digits
    format.maximumFractionDigits = digits
    val amount = format.format(BigDecimal.valueOf(balance.amountMinor, digits))
    return if (currency != null) amount else "$amount $code"
}

private const val UNKNOWN_CURRENCY_DIGITS = 2

private fun currencyOf(code: String): Currency? = try {
    Currency.getInstance(code)
} catch (_: IllegalArgumentException) {
    null // not an ISO 4217 code: the caller shows it as it is
}

/** The traffic lines of the account. */
sealed interface MikanAccountTraffic {
    /** "[used] of [limit]" over a bar ([permille]); what is [left] when known, [extra] of it in packages. */
    data class Limited(
        val used: Long,
        val limit: Long,
        val left: Long?,
        val extra: Long,
        val permille: Int,
    ) : MikanAccountTraffic

    /** No limit: what was used. */
    data class Unlimited(val used: Long) : MikanAccountTraffic
}

private const val PERMILLE = 1000

fun mikanAccountTraffic(traffic: MikanTraffic): MikanAccountTraffic {
    val limit = traffic.limit ?: return MikanAccountTraffic.Unlimited(traffic.used)
    val share = if (limit > 0) traffic.used.toDouble() / limit else 1.0
    return MikanAccountTraffic.Limited(
        used = traffic.used,
        limit = limit,
        left = traffic.left.takeIf { it >= 0 },
        extra = traffic.extra,
        permille = (share * PERMILLE).toInt().coerceIn(0, PERMILLE),
    )
}

/** A wait the panel asked for: whole minutes under an hour, else whole hours, rounded up. */
data class MikanAccountWait(val amount: Long, val hours: Boolean)

/** The panel counts its requests per minute: a 429 without a wait means about that long. */
private const val UNKNOWN_WAIT_SECONDS = 60L
private const val SECONDS_PER_MINUTE = 60.0
private const val MINUTES_PER_HOUR = 60.0

fun mikanAccountWait(seconds: Long?): MikanAccountWait {
    val minutes = ceil((seconds ?: UNKNOWN_WAIT_SECONDS).coerceAtLeast(1) / SECONDS_PER_MINUTE).toLong()
    if (minutes < MINUTES_PER_HOUR) return MikanAccountWait(minutes, hours = false)
    return MikanAccountWait(ceil(minutes / MINUTES_PER_HOUR).toLong(), hours = true)
}

/** [seconds] to wait, in words: "5 min", "2 h". */
fun Context.mikanWaitText(seconds: Long?): String {
    val wait = mikanAccountWait(seconds)
    return getString(if (wait.hours) R.string.mikan_account_wait_hours else R.string.format_minutes, wait.amount)
}

/** "No unbinds left", with the time of the next one when the panel told it. */
fun Context.mikanCooldownText(untilMillis: Long?): String =
    if (untilMillis != null) getString(R.string.mikan_devices_cooldown, mikanDateTime(untilMillis))
    else getString(R.string.mikan_devices_cooldown_later)

fun Context.mikanDate(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, resources.configuration.preferredLocale).format(Date(millis))

fun Context.mikanDateTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, resources.configuration.preferredLocale)
        .format(Date(millis))
