package com.github.kr328.clash.design.mikan

import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.toBytesString
import com.github.kr328.clash.service.mikan.MikanDevice
import com.google.android.material.button.MaterialButton

/**
 * A row per device bound to the subscription (item_mikan_device) in [container]. Unbind is there
 * unless [rule] is [MikanDevicesUnbind.Off], and works only while it is [MikanDevicesUnbind.Open].
 */
internal fun bindMikanDeviceRows(
    container: LinearLayout,
    devices: List<MikanDevice>,
    rule: MikanDevicesUnbind,
    now: Long,
    onUnbind: (MikanDevice) -> Unit,
) {
    container.removeAllViews()
    val inflater = container.context.layoutInflater
    devices.forEach { device ->
        val row = inflater.inflate(R.layout.item_mikan_device, container, false)
        bindMikanDeviceRow(row, device, rule, now, onUnbind)
        container.addView(row)
    }
}

private fun bindMikanDeviceRow(
    row: View,
    device: MikanDevice,
    rule: MikanDevicesUnbind,
    now: Long,
    onUnbind: (MikanDevice) -> Unit,
) {
    val context = row.context
    val title = device.title()
    row.findViewById<TextView>(R.id.mikan_device_title).text = title
    row.findViewById<View>(R.id.mikan_device_this).visibility = if (device.isThis) View.VISIBLE else View.GONE
    row.findViewById<View>(R.id.mikan_device_shared).visibility = if (device.shared) View.VISIBLE else View.GONE
    row.findViewById<View>(R.id.mikan_device_badges).visibility =
        if (device.isThis || device.shared) View.VISIBLE else View.GONE
    row.findViewById<TextView>(R.id.mikan_device_system).showOrHide(
        listOf("${device.os} ${device.osVersion}".trim(), device.app.trim()).filter { it.isNotEmpty() }
            .joinToString(" · ").ifEmpty { null },
    )
    val seen = device.lastSeenMillis?.let {
        val ago = DateUtils.getRelativeTimeSpanString(minOf(it, now), now, DateUtils.MINUTE_IN_MILLIS)
        context.getString(R.string.mikan_devices_last_seen, ago)
    }
    val used = context.getString(R.string.mikan_devices_used, device.usedBytes.toBytesString(context))
    row.findViewById<TextView>(R.id.mikan_device_seen).text = listOfNotNull(seen, used).joinToString(" · ")
    val unbind = row.findViewById<MaterialButton>(R.id.mikan_device_unbind)
    unbind.visibility = if (rule == MikanDevicesUnbind.Off) View.GONE else View.VISIBLE
    unbind.isEnabled = rule is MikanDevicesUnbind.Open
    unbind.contentDescription = context.getString(R.string.mikan_devices_unbind) + ": " + title
    unbind.setOnClickListener { onUnbind(device) }
    // Without a working Unbind the row itself is the D-pad's stop, so the list can be read on a TV.
    row.isFocusable = rule !is MikanDevicesUnbind.Open
}

/** Shows [value], or hides the line without one. */
internal fun TextView.showOrHide(value: String?) {
    text = value.orEmpty()
    visibility = if (value != null) View.VISIBLE else View.GONE
}
