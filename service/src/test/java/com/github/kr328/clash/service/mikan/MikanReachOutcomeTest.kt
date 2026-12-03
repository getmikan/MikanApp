package com.github.kr328.clash.service.mikan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [MikanReachOutcome] against error texts the core and Go's net stack really print. */
class MikanReachOutcomeTest {
    private val table = listOf(
        "" to MikanOutcome.Ok,
        "   " to MikanOutcome.Ok,
        "dial tcp: lookup nl.example.com: no such host" to MikanOutcome.Dns,
        "dial tcp: lookup nl.example.com on 10.0.0.1:53: server misbehaving" to MikanOutcome.Dns,
        // The name did not resolve in time: DNS, not the server.
        "dial tcp: lookup nl.example.com: i/o timeout" to MikanOutcome.Dns,
        "all DNS requests failed, first error: context deadline exceeded" to MikanOutcome.Dns,
        "dial tcp 203.0.113.7:443: connect: connection refused" to MikanOutcome.Refused,
        "dial tcp 203.0.113.7:443: connectex: No connection could be made because the target machine actively refused it." to MikanOutcome.Refused,
        "read tcp 10.0.0.2:41234->203.0.113.7:443: read: connection reset by peer" to MikanOutcome.Reset,
        "write tcp 10.0.0.2:41234->203.0.113.7:443: write: broken pipe" to MikanOutcome.Reset,
        "unexpected EOF" to MikanOutcome.Reset,
        "EOF" to MikanOutcome.Reset,
        "Get \"http://www.gstatic.com/generate_204\": EOF" to MikanOutcome.Reset,
        "remote error: tls: handshake failure" to MikanOutcome.Tls,
        "tls: failed to verify certificate: x509: certificate signed by unknown authority" to MikanOutcome.Tls,
        "x509: certificate has expired or is not yet valid" to MikanOutcome.Tls,
        "REALITY: processed invalid connection" to MikanOutcome.Tls,
        "net/http: TLS handshake timeout" to MikanOutcome.Tls,
        "dial tcp 203.0.113.7:443: i/o timeout" to MikanOutcome.Timeout,
        "context deadline exceeded" to MikanOutcome.Timeout,
        "timeout: no recent network activity" to MikanOutcome.Timeout,
        "dial tcp 203.0.113.7:443: connect: connection timed out" to MikanOutcome.Timeout,
        "dial tcp 203.0.113.7:443: connect: network is unreachable" to MikanOutcome.Other,
        "dial tcp 203.0.113.7:443: connect: no route to host" to MikanOutcome.Other,
        "proxy not found" to MikanOutcome.Other,
    )

    @Test
    fun goErrorTexts() {
        for ((error, outcome) in table) assertEquals(outcome, MikanReachOutcome.of(error), error)
    }

    @Test
    fun noErrorIsOk() {
        assertEquals(MikanOutcome.Ok, MikanReachOutcome.of(null))
    }

    @Test
    fun aStoppedCheckIsNoResult() {
        assertTrue(MikanReachOutcome.cancelled("context canceled"))
        assertTrue(MikanReachOutcome.cancelled("Get \"http://www.gstatic.com/generate_204\": context canceled"))
        assertTrue(MikanReachOutcome.cancelled("dial tcp 203.0.113.7:443: operation was canceled"))
        assertFalse(MikanReachOutcome.cancelled("context deadline exceeded"))
        assertFalse(MikanReachOutcome.cancelled(""))
        assertFalse(MikanReachOutcome.cancelled(null))
    }
}
