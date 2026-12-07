package com.rocketisp.customer.service

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.rocketisp.customer.BuildConfig
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.model.IspNotice
import com.rocketisp.customer.notifications.NoticeNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RocketCareMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val appCtx = applicationContext
        CustomerSessionPrefs.savePendingFcmToken(appCtx, token)
        val currentUser = Firebase.auth.currentUser ?: return
        val session = CustomerSessionPrefs.getCurrentSession(appCtx)
        serviceScope.launch {
            CustomerPortalRepository(appCtx).registerFcmToken(
                userId = currentUser.uid,
                subscriberKey = session?.subscriberKey.orEmpty(),
                token = token,
                appVersionCode = BuildConfig.VERSION_CODE
            )
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val appCtx = applicationContext
        val data = message.data
        val noticeId = data["noticeId"]?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: message.messageId?.trim()
            ?: return
        val active = data["active"]?.lowercase()?.let { it != "false" && it != "0" } ?: true
        if (!active) return

        val title = data["title"]?.trim().takeIf { !it.isNullOrBlank() }
            ?: message.notification?.title?.trim()
            ?: "Rocket ISP Notice"
        val description = data["description"]?.trim().takeIf { !it.isNullOrBlank() }
            ?: data["body"]?.trim().takeIf { !it.isNullOrBlank() }
            ?: message.notification?.body?.trim()
            ?: ""
        val publishedDateLabel = data["publishedDateLabel"]?.trim().orEmpty()
        val pushSequence = data["pushSequence"]?.toLongOrNull() ?: 1L
        val updatedAtMs = data["updatedAtMs"]?.toLongOrNull() ?: System.currentTimeMillis()

        val notice = IspNotice(
            id = noticeId,
            title = title,
            description = description,
            publishedDateLabel = publishedDateLabel,
            publishedAtMs = updatedAtMs,
            updatedAtMs = updatedAtMs,
            active = true,
            pushSequence = pushSequence
        )

        val currentCached = CustomerSessionPrefs.loadCachedNotices(appCtx)
            .filterNot { it.id == notice.id }
        CustomerSessionPrefs.saveCachedNotices(appCtx, listOf(notice) + currentCached)

        NoticeNotificationHelper.showNoticeIfNew(appCtx, notice)
    }
}
