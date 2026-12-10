package com.example.customer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.webview.HeadlessPanelExtractor
import com.example.webview.UrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground dataSync service for Rocket ISP Manager that continuously polls
 * [UrlPolicy.ACTIVE_MONITORING_URL] (including Live Traffic & Ping telemetry)
 * even while the app UI is backgrounded or closed, pushing delta updates to
 * Firestore whenever subscriber online status, traffic, or ping details change.
 */
class MonitoringBackgroundSyncService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        promoteToForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SYNC) {
            setUserPaused(this, true)
            stopSelf()
            return START_NOT_STICKY
        }
        setUserPaused(this, false)
        ensureNotificationChannel()
        promoteToForeground()
        ensureLoopRunning()
        return START_STICKY
    }

    private fun promoteToForeground() {
        val notification = runCatching { buildNotification() }.getOrNull()
        if (notification == null) {
            runCatching { stopSelf() }
            return
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            runCatching { stopSelf() }
        }
    }

    private fun ensureLoopRunning() {
        if (loopJob?.isActive == true) return
        loopJob = serviceScope.launch {
            val appCtx = applicationContext
            val localStore = CustomerLocalBridgeStore.getInstance(appCtx)
            val adminRepo = AdminSyncRepository(appCtx)
            val syncService = PppoeClientListSyncService(
                context = appCtx,
                localStore = localStore,
                adminSyncRepository = adminRepo
            )

            delay(2_000L)
            while (isActive) {
                if (isUserPaused(appCtx)) {
                    stopSelf()
                    break
                }
                val isOnline = isNetworkAvailable(appCtx)
                val hasPanelCookies = runCatching {
                    !CookieManager.getInstance().getCookie(UrlPolicy.BASE_URL).isNullOrBlank()
                }.getOrDefault(false)
                val hasKnownSubscribers = localStore.getLocalSubscribersSnapshot().isNotEmpty()

                var nextDelayMs = HTTP_POLL_INTERVAL_MS
                if (isOnline && (hasPanelCookies || hasKnownSubscribers)) {
                    try {
                        val syncRes = syncService.synchronizeMonitoringOnly(
                            monitoringUrl = UrlPolicy.ACTIVE_MONITORING_URL,
                            fallbackPortalPassword = MainPanelDomBridge.defaultPppoePortalPassword(),
                            webViewMonitoringFetcher = {
                                HeadlessPanelExtractor.extractMonitoringEntries(
                                    context = appCtx,
                                    monitoringUrl = UrlPolicy.ACTIVE_MONITORING_URL
                                )
                            }
                        )
                        nextDelayMs = when {
                            !syncRes.success -> ERROR_BACKOFF_INTERVAL_MS
                            syncRes.usedWebViewFallback -> WEBVIEW_POLL_INTERVAL_MS
                            else -> HTTP_POLL_INTERVAL_MS
                        }
                    } catch (err: CancellationException) {
                        throw err
                    } catch (_: Exception) {
                        nextDelayMs = ERROR_BACKOFF_INTERVAL_MS
                    }
                } else {
                    nextDelayMs = ERROR_BACKOFF_INTERVAL_MS
                }
                delay(nextDelayMs)
            }
        }
    }

    override fun onDestroy() {
        loopJob?.cancel()
        loopJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val nm = getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.monitoring_sync_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = getString(R.string.monitoring_sync_notification_text)
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(channel)
                }
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MonitoringBackgroundSyncService::class.java).apply {
            action = ACTION_STOP_SYNC
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.monitoring_sync_notification_title))
            .setContentText(getString(R.string.monitoring_sync_notification_text))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.monitoring_sync_action_stop),
                stopPending
            )
            .build()
    }

    private fun isNetworkAvailable(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    companion object {
        private const val CHANNEL_ID = "rocket_monitoring_sync"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP_SYNC = "com.example.customer.ACTION_STOP_MONITORING_SYNC"
        private const val PREFS_NAME = "monitoring_bg_sync_prefs"
        private const val KEY_USER_PAUSED = "user_paused"
        private const val HTTP_POLL_INTERVAL_MS = 3_000L
        private const val WEBVIEW_POLL_INTERVAL_MS = 10_000L
        private const val ERROR_BACKOFF_INTERVAL_MS = 12_000L

        fun start(context: Context) {
            val appCtx = context.applicationContext
            setUserPaused(appCtx, false)
            val intent = Intent(appCtx, MonitoringBackgroundSyncService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        private fun isUserPaused(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_USER_PAUSED, false)

        private fun setUserPaused(context: Context, paused: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_USER_PAUSED, paused)
                .apply()
        }
    }
}
