package com.github.kr328.clash.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.AlarmManagerCompat
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.Global
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.compat.startForegroundServiceCompat
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.common.util.componentName
import com.github.kr328.clash.common.util.setUUID
import com.github.kr328.clash.common.util.uuid
import com.github.kr328.clash.service.data.Imported
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.lastSubscriptionFetchAt
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.MIN_SUBSCRIPTION_UPDATE_INTERVAL
import com.github.kr328.clash.service.util.nextSubscriptionUpdateDelay
import com.github.kr328.clash.service.util.sendProfileUpdateCompleted
import com.github.kr328.clash.service.util.sendProfileUpdateFailed
import com.github.kr328.clash.service.util.shouldUpdateOnConnect
import com.github.kr328.clash.service.util.subscriptionRetryDelay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class ProfileReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                Global.launch {
                    reset()

                    val service = Intent(Intents.ACTION_PROFILE_SCHEDULE_UPDATES)
                        .setComponent(ProfileWorker::class.componentName)

                    context.startForegroundServiceCompat(service)
                }
            }
            Intents.ACTION_PROFILE_REQUEST_UPDATE -> {
                val redirect = Intent(intent).setComponent(ProfileWorker::class.componentName)

                try {
                    context.startForegroundServiceCompat(redirect)
                } catch (e: IllegalStateException) {
                    // Android 12+ may refuse a foreground-service start from an inexact alarm
                    // (ForegroundServiceStartNotAllowedException). Update in place instead, in
                    // this :background process, so the timer never silently stops.
                    val uuid = intent.uuid ?: return
                    Log.w("Profile worker start refused, updating $uuid in place: ${e.javaClass.simpleName}")
                    Global.launch { updateInPlace(context.applicationContext, uuid) }
                }
            }
        }
    }

    companion object {
        private val lock = Mutex()
        private var initialized: Boolean = false

        /**
         * Arms every subscription's alarm once per process. [force] re-runs it anyway: the
         * auto-update switch in Settings changed, so alarms must be armed or cancelled now.
         */
        suspend fun rescheduleAll(context: Context, force: Boolean = false) = lock.withLock {
            if (initialized && !force)
                return

            initialized = true

            Log.i("Reschedule all profiles update")

            val subscriptions = ImportedDao().queryAll().filter { it.type != Profile.Type.File }
            subscriptions.forEach { scheduleNext(context, it) }

            // 1.2.0 rewrote REALITY nodes inside every stored subscription base; the only way
            // back to the operator's config is a fresh fetch. Once, right after the upgrade.
            if (subscriptions.isNotEmpty() && ServiceStore.consumeRealityCompatRefetch(context)) {
                Log.i("Re-fetching ${subscriptions.size} subscription(s) to drop the 1.2.0 REALITY rewrite")
                subscriptions.forEach { context.sendBroadcast(updateIntentOf(context, it)) }
            }
        }

        fun cancelNext(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)
        }

        fun schedule(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            intent.send(context, 0, null)
        }

        fun scheduleNext(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            if (imported.interval < MIN_SUBSCRIPTION_UPDATE_INTERVAL)
                return

            // Count from the last fetch (see [lastFetchOf]).
            // Auto-update switched off in Settings arms nothing: only the user starts a refresh.
            val interval = nextSubscriptionUpdateDelay(
                autoUpdate = ServiceStore(context).subscriptionAutoUpdate,
                intervalMillis = imported.interval,
                lastFetchAt = lastFetchOf(context, imported),
                now = System.currentTimeMillis(),
            ) ?: return

            arm(context, intent, interval)
        }

        /**
         * Re-arms the timer after a failed update: 30 minutes later, or after the subscription's
         * interval when that is shorter (see [subscriptionRetryDelay]). Nothing with auto-update off.
         */
        fun scheduleRetry(context: Context, imported: Imported) {
            val intent = pendingIntentOf(context, imported)

            context.getSystemService<AlarmManager>()?.cancel(intent)

            val delay = subscriptionRetryDelay(
                autoUpdate = ServiceStore(context).subscriptionAutoUpdate,
                intervalMillis = imported.interval,
            ) ?: return

            arm(context, intent, delay)
        }

        /**
         * Called once per tunnel start, after the profile loads: boot, the tile, external control,
         * not only the Connect tap. Refetches a URL subscription in the background when the timer
         * missed its update, or on every connect when the operator sent
         * `X-Update-On-Connect: always` (see [shouldUpdateOnConnect]). The connect is never delayed.
         */
        fun updateOnConnect(context: Context, imported: Imported) {
            if (imported.type != Profile.Type.Url) return

            val store = ServiceStore(context)
            val always = store.subscriptionUpdateOnConnectFor(imported.uuid)
            val update = shouldUpdateOnConnect(
                autoUpdate = store.subscriptionAutoUpdate,
                always = always,
                intervalMillis = imported.interval,
                lastFetchAt = lastFetchOf(context, imported),
                now = System.currentTimeMillis(),
            )
            if (!update) return

            Log.i("Updating ${imported.uuid} on connect (${if (always) "operator: always" else "overdue"})")
            schedule(context, imported)
        }

        // Count from the last fetch. subscription.yaml is written only when the subscription
        // is fetched; config.yaml is re-composed on every VPN start and profile load, so timing
        // from it pushed the next update back after every connect and a daily user never got one.
        private fun lastFetchOf(context: Context, imported: Imported): Long =
            lastSubscriptionFetchAt(context.importedDir.resolve(imported.uuid.toString()))

        /**
         * Not a wakeup alarm: a subscription refresh can wait until the device is awake anyway.
         * With a WAKEUP alarm per subscription, many subscriptions meant the phone was woken (and
         * a foreground service started) once per subscription per interval. Allowed while idle:
         * a plain alarm waited in Doze for a maintenance window even with the device awake, which
         * pushed a 3-hour update past 10 hours on an idle TV.
         */
        private fun arm(context: Context, intent: PendingIntent, delay: Long) {
            context.getSystemService<AlarmManager>()?.let {
                AlarmManagerCompat.setAndAllowWhileIdle(
                    it,
                    AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + delay,
                    intent
                )
            }
        }

        /**
         * The update the profile worker would run, without its notifications. Used when Android
         * refuses to start the worker; the result still reaches the UI through the broadcasts.
         */
        private suspend fun updateInPlace(context: Context, uuid: UUID) {
            val imported = ImportedDao().queryByUUID(uuid) ?: return

            try {
                ProfileProcessor.update(context, uuid, null)
                if (imported.source.startsWith("https://", true)) {
                    SubscriptionHeaderSync(context).updateFlow(imported)
                }

                ImportedDao().queryByUUID(uuid)?.let { scheduleNext(context, it) }
                context.sendProfileUpdateCompleted(uuid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The message may hold the subscription's link: only its class goes to the log.
                Log.w("Automatic update of $uuid failed: ${e.javaClass.simpleName}")

                scheduleRetry(context, imported)
                context.sendProfileUpdateFailed(uuid, e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
            }
        }

        private suspend fun reset() = lock.withLock {
            initialized = false
        }

        private fun updateIntentOf(context: Context, imported: Imported): Intent =
            Intent(Intents.ACTION_PROFILE_REQUEST_UPDATE)
                .setComponent(ProfileReceiver::class.componentName)
                .setUUID(imported.uuid)

        private fun pendingIntentOf(context: Context, imported: Imported): PendingIntent {
            val intent = updateIntentOf(context, imported)

            return PendingIntent.getBroadcast(
                context,
                imported.uuid.hashCode(),
                intent,
                pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
    }
}