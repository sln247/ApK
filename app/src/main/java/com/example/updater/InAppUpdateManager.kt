package com.example.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import org.json.JSONObject
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

object InAppUpdateManager {
    private const val TAG = "InAppUpdater"

    fun isEffectiveMandatory(release: AppReleaseInfo?, currentVersionCode: Int): Boolean {
        if (release == null) return false
        return release.isMandatory ||
            (release.minSupportedVersionCode > 0 && currentVersionCode < release.minSupportedVersionCode)
    }

    fun shouldPromptUpdate(
        release: AppReleaseInfo?,
        currentVersionCode: Int,
        dismissedVersionCode: Int,
        expectedPackageName: String = ""
    ): Boolean {
        if (release == null || release.versionCode <= currentVersionCode) return false
        if (release.releaseStatus.equals("DISABLED", ignoreCase = true)) return false
        if (expectedPackageName.isNotBlank() &&
            release.packageName.isNotBlank() &&
            !release.packageName.equals(expectedPackageName, ignoreCase = true)
        ) {
            return false
        }
        return isEffectiveMandatory(release, currentVersionCode) || release.versionCode != dismissedVersionCode
    }

    fun hasVersionNameRegression(
        release: AppReleaseInfo?,
        currentVersionName: String
    ): Boolean {
        if (release == null || release.isRollback) return false
        val candidateName = release.versionName.trim()
        val installedName = currentVersionName.trim()
        if (candidateName.isEmpty() || installedName.isEmpty()) return false
        return GitHubReleaseUpdater.compareSemanticVersions(candidateName, installedName) < 0
    }

    fun parseCentralUpdateJson(rawJson: String, expectedAppId: String): AppReleaseInfo? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (!root.optBoolean("ok", true)) return null
        if (!root.optBoolean("available", true)) return null
        val relObj = root.optJSONObject("release") ?: return null
        val versionCode = relObj.optInt("versionCode", 0)
        if (versionCode <= 0) return null
        val status = relObj.optString("releaseStatus").trim().ifBlank { "ACTIVE" }
        if (status.equals("DISABLED", ignoreCase = true)) return null
        val rbObj = relObj.optJSONObject("rollbackInfo")
        return AppReleaseInfo(
            appId = relObj.optString("appId").trim().ifBlank { expectedAppId },
            appName = relObj.optString("appName").trim(),
            packageName = relObj.optString("packageName").trim(),
            versionCode = versionCode,
            versionName = relObj.optString("versionName").trim(),
            releaseTag = relObj.optString("releaseTag").trim(),
            releaseNotes = relObj.optString("releaseNotes").trim(),
            deliveryMode = relObj.optString("deliveryMode").trim()
                .ifBlank { AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS },
            packageBundleId = relObj.optString("packageBundleId").trim(),
            chunkCount = relObj.optInt("chunkCount", 0),
            apkSizeBytes = relObj.optLong("apkSizeBytes", 0L),
            apkSha256 = relObj.optString("apkSha256").trim().lowercase(Locale.US),
            signingCertSha256 = relObj.optString("signingCertSha256").trim().lowercase(Locale.US),
            apkDownloadUrl = relObj.optString("apkDownloadUrl").trim(),
            isMandatory = relObj.optBoolean("mandatory", false),
            minSupportedVersionCode = relObj.optInt("minSupportedVersionCode", 0),
            releaseStatus = status,
            releaseDateMs = relObj.optLong("releaseDateMs", 0L),
            isRollback = rbObj?.optBoolean("isRollback", false) ?: false,
            rollbackFromVersionCode = rbObj?.optInt("rollbackFromVersionCode", 0) ?: 0
        )
    }

    suspend fun fetchFromCentralUpdateServer(
        baseUrl: String,
        appId: String
    ): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        try {
            val cleanBase = baseUrl.trim().trimEnd('/')
            if (cleanBase.isBlank()) return@withContext Result.success(null)
            require(cleanBase.startsWith("https://", ignoreCase = true)) {
                "Central Update Server URL must use HTTPS."
            }
            val conn = (URL("$cleanBase/v1/updates/$appId").openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                require(code in 200..299) { "Update server returned HTTP $code." }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                Result.success(parseCentralUpdateJson(body, appId))
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun observeAppRelease(
        db: FirebaseFirestore?,
        appId: String
    ): Flow<AppReleaseInfo?> {
        if (db == null) return flowOf(null)
        return db.collection(AppUpdateConstants.APP_RELEASES_COLLECTION)
            .document(appId)
            .snapshots()
            .map { snapshot -> AppReleaseInfo.fromSnapshot(snapshot) }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Release observer failed for $appId: ${error.message}")
                emit(null)
            }
    }

    fun observeAllReleases(db: FirebaseFirestore?): Flow<List<AppReleaseInfo>> {
        if (db == null) return flowOf(emptyList())
        return db.collection(AppUpdateConstants.APP_RELEASES_COLLECTION)
            .snapshots()
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc -> AppReleaseInfo.fromSnapshot(doc) }
                    .sortedBy { it.appId }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "All-releases observer failed: ${error.message}")
                emit(emptyList())
            }
    }

    suspend fun fetchLatestReleaseOnce(
        db: FirebaseFirestore?,
        appId: String
    ): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        if (db == null) return@withContext Result.success(null)
        try {
            val docRef = db.collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val snap = withTimeout(15_000L) {
                runCatching { docRef.get(Source.SERVER).await() }
                    .getOrElse { docRef.get().await() }
            }
            Result.success(AppReleaseInfo.fromSnapshot(snap))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> {
        return try {
            require(apkFile.exists() && apkFile.length() > 0L) {
                "Downloaded update package not found."
            }
            val authority = "${context.packageName}.fileprovider"
            val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadUpdateToCache(
        context: Context,
        db: FirebaseFirestore?,
        release: AppReleaseInfo,
        onStateChange: (InAppUpdateDownloadState) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val updatesDir = File(context.cacheDir, "updates").apply {
                mkdirs()
                listFiles()?.forEach { old ->
                    if (old.isFile) old.delete()
                }
            }
            val partFile = File(updatesDir, "${release.appId}_v${release.versionCode}.apk.part")
            val finalFile = File(updatesDir, "${release.appId}_v${release.versionCode}.apk")
            if (partFile.exists()) partFile.delete()
            if (finalFile.exists()) finalFile.delete()

            val computedSha256 = when (release.deliveryMode) {
                AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS -> {
                    val firestore = db
                        ?: throw IllegalStateException("Cloud database unavailable for chunked update download.")
                    downloadFromFirestoreChunks(
                        db = firestore,
                        release = release,
                        outFile = partFile,
                        onProgress = onStateChange
                    )
                }
                AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS -> downloadDirectHttps(
                    urlString = release.apkDownloadUrl,
                    expectedTotalBytes = release.apkSizeBytes,
                    outFile = partFile,
                    onProgress = onStateChange
                )
                else -> throw IllegalStateException("Unsupported delivery mode: ${release.deliveryMode}")
            }

            onStateChange(InAppUpdateDownloadState.Verifying)
            val expectedSha = release.apkSha256.trim().lowercase(Locale.US)
            if (expectedSha.isNotEmpty() && !computedSha256.equals(expectedSha, ignoreCase = true)) {
                partFile.delete()
                throw IllegalStateException("Package integrity check failed (SHA-256 mismatch). Please retry.")
            }

            verifyDownloadedApkPackageAndSignature(
                context = context,
                apkFile = partFile,
                expectedPackageName = release.packageName.ifBlank { context.packageName },
                expectedCertSha256 = release.signingCertSha256
            ).getOrElse { err ->
                partFile.delete()
                throw err
            }

            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            Result.success(finalFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "In-app update download failed", e)
            Result.failure(e)
        }
    }

    private suspend fun downloadFromFirestoreChunks(
        db: FirebaseFirestore,
        release: AppReleaseInfo,
        outFile: File,
        onProgress: (InAppUpdateDownloadState) -> Unit
    ): String {
        val totalChunks = release.chunkCount
        require(totalChunks > 0 && release.packageBundleId.isNotBlank()) {
            "Cloud package chunks are missing for this release."
        }
        val chunksCol = db.collection(AppUpdateConstants.APP_RELEASES_COLLECTION)
            .document(release.appId)
            .collection("packages")
            .document(release.packageBundleId)
            .collection("chunks")

        val digest = MessageDigest.getInstance("SHA-256")
        var totalRead = 0L
        val declaredTotal = release.apkSizeBytes.coerceAtLeast(1L)
        val windowSize = 3

        BufferedOutputStream(FileOutputStream(outFile)).use { output ->
            var startIdx = 0
            while (startIdx < totalChunks) {
                val endExclusive = minOf(totalChunks, startIdx + windowSize)
                val windowDecoded: List<ByteArray> = coroutineScope {
                    (startIdx until endExclusive).map { idx ->
                        async {
                            fetchAndDecodeChunkWithRetry(chunksCol, idx, totalChunks)
                        }
                    }.awaitAll()
                }
                for (offsetIdx in windowDecoded.indices) {
                    val decoded = windowDecoded[offsetIdx]
                    val currentIndex = startIdx + offsetIdx
                    output.write(decoded)
                    digest.update(decoded)
                    totalRead += decoded.size
                    val fraction = ((currentIndex + 1).toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f)
                    onProgress(
                        InAppUpdateDownloadState.Downloading(
                            progress = fraction,
                            bytesDownloaded = totalRead,
                            totalBytes = maxOf(declaredTotal, totalRead),
                            stageLabel = "Downloading package part ${currentIndex + 1} of $totalChunks"
                        )
                    )
                }
                startIdx = endExclusive
            }
            output.flush()
        }

        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fetchAndDecodeChunkWithRetry(
        chunksCol: com.google.firebase.firestore.CollectionReference,
        index: Int,
        totalChunks: Int
    ): ByteArray {
        val docId = formatChunkDocId(index)
        var lastError: Exception? = null
        for (attempt in 0 until 3) {
            try {
                val snap = withTimeout(45_000L) {
                    runCatching { chunksCol.document(docId).get(Source.SERVER).await() }
                        .getOrElse { chunksCol.document(docId).get().await() }
                }
                val base64 = snap.getString("dataBase64")
                    ?: throw IllegalStateException("Missing package segment ${index + 1}/$totalChunks.")
                return Base64.decode(base64, Base64.DEFAULT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) delay(900L * (attempt + 1))
            }
        }
        throw IllegalStateException(
            "Failed to download segment ${index + 1}/$totalChunks: ${lastError?.message ?: "network timeout"}",
            lastError
        )
    }

    private fun downloadDirectHttps(
        urlString: String,
        expectedTotalBytes: Long,
        outFile: File,
        onProgress: (InAppUpdateDownloadState) -> Unit
    ): String {
        var currentUrl = urlString.trim()
        var redirectCount = 0
        while (true) {
            require(currentUrl.startsWith("https://", ignoreCase = true)) {
                "Only secure HTTPS update streams are permitted."
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "RocketISP-Updater/1.2")
                setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location").orEmpty().trim()
                    require(location.startsWith("https://", ignoreCase = true)) {
                        "Blocked redirect to non-HTTPS update URL."
                    }
                    require(redirectCount < 6) { "Too many HTTPS redirects while downloading update." }
                    currentUrl = location
                    redirectCount += 1
                    continue
                }
                require(code in 200..299) { "Update server returned HTTP $code." }
                val redirectedUrl = conn.url?.toString().orEmpty()
                require(redirectedUrl.isBlank() || redirectedUrl.startsWith("https://", ignoreCase = true)) {
                    "Blocked redirect to non-HTTPS update URL."
                }
                val serverLen = conn.contentLengthLong.takeIf { it > 0L } ?: expectedTotalBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)

                BufferedInputStream(conn.inputStream).use { input ->
                    BufferedOutputStream(FileOutputStream(outFile)).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val progress = if (serverLen > 0L) {
                                (downloaded.toFloat() / serverLen.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            onProgress(
                                InAppUpdateDownloadState.Downloading(
                                    progress = progress,
                                    bytesDownloaded = downloaded,
                                    totalBytes = serverLen,
                                    stageLabel = "Downloading in-app update"
                                )
                            )
                        }
                        output.flush()
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun inspectApkUri(context: Context, uri: Uri): Result<ApkFileInspection> = withContext(Dispatchers.IO) {
        try {
            val tempDir = File(context.cacheDir, "inspect").apply { mkdirs() }
            val tempFile = File(tempDir, "staged_upload.apk")
            if (tempFile.exists()) tempFile.delete()

            val displayName = queryDisplayName(context, uri) ?: "update.apk"
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val buffer = ByteArray(16 * 1024)

            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open selected APK file.")
            input.use { stream ->
                BufferedOutputStream(FileOutputStream(tempFile)).use { output ->
                    while (true) {
                        val read = stream.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    output.flush()
                }
            }

            require(totalBytes in 1024L..AppUpdateConstants.MAX_APK_BYTES) {
                "APK size (${formatBytes(totalBytes)}) must be between 1 KB and 100 MB."
            }

            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            val pkgInfo = getPackageArchiveInfoCompat(context.packageManager, tempFile.absolutePath)
                ?: throw IllegalStateException("Selected file is not a valid Android APK package.")

            val pkgName = pkgInfo.packageName.orEmpty()
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val vName = pkgInfo.versionName.orEmpty().ifBlank { vCode.toString() }
            val suggestedAppId = when {
                pkgName == "com.rocketisp.customer" -> AppUpdateConstants.APP_ID_CARE
                pkgName == "com.rocketisp.manager" -> AppUpdateConstants.APP_ID_MANAGER
                displayName.contains("care", ignoreCase = true) -> AppUpdateConstants.APP_ID_CARE
                else -> AppUpdateConstants.APP_ID_MANAGER
            }

            Result.success(
                ApkFileInspection(
                    displayFileName = displayName,
                    packageName = pkgName,
                    versionCode = vCode,
                    versionName = vName,
                    sizeBytes = totalBytes,
                    sha256Hex = shaHex,
                    suggestedAppId = suggestedAppId
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun extractSigningCertSha256FromPackageInfo(pkgInfo: PackageInfo?): Set<String> {
        if (pkgInfo == null) return emptySet()
        val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo
            if (signingInfo != null) {
                val arr = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                arr?.toList().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.toList().orEmpty()
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures?.toList().orEmpty()
        }
        return signatures.map { sig -> computeSha256Hex(sig.toByteArray()).lowercase(Locale.US) }.toSet()
    }

    fun getInstalledSigningCertSha256(context: Context): Set<String> {
        return runCatching {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
            extractSigningCertSha256FromPackageInfo(pkgInfo)
        }.getOrDefault(emptySet())
    }

    fun verifyDownloadedApkPackageAndSignature(
        context: Context,
        apkFile: File,
        expectedPackageName: String,
        expectedCertSha256: String = ""
    ): Result<Unit> {
        return try {
            require(apkFile.exists() && apkFile.length() > 0L) {
                "Downloaded APK file is empty or missing."
            }
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES.toLong()
            } else {
                PackageManager.GET_SIGNATURES.toLong()
            }
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags.toInt())
            } ?: throw IllegalStateException("Downloaded APK is corrupt or unreadable.")

            val pkgName = pkgInfo.packageName.orEmpty()
            require(pkgName == expectedPackageName) {
                "Package ID mismatch ($pkgName != $expectedPackageName). Installation blocked."
            }

            val apkCerts = extractSigningCertSha256FromPackageInfo(pkgInfo)
            require(apkCerts.isNotEmpty()) {
                "APK has no valid signing certificate. Installation blocked."
            }
            val cleanExpectedCert = expectedCertSha256.replace(":", "").trim().lowercase(Locale.US)
            if (cleanExpectedCert.length == 64) {
                require(cleanExpectedCert in apkCerts) {
                    "APK signing certificate does not match trusted release fingerprint."
                }
            }
            val installedCerts = getInstalledSigningCertSha256(context)
            if (installedCerts.isNotEmpty()) {
                require(apkCerts.any { it in installedCerts }) {
                    "APK signing key differs from installed app certificate. Installation blocked to protect app data."
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Suppress("DEPRECATION")
    private fun getPackageArchiveInfoCompat(pm: PackageManager, path: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getPackageArchiveInfo(path, 0)
        }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    fun getStagedUploadApkFile(context: Context): File =
        File(File(context.cacheDir, "inspect"), "staged_upload.apk")

    fun splitBytesIntoBase64Chunks(
        bytes: ByteArray,
        chunkSize: Int = AppUpdateConstants.CHUNK_RAW_BYTES
    ): List<String> {
        require(chunkSize > 0) { "Chunk size must be positive" }
        if (bytes.isEmpty()) return emptyList()
        val chunks = ArrayList<String>((bytes.size + chunkSize - 1) / chunkSize)
        var offset = 0
        while (offset < bytes.size) {
            val len = minOf(chunkSize, bytes.size - offset)
            chunks += Base64.encodeToString(bytes, offset, len, Base64.NO_WRAP)
            offset += len
        }
        return chunks
    }

    fun assembleChunksToFile(
        chunksBase64: List<String>,
        outFile: File,
        expectedSha256: String = ""
    ): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedOutputStream(FileOutputStream(outFile)).use { output ->
            chunksBase64.forEach { encoded ->
                val decoded = Base64.decode(encoded, Base64.DEFAULT)
                output.write(decoded)
                digest.update(decoded)
            }
            output.flush()
        }
        val computed = digest.digest().joinToString("") { "%02x".format(it) }
        val expected = expectedSha256.trim().lowercase(Locale.US)
        return expected.isEmpty() || computed.equals(expected, ignoreCase = true)
    }

    fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun formatChunkDocId(index: Int): String =
        "chunk_${index.toString().padStart(4, '0')}"

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }
}
