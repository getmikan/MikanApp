package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.github.kr328.clash.design.databinding.DesignMikanReportBinding
import com.github.kr328.clash.design.util.isTelevision
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root

/**
 * A problem report to a mikan panel (mikan #303 item 4): the subscriber's words, the switch for
 * the app's logs, the logs themselves on request, and Send. Call it on the main thread.
 */
class MikanReportDesign(context: Context) : Design<MikanReportDesign.Request>(context) {
    enum class Request { ShowLogs, Send }

    private val binding = DesignMikanReportBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    private var sending = false

    /** What the user wrote, as typed. */
    val text: String
        get() = binding.reportText.text?.toString().orEmpty()

    val attachLogs: Boolean
        get() = binding.reportLogsSwitch.isChecked

    init {
        binding.self = this
        binding.header.screenTitle.text = context.getString(R.string.mikan_report)
        binding.reportText.doAfterTextChanged { renderSend() }
        binding.reportLogsSwitch.setOnCheckedChangeListener { _, on ->
            binding.reportLogsShow.visibility = if (on) View.VISIBLE else View.GONE
            if (!on) binding.reportLogsScroll.visibility = View.GONE
            renderSend()
        }
        // On a TV the box of logs is one stop that the D-pad scrolls through.
        if (context.isTelevision()) {
            binding.reportLogsScroll.isFocusable = true
            binding.reportLogsScroll.setTag(R.id.tv_focus_stop_scroller, true)
        }
        // The keyboard covers the switch and Send: the page scrolls above it.
        ViewCompat.setOnApplyWindowInsetsListener(binding.reportScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bottom = maxOf(bars, keyboard))
            insets
        }
        renderSend()
    }

    fun requestShowLogs() {
        requests.trySend(Request.ShowLogs)
    }

    fun requestSend() {
        requests.trySend(Request.Send)
    }

    /** Shows [logs], exactly as they would be sent now. */
    fun showLogs(logs: String) {
        if (!attachLogs) return
        binding.reportLogs.text = logs
        binding.reportLogsScroll.visibility = View.VISIBLE
        binding.reportLogsShow.visibility = View.GONE
    }

    fun setSending(sending: Boolean) {
        this.sending = sending
        binding.reportSend.setText(if (sending) R.string.mikan_report_sending else R.string.mikan_report_send)
        renderSend()
    }

    /** Send needs words or logs, and no report on its way. */
    private fun renderSend() {
        binding.reportSend.isEnabled = !sending && (text.isNotBlank() || attachLogs)
    }
}
