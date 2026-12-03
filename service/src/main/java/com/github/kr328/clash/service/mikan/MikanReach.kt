package com.github.kr328.clash.service.mikan

/**
 * The core's delay tests on their way to `POST app/reach` (mikan #304), in `:background`.
 * [com.github.kr328.clash.service.ClashManager] hands every per-proxy result of a delay test
 * here; [MikanReachModule] sends what gathered while the VPN runs. Both calls return at once and
 * never throw: they run on the core's callback threads.
 *
 * Skeleton: work package B fills it in (see the client contract).
 */
object MikanReach {
    /**
     * One proxy's result: [delayMs] when [error] is empty, else the core's error text. [testUrl]
     * is the one-shot target the user typed, blank for the profile's own health-check URL.
     */
    @Suppress("UNUSED_PARAMETER")
    fun onDelay(group: String, proxy: String, delayMs: Int, error: String, testUrl: String) = Unit

    /** A delay test of [group] finished: what it gathered may go out. */
    @Suppress("UNUSED_PARAMETER")
    fun onTestDone(group: String) = Unit
}
