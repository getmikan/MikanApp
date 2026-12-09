package com.github.kr328.clash.util

/** What became of a user's node pick in the engine ([applyUserProxySelection]). */
sealed interface ProxyPickResult {
    /** The engine refused the node: nothing changed. */
    data object Refused : ProxyPickResult

    /**
     * The node is picked. [routedMain]: the main group the pick also pointed at the node's group,
     * a mikan panel's section's ([routeMainToSection]); null when the pick needed no such move.
     */
    data class Picked(val routedMain: String?) : ProxyPickResult

    /**
     * The node is picked in a section's group, but the engine refused to point [main] at that
     * group: the traffic still goes the way [main] points.
     */
    data class NotRouted(val main: String) : ProxyPickResult
}
