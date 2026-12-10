package com.example.webview

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

data class DownloadedFileInfo(
    val fileName: String,
    val uri: Uri,
    val mimeType: String
)

object DownloadHelper {

    fun enqueueHttpsDownload(
        context: Context,
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?
    ): Pair<Long, String>? {
        if (!UrlPolicy.isAllowedHttpsUrl(url)) return null

        val resolvedMimeType = resolveMimeType(url, mimeType)
        val fileName = sanitizeFileName(
            URLUtil.guessFileName(url, contentDisposition, resolvedMimeType)
        )

        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(fileName)
            setDescription("Downloading from Rocket ISP Manager")
            setMimeType(resolvedMimeType)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)

            val cookies = runCatching { CookieManager.getInstance()?.getCookie(url) }.getOrNull()
            if (!cookies.isNullOrBlank()) {
                addRequestHeader("Cookie", cookies)
            }
            if (userAgent.isNotBlank()) {
                addRequestHeader("User-Agent", userAgent)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            } else {
                setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
            }
        }

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return null
        val downloadId = runCatching { downloadManager.enqueue(request) }.getOrNull() ?: return null
        return downloadId to fileName
    }

    fun triggerBlobDownload(webView: WebView, blobUrl: String, mimeType: String?) {
        val escapedUrl = blobUrl.replace("\\", "\\\\").replace("'", "\\'")
        val escapedMime = (mimeType ?: "application/octet-stream")
            .replace("\\", "\\\\")
            .replace("'", "\\'")
        val js = """
            (function() {
                fetch('$escapedUrl')
                    .then(function(response) { return response.blob(); })
                    .then(function(blob) {
                        var reader = new FileReader();
                        reader.onloadend = function() {
                            if (window.RocketBlobBridge && reader.result) {
                                window.RocketBlobBridge.saveBase64File(
                                    reader.result,
                                    blob.type || '$escapedMime'
                                );
                            }
                        };
                        reader.readAsDataURL(blob);
                    })
                    .catch(function() {
                        if (window.RocketBlobBridge) {
                            window.RocketBlobBridge.onBlobError();
                        }
                    });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    fun saveBase64ToDownloads(
        context: Context,
        dataUri: String,
        fallbackMimeType: String
    ): DownloadedFileInfo? {
        val commaIndex = dataUri.indexOf(',')
        if (commaIndex <= 0) return null

        val header = dataUri.substring(0, commaIndex)
        val base64Payload = dataUri.substring(commaIndex + 1)
        val mimeType = header
            .substringAfter("data:", "")
            .substringBefore(";", fallbackMimeType)
            .ifBlank { fallbackMimeType }

        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
        val fileName = "RocketISP_${System.currentTimeMillis()}.$extension"
        val bytes = Base64.decode(base64Payload, Base64.DEFAULT)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            DownloadedFileInfo(fileName, uri, mimeType)
        } else {
            val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val outFile = File(downloadsDir, fileName)
            outFile.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            DownloadedFileInfo(fileName, uri, mimeType)
        }
    }

    fun openFileIntent(context: Context, uri: Uri, mimeType: String): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun queryCompletedDownload(context: Context, downloadId: Long): DownloadedFileInfo? {
        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return null
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val status = if (statusIndex >= 0) cursor.getInt(statusIndex) else -1
                if (status != DownloadManager.STATUS_SUCCESSFUL) return null

                val titleIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val mimeIndex = cursor.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)

                val fileName = if (titleIndex >= 0) cursor.getString(titleIndex) else "document"
                val mimeType = if (mimeIndex >= 0) {
                    cursor.getString(mimeIndex) ?: "application/octet-stream"
                } else {
                    "application/octet-stream"
                }

                val contentUri = downloadManager.getUriForDownloadedFile(downloadId)
                    ?: run {
                        val localUriStr = if (uriIndex >= 0) cursor.getString(uriIndex) else null
                        val filePath = localUriStr?.let { Uri.parse(it).path }
                        if (filePath != null) {
                            FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                File(filePath)
                            )
                        } else null
                    } ?: return null

                return DownloadedFileInfo(fileName, contentUri, mimeType)
            }
        }
        return null
    }

    fun registerDownloadReceiver(
        context: Context,
        onComplete: (Long) -> Unit
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
                    val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                    if (id != -1L) {
                        onComplete(id)
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
        return receiver
    }

    private fun resolveMimeType(url: String, providedMimeType: String?): String {
        if (!providedMimeType.isNullOrBlank() && providedMimeType != "application/octet-stream") {
            return providedMimeType
        }
        val extension = MimeTypeMap.getFileExtensionFromUrl(url)
        return if (!extension.isNullOrBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
                ?: providedMimeType
                ?: "application/octet-stream"
        } else {
            providedMimeType ?: "application/octet-stream"
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "rocket_isp_download" }
    }
}

class BlobDownloadBridge(
    private val context: Context,
    private val onSaved: (DownloadedFileInfo) -> Unit,
    private val onError: () -> Unit
) {
    @JavascriptInterface
    fun saveBase64File(dataUri: String, mimeType: String) {
        val saved = runCatching {
            DownloadHelper.saveBase64ToDownloads(context, dataUri, mimeType)
        }.getOrNull()
        if (saved != null) {
            onSaved(saved)
        } else {
            onError()
        }
    }

    @JavascriptInterface
    fun onBlobError() {
        onError()
    }
}
