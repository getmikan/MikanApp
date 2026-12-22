package com.github.kr328.clash.service.mikan

import android.content.Context
import android.os.SystemClock
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.ProfileProcessor
import com.github.kr328.clash.service.ProfileReceiver
import com.github.kr328.clash.service.ProfileWorker
import com.github.kr328.clash.service.SubscriptionHeaderSync
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.SubscriptionFetchException
import com.github.kr328.clash.service.util.sendProfileUpdateCompleted
import com.github.kr328.clash.service.util.sendProfileUpdateFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads a mikan panel's subscription again in the background and applies it at once (contract
 * 4.2): when the panel says its servers changed, when a reach report came back stale, and when the
 * panel stays unreachable. It takes the app's own way of updating a subscription
 * ([ProfileProcessor.update]: the same headers, the profile's route preference and fallback, the
 * overlay, the engine gate, the hardening), and the configuration module reloads the active
 * profile on the change it announces. No notification and no foreground service.
 */
internal object MikanRefresh {
    /** No refresh of the same profile sooner than this after the last one. */
    const val MIN_GAP_MILLIS = 60_000L

    private val locks = ConcurrentHashMap<UUID, Mutex>()
    private val lastAt = ConcurrentHashMap<UUID, Long>()

    /**
     * Refreshes profile [uuid] when automatic updates are on and its last refresh is
     * [MIN_GAP_MILLIS] old; one at a time per profile. [reason] goes to the log. True when the
     * profile was downloaded again.
     */
    suspend fun refresh(context: Context, uuid: UUID, reason: String): Boolean {
        if (!ServiceStore(context).subscriptionAutoUpdate) return false
        return locks.getOrPut(uuid) { Mutex() }.withLock {
            if (waitMillis(uuid) > 0) return@withLock false
            lastAt[uuid] = SystemClock.elapsedRealtime()
            update(context, uuid, reason)
        }
    }

    /** How long until [refresh] may download profile [uuid] again; 0: now. */
    fun waitMillis(uuid: UUID): Long {
        val last = lastAt[uuid] ?: return 0
        return (last + MIN_GAP_MILLIS - SystemClock.elapsedRealtime()).coerceAtLeast(0)
    }

    private suspend fun update(context: Context, uuid: UUID, reason: String): Boolean = try {
        val before = ImportedDao().queryByUUID(uuid)
        ProfileProcessor.update(context, uuid, null)
        // Quota, expiry, brand and the name from the new response headers, as after any update.
        before?.takeIf { it.source.startsWith("https://", true) }
            ?.let { SubscriptionHeaderSync(context).updateFlow(it) }
        ImportedDao().queryByUUID(uuid)?.let { ProfileReceiver.scheduleNext(context, it) }
        ProfileWorker.clearFailureNotification(context, uuid)
        context.sendProfileUpdateCompleted(uuid)
        Log.i("mikan: profile refreshed ($reason)")
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The message may hold the subscription's link: only its class and catalogue code are logged.
        val code = SubscriptionFetchException.codeOf(e.message)
        Log.w("mikan: refresh ($reason) failed: ${e.javaClass.simpleName}${code?.let { " [$it]" }.orEmpty()}")
        context.sendProfileUpdateFailed(uuid, e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        false
    }
}
