package com.github.kr328.clash.service.mikan

/**
 * How a check of a server ended, read from the core's error text (mikan #304 `result`). The first
 * rule that matches wins. DNS comes before the timeout: in "lookup x: i/o timeout" the name did
 * not resolve, the server was never asked.
 */
internal object MikanReachOutcome {
    private val dns = listOf("no such host", "lookup ", "server misbehaving", "dns")
    private val refused = listOf("connection refused", "actively refused")
    private val reset = listOf("connection reset", "reset by peer", "broken pipe", "unexpected eof")
    private val tls = listOf("tls", "x509", "certificate", "handshake", "reality")
    private val timeout = listOf("timeout", "deadline exceeded", "timed out")
    private val cancelled = listOf("context canceled", "operation was canceled", "cancelled")

    /**
     * The check was stopped before it ended (a profile reload, a client that hung up): it says
     * nothing of the server, and is no result at all.
     */
    fun cancelled(error: String?): Boolean {
        val text = error?.lowercase() ?: return false
        return cancelled.any { it in text }
    }

    /** [error] null or blank: the check got through. */
    fun of(error: String?): MikanOutcome {
        val text = error?.trim()?.lowercase().orEmpty()
        return when {
            text.isEmpty() -> MikanOutcome.Ok
            dns.any { it in text } -> MikanOutcome.Dns
            refused.any { it in text } -> MikanOutcome.Refused
            reset.any { it in text } || text.endsWith("eof") -> MikanOutcome.Reset
            tls.any { it in text } -> MikanOutcome.Tls
            timeout.any { it in text } -> MikanOutcome.Timeout
            else -> MikanOutcome.Other
        }
    }
}
