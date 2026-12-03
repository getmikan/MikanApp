package com.github.kr328.clash.service.mikan

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [MikanHttpApi] against a local server: no network. */
class MikanHttpApiTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWx"

    // A path of its own per test: a 429 closes a route for the whole process.
    private val sub = "/sub${System.nanoTime()}/$token"
    private lateinit var server: MockWebServer
    private var clock = 1_000_000L

    private val downloadHeaders = mapOf(
        "User-Agent" to "mihomo/1.19.32 Mikan/0.2.0",
        "x-hwid" to "abc",
        "x-mikan-app" to "mikan/0.2.0",
        "x-mikan-features" to "groups, conn",
    )

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private fun api(
        link: String = server.url("$sub?format=clash").toString(),
        headers: Map<String, String> = downloadHeaders,
    ) = MikanHttpApi(MikanEndpoint.of(link)!!, headers = { headers }, now = { clock })

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun stateCarriesTheDownloadHeaders() = runBlocking<Unit> {
        server.enqueue(json(200, """{"name":"Ivan","state":"active","traffic":{"left":-1},"reports":true}"""))
        val result = api().state()
        assertEquals("Ivan", assertIs<MikanResult.Ok<MikanState>>(result).value.name)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("$sub/app/state", request.path)
        for ((key, value) in downloadHeaders) assertEquals(value, request.getHeader(key), key)
        assertNull(request.getHeader("Accept"))
    }

    @Test
    fun headersOutsideAsciiGoAsTheDownloadSendsThem() = runBlocking<Unit> {
        // A typed User-Agent and a vendor's model name: the Go download sends them as UTF-8.
        val typed = downloadHeaders + mapOf("User-Agent" to "Клиент/1.0 – тест", "x-device-model" to "小米 13\tPro")
        server.enqueue(json(200, """{"name":"Ivan"}"""))
        assertIs<MikanResult.Ok<MikanState>>(api(headers = typed).state())
        val request = server.takeRequest()
        assertEquals("Клиент/1.0 – тест", request.getHeader("User-Agent"))
        assertEquals("小米 13\tPro", request.getHeader("x-device-model"))
    }

    @Test
    fun aHeaderTheDownloadCannotSendFailsWithoutARequest() = runBlocking<Unit> {
        val injected = downloadHeaders + ("User-Agent" to "mihomo\r\nX-Injected: 1")
        assertEquals(MikanResult.Failed("bad header"), api(headers = injected).state())
        assertEquals(MikanResult.Failed("bad header"), api(headers = downloadHeaders + ("bad name" to "x")).unbind(41))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun changesSendTheVersionTheWaitAndTheFormat() = runBlocking<Unit> {
        server.enqueue(json(200, """{"changed":false,"version":"1043.0f9e8d7c6b5a4932","next":30}"""))
        val result = api().changes("1043.0f9e8d7c6b5a4932", 99)
        assertEquals(MikanChanges(false, "1043.0f9e8d7c6b5a4932", 30), assertIs<MikanResult.Ok<MikanChanges>>(result).value)
        assertEquals("$sub/app/changes?since=1043.0f9e8d7c6b5a4932&wait=20&format=clash", server.takeRequest().path)

        server.enqueue(json(200, """{"changed":true,"version":"1044.0f9e8d7c6b5a4932","next":0}"""))
        api(server.url(sub).toString()).changes(null, 0)
        assertEquals("$sub/app/changes?wait=0", server.takeRequest().path)
    }

    @Test
    fun anImportedPanelsLinkHasItsEndpointsUnderItsOwnPath() = runBlocking<Unit> {
        // Marzban's link with its client type: the panel takes the format from the type itself.
        val link = "/sub${System.nanoTime()}/dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw/clash"
        server.enqueue(json(200, """{"changed":false,"version":"1.0f9e8d7c6b5a4932","next":30}"""))
        assertIs<MikanResult.Ok<MikanChanges>>(api(server.url(link).toString()).changes("1.0f9e8d7c6b5a4932", 20))
        assertEquals("$link/app/changes?since=1.0f9e8d7c6b5a4932&wait=20", server.takeRequest().path)
    }

    @Test
    fun unbindReportAndReachPostJson() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(MikanResult.Ok(Unit), api().unbind(41))
        val unbind = server.takeRequest()
        assertEquals("POST", unbind.method)
        assertEquals("$sub/app/devices/41/unbind", unbind.path)

        server.enqueue(json(201, """{"id":7}"""))
        assertEquals(MikanResult.Ok(7L), api().report("words", "logs"))
        val report = server.takeRequest()
        assertEquals("$sub/app/report", report.path)
        assertTrue(report.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("""{"text":"words","logs":"logs"}""", report.body.readUtf8())

        server.enqueue(json(200, """{"accepted":1,"stale":0,"ignored":0,"counted":true,"next":900}"""))
        val reach = api().reach(MikanReachReport(null, listOf(MikanReachResult("A", "a.example", 443, null, MikanOutcome.Ok, 80))))
        assertEquals(900L, assertIs<MikanResult.Ok<MikanReachAnswer>>(reach).value.nextSeconds)
        assertEquals("$sub/app/reach", server.takeRequest().path)
    }

    @Test
    fun aMissingEndpointIsMissing() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(404).setBody("<html>404 page not found</html>"))
        assertEquals(MikanResult.Missing, api().state())
    }

    @Test
    fun refusalsCarryThePanelsCode() = runBlocking<Unit> {
        server.enqueue(json(403, """{"code":"unbind_off"}"""))
        assertEquals(MikanResult.Refused(403, "unbind_off"), api().unbind(41))
        server.enqueue(json(422, """{"code":"report_empty"}"""))
        assertEquals(MikanResult.Refused(422, "report_empty"), api().report("", ""))
        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error"))
        assertEquals(MikanResult.Refused(500, ""), api().state())
    }

    @Test
    fun aRetryAfterClosesTheRouteUntilThen() = runBlocking<Unit> {
        server.enqueue(json(429, """{"code":"too_many_requests"}""").setHeader("Retry-After", "30"))
        assertEquals(MikanResult.Later("too_many_requests", 30), api().state())
        clock += 10_000
        assertEquals(MikanResult.Later("too_many_requests", 20), api().state())
        assertEquals(1, server.requestCount)

        server.enqueue(json(200, """{"name":"Ivan"}"""))
        clock += 20_000
        assertIs<MikanResult.Ok<MikanState>>(api().state())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun laterReadsTheBodyToo() = runBlocking<Unit> {
        server.enqueue(json(429, """{"code":"report_later","retry_after":3600}"""))
        assertEquals(MikanResult.Later("report_later", 3600), api().report("words", ""))

        server.enqueue(json(429, """{"code":"unbind_cooldown","unbind_after":"2026-12-04T09:00:00Z"}"""))
        val cooldown = assertIs<MikanResult.Later>(api().unbind(41))
        assertEquals("unbind_cooldown", cooldown.code)
        assertNull(cooldown.retryAfterSeconds)
        assertEquals(1796374800000L, cooldown.unbindAfterMillis)
    }

    @Test
    fun noAnswerTheAppCanUseIsAFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")))
        assertEquals(MikanResult.Failed("redirect"), api().state())
        assertEquals(1, server.requestCount)

        server.enqueue(json(200, "not json"))
        assertEquals(MikanResult.Failed("unreadable answer"), api().state())

        val gone = MockWebServer().apply { start() }
        val link = gone.url(sub).toString()
        gone.shutdown()
        assertIs<MikanResult.Failed>(api(link).state())
    }
}
