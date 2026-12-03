package com.github.kr328.clash

import android.widget.Toast
import com.github.kr328.clash.common.util.uuid
import com.github.kr328.clash.design.MikanReportDesign
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.mikan.mikanWaitText
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.mikan.MikanReportLogs
import com.github.kr328.clash.service.mikan.MikanApi
import com.github.kr328.clash.service.mikan.MikanApis
import com.github.kr328.clash.service.mikan.MikanResult
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.util.withProfile
import java.net.HttpURLConnection
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * A problem report to a mikan panel (mikan #303 item 4): `POST app/report` with the user's words
 * and, unless turned off, the app's recent logs, redacted on the device. The logs are gathered
 * once the screen opens; what is shown is what is sent. Neither the text nor the logs are logged.
 */
class MikanReportActivity : BaseActivity<MikanReportDesign>() {
    override suspend fun main() {
        val uuid = intent.uuid ?: return finish()
        val profile = withProfile { queryByUUID(uuid) }?.takeIf { it.type == Profile.Type.Url } ?: return finish()
        val api = MikanApis.of(this, uuid, profile.source) ?: return finish()
        val design = MikanReportDesign(this)
        setContentDesign(design)
        val logs = async { MikanReportLogs.collect(this@MikanReportActivity) }
        for (request in design.requests) {
            when (request) {
                MikanReportDesign.Request.ShowLogs -> design.showLogs(fit(design.text, logs.await()).second)
                // Taken: the screen closes, and a Send tapped twice is not sent twice.
                MikanReportDesign.Request.Send -> if (send(api, design, logs)) return finish()
            }
        }
    }

    private suspend fun fit(text: String, logs: String) = withContext(Dispatchers.Default) { MikanReportLogs.fit(text, logs) }

    /** Sends the report and tells the user what came of it; true when the panel took it. */
    private suspend fun send(api: MikanApi, design: MikanReportDesign, logs: Deferred<String>): Boolean {
        design.setSending(true)
        val (text, attached) = fit(design.text, if (design.attachLogs) logs.await() else "")
        val result = api.report(text, attached)
        val message = answerText(result)
        if (result is MikanResult.Ok) {
            // The system's toast: a snackbar would close with the screen.
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            return true
        }
        design.setSending(false)
        design.showToast(message, ToastDuration.Long)
        return false
    }

    /** What the user is told of the panel's answer. */
    private fun answerText(result: MikanResult<Long>): String = when (result) {
        is MikanResult.Ok -> getString(R.string.mikan_report_sent)
        MikanResult.Missing -> getString(R.string.mikan_report_off)
        is MikanResult.Later -> when (result.code) {
            REPORT_LATER -> getString(R.string.mikan_report_later, mikanWaitText(result.retryAfterSeconds))
            else -> getString(R.string.mikan_account_wait, mikanWaitText(result.retryAfterSeconds))
        }
        is MikanResult.Refused -> when {
            result.status == HttpURLConnection.HTTP_ENTITY_TOO_LARGE -> getString(R.string.mikan_report_too_large)
            result.status == HTTP_UNPROCESSABLE -> getString(R.string.mikan_report_empty)
            result.status == HttpURLConnection.HTTP_FORBIDDEN && result.code == REPORTS_OFF -> getString(R.string.mikan_report_off)
            else -> getString(R.string.mikan_report_failed)
        }
        is MikanResult.Failed -> getString(R.string.mikan_report_failed)
    }

    private companion object {
        /** 422: the panel found neither words nor logs (`report_empty`). */
        const val HTTP_UNPROCESSABLE = 422

        /** The panel's codes for a report it will not take now (mikan #303 §2.5). */
        const val REPORT_LATER = "report_later"
        const val REPORTS_OFF = "reports_off"
    }
}
