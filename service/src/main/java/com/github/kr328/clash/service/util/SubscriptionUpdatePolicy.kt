package com.github.kr328.clash.service.util

import com.github.kr328.clash.service.model.SubscriptionErrorNotifications
import java.util.concurrent.TimeUnit

/** Shortest interval a subscription can be scheduled with; anything below means "no schedule". */
internal val MIN_SUBSCRIPTION_UPDATE_INTERVAL = TimeUnit.MINUTES.toMillis(15)

/**
 * Milliseconds until a subscription's next scheduled update, or null when no alarm should be
 * armed: auto-update is off, the subscription has no interval, or it was never fetched.
 * Counted from the last fetch, so a reconnect does not push the update back.
 */
internal fun nextSubscriptionUpdateDelay(
    autoUpdate: Boolean,
    intervalMillis: Long,
    lastFetchAt: Long,
    now: Long,
): Long? {
    if (!autoUpdate) return null
    if (intervalMillis < MIN_SUBSCRIPTION_UPDATE_INTERVAL) return null
    if (lastFetchAt <= 0) return null
    return (intervalMillis - (now - lastFetchAt)).coerceAtLeast(0)
}

/** How long a failed automatic update waits before the next try. */
internal val SUBSCRIPTION_RETRY_DELAY = TimeUnit.MINUTES.toMillis(30)

/** A fetch this recent makes a connect skip its own refetch: the Connect tap just did it. */
internal val UPDATE_ON_CONNECT_MIN_AGE = TimeUnit.MINUTES.toMillis(1)

/**
 * Milliseconds until a failed update is tried again, or null when no alarm should be armed
 * (auto-update is off, or the subscription has no interval). Counting from the last good fetch
 * would fire at once, it is overdue already, so the retry waits a fixed delay, never longer than
 * the subscription's own interval. Without it one failure stopped the timer until the process
 * restarted, which with an always-on VPN could take days.
 */
internal fun subscriptionRetryDelay(autoUpdate: Boolean, intervalMillis: Long): Long? {
    if (!autoUpdate) return null
    if (intervalMillis < MIN_SUBSCRIPTION_UPDATE_INTERVAL) return null
    return minOf(intervalMillis, SUBSCRIPTION_RETRY_DELAY)
}

/**
 * Whether a tunnel start refetches the subscription in the background: when the timer missed its
 * update (the interval has passed since the last fetch), or on every connect when the operator
 * sent `X-Update-On-Connect: always` ([always]). Never with auto-update off, and not when the
 * subscription was fetched less than [UPDATE_ON_CONNECT_MIN_AGE] ago.
 */
internal fun shouldUpdateOnConnect(
    autoUpdate: Boolean,
    always: Boolean,
    intervalMillis: Long,
    lastFetchAt: Long,
    now: Long,
): Boolean {
    if (!autoUpdate) return false
    if (lastFetchAt > 0 && now - lastFetchAt < UPDATE_ON_CONNECT_MIN_AGE) return false
    if (always) return true
    return nextSubscriptionUpdateDelay(autoUpdate, intervalMillis, lastFetchAt, now) == 0L
}

/** What a finished background update does to its subscription's notifications. */
internal data class UpdateNotices(
    val postSuccess: Boolean,
    val postFailure: Boolean,
    val cancelSuccess: Boolean,
    val cancelFailure: Boolean,
)

/**
 * Each subscription keeps at most one result notification. A success removes the last failure
 * (it is stale now); a failure replaces the last success. A muted result also removes the old
 * entry of its own kind, so nothing outdated stays in the shade.
 */
internal fun updateNotices(
    success: Boolean,
    errorCode: String?,
    successNotification: Boolean,
    errorNotifications: SubscriptionErrorNotifications,
): UpdateNotices = if (success) {
    UpdateNotices(
        postSuccess = successNotification,
        postFailure = false,
        cancelSuccess = !successNotification,
        cancelFailure = true,
    )
} else {
    val post = errorNotifications.allows(errorCode)
    UpdateNotices(
        postSuccess = false,
        postFailure = post,
        cancelSuccess = true,
        cancelFailure = !post,
    )
}
