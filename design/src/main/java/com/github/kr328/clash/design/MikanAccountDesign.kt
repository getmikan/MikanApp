package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import com.github.kr328.clash.common.compat.preferredLocale
import com.github.kr328.clash.design.databinding.DesignMikanAccountBinding
import com.github.kr328.clash.design.mikan.MikanAccountTraffic
import com.github.kr328.clash.design.mikan.MikanDevicesUnbind
import com.github.kr328.clash.design.mikan.bindMikanDeviceRows
import com.github.kr328.clash.design.mikan.formatMikanBalance
import com.github.kr328.clash.design.mikan.mikanAccountTraffic
import com.github.kr328.clash.design.mikan.mikanDate
import com.github.kr328.clash.design.mikan.mikanDateTime
import com.github.kr328.clash.design.mikan.mikanDevicesUnbind
import com.github.kr328.clash.design.mikan.mikanRenewLabel
import com.github.kr328.clash.design.mikan.mikanWaitText
import com.github.kr328.clash.design.mikan.showOrHide
import com.github.kr328.clash.design.mikan.title
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.design.util.toBytesString
import com.github.kr328.clash.service.mikan.MikanDevice
import com.github.kr328.clash.service.mikan.MikanDevices
import com.github.kr328.clash.service.mikan.MikanState
import com.github.kr328.clash.service.mikan.MikanUnbind
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.google.android.material.R as MaterialR

/**
 * The account of a mikan panel's subscription (mikan #303 items 2, 3): term, traffic, plan,
 * balance and renewal, the devices bound to it, and the way to report a problem. Drawn from one
 * `GET app/state` answer; what the panel leaves out stays hidden. Call it on the main thread.
 */
class MikanAccountDesign(context: Context, private val profileName: String) :
    Design<MikanAccountDesign.Request>(context) {
    sealed interface Request {
        data object Refresh : Request
        data class OpenLink(val url: String) : Request
        data object Report : Request
        data class Unbind(val device: MikanDevice) : Request
    }

    private val binding = DesignMikanAccountBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.self = this
        binding.header.screenTitle.text = profileName
    }

    fun requestRefresh() {
        requests.trySend(Request.Refresh)
    }

    fun requestReport() {
        requests.trySend(Request.Report)
    }

    fun setLoading(loading: Boolean) {
        binding.accountLoading.visibility = if (loading) View.VISIBLE else View.GONE
        binding.accountRefresh.isEnabled = !loading
        binding.accountRetry.isEnabled = !loading
    }

    fun showState(state: MikanState, now: Long) {
        showMessage(null, retry = false)
        binding.header.screenTitle.text = state.brand.trim().ifEmpty { profileName }
        bindIdentity(state)
        bindTerm(state)
        bindTraffic(state)
        bindDevices(state.devices, now)
        binding.accountReport.visibility = if (state.reports) View.VISIBLE else View.GONE
        binding.accountContent.visibility = View.VISIBLE
    }

    /** The panel has no app endpoints: nothing to show but that. */
    fun showUnavailable() {
        binding.header.screenTitle.text = profileName
        binding.accountIdentity.visibility = View.GONE
        binding.accountContent.visibility = View.GONE
        showMessage(context.getString(R.string.mikan_account_unavailable), retry = false)
    }

    /** Too many requests: say when to ask again; what was shown stays. */
    fun showWait(seconds: Long?) {
        showMessage(context.getString(R.string.mikan_account_wait, context.mikanWaitText(seconds)), retry = false)
    }

    /** No answer: say so and offer Retry; what was shown stays. */
    fun showFailed() {
        showMessage(context.getString(R.string.mikan_account_failed), retry = true)
    }

    /** Asks before unbinding [device]: what happens to it, and when it may come back. */
    suspend fun confirmUnbind(device: MikanDevice, unbind: MikanUnbind): Boolean = suspendCancellableCoroutine { done ->
        val returns = when {
            unbind.returnHours == MikanUnbind.UNTIL_ADMIN -> context.getString(R.string.mikan_devices_return_admin)
            unbind.returnHours > 0 -> context.getString(R.string.mikan_devices_return_hours, unbind.returnHours)
            else -> context.getString(R.string.mikan_devices_return_now)
        }
        val message = if (device.isThis) context.getString(R.string.mikan_devices_unbind_this) + "\n\n" + returns else returns
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.mikan_devices_unbind_title, device.title()))
            .setMessage(message)
            .setPositiveButton(R.string.mikan_devices_unbind) { _, _ -> if (done.isActive) done.resume(true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.setOnDismissListener { if (done.isActive) done.resume(false) }
        done.invokeOnCancellation { dialog.dismiss() }
    }

    private fun showMessage(text: String?, retry: Boolean) {
        binding.accountMessageBox.visibility = if (text != null) View.VISIBLE else View.GONE
        binding.accountMessage.text = text.orEmpty()
        binding.accountRetry.visibility = if (retry) View.VISIBLE else View.GONE
    }

    private fun bindIdentity(state: MikanState) {
        val name = state.name.trim()
        binding.accountSubscriber.text = name
        binding.accountSubscriber.visibility = if (name.isNotEmpty()) View.VISIBLE else View.INVISIBLE
        val status = statusChip(state.status)
        binding.accountStatus.visibility = if (status != null) View.VISIBLE else View.GONE
        status?.let { (label, tone) ->
            binding.accountStatus.setText(label)
            binding.accountStatus.setBackgroundResource(tone.background)
            binding.accountStatus.setTextColor(context.resolveThemedColor(tone.text))
        }
        binding.accountIdentity.visibility = if (name.isNotEmpty() || status != null) View.VISIBLE else View.GONE
    }

    private enum class Tone(@DrawableRes val background: Int, @AttrRes val text: Int) {
        Good(R.drawable.bg_m3_status_chip, MaterialR.attr.colorOnPrimaryContainer),
        Neutral(R.drawable.bg_m3_status_chip_neutral, MaterialR.attr.colorOnSurfaceVariant),
        Bad(R.drawable.bg_m3_expiry_chip_warning, MaterialR.attr.colorOnErrorContainer),
    }

    /** The status chip's words and look; null for a status this app does not know. */
    private fun statusChip(status: MikanState.Status): Pair<Int, Tone>? = when (status) {
        MikanState.Status.Active -> R.string.mikan_account_status_active to Tone.Good
        MikanState.Status.Expiring -> R.string.mikan_account_status_expiring to Tone.Neutral
        MikanState.Status.Limited -> R.string.mikan_account_status_limited to Tone.Bad
        MikanState.Status.Expired -> R.string.mikan_account_status_expired to Tone.Bad
        MikanState.Status.Disabled -> R.string.mikan_account_status_disabled to Tone.Bad
        MikanState.Status.Unknown -> null
    }

    /** Term, plan, balance, renewal access, Renew and Support; the card goes when all are absent. */
    private fun bindTerm(state: MikanState) {
        binding.accountExpires.showOrHide(state.expiresAtMillis?.let { context.getString(R.string.mikan_account_expires, context.mikanDate(it)) })
        val expired = state.status == MikanState.Status.Expired
        binding.accountExpires.setTextColor(
            context.resolveThemedColor(if (expired) androidx.appcompat.R.attr.colorError else MaterialR.attr.colorOnSurface),
        )
        binding.accountPlan.text = state.plan?.name.orEmpty()
        binding.accountPlanRow.visibility = if (state.plan != null) View.VISIBLE else View.GONE
        val locale = context.resources.configuration.preferredLocale
        binding.accountBalance.text = state.balance?.let { formatMikanBalance(it, locale) }.orEmpty()
        binding.accountBalanceRow.visibility = if (state.balance != null) View.VISIBLE else View.GONE
        binding.accountPaymentAccess.showOrHide(
            state.paymentAccess?.let {
                context.getString(
                    R.string.mikan_account_payment_access,
                    context.mikanDateTime(it.untilMillis),
                    it.leftBytes.toBytesString(context),
                )
            },
        )
        bindLinks(state)
        val parts = with(binding) {
            listOf(accountExpires, accountPlanRow, accountBalanceRow, accountPaymentAccess, accountRenew, accountSupport)
        }
        binding.accountCard.visibility = if (parts.any { it.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
    }

    /** Renew, labelled by where it leads, and Support unless it is the same link. */
    private fun bindLinks(state: MikanState) {
        val renew = state.renew
        binding.accountRenew.visibility = if (renew != null) View.VISIBLE else View.GONE
        if (renew != null) {
            binding.accountRenew.setText(mikanRenewLabel(renew.via))
            binding.accountRenew.setOnClickListener { requests.trySend(Request.OpenLink(renew.url)) }
        }
        val support = state.supportUrl?.takeIf { it != renew?.url }
        binding.accountSupport.visibility = if (support != null) View.VISIBLE else View.GONE
        binding.accountSupport.setOnClickListener(
            support?.let { url -> View.OnClickListener { requests.trySend(Request.OpenLink(url)) } },
        )
    }

    private fun bindTraffic(state: MikanState) {
        val traffic = mikanAccountTraffic(state.traffic)
        val limited = traffic as? MikanAccountTraffic.Limited
        binding.accountTrafficUsed.text = when (traffic) {
            is MikanAccountTraffic.Limited -> context.getString(
                R.string.mikan_account_traffic_used, traffic.used.toBytesString(context), traffic.limit.toBytesString(context),
            )
            is MikanAccountTraffic.Unlimited ->
                context.getString(R.string.mikan_account_traffic_unlimited, traffic.used.toBytesString(context))
        }
        binding.accountTrafficProgress.visibility = if (limited != null) View.VISIBLE else View.GONE
        limited?.let { binding.accountTrafficProgress.setProgressCompat(it.permille, false) }
        binding.accountTrafficLeft.showOrHide(
            limited?.left?.let { context.getString(R.string.mikan_account_traffic_left, it.toBytesString(context)) },
        )
        binding.accountTrafficExtra.showOrHide(
            limited?.extra?.takeIf { it > 0 }?.let { context.getString(R.string.mikan_account_traffic_extra, it.toBytesString(context)) },
        )
        binding.accountTrafficResets.showOrHide(
            state.resetsAtMillis?.let { context.getString(R.string.mikan_account_traffic_resets, context.mikanDate(it)) },
        )
        binding.accountSpeed.showOrHide(
            state.speedLimitMbps.takeIf { it > 0 }?.let { context.getString(R.string.mikan_account_speed, it) },
        )
    }

    private fun bindDevices(devices: MikanDevices, now: Long) {
        binding.accountDevicesSection.visibility = if (devices.binding) View.VISIBLE else View.GONE
        if (!devices.binding) return
        binding.accountDevicesCount.text = if (devices.limit > 0) {
            context.getString(R.string.mikan_devices_count, devices.list.size, devices.limit)
        } else {
            context.getString(R.string.mikan_devices_count_unlimited, devices.list.size)
        }
        binding.accountDevicesMode.visibility = if (devices.mode == MODE_ONLINE) View.VISIBLE else View.GONE
        val rule = mikanDevicesUnbind(devices.unbind, now)
        binding.accountDevicesRule.showOrHide(ruleNote(rule))
        bindMikanDeviceRows(binding.accountDevicesList, devices.list, rule, now) { requests.trySend(Request.Unbind(it)) }
    }

    /** What the rules allow now, said once above the list; null when nothing needs saying. */
    private fun ruleNote(rule: MikanDevicesUnbind): String? = when (rule) {
        MikanDevicesUnbind.Off -> context.getString(R.string.mikan_devices_unbind_off)
        is MikanDevicesUnbind.After -> context.getString(R.string.mikan_devices_unbind_after, context.mikanDateTime(rule.atMillis))
        MikanDevicesUnbind.Cooldown -> context.getString(R.string.mikan_devices_cooldown_later)
        is MikanDevicesUnbind.Open -> rule.left?.let { context.getString(R.string.mikan_devices_unbinds_left, it, rule.limit, rule.days) }
    }

    private companion object {
        /** `devices.mode` when the limit counts the devices online at once. */
        const val MODE_ONLINE = "online"
    }
}
