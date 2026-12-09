package com.github.kr328.clash.util

import com.github.kr328.clash.common.util.MikanSections

/**
 * After a node was picked in [group], points the main group at [group] when it is a mikan panel's
 * section's group ([MikanSections.mainToPoint]): the section's servers carry traffic only through
 * the main group, as if [group] were picked there. [mainMembers] reads what the main group holds
 * and [pointMain] points it (false: the engine refused). A main group that does not hold [group]
 * is never pointed, since a refused pick drops its saved choice
 * ([com.github.kr328.clash.service.ClashManager.patchSelector]).
 */
internal suspend fun routeMainToSection(
    sections: MikanSections?,
    group: String,
    mainMembers: suspend (main: String) -> Collection<String>?,
    pointMain: suspend (main: String) -> Boolean,
): ProxyPickResult {
    val main = sections?.mainToPoint(group) { mainMembers(it) } ?: return ProxyPickResult.Picked(routedMain = null)
    return if (pointMain(main)) ProxyPickResult.Picked(routedMain = main) else ProxyPickResult.NotRouted(main)
}
