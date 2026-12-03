package com.github.kr328.clash.service.mikan

/**
 * The endpoints a mikan panel keeps for its own apps under one subscription's link,
 * `<subscription link>/app/<name>` (mikan #303, #304). Every call carries the same headers as the
 * subscription's download ([MikanApis]). One implementation speaks HTTP ([MikanHttpApi]); the
 * callers never build a URL or read a status themselves.
 *
 * Every call suspends and never throws for an answer it cannot use: the [MikanResult] says what
 * happened. Never call it on the main thread's dispatcher with blocking work around it.
 */
interface MikanApi {
    /** `GET app/state`: what the app shows of the subscription (#303 items 2, 3, 4). */
    suspend fun state(): MikanResult<MikanState>

    /**
     * `GET app/changes?since=&wait=&format=`: whether the servers of the profile moved since
     * [since], the `X-Mikan-Conn` of the last download (null: none, which the panel answers with
     * `changed: true`). The panel holds the request up to [waitSeconds] (0..20) for a change; the
     * subscription link's own `format` goes along.
     */
    suspend fun changes(since: String?, waitSeconds: Int): MikanResult<MikanChanges>

    /** `POST app/devices/<id>/unbind`: [MikanResult.Ok] is the panel's 204. */
    suspend fun unbind(deviceId: Long): MikanResult<Unit>

    /**
     * `POST app/report` `{text, logs}`: the subscriber's words and the app's logs, which the
     * caller has already redacted and cut to [MikanLimits]. [MikanResult.Ok] carries the report's id.
     */
    suspend fun report(text: String, logs: String): MikanResult<Long>

    /** `POST app/reach` (#304): at most [MikanLimits.REACH_RESULTS] results, each proxy name once. */
    suspend fun reach(report: MikanReachReport): MikanResult<MikanReachAnswer>
}

/** How a call of [MikanApi] ended. */
sealed interface MikanResult<out T> {
    /** 2xx with a body the app could read. */
    data class Ok<out T>(val value: T) : MikanResult<T>

    /**
     * 404: the panel or its mikan-sub edge has no such endpoint (an older one), the feature is
     * off (reach), or the thing asked for is gone (unbind: the device). Hide what needs it.
     */
    data object Missing : MikanResult<Nothing>

    /**
     * 429: ask again no sooner than [retryAfterSeconds] from now (the `Retry-After` header, else
     * the body's `retry_after`; null when the panel gave neither). [code] is the panel's:
     * `too_many_requests`, `unbind_cooldown` (with [unbindAfterMillis] when the panel knows it)
     * or `report_later`. Also a 503 with `Retry-After`, [BUSY]: mikan-sub has no slot for the
     * request now (a report: `Retry-After: 60`). The endpoint is there all the same.
     */
    data class Later(
        val code: String,
        val retryAfterSeconds: Long?,
        val unbindAfterMillis: Long? = null,
    ) : MikanResult<Nothing> {
        companion object {
            /** The [code] of a 503 with `Retry-After`, which carries no code of the panel's. */
            const val BUSY = "busy"
        }
    }

    /**
     * Any other status: [code] is the body's `{"code"}`, "" when it had none. The ones the app
     * reads: 403 `unbind_off` and `reports_off`, 413 `too_large`, 422 `report_empty`,
     * 400 `bad_request`, 500 `internal`; a 503 without `Retry-After`, from whatever stands in
     * front of the panel.
     */
    data class Refused(val status: Int, val code: String) : MikanResult<Nothing>

    /** No answer the app can use: no network, a timeout, TLS, a redirect, a body it cannot read. */
    data class Failed(val reason: String) : MikanResult<Nothing>
}

/** The panel's limits the callers keep to (mikan contract #303 §2.5, #304 §2). */
object MikanLimits {
    /** The panel cuts a report's text to this many letters (code points). */
    const val REPORT_TEXT_CHARS = 4000

    /** The panel keeps this many bytes (UTF-8) of a report's logs, their end from a line's start. */
    const val REPORT_LOGS_BYTES = 256 * 1024

    /** The most a report's JSON body may weigh; past it the panel answers 413 too_large. */
    const val REPORT_BODY_BYTES = 512 * 1024

    /** The bytes of `POST app/report`'s body for [text] and [logs], as [MikanApi.report] sends it. */
    fun reportBodyBytes(text: String, logs: String): Int =
        MikanWire.reportBody(text, logs).toByteArray(Charsets.UTF_8).size

    /** The most results one `app/reach` may carry; past it the panel answers 400 bad_request. */
    const val REACH_RESULTS = 256

    /** The longest `app/changes` hold the panel grants. */
    const val CHANGES_WAIT_SECONDS = 20
}
