package com.github.kr328.clash.util

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.ProfileServerSections
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.sendConnectionsChanged
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

suspend fun Context.closeConnectionsAfterUserProxySwitchIfEnabled(
    showFeedback: suspend (String, ToastDuration) -> Unit,
) {
    if (ServiceStore(this).keepConnectionsOnOldProxy) return

    runCatching {
        withClash { closeAllConnections() }
    }.onSuccess { closed ->
        if (closed > 0) {
            showFeedback(
                getString(R.string.connections_closed_many, closed),
                ToastDuration.Short,
            )
        }
        sendConnectionsChanged()
    }.onFailure {
        showFeedback(
            getString(R.string.proxy_switch_close_connections_failed),
            ToastDuration.Long,
        )
    }
}

/**
 * The one way a user's node pick reaches a running engine, shared by the Home node picker and the
 * companion gateway: [com.github.kr328.clash.service.ClashManager.patchSelector] (persists the
 * selection and keeps GLOBAL in step), point the main group at a mikan panel's section the pick
 * was made in, remember the group as the picker's last one and the choice for the profile, close
 * old connections when the user asked for that, and announce [ChangeBus.Change.Proxies].
 *
 * @param remote true when a paired controller asked for it (see [ChangeBus]).
 * @return false when the engine refused the selection (nothing is persisted then).
 */
suspend fun Context.applyUserProxySelection(
    profile: UUID,
    group: String,
    name: String,
    remote: Boolean,
    showFeedback: suspend (String, ToastDuration) -> Unit,
): Boolean {
    val patched = withClash { patchSelector(group, name) }
    if (!patched) return false

    UiStore(this).proxyLastGroup = group
    withProfile { rememberProxySelection(profile, group, name) }
    routeMainGroupToSection(profile, group)
    closeConnectionsAfterUserProxySwitchIfEnabled(showFeedback)
    ChangeBus.emit(ChangeBus.Change.Proxies, remote)
    return true
}

/**
 * The main group that a pick in [group] of [profile] points at [group] as well: [group] is the
 * group of a mikan panel's section (X-Mikan-Sections), whose servers the main group does not hold
 * itself. Null for any other group, and for a subscription without sections.
 */
suspend fun Context.sectionMainGroupFor(profile: UUID, group: String): String? = withContext(Dispatchers.IO) {
    ProfileServerSections.read(importedDir.resolve(profile.toString()))?.mainFor(group)
}

/**
 * A server picked in a section's group carries traffic only while the main group points at that
 * group, so point it there, as picking the group in the main group would. A profile whose main
 * group does not hold [group] keeps just the pick: asked first, because a refused patch drops the
 * main group's saved choice ([com.github.kr328.clash.service.ClashManager.patchSelector]).
 */
private suspend fun Context.routeMainGroupToSection(profile: UUID, group: String) {
    val main = sectionMainGroupFor(profile, group) ?: return
    val holds = withClash { queryProxyGroup(main, ProxySort.Default) }.proxies.any { it.name == group }
    if (!holds) {
        Log.d("Section pick: the main group does not hold the section's group")
        return
    }
    if (!withClash { patchSelector(main, group) }) {
        Log.w("Section pick: the engine refused to point the main group at the section's group")
        return
    }
    withProfile { rememberProxySelection(profile, main, group) }
}
