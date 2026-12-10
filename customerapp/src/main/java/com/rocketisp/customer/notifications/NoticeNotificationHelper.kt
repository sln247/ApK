package com.rocketisp.customer.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rocketisp.customer.CustomerMainActivity
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.model.IspNotice

object NoticeNotificationHelper {
    const val CHANNEL_ID = "rocket_care_notices"
    private const val CHANNEL_NAME = "ISP Notices & Service Alerts"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Important service notices, maintenance schedules, and billing alerts from Rocket ISP."
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Displays a local notification for [notice] only if it is active and this exact
     * (noticeId, pushSequence, updatedAtMs) revision has never been shown before.
     * Returns true if a notification was posted (or marked), false if deduplicated/skipped.
     */
    fun showNoticeIfNew(context: Context, notice: IspNotice): Boolean {
        if (!notice.active) return false
        val id = notice.id.trim().ifBlank { return false }
        val title = notice.title.trim().ifBlank { return false }
        val appCtx = context.applicationContext

        if (CustomerSessionPrefs.hasNotifiedNotice(appCtx, id, notice.pushSequence, notice.updatedAtMs)) {
            return false
        }

        CustomerSessionPrefs.markNoticeNotified(appCtx, id, notice.pushSequence, notice.updatedAtMs)
        if (!hasNotificationPermission(appCtx)) {
            return false
        }

        ensureChannel(appCtx)
        val launchIntent = Intent(appCtx, CustomerMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("extra_notice_id", id)
        }
        val pendingIntent = PendingIntent.getActivity(
            appCtx,
            id.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dateSuffix = notice.effectiveDateLabel().takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val body = notice.description.trim().ifBlank { "Tap to read notice in Rocket Care." }

        val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$title$dateSuffix")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(appCtx).notify(id.hashCode(), notification)
        }
        return true
    }
}
