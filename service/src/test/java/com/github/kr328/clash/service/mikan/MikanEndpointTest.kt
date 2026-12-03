package com.github.kr328.clash.service.mikan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MikanEndpointTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWx"

    @Test
    fun endpointsFollowTheLink() {
        val panel = MikanEndpoint.of("https://vpn.example.com/s3cr3t/$token")!!
        assertEquals("https://vpn.example.com/s3cr3t/$token/app/state", panel.url("state").toString())
        assertEquals("https://vpn.example.com/s3cr3t/$token/app/devices/41/unbind", panel.url("devices/41/unbind").toString())
        assertNull(panel.format)

        // mikan-sub serves the token at the root.
        val edge = MikanEndpoint.of("https://edge.example.com/$token")!!
        assertEquals("https://edge.example.com/$token/app/report", edge.url("report").toString())
    }

    @Test
    fun queryAndFragmentStayOutButTheFormatGoesAlong() {
        val panel = MikanEndpoint.of("https://vpn.example.com:8443/sub/$token/?format=clash&x=1#My%20VPN")!!
        assertEquals("clash", panel.format)
        assertEquals(
            "https://vpn.example.com:8443/sub/$token/app/changes?since=1043.0f9e8d7c6b5a4932&wait=20&format=clash",
            panel.url("changes", linkedMapOf("since" to "1043.0f9e8d7c6b5a4932", "wait" to "20", "format" to "clash")).toString(),
        )
    }

    @Test
    fun otherLinksHaveNoEndpoints() {
        assertNull(MikanEndpoint.of("https://vpn.example.com/sub/short"))
        assertNull(MikanEndpoint.of("https://vpn.example.com/sub/${token}x"))
        assertNull(MikanEndpoint.of("https://vpn.example.com/"))
        assertNull(MikanEndpoint.of("content://com.example/$token"))
        assertNull(MikanEndpoint.of("vless://uuid@host:443#$token"))
        assertNull(MikanEndpoint.of(""))
    }
}
