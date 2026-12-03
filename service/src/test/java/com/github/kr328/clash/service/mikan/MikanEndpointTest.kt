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
    fun anImportedPanelsLinkKeepsItsPathTypeAndAll() {
        // Marzban and PasarGuard put a client type after the token, Remnawave its own path and type.
        val marzban = MikanEndpoint.of("https://old.example.com/sub/dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw/clash?x=1")!!
        assertEquals(
            "https://old.example.com/sub/dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw/clash/app/changes?wait=20",
            marzban.url("changes", mapOf("wait" to "20")).toString(),
        )
        assertNull(marzban.format)
        val remnawave = MikanEndpoint.of("https://rw.example.com/api/sub/Ab3_x-9q/mihomo")!!
        assertEquals("https://rw.example.com/api/sub/Ab3_x-9q/mihomo/app/reach", remnawave.url("reach").toString())
        // A short token, and the link's own escapes, byte for byte.
        assertEquals("https://vpn.example.com/s/a%7Eb/app/state", MikanEndpoint.of("https://vpn.example.com/s/a%7Eb")!!.url("state").toString())
    }

    @Test
    fun oneSlashGoesBeforeApp() {
        // The panel and mikan-sub refuse a path with "//".
        assertEquals("https://edge.example.com/$token/app/state", MikanEndpoint.of("https://edge.example.com/$token//")!!.url("state").toString())
        assertEquals("https://vpn.example.com/app/state", MikanEndpoint.of("https://vpn.example.com/")!!.url("state").toString())
        assertEquals("https://vpn.example.com/app/state", MikanEndpoint.of("https://vpn.example.com")!!.url("state").toString())
    }

    @Test
    fun aLinkThatIsNoHttpOneHasNoEndpoints() {
        assertNull(MikanEndpoint.of("content://com.example/$token"))
        assertNull(MikanEndpoint.of("vless://uuid@host:443#$token"))
        assertNull(MikanEndpoint.of("not a link"))
        assertNull(MikanEndpoint.of(""))
    }
}
