package com.github.kr328.clash

import android.os.SystemClock
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.setUUID
import com.github.kr328.clash.common.util.uuid
import com.github.kr328.clash.design.MikanAccountDesign
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.mikan.mikanCooldownText
import com.github.kr328.clash.design.mikan.mikanWaitText
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.main.openExternalUrl
import com.github.kr328.clash.service.mikan.MikanApi
import com.github.kr328.clash.service.mikan.MikanApis
import com.github.kr328.clash.service.mikan.MikanDevice
import com.github.kr328.clash.service.mikan.MikanResult
import com.github.kr328.clash.service.mikan.MikanState
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.util.withProfile
import java.net.HttpURLConnection
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

/**
 * The account of a mikan panel's subscription (mikan #303 items 2, 3): `GET app/state` on open,
 * on Refresh, and on return after a minute; never on a timer, since the panel takes 20 such
 * calls a minute per subscription. Unbinding a device asks first.
 */
class MikanAccountActivity : BaseActivity<MikanAccountDesign>() {
    private var shown: MikanState? = null

    /** When the panel last answered or failed to ([SystemClock.elapsedRealtime]); 0: never. */
    private var askedAt = 0L

    override suspend fun main() {
        val uuid = intent.uuid ?: return finish()
        val profile = withProfile { queryByUUID(uuid) }?.takeIf { it.type == Profile.Type.Url } ?: return finish()
        val api = MikanApis.of(this, uuid, profile.source) ?: return finish()
        val design = MikanAccountDesign(this, profile.name)
        setContentDesign(design)
        load(api, design)
        while (isActive) {
            select<Unit> {
                events.onReceive {
                    if (it == Event.ActivityStart && SystemClock.elapsedRealtime() - askedAt > STALE_MILLIS) load(api, design)
                }
                design.requests.onReceive { request ->
                    when (request) {
                        MikanAccountDesign.Request.Refresh -> load(api, design)
                        is MikanAccountDesign.Request.OpenLink -> openExternalUrl(request.url)
                        MikanAccountDesign.Request.Report -> startActivity(MikanReportActivity::class.intent.setUUID(uuid))
                        is MikanAccountDesign.Request.Unbind -> unbind(api, design, request.device)
                    }
                }
            }
        }
    }

    private suspend fun load(api: MikanApi, design: MikanAccountDesign) {
        design.setLoading(true)
        val result = api.state()
        askedAt = SystemClock.elapsedRealtime()
        design.setLoading(false)
        when (result) {
            is MikanResult.Ok -> {
                shown = result.value
                design.showState(result.value, System.currentTimeMillis())
            }
            MikanResult.Missing -> {
                shown = null
                design.showUnavailable()
            }
            is MikanResult.Later -> design.showWait(result.retryAfterSeconds)
            is MikanResult.Refused, is MikanResult.Failed -> design.showFailed()
        }
    }

    private suspend fun unbind(api: MikanApi, design: MikanAccountDesign, device: MikanDevice) {
        val rules = shown?.devices?.unbind ?: return
        if (!design.confirmUnbind(device, rules)) return
        // What to say, and whether the list or its rules moved, so the state is read again.
        val (message, reload) = when (val result = api.unbind(device.id)) {
            is MikanResult.Ok -> getString(R.string.mikan_devices_unbound) to true
            MikanResult.Missing -> getString(R.string.mikan_devices_gone) to true
            is MikanResult.Later -> laterText(result) to false
            is MikanResult.Refused ->
                if (result.status == HttpURLConnection.HTTP_FORBIDDEN && result.code == UNBIND_OFF) {
                    getString(R.string.mikan_devices_unbind_off) to true
                } else {
                    getString(R.string.mikan_account_failed) to false
                }
            is MikanResult.Failed -> getString(R.string.mikan_account_failed) to false
        }
        design.showToast(message, ToastDuration.Long)
        if (reload) load(api, design)
    }

    /** A 429 on unbinding: no unbinds left until a time, or too many requests. */
    private fun laterText(later: MikanResult.Later): String =
        if (later.code == UNBIND_COOLDOWN) mikanCooldownText(later.unbindAfterMillis)
        else getString(R.string.mikan_account_wait, mikanWaitText(later.retryAfterSeconds))

    private companion object {
        const val STALE_MILLIS = 60_000L

        /** The panel's codes for an unbind it will not do now (mikan #303 §2.4). */
        const val UNBIND_COOLDOWN = "unbind_cooldown"
        const val UNBIND_OFF = "unbind_off"
    }
}
