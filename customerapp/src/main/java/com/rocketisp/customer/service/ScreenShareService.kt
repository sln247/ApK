package com.rocketisp.customer.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.rocketisp.customer.CustomerMainActivity
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerPortalRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ScreenShareService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository by lazy { CustomerPortalRepository(applicationContext) }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var remoteSessionJob: Job? = null

    private var currentSubscriberKey: String = ""
    private var currentSubscriberId: String = ""
    private var currentCustomerName: String = ""
    private var currentDeviceInfo: String = ""

    private val isUploading = AtomicBoolean(false)
    private val isStopping = AtomicBoolean(false)
    private val lastFrameSentAtMs = AtomicLong(0L)
    private val frameSequence = AtomicLong(0L)
    private var sawSharingInCloud = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system/user")
            stopSharingAndSelf(notifyCloudEnd = true)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action == ACTION_STOP) {
            stopSharingAndSelf(notifyCloudEnd = true)
            return START_NOT_STICKY
        }

        if (action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData = intent?.let {
            IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java)
        }
        val subKey = intent?.getStringExtra(EXTRA_SUBSCRIBER_KEY).orEmpty().trim()
        val subId = intent?.getStringExtra(EXTRA_SUBSCRIBER_ID).orEmpty().trim()
        val custName = intent?.getStringExtra(EXTRA_CUSTOMER_NAME).orEmpty().trim()

        if (resultCode != Activity.RESULT_OK || resultData == null || subKey.length < 2) {
            Log.w(TAG, "Invalid MediaProjection start arguments; stopping service")
            stopSelf()
            return START_NOT_STICKY
        }

        currentSubscriberKey = subKey
        currentSubscriberId = subId.ifBlank { subKey }
        currentCustomerName = custName.ifBlank { currentSubscriberId }
        currentDeviceInfo = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(100)
        isStopping.set(false)
        sawSharingInCloud = false
        frameSequence.set(0L)
        lastFrameSentAtMs.set(0L)

        ensureNotificationChannel()
        val notification = buildOngoingNotification(currentSubscriberId)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground MediaProjection service", e)
            stopSelf()
            return START_NOT_STICKY
        }

        _isSharing.value = true
        _activeSubscriberKey.value = currentSubscriberKey

        startProjectionPipeline(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startProjectionPipeline(resultCode: Int, resultData: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            stopSharingAndSelf(notifyCloudEnd = true)
            return
        }

        val projection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed", e)
            null
        }
        if (projection == null) {
            stopSharingAndSelf(notifyCloudEnd = true)
            return
        }

        mediaProjection = projection
        val thread = HandlerThread("RocketCareScreenCapture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        // Register callback BEFORE creating VirtualDisplay (required on Android 14+)
        projection.registerCallback(projectionCallback, handler)

        val metrics = resources.displayMetrics
        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        val targetW = MAX_CAPTURE_WIDTH.coerceAtMost(rawW)
        val targetH = ((rawH.toFloat() / rawW.toFloat()) * targetW)
            .toInt()
            .coerceIn(240, MAX_CAPTURE_HEIGHT)
        val density = metrics.densityDpi.coerceAtLeast(160)

        val reader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            processAvailableImage(r, targetW, targetH)
        }, handler)

        try {
            virtualDisplay = projection.createVirtualDisplay(
                "RocketCareRemoteSupport",
                targetW,
                targetH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        } catch (e: Exception) {
            Log.e(TAG, "createVirtualDisplay failed", e)
            stopSharingAndSelf(notifyCloudEnd = true)
            return
        }

        serviceScope.launch {
            val startRes = repository.startCustomerScreenShare(
                subscriberKey = currentSubscriberKey,
                subscriberId = currentSubscriberId,
                customerName = currentCustomerName,
                deviceInfo = currentDeviceInfo
            )
            if (startRes.isFailure) {
                Log.w(TAG, "Could not register SHARING session in Firestore", startRes.exceptionOrNull())
                stopSharingAndSelf(notifyCloudEnd = false)
                return@launch
            }
            watchRemoteSessionState()
        }
    }

    private fun watchRemoteSessionState() {
        remoteSessionJob?.cancel()
        remoteSessionJob = serviceScope.launch {
            try {
                repository.observeScreenShareSession(currentSubscriberKey).collect { session ->
                    if (session == null) return@collect
                    if (session.status == "SHARING") {
                        sawSharingInCloud = true
                    } else if (sawSharingInCloud && session.status == "ENDED") {
                        Log.i(TAG, "Admin ended remote screen share session")
                        stopSharingAndSelf(notifyCloudEnd = false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Error observing remote screen share state", e)
            }
        }
    }

    private fun processAvailableImage(reader: ImageReader, targetW: Int, targetH: Int) {
        if (isStopping.get()) return
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return

        try {
            val now = System.currentTimeMillis()
            if (now - lastFrameSentAtMs.get() < FRAME_INTERVAL_MS) {
                return
            }
            if (!isUploading.compareAndSet(false, true)) {
                return
            }

            val encoded = encodeImageToBase64(image, targetW, targetH)
            if (encoded == null) {
                isUploading.set(false)
                return
            }
            lastFrameSentAtMs.set(now)
            val seq = frameSequence.incrementAndGet()
            val (base64, width, height) = encoded

            serviceScope.launch {
                try {
                    repository.publishScreenShareFrame(
                        subscriberKey = currentSubscriberKey,
                        subscriberId = currentSubscriberId,
                        customerName = currentCustomerName,
                        frameBase64 = base64,
                        frameSeq = seq,
                        frameWidth = width,
                        frameHeight = height,
                        deviceInfo = currentDeviceInfo
                    )
                } finally {
                    isUploading.set(false)
                }
            }
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun encodeImageToBase64(
        image: Image,
        targetW: Int,
        targetH: Int
    ): Triple<String, Int, Int>? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer ?: return null
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val rowPadding = (rowStride - pixelStride * image.width).coerceAtLeast(0)
        val paddedWidth = image.width + rowPadding / pixelStride

        var paddedBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null

        return try {
            paddedBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            paddedBitmap.copyPixelsFromBuffer(buffer)

            val workingBitmap = if (paddedWidth != image.width || image.height != targetH) {
                croppedBitmap = Bitmap.createBitmap(
                    paddedBitmap,
                    0,
                    0,
                    image.width.coerceAtMost(paddedBitmap.width),
                    image.height.coerceAtMost(paddedBitmap.height)
                )
                croppedBitmap
            } else {
                paddedBitmap
            }

            val finalBitmap = if (workingBitmap.width > targetW) {
                val aspectH = ((workingBitmap.height.toFloat() / workingBitmap.width.toFloat()) * targetW)
                    .toInt()
                    .coerceIn(1, MAX_CAPTURE_HEIGHT)
                scaledBitmap = Bitmap.createScaledBitmap(workingBitmap, targetW, aspectH, true)
                scaledBitmap
            } else {
                workingBitmap
            }

            val baos = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, 46, baos)
            var base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            if (base64.length > MAX_BASE64_LENGTH) {
                baos.reset()
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 28, baos)
                base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }
            if (base64.length > MAX_BASE64_LENGTH) {
                null
            } else {
                Triple(base64, finalBitmap.width, finalBitmap.height)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame compression failed", e)
            null
        } finally {
            if (scaledBitmap != null && scaledBitmap !== croppedBitmap && scaledBitmap !== paddedBitmap) {
                scaledBitmap.recycle()
            }
            if (croppedBitmap != null && croppedBitmap !== paddedBitmap) {
                croppedBitmap.recycle()
            }
            paddedBitmap?.recycle()
        }
    }

    private fun stopSharingAndSelf(notifyCloudEnd: Boolean) {
        if (!isStopping.compareAndSet(false, true)) return
        _isSharing.value = false
        _activeSubscriberKey.value = ""
        remoteSessionJob?.cancel()

        val keyToEnd = currentSubscriberKey
        val subIdToEnd = currentSubscriberId
        val nameToEnd = currentCustomerName
        val deviceToEnd = currentDeviceInfo

        releaseCaptureResources()

        if (notifyCloudEnd && keyToEnd.length >= 2) {
            serviceScope.launch {
                withTimeoutOrNull(2000L) {
                    repository.endScreenShareSession(
                        subscriberKey = keyToEnd,
                        subscriberId = subIdToEnd,
                        customerName = nameToEnd,
                        deviceInfo = deviceToEnd
                    )
                }
                stopForegroundCompat()
                stopSelf()
            }
        } else {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseCaptureResources() {
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        try {
            captureThread?.quitSafely()
        } catch (_: Exception) {
        }
        captureThread = null
        captureHandler = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Remote Support Screen Share",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when your screen is actively shared with Rocket ISP Support Admin."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildOngoingNotification(subscriberId: String): Notification {
        val openIntent = Intent(this, CustomerMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenShareService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Screen Sharing Active")
            .setContentText("Sharing screen for ID/IP $subscriberId with ISP Admin")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Stop Sharing", stopPendingIntent)
            .build()
    }

    override fun onDestroy() {
        _isSharing.value = false
        _activeSubscriberKey.value = ""
        releaseCaptureResources()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenShareService"
        private const val CHANNEL_ID = "rocket_care_screen_share"
        private const val NOTIFICATION_ID = 4401
        private const val MAX_CAPTURE_WIDTH = 360
        private const val MAX_CAPTURE_HEIGHT = 800
        private const val FRAME_INTERVAL_MS = 900L
        private const val MAX_BASE64_LENGTH = 330_000

        const val ACTION_START = "com.rocketisp.customer.action.START_SCREEN_SHARE"
        const val ACTION_STOP = "com.rocketisp.customer.action.STOP_SCREEN_SHARE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_SUBSCRIBER_KEY = "extra_subscriber_key"
        const val EXTRA_SUBSCRIBER_ID = "extra_subscriber_id"
        const val EXTRA_CUSTOMER_NAME = "extra_customer_name"

        private val _isSharing = MutableStateFlow(false)
        val isSharing: StateFlow<Boolean> = _isSharing.asStateFlow()

        private val _activeSubscriberKey = MutableStateFlow("")
        val activeSubscriberKey: StateFlow<String> = _activeSubscriberKey.asStateFlow()

        fun start(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            subscriberKey: String,
            subscriberId: String,
            customerName: String
        ) {
            val intent = Intent(context, ScreenShareService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_SUBSCRIBER_KEY, subscriberKey)
                putExtra(EXTRA_SUBSCRIBER_ID, subscriberId)
                putExtra(EXTRA_CUSTOMER_NAME, customerName)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenShareService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
