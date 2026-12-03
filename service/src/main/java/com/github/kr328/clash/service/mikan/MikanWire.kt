package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.common.util.Rfc3339
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The JSON of the app endpoints (mikan #303 §2, #304 §2) and its mapping to the models. Tolerant:
 * unknown fields are ignored, a missing field takes its empty value, and a value the app cannot
 * use (a link it may not open, a time it cannot read) becomes null. Only a body that is no JSON
 * object, or lacks what a call cannot do without, reads as null.
 */
internal object MikanWire {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    /** The schemes of links the app opens outside itself; `intent:` and the like never are. */
    private val linkSchemes = setOf("https", "http", "tg", "mailto")
    private const val MAX_LINK = 2048

    /** Bounds for the panel's pacing, so a broken value cannot spin the app or park it for days. */
    private const val MAX_CHANGES_NEXT = 3600L
    private const val MAX_REACH_NEXT = 86_400L

    fun state(body: String): MikanState? = decode(StateWire.serializer(), body)?.toModel()

    fun changes(body: String): MikanChanges? {
        val wire = decode(ChangesWire.serializer(), body) ?: return null
        val version = wire.version.trim().takeIf { it.isNotEmpty() } ?: return null
        return MikanChanges(wire.changed, version, wire.next.coerceIn(0L, MAX_CHANGES_NEXT))
    }

    fun reportId(body: String): Long? = decode(ReportAnswerWire.serializer(), body)?.id?.takeIf { it > 0 }

    fun reachAnswer(body: String): MikanReachAnswer? = decode(ReachAnswerWire.serializer(), body)?.let {
        MikanReachAnswer(
            accepted = it.accepted.coerceAtLeast(0),
            stale = it.stale.coerceAtLeast(0),
            ignored = it.ignored.coerceAtLeast(0),
            counted = it.counted,
            nextSeconds = it.next.coerceIn(0L, MAX_REACH_NEXT),
        )
    }

    /** The `{"code"}` of a refusal and what comes with it; empty for a body that has none. */
    fun error(body: String): ErrorWire = decode(ErrorWire.serializer(), body) ?: ErrorWire()

    fun reportBody(text: String, logs: String): String = json.encodeToString(ReportWire.serializer(), ReportWire(text, logs))

    fun reachBody(report: MikanReachReport): String = json.encodeToString(
        ReachWire.serializer(),
        ReachWire(
            network = report.network?.let { NetworkWire(it.mcc, it.mnc, it.operator, it.country, it.region) },
            profileAt = report.profileAtSeconds,
            results = report.results.map {
                ReachResultWire(it.proxy, it.server, it.port, it.sni, it.outcome.wire, it.ms)
            },
        ),
    )

    /** [raw] when the app may open it outside itself; null otherwise. */
    fun safeLink(raw: String?): String? {
        val link = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_LINK } ?: return null
        if (link.any { it.isWhitespace() || it.isISOControl() }) return null
        val scheme = link.substringBefore(':', "").lowercase()
        return link.takeIf { scheme in linkSchemes }
    }

    /** null for a body that is not the JSON of [serializer]: the caller treats it as no answer. */
    private fun <T> decode(serializer: KSerializer<T>, body: String): T? = try {
        json.decodeFromString(serializer, body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun StateWire.toModel() = MikanState(
        name = name,
        brand = brand,
        supportUrl = safeLink(supportUrl),
        status = when (state) {
            "active" -> MikanState.Status.Active
            "expiring" -> MikanState.Status.Expiring
            "limited" -> MikanState.Status.Limited
            "expired" -> MikanState.Status.Expired
            "disabled" -> MikanState.Status.Disabled
            else -> MikanState.Status.Unknown
        },
        expiresAtMillis = Rfc3339.parseMillis(expiresAt),
        resetsAtMillis = Rfc3339.parseMillis(resetsAt),
        traffic = MikanTraffic(
            up = traffic.up.coerceAtLeast(0),
            down = traffic.down.coerceAtLeast(0),
            limit = traffic.limit?.takeIf { it >= 0 },
            extra = traffic.extra.coerceAtLeast(0),
            left = if (traffic.left < 0) MikanTraffic.UNLIMITED else traffic.left,
        ),
        plan = plan?.takeIf { it.name.isNotBlank() }?.let { MikanPlan(it.id, it.name) },
        speedLimitMbps = speedLimit.coerceAtLeast(0),
        devices = MikanDevices(
            binding = devices.binding,
            limit = devices.limit.coerceAtLeast(0),
            mode = devices.mode,
            list = devices.list.map {
                MikanDevice(
                    id = it.id,
                    name = it.name,
                    os = it.os,
                    osVersion = it.osVersion,
                    model = it.model,
                    app = it.app,
                    shared = it.shared,
                    createdAtMillis = Rfc3339.parseMillis(it.createdAt),
                    lastSeenMillis = Rfc3339.parseMillis(it.lastSeen),
                    usedBytes = it.used.coerceAtLeast(0),
                    isThis = it.isThis,
                )
            },
            unbind = MikanUnbind(
                off = devices.unbind.off,
                limit = devices.unbind.limit.coerceAtLeast(0),
                days = devices.unbind.days.coerceAtLeast(0),
                left = if (devices.unbind.left < 0) MikanUnbind.NO_LIMIT else devices.unbind.left,
                afterMillis = Rfc3339.parseMillis(devices.unbind.after),
                returnHours = if (devices.unbind.returnHours < 0) MikanUnbind.UNTIL_ADMIN else devices.unbind.returnHours,
            ),
        ),
        balance = balance?.takeIf { it.currency.isNotBlank() }?.let { MikanBalance(it.amount, it.currency) },
        renew = renew?.let { r ->
            safeLink(r.url)?.let { url ->
                val via = when (r.via) {
                    "web" -> MikanRenew.Via.Web
                    "telegram" -> MikanRenew.Via.Telegram
                    "support" -> MikanRenew.Via.Support
                    else -> MikanRenew.Via.Other
                }
                MikanRenew(via, url)
            }
        },
        paymentAccess = paymentAccess?.let { p ->
            Rfc3339.parseMillis(p.until)?.let { MikanPaymentAccess(it, p.left.coerceAtLeast(0)) }
        },
        reports = reports,
    )

    @Serializable
    private data class StateWire(
        val name: String = "",
        val brand: String = "",
        @SerialName("support_url") val supportUrl: String? = null,
        val state: String = "",
        @SerialName("expires_at") val expiresAt: String? = null,
        @SerialName("resets_at") val resetsAt: String? = null,
        val traffic: TrafficWire = TrafficWire(),
        val plan: PlanWire? = null,
        @SerialName("speed_limit") val speedLimit: Long = 0,
        val devices: DevicesWire = DevicesWire(),
        val balance: BalanceWire? = null,
        val renew: RenewWire? = null,
        @SerialName("payment_access") val paymentAccess: PaymentAccessWire? = null,
        val reports: Boolean = false,
    )

    @Serializable
    private data class TrafficWire(
        val up: Long = 0,
        val down: Long = 0,
        val limit: Long? = null,
        val extra: Long = 0,
        val left: Long = MikanTraffic.UNLIMITED,
    )

    @Serializable
    private data class PlanWire(val id: Long = 0, val name: String = "")

    @Serializable
    private data class DevicesWire(
        val binding: Boolean = false,
        val limit: Int = 0,
        val mode: String = "",
        val list: List<DeviceWire> = emptyList(),
        val unbind: UnbindWire = UnbindWire(),
    )

    @Serializable
    private data class DeviceWire(
        val id: Long = 0,
        val name: String = "",
        val os: String = "",
        @SerialName("os_version") val osVersion: String = "",
        val model: String = "",
        val app: String = "",
        val shared: Boolean = false,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("last_seen") val lastSeen: String? = null,
        val used: Long = 0,
        @SerialName("this") val isThis: Boolean = false,
    )

    @Serializable
    private data class UnbindWire(
        val off: Boolean = false,
        val limit: Int = 0,
        val days: Int = 0,
        val left: Int = 0,
        val after: String? = null,
        @SerialName("return_hours") val returnHours: Int = 0,
    )

    @Serializable
    private data class BalanceWire(val amount: Long = 0, val currency: String = "")

    @Serializable
    private data class RenewWire(val via: String = "", val url: String = "")

    @Serializable
    private data class PaymentAccessWire(val until: String? = null, val left: Long = 0)

    @Serializable
    private data class ChangesWire(val changed: Boolean = false, val version: String = "", val next: Long = 0)

    @Serializable
    private data class ReportAnswerWire(val id: Long = 0)

    @Serializable
    private data class ReachAnswerWire(
        val accepted: Int = 0,
        val stale: Int = 0,
        val ignored: Int = 0,
        val counted: Boolean = false,
        val next: Long = 0,
    )

    @Serializable
    data class ErrorWire(
        val code: String = "",
        @SerialName("retry_after") val retryAfter: Long? = null,
        @SerialName("unbind_after") val unbindAfter: String? = null,
    )

    @Serializable
    private data class ReportWire(val text: String, val logs: String)

    @Serializable
    private data class ReachWire(
        val network: NetworkWire? = null,
        @SerialName("profile_at") val profileAt: Long,
        val results: List<ReachResultWire>,
    )

    @Serializable
    private data class NetworkWire(
        val mcc: String? = null,
        val mnc: String? = null,
        val operator: String? = null,
        val country: String? = null,
        val region: String? = null,
    )

    @Serializable
    private data class ReachResultWire(
        val proxy: String,
        val server: String,
        val port: Int,
        val sni: String? = null,
        val result: String,
        val ms: Int? = null,
    )
}
