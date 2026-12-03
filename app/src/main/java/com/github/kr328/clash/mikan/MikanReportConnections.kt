package com.github.kr328.clash.mikan

/**
 * What the core's connection lines lose in a problem report (mikan #303 item 4): where the device
 * went and from which app. They keep the proxy, the rule's type and the error, which is what a
 * provider's support reads them for. The core logs a connection as
 *
 * `[TCP] 172.19.0.1:41234(org.example.app, uid=10234) --> www.example.com:443 match DomainSuffix(example.com) using NL`
 *
 * and a dial that failed as
 *
 * `[TCP] dial NL (match DomainSuffix/example.com) 172.19.0.1:41234(org.example.app, uid=10234) --> www.example.com:443 error: dial tcp 203.0.113.5:443: i/o timeout`.
 *
 * The source with its app, the destination with the host the core sniffed, the rule's payload (a
 * site, an app, a list named after them) and every address in the rest of the line go. So do the
 * host and the app of a connection the core dumps as a Go value (`Host:"…"`).
 */
internal object MikanReportConnections {
    private val connection = Regex("""\[(?:TCP|UDP|ICMP)] """)

    // SourceDetail: "172.19.0.1:41234" or "[fd00::2]:41234", then "(app, uid=N)", "(uid=N)" or "(app)".
    private val source = Regex("""(?:\[[0-9A-Fa-f:.%]+]|\d{1,3}(?:\.\d{1,3}){3}):\d{1,5}(?:\([^()\n]*\))?(?= --> )""")

    // LogAddress: "www.example.com:443", or "203.0.113.5:443 (www.example.com)" with the sniffed host.
    private val target = Regex("""(?<= --> )(\S+)(?: \(([^()\s]+)\))?""")

    // A failed dial's rule, right before its masked source; a payload may hold parentheses.
    private val dialRule = Regex("""(\(match [A-Za-z0-9-]+/).+\)(?= \S+ --> )""")

    // A connection's rule: " match DomainSuffix(example.com) using …".
    private val connectionRule = Regex("""( match [A-Za-z0-9-]+)\(.+\)(?= using )""")

    // Go's resolver errors name the host: "lookup www.example.com: no such host".
    private val lookup = Regex("""(?<=lookup )[^\s:]+""")

    private val ipv4 = Regex("""(?<![\w.])\d{1,3}(?:\.\d{1,3}){3}(?::\d{1,5})?(?![\w.])""")
    private val ipv6 = Regex("""\[[0-9A-Fa-f.%]*:[0-9A-Fa-f:.%]*](?::\d{1,5})?""")

    // A connection the core dumps with %#v: Host:"…", SniffHost:"…", Process:"…", ProcessPath:"…".
    private val dumped = Regex("""\b((?:Sniff)?Host|Process(?:Path)?):"[^"\n]*"""")

    /** A shorter host would match ordinary words. */
    private const val MIN_HOST = 3

    /** [text] with its connection lines and dumped connections masked with [mask]; the rest as it is. */
    fun mask(text: String, mask: String): String =
        text.split('\n').joinToString("\n") { maskLine(it, mask) }

    private fun maskLine(line: String, mask: String): String {
        var s = dumped.replace(line) { "${it.groupValues[1]}:\"$mask\"" }
        if (!connection.containsMatchIn(s)) return s
        val hosts = target.find(s)?.let { hostsOf(it) }.orEmpty()
        s = target.replace(s, mask)
        s = source.replace(s, mask)
        s = dialRule.replace(s) { "${it.groupValues[1]}$mask)" }
        s = connectionRule.replace(s) { "${it.groupValues[1]}($mask)" }
        hosts.forEach { s = s.replace(it, mask) }
        s = lookup.replace(s, mask)
        s = ipv6.replace(s, mask)
        return ipv4.replace(s, mask)
    }

    /** The destination's host, without its port and brackets, and the host the core sniffed. */
    private fun hostsOf(destination: MatchResult): List<String> {
        val address = destination.groupValues[1]
        val host = address.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        return listOf(host, destination.groupValues[2]).filter { it.length >= MIN_HOST }
    }
}
