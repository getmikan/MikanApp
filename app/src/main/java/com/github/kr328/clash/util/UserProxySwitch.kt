package com.github.kr328.clash.util

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.MikanSections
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
 * selection and keeps GLOBAL in step), remember the group as the picker's last one and the choice
 * for the profile, point the main group at a mikan panel's section the pick was made in
 * ([routeMainToSection]), close old connections when the user asked for that, and announce
 * [ChangeBus.Change.Proxies].
 *
 * @param remote true when a paired controller asked for it (see [ChangeBus]).
 * @return [ProxyPickResult.Refused] when the engine refused the selection (nothing is persisted
 *   then); [ProxyPickResult.NotRouted] when it took the node but not the main group's move.
 */
suspend fun Context.applyUserProxySelection(
    profile: UUID,
    group: String,
    name: String,
    remote: Boolean,
    showFeedback: suspend (String, ToastDuration) -> Unit,
): ProxyPickResult {
    val patched = withClash { patchSelector(group, name) }
    if (!patched) return ProxyPickResult.Refused

    UiStore(this).proxyLastGroup = group
    withProfile { rememberProxySelection(profile, group, name) }
    val result = routeMainToSection(
        sections = serverSectionsOf(profile),
        group = group,
        mainMembers = { main -> withClash { queryProxyGroup(main, ProxySort.Default) }.proxies.map { it.name } },
        pointMain = { main -> pointMainAt(profile, main, group) },
    )
    closeConnectionsAfterUserProxySwitchIfEnabled(showFeedback)
    ChangeBus.emit(ChangeBus.Change.Proxies, remote)
    return result
}

/** The server sections (X-Mikan-Sections) of [profile]'s last download; null without any. */
suspend fun Context.serverSectionsOf(profile: UUID): MikanSections? = withContext(Dispatchers.IO) {
    ProfileServerSections.read(importedDir.resolve(profile.toString()))
}

/** Points [main] at the section's [group] and remembers it for [profile]; false when the engine refused. */
private suspend fun Context.pointMainAt(profile: UUID, main: String, group: String): Boolean {
    if (!withClash { patchSelector(main, group) }) {
        Log.w("Section pick: the engine refused to point the main group at the section's group")
        return false
    }
    withProfile { rememberProxySelection(profile, main, group) }
    return true
}
