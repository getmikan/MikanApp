package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.core.model.ProxySort

/**
 * The running profile's names as the core knows them, for one read of the dial failures. GLOBAL
 * lists every proxy and group of the profile with its type; a select group's choice is asked when
 * a line needs it, once per read. Only groups are asked by name: the core logs a warning for a
 * query of anything else.
 */
internal class MikanReachCoreNames(
    /** The proxies of the subscription as downloaded: the only names a report may carry. */
    private val subscription: Set<String>,
) : MikanReachDialFailures.Names {
    private val types: Map<String, Proxy.Type> by lazy {
        Clash.queryGroup(GLOBAL, ProxySort.Default).proxies.associate { it.name to it.type } +
            (GLOBAL to Proxy.Type.Selector)
    }
    private val choices = HashMap<String, String?>()

    override val all: Collection<String> by lazy { types.keys + subscription }

    override fun isSubscriptionProxy(name: String): Boolean = name in subscription

    override fun selected(name: String): String? {
        if (types[name] != Proxy.Type.Selector) return null
        if (name in choices) return choices[name]
        val now = Clash.queryGroup(name, ProxySort.Default).now.takeIf { it.isNotEmpty() }
        choices[name] = now
        return now
    }

    private companion object {
        const val GLOBAL = "GLOBAL"
    }
}
