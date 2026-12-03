package com.github.kr328.clash.service.mikan

/**
 * The subscription as `GET app/state` gives it (mikan #303 §2.2). Times are Unix milliseconds,
 * traffic bytes, money minor units. What the panel left out is null or empty: the app shows
 * nothing for it. Links are only those the app may open outside itself ([MikanWire] drops others).
 */
data class MikanState(
    val name: String,
    val brand: String,
    val supportUrl: String?,
    val status: Status,
    /** null: the subscription never ends. */
    val expiresAtMillis: Long?,
    /** The traffic's next reset; null: none. */
    val resetsAtMillis: Long?,
    val traffic: MikanTraffic,
    val plan: MikanPlan?,
    /** Mbit/s each way; 0: no cap. */
    val speedLimitMbps: Long,
    val devices: MikanDevices,
    /** The internal balance of the Telegram account the subscription is linked to; null: none. */
    val balance: MikanBalance?,
    /** Where the subscriber renews; null: nowhere the panel knows of (hide Renew). */
    val renew: MikanRenew?,
    /** The renewal access of an expired subscription, while it lasts. */
    val paymentAccess: MikanPaymentAccess?,
    /** The panel takes problem reports (`POST app/report`). */
    val reports: Boolean,
) {
    /** What the subscription can do now; [Unknown] for a word this app does not know yet. */
    enum class Status { Active, Expiring, Limited, Expired, Disabled, Unknown }
}

data class MikanTraffic(
    val up: Long,
    val down: Long,
    /** null: unlimited. */
    val limit: Long?,
    /** What is left in traffic packages, spent after [limit]. */
    val extra: Long,
    /** What is left of [limit] and [extra]; [UNLIMITED] without a limit. */
    val left: Long,
) {
    val used: Long get() = up + down

    companion object {
        const val UNLIMITED = -1L
    }
}

data class MikanPlan(val id: Long, val name: String)

data class MikanDevices(
    /** Devices are bound: the list and unbinding mean something. */
    val binding: Boolean,
    /** 0: no limit. */
    val limit: Int,
    /** "bound": the limit counts bound devices; "online": the ones online at once. */
    val mode: String,
    val list: List<MikanDevice>,
    val unbind: MikanUnbind,
)

data class MikanDevice(
    val id: Long,
    /** The device's own name; "" for the one the app reports ([model], [os]). */
    val name: String,
    val os: String,
    val osVersion: String,
    val model: String,
    /** The User-Agent it was bound with. */
    val app: String,
    /** Apps that send no device id, seated together. */
    val shared: Boolean,
    val createdAtMillis: Long?,
    val lastSeenMillis: Long?,
    /** Bytes both ways since it was bound. */
    val usedBytes: Long,
    /** The device that asks (its X-Hwid); false for every one when the app sends no X-Hwid. */
    val isThis: Boolean,
)

/** How the subscriber may unbind devices now (the subscription page's rules). */
data class MikanUnbind(
    /** Only the admin unbinds: the app offers no unbinding. */
    val off: Boolean,
    /** Unbinds allowed in [days]; 0: no limit. */
    val limit: Int,
    val days: Int,
    /** Unbinds left now; [NO_LIMIT] without a limit. */
    val left: Int,
    /** The next unbind is allowed from then; null: now, or not known. */
    val afterMillis: Long?,
    /** An unbound device may not bind again for this long; 0: at once, [UNTIL_ADMIN]: until the admin lets it. */
    val returnHours: Int,
) {
    companion object {
        const val NO_LIMIT = -1
        const val UNTIL_ADMIN = -1
    }
}

data class MikanBalance(val amountMinor: Long, val currency: String)

/** Where to renew: a link the app opens outside itself. */
data class MikanRenew(val via: Via, val url: String) {
    enum class Via {
        /** The panel's web checkout on the subscription page: the browser. */
        Web,

        /** The panel's Telegram bot with this subscription: the Telegram link. */
        Telegram,

        /** The admin's support link: the panel sells nothing itself. */
        Support,

        /** A way this app does not know yet: still a link to open. */
        Other,
    }
}

data class MikanPaymentAccess(val untilMillis: Long, val leftBytes: Long)

/** `GET app/changes`. */
data class MikanChanges(
    val changed: Boolean,
    /** The version to send as `since` next time. */
    val version: String,
    /** Seconds to wait before the next call; 0: at once. */
    val nextSeconds: Long,
)

/**
 * One `POST app/reach` (#304 §2): how the servers of the profile answered, and from where.
 * [profileAtSeconds] is when the panel made the profile the checks ran against
 * ([MikanPanel.profileAtSeconds]): a server the panel changed since counts as stale.
 */
data class MikanReachReport(
    val network: MikanNetwork?,
    val profileAtSeconds: Long,
    val results: List<MikanReachResult>,
)

/**
 * The network the device is on, as it knows it without a location permission: the operator and
 * the place, never an address or an identifier. Every field is optional.
 */
data class MikanNetwork(
    /** Mobile country code, 3 digits. */
    val mcc: String? = null,
    /** Mobile network code, 2 or 3 digits. */
    val mnc: String? = null,
    /** The operator's name as the system gives it. */
    val operator: String? = null,
    /** ISO 3166-1 alpha-2. */
    val country: String? = null,
    /** ISO 3166-2 subdivision ("RU-MOW"). */
    val region: String? = null,
)

/** One server of the profile and how its check ended. */
data class MikanReachResult(
    /** The name in the profile, as the panel served it. */
    val proxy: String,
    val server: String,
    val port: Int,
    /** The TLS name the profile gives the server; null for none. */
    val sni: String?,
    val outcome: MikanOutcome,
    /** The latency of an [MikanOutcome.Ok] check, milliseconds; null otherwise. */
    val ms: Int?,
)

/** How a check ended, in the words of `app/reach`. */
enum class MikanOutcome(val wire: String) {
    Ok("ok"),
    Timeout("timeout"),
    Reset("reset"),
    Refused("refused"),
    Tls("tls"),
    Dns("dns"),
    Other("other"),
}

/** The panel's answer to `POST app/reach`. */
data class MikanReachAnswer(
    val accepted: Int,
    /** Results that do not match the panel's profile: > 0 means the app's profile is older. */
    val stale: Int,
    val ignored: Int,
    val counted: Boolean,
    /** Seconds before the next report. */
    val nextSeconds: Long,
)
