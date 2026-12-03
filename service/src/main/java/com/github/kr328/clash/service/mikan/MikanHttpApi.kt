package com.github.kr328.clash.service.mikan

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.Rfc3339
import com.github.kr328.clash.common.util.SubscriptionOverrides
import com.github.kr328.clash.common.util.SubscriptionRequestHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** The [MikanApi] of one subscription, in the process that asks (the UI or `:background`). */
object MikanApis {
    /**
     * The endpoints of profile [uuid] whose link is [source]; null when the link is no HTTP(S)
     * one. The calls carry the headers of the profile's download, its User-Agent
     * override included, read at each call. Cheap and main-safe; so are the calls.
     */
    fun of(context: Context, uuid: UUID, source: String): MikanApi? {
        val endpoint = MikanEndpoint.of(source) ?: return null
        val app = context.applicationContext
        return MikanHttpApi(endpoint, headers = {
            SubscriptionRequestHeaders.build(app, SubscriptionOverrides.getUserAgent(app, uuid))
        })
    }
}

/**
 * [MikanApi] over HTTP. No redirect is followed (the device headers stay with the subscription's
 * host), nothing is cached, nothing of a URL is logged (it carries the token). A 429 with a wait,
 * or a 503 of a busy mikan-sub, closes its route for this process until then: callers that ask
 * sooner get [MikanResult.Later] without a request.
 */
class MikanHttpApi(
    private val endpoint: MikanEndpoint,
    /** The download's headers; read on an IO thread at each call. */
    private val headers: () -> Map<String, String>,
    private val client: OkHttpClient = sharedClient,
    private val now: () -> Long = System::currentTimeMillis,
) : MikanApi {
    override suspend fun state(): MikanResult<MikanState> =
        call("state", getSpec()) { MikanWire.state(it) }

    override suspend fun changes(since: String?, waitSeconds: Int): MikanResult<MikanChanges> {
        val wait = waitSeconds.coerceIn(0, MikanLimits.CHANGES_WAIT_SECONDS)
        val query = buildMap {
            if (!since.isNullOrBlank()) put("since", since)
            put("wait", wait.toString())
            endpoint.format?.let { put("format", it) }
        }
        val held = client.newBuilder()
            .readTimeout(wait + HOLD_MARGIN_SECONDS, TimeUnit.SECONDS)
            .callTimeout(wait + CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        return call("changes", getSpec(query), held) { MikanWire.changes(it) }
    }

    override suspend fun unbind(deviceId: Long): MikanResult<Unit> =
        call("devices/$deviceId/unbind", postSpec("")) { Unit }

    override suspend fun report(text: String, logs: String): MikanResult<Long> =
        call("report", postSpec(MikanWire.reportBody(text, logs))) { MikanWire.reportId(it) }

    override suspend fun reach(report: MikanReachReport): MikanResult<MikanReachAnswer> =
        call("reach", postSpec(MikanWire.reachBody(report))) { MikanWire.reachAnswer(it) }

    private class Spec(val query: Map<String, String>, val body: String?)

    private fun getSpec(query: Map<String, String> = emptyMap()) = Spec(query, null)

    private fun postSpec(body: String) = Spec(emptyMap(), body)

    private suspend fun <T> call(
        name: String,
        spec: Spec,
        http: OkHttpClient = client,
        read: (String) -> T?,
    ): MikanResult<T> {
        val label = "app/" + name.substringBefore('/')
        // Keyed without the device id: a 429 on unbinding holds every device back alike.
        val route = endpoint.key + " " + label
        closed[route]?.let { gate ->
            val left = gate.untilMillis - now()
            if (left > 0) return MikanResult.Later(gate.code, (left + 999) / 1000)
            closed.remove(route, gate)
        }
        val request = withContext(Dispatchers.IO) { requestOf(name, spec) }
        val result = if (request == null) MikanResult.Failed(BAD_HEADER) else execute(http, request).toResult(read)
        when (result) {
            is MikanResult.Ok -> Unit
            is MikanResult.Later -> {
                result.retryAfterSeconds?.let {
                    closed[route] = Gate(now() + it.coerceAtMost(MAX_CLOSED_SECONDS) * 1000, result.code)
                }
                Log.w("mikan: $label later: ${result.code}")
            }
            is MikanResult.Missing -> Log.d("mikan: $label missing")
            is MikanResult.Refused -> Log.w("mikan: $label refused: HTTP ${result.status} ${result.code}")
            is MikanResult.Failed -> Log.w("mikan: $label failed: ${result.reason}")
        }
        return result
    }

    /**
     * The request with the download's headers, byte for byte as the Go download sends them: a
     * value outside ASCII (a typed User-Agent, a device model) goes as UTF-8, where OkHttp's own
     * check would throw. null for a header the download cannot send either: a control character
     * in a value, an invalid name.
     */
    private fun requestOf(name: String, spec: Spec): Request? {
        val download = Headers.Builder()
        try {
            for ((key, value) in headers()) {
                if (value.any(::isControl)) return null
                download.addUnsafeNonAscii(key, value)
            }
        } catch (_: IllegalArgumentException) {
            return null
        }
        return Request.Builder().url(endpoint.url(name, spec.query)).headers(download.build()).apply {
            if (spec.body == null) get() else post(spec.body.toRequestBody(JSON))
        }.build()
    }

    /** What Go's HTTP client refuses in a header value: ASCII controls other than the tab. */
    private fun isControl(c: Char): Boolean = (c < ' ' && c != '\t') || c == '\u007f'

    private sealed interface Answer {
        class Http(val status: Int, val retryAfter: String?, val body: String?) : Answer
        class NoAnswer(val reason: String) : Answer
    }

    private fun <T> Answer.toResult(read: (String) -> T?): MikanResult<T> {
        val http = when (this) {
            is Answer.NoAnswer -> return MikanResult.Failed(reason)
            is Answer.Http -> this
        }
        val text = http.body ?: return MikanResult.Failed("answer too large")
        return when (http.status) {
            in 200..299 -> read(text)?.let { MikanResult.Ok(it) } ?: MikanResult.Failed("unreadable answer")
            in 300..399 -> MikanResult.Failed("redirect")
            404 -> MikanResult.Missing
            429 -> {
                val error = MikanWire.error(text)
                MikanResult.Later(
                    code = error.code.ifEmpty { "too_many_requests" },
                    retryAfterSeconds = http.retryAfterSeconds() ?: error.retryAfter?.takeIf { it >= 0 },
                    unbindAfterMillis = Rfc3339.parseMillis(error.unbindAfter),
                )
            }
            // mikan-sub without a free slot, never a missing endpoint: back after its Retry-After.
            503 -> http.retryAfterSeconds()?.let { MikanResult.Later(MikanResult.Later.BUSY, it) }
                ?: MikanResult.Refused(http.status, MikanWire.error(text).code)
            else -> MikanResult.Refused(http.status, MikanWire.error(text).code)
        }
    }

    /** `Retry-After` in seconds; null without one, or with an HTTP date, which the panel never sends. */
    private fun Answer.Http.retryAfterSeconds(): Long? = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

    private suspend fun execute(http: OkHttpClient, request: Request): Answer =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(Answer.NoAnswer(e.javaClass.simpleName))
                }

                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use { Answer.Http(it.code, it.header("Retry-After"), it.readBody()) }
                    } catch (e: IOException) {
                        Answer.NoAnswer(e.javaClass.simpleName)
                    }
                    continuation.resume(answer)
                }
            })
        }

    /** The body as text, at most [MAX_BODY] bytes; null past it. */
    private fun Response.readBody(): String? {
        val stream = body?.byteStream() ?: return ""
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        stream.use {
            while (true) {
                val n = it.read(chunk)
                if (n < 0) break
                if (out.size() + n > MAX_BODY) return null
                out.write(chunk, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** [MikanResult.Failed] of a request the download's headers cannot make; never their values. */
        private const val BAD_HEADER = "bad header"

        /** The most of an answer read: a state with every device fits many times over. */
        private const val MAX_BODY = 1 shl 20

        private const val CONNECT_TIMEOUT_SECONDS = 15L
        private const val READ_TIMEOUT_SECONDS = 20L
        private const val CALL_TIMEOUT_SECONDS = 45L

        /** A held `changes` may answer at the very end of its wait: the read waits that much longer. */
        private const val HOLD_MARGIN_SECONDS = 15L

        /** A route a 429 or a busy 503 closed: until when (Unix ms), and the code for it. */
        private data class Gate(val untilMillis: Long, val code: String)

        /**
         * The longest a Retry-After closes a route: a day, the panel's longest (a subscription's
         * daily reports). A larger value is a broken one, and would overflow the clock.
         */
        private const val MAX_CLOSED_SECONDS = 86_400L

        /** Per process, forgotten on restart. */
        private val closed = ConcurrentHashMap<String, Gate>()

        /** One pool for every subscription and call: a held `changes` reuses its connection. */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }
    }
}
