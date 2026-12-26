package com.example.updater

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class GitHubReleaseSnapshot(
    val repo: String,
    val tagName: String,
    val releaseTitle: String,
    val publishedAt: String,
    val managerRelease: AppReleaseInfo?,
    val careRelease: AppReleaseInfo?
)

internal data class GitHubHttpResponse(
    val code: Int,
    val body: String,
    val linkHeader: String = ""
)

object GitHubReleaseUpdater {
    private const val PREFS_NAME = "rocket_github_updater"
    private const val KEY_GITHUB_REPO = "github_releases_repo"
    private const val USER_AGENT = "RocketISP-Manager-Updater/1.3"
    private const val RELEASES_PER_PAGE = 100
    private const val MAX_RELEASE_PAGES = 5

    fun normalizeGitHubRepo(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
        if (s.startsWith("gh:", ignoreCase = true)) {
            s = s.substring(3).trim()
        }
        s = s.removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
        if (s.startsWith("github.com/", ignoreCase = true)) {
            s = s.substring("github.com/".length)
        }
        if (s.startsWith("api.github.com/repos/", ignoreCase = true)) {
            s = s.substring("api.github.com/repos/".length)
        }
        s = s.trim('/')
        val parts = s.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0].trim()
        val repo = parts[1].trim().removeSuffix(".git")
        if (owner.isEmpty() || repo.isEmpty()) return null
        val candidate = "$owner/$repo"
        val validRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        return candidate.takeIf { validRegex.matches(it) }
    }

    fun encodeGitHubBundleId(repo: String): String {
        val normalized = normalizeGitHubRepo(repo) ?: repo.trim()
        return "gh:$normalized".take(64)
    }

    fun extractGitHubRepoFromRelease(release: AppReleaseInfo?): String? {
        if (release == null) return null
        val bundleId = release.packageBundleId.trim()
        if (bundleId.startsWith("gh:", ignoreCase = true)) {
            normalizeGitHubRepo(bundleId.substring(3))?.let { return it }
        }
        val url = release.apkDownloadUrl.trim()
        if (url.contains("github.com/", ignoreCase = true)) {
            normalizeGitHubRepo(url)?.let { return it }
        }
        return null
    }

    fun getSavedGitHubRepo(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalizeGitHubRepo(prefs.getString(KEY_GITHUB_REPO, null))
    }

    fun saveGitHubRepo(context: Context, rawRepo: String): String? {
        val normalized = normalizeGitHubRepo(rawRepo) ?: return null
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GITHUB_REPO, normalized)
            .apply()
        return normalized
    }

    fun clearSavedGitHubRepo(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_GITHUB_REPO)
            .apply()
    }

    fun resolveEffectiveGitHubRepo(
        context: Context,
        builtInRepo: String,
        vararg releases: AppReleaseInfo?
    ): String? {
        releases.forEach { release ->
            val fromRelease = extractGitHubRepoFromRelease(release)
            if (fromRelease != null) {
                saveGitHubRepo(context, fromRelease)
                return fromRelease
            }
        }
        getSavedGitHubRepo(context)?.let { return it }
        return normalizeGitHubRepo(builtInRepo)
    }

    fun pickBestRelease(
        primary: AppReleaseInfo?,
        secondary: AppReleaseInfo?
    ): AppReleaseInfo? {
        if (primary == null) return secondary
        if (secondary == null) return primary
        return when {
            primary.versionCode > secondary.versionCode -> primary
            secondary.versionCode > primary.versionCode -> secondary
            compareSemanticVersions(primary.versionName, secondary.versionName) > 0 -> primary
            compareSemanticVersions(secondary.versionName, primary.versionName) > 0 -> secondary
            primary.apkSha256.isNotBlank() && secondary.apkSha256.isBlank() -> primary
            secondary.apkSha256.isNotBlank() && primary.apkSha256.isBlank() -> secondary
            primary.deliveryMode == AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS -> primary
            else -> secondary
        }
    }

    fun isUpdateAvailable(
        candidate: AppReleaseInfo?,
        currentVersionCode: Int,
        currentVersionName: String,
        expectedPackageName: String = ""
    ): Boolean {
        if (candidate == null) return false
        if (candidate.releaseStatus.equals("DISABLED", ignoreCase = true)) return false
        if (expectedPackageName.isNotBlank() &&
            candidate.packageName.isNotBlank() &&
            !candidate.packageName.equals(expectedPackageName, ignoreCase = true)
        ) {
            return false
        }
        return when {
            candidate.versionCode > currentVersionCode -> true
            candidate.versionCode < currentVersionCode -> false
            else -> compareSemanticVersions(candidate.versionName, currentVersionName) > 0
        }
    }

    internal fun resolveVersionCheckUiState(
        effectiveRepo: String,
        currentVersionCode: Int,
        currentVersionName: String,
        expectedPackageName: String,
        centralResult: Result<AppReleaseInfo?>,
        firestoreResult: Result<AppReleaseInfo?>?,
        githubResult: Result<GitHubReleaseSnapshot>?,
        initialKnownRelease: AppReleaseInfo?
    ): VersionCheckUiState {
        val centralRel = centralResult.getOrNull()
        val fsRel = firestoreResult?.getOrNull()
        val ghSnap = githubResult?.getOrNull()
        val ghRel = ghSnap?.managerRelease

        val bestRelease = pickBestRelease(
            centralRel,
            pickBestRelease(ghRel, fsRel ?: initialKnownRelease)
        )
        val isActiveDownloadableUpdate = isUpdateAvailable(
            candidate = bestRelease,
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName,
            expectedPackageName = expectedPackageName
        )

        if (bestRelease == null && githubResult == null && effectiveRepo.isBlank()) {
            return VersionCheckUiState.Error(
                repo = "",
                message = "No GitHub repository is configured in project settings (GITHUB_RELEASES_REPO). Enter owner/repo below to check releases."
            )
        }

        // Never report "You're Up to Date" when GitHub API failed unless another authoritative
        // source already verified a newer downloadable update.
        // A successful central registry/Firestore release record is authoritative even
        // when GitHub's public API is rate-limited (HTTP 403). Do not block the
        // Version Check screen for an already-installed release in that case.
        val hasAuthoritativeRelease = centralRel != null || fsRel != null
        if (!isActiveDownloadableUpdate && githubResult?.isFailure == true && !hasAuthoritativeRelease) {
            return VersionCheckUiState.Error(
                repo = effectiveRepo,
                message = githubResult.exceptionOrNull()?.message
                    ?: "Unable to fetch latest release from GitHub."
            )
        }

        val allSourcesFailed = githubResult == null &&
            centralResult.isFailure &&
            (firestoreResult == null || firestoreResult.isFailure)
        if (!isActiveDownloadableUpdate && allSourcesFailed) {
            return VersionCheckUiState.Error(
                repo = effectiveRepo,
                message = centralResult.exceptionOrNull()?.message
                    ?: firestoreResult?.exceptionOrNull()?.message
                    ?: "Unable to reach release servers."
            )
        }

        val resolvedTag = bestRelease?.releaseTag?.takeIf { it.isNotBlank() }
            ?: ghSnap?.tagName?.takeIf { it.isNotBlank() }
            ?: bestRelease?.versionName?.takeIf { it.isNotBlank() }?.let { "v$it" }
            .orEmpty()

        val isTagNewerWithoutApk = !isActiveDownloadableUpdate &&
            ghSnap?.tagName?.isNotBlank() == true &&
            !ghSnap.tagName.startsWith("care-", ignoreCase = true) &&
            compareSemanticVersions(
                extractVersionNameFromTag(ghSnap.tagName),
                currentVersionName
            ) > 0

        if (!isActiveDownloadableUpdate && !isTagNewerWithoutApk && bestRelease == null) {
            return VersionCheckUiState.Error(
                repo = effectiveRepo,
                message = "No published Rocket ISP Manager release with a valid APK and manifest was found on github.com/$effectiveRepo."
            )
        }

        val displayTag = if (isTagNewerWithoutApk && ghSnap != null) ghSnap.tagName else resolvedTag
        val sourceLabel = when {
            bestRelease != null && bestRelease === ghRel -> "GitHub Releases ($effectiveRepo)"
            bestRelease != null && bestRelease === centralRel -> "Central Cloud Update Server"
            bestRelease != null -> "Cloud Release Registry"
            else -> "GitHub Releases ($effectiveRepo)"
        }

        return VersionCheckUiState.Loaded(
            VersionCheckSummary(
                configuredRepo = effectiveRepo,
                latestReleaseTag = displayTag,
                releaseTitle = ghSnap?.releaseTitle.orEmpty().ifBlank { bestRelease?.appName.orEmpty() },
                publishedAt = ghSnap?.publishedAt.orEmpty(),
                candidateRelease = bestRelease,
                isUpdateAvailable = isActiveDownloadableUpdate,
                isTagNewerWithoutApk = isTagNewerWithoutApk,
                sourceLabel = sourceLabel
            )
        )
    }

    internal fun parseNextLinkUrl(linkHeader: String?): String? {
        if (linkHeader.isNullOrBlank()) return null
        val parts = linkHeader.split(',')
        for (part in parts) {
            val segments = part.split(';').map { it.trim() }
            if (segments.size < 2) continue
            val isNext = segments.drop(1).any {
                it.equals("""rel="next"""", ignoreCase = true) ||
                    it.equals("rel=next", ignoreCase = true)
            }
            if (!isNext) continue
            val rawUrl = segments[0].removePrefix("<").removeSuffix(">").trim()
            if (rawUrl.startsWith("https://api.github.com/", ignoreCase = true)) {
                return rawUrl
            }
        }
        return null
    }

    suspend fun fetchLatestReleaseForApp(
        repo: String,
        appId: String,
        currentVersionCode: Int,
        currentVersionName: String
    ): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        try {
            val snapshot = fetchLatestGitHubSnapshot(
                repo = repo,
                currentCareCode = currentVersionCode,
                currentCareName = currentVersionName,
                currentManagerCode = currentVersionCode,
                currentManagerName = currentVersionName,
                targetAppId = appId
            ).getOrThrow()
            val match = if (appId == AppUpdateConstants.APP_ID_CARE) {
                snapshot.careRelease
            } else {
                snapshot.managerRelease
            }
            Result.success(match)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchLatestGitHubSnapshot(
        repo: String,
        currentCareCode: Int = 0,
        currentCareName: String = "1.0",
        currentManagerCode: Int = 0,
        currentManagerName: String = "1.0",
        targetAppId: String? = null
    ): Result<GitHubReleaseSnapshot> = withContext(Dispatchers.IO) {
        fetchLatestGitHubSnapshotWithFetcher(
            repo = repo,
            currentCareCode = currentCareCode,
            currentCareName = currentCareName,
            currentManagerCode = currentManagerCode,
            currentManagerName = currentManagerName,
            targetAppId = targetAppId,
            fetcher = { url, acceptHeader ->
                fetchHttpsResponse(url, acceptHeader)
            }
        )
    }

    internal suspend fun fetchLatestGitHubSnapshotWithFetcher(
        repo: String,
        currentCareCode: Int = 0,
        currentCareName: String = "1.0",
        currentManagerCode: Int = 0,
        currentManagerName: String = "1.0",
        targetAppId: String? = null,
        fetcher: suspend (url: String, acceptHeader: String) -> GitHubHttpResponse
    ): Result<GitHubReleaseSnapshot> {
        return try {
            val normalizedRepo = normalizeGitHubRepo(repo)
                ?: throw IllegalArgumentException("Enter a valid GitHub repo (e.g. username/rocket-isp).")
            val checkManager = targetAppId == null || targetAppId == AppUpdateConstants.APP_ID_MANAGER
            val checkCare = targetAppId == null || targetAppId == AppUpdateConstants.APP_ID_CARE

            val candidateObjects = mutableListOf<JSONObject>()
            val seenTags = mutableSetOf<String>()
            var nextUrl: String? = "https://api.github.com/repos/$normalizedRepo/releases?per_page=$RELEASES_PER_PAGE"
            var pageCount = 0

            while (nextUrl != null && pageCount < MAX_RELEASE_PAGES) {
                val pageResp = withTimeout(18_000L) {
                    fetcher(nextUrl!!, "application/vnd.github+json")
                }
                pageCount += 1
                val parsedArray = runCatching { org.json.JSONArray(pageResp.body) }.getOrNull()
                    ?: throw IllegalStateException("GitHub API returned an invalid releases list response.")
                for (i in 0 until parsedArray.length()) {
                    val obj = parsedArray.optJSONObject(i) ?: continue
                    val t = obj.optString("tag_name").trim()
                    if (t.isNotEmpty() && seenTags.add(t.lowercase(Locale.US))) {
                        candidateObjects += obj
                    }
                }
                nextUrl = parseNextLinkUrl(pageResp.linkHeader)
            }

            var manager: AppReleaseInfo? = null
            var managerMetaTag = ""
            var managerMetaTitle = ""
            var managerMetaPublishedAt = ""
            var latestManagerCandidateTag = ""
            var latestManagerCandidateTitle = ""
            var latestManagerCandidatePublishedAt = ""
            var latestManagerCandidateVersion = ""
            var managerManifestError: Pair<String, Throwable>? = null

            var care: AppReleaseInfo? = null
            var careMetaTag = ""
            var careMetaTitle = ""
            var careMetaPublishedAt = ""
            var careManifestError: Pair<String, Throwable>? = null

            val manifestCache = mutableMapOf<String, Result<String>>()

            suspend fun loadManifest(url: String): Result<String> {
                return manifestCache.getOrPut(url) {
                    try {
                        val resp = withTimeout(12_000L) {
                            fetcher(url, "application/json")
                        }
                        Result.success(resp.body)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }

            for (obj in candidateObjects) {
                if (obj.optBoolean("draft", false)) continue
                if (obj.optBoolean("prerelease", false)) continue
                val tag = obj.optString("tag_name").trim()
                val title = obj.optString("name").trim().ifBlank { tag }
                val publishedAt = obj.optString("published_at").trim()
                val releaseJson = obj.toString()

                if (checkManager && !tag.startsWith("care-", ignoreCase = true)) {
                    if (tag.startsWith("manager-", ignoreCase = true)) {
                        val candidateSemver = extractVersionNameFromTag(tag)
                        if (latestManagerCandidateTag.isBlank() ||
                            compareSemanticVersions(candidateSemver, latestManagerCandidateVersion) > 0
                        ) {
                            latestManagerCandidateTag = tag
                            latestManagerCandidateTitle = title
                            latestManagerCandidatePublishedAt = publishedAt
                            latestManagerCandidateVersion = candidateSemver
                        }
                    }

                    val mgrManifestUrl = findManifestAssetUrl(releaseJson, AppUpdateConstants.APP_ID_MANAGER)
                    val mgrManifestJson: String? = if (mgrManifestUrl != null) {
                        val fetched = loadManifest(mgrManifestUrl)
                        if (fetched.isFailure) {
                            val err = fetched.exceptionOrNull()
                                ?: IllegalStateException("Failed to fetch manifest for $tag.")
                            val errTagVer = extractVersionNameFromTag(tag)
                            val curErrVer = managerManifestError?.first?.let { extractVersionNameFromTag(it) }.orEmpty()
                            if (managerManifestError == null || compareSemanticVersions(errTagVer, curErrVer) > 0) {
                                managerManifestError = tag to err
                            }
                            continue
                        }
                        fetched.getOrThrow()
                    } else {
                        null
                    }
                    val parsedMgr = parseGitHubReleaseJson(
                        releaseJson = releaseJson,
                        manifestJson = mgrManifestJson,
                        repo = normalizedRepo,
                        appId = AppUpdateConstants.APP_ID_MANAGER,
                        currentVersionCode = currentManagerCode,
                        currentVersionName = currentManagerName
                    )
                    if (parsedMgr != null) {
                        val chosen = pickBestRelease(manager, parsedMgr)
                        if (chosen === parsedMgr) {
                            manager = parsedMgr
                            managerMetaTag = tag
                            managerMetaTitle = title
                            managerMetaPublishedAt = publishedAt
                        }
                    }
                }

                if (checkCare && !tag.startsWith("manager-", ignoreCase = true)) {
                    val careManifestUrl = findManifestAssetUrl(releaseJson, AppUpdateConstants.APP_ID_CARE)
                    val careManifestJson: String? = if (careManifestUrl != null) {
                        val fetched = loadManifest(careManifestUrl)
                        if (fetched.isFailure) {
                            val err = fetched.exceptionOrNull()
                                ?: IllegalStateException("Failed to fetch manifest for $tag.")
                            val errTagVer = extractVersionNameFromTag(tag)
                            val curErrVer = careManifestError?.first?.let { extractVersionNameFromTag(it) }.orEmpty()
                            if (careManifestError == null || compareSemanticVersions(errTagVer, curErrVer) > 0) {
                                careManifestError = tag to err
                            }
                            continue
                        }
                        fetched.getOrThrow()
                    } else {
                        null
                    }
                    val parsedCare = parseGitHubReleaseJson(
                        releaseJson = releaseJson,
                        manifestJson = careManifestJson,
                        repo = normalizedRepo,
                        appId = AppUpdateConstants.APP_ID_CARE,
                        currentVersionCode = currentCareCode,
                        currentVersionName = currentCareName
                    )
                    if (parsedCare != null) {
                        val chosen = pickBestRelease(care, parsedCare)
                        if (chosen === parsedCare) {
                            care = parsedCare
                            careMetaTag = tag
                            careMetaTitle = title
                            careMetaPublishedAt = publishedAt
                        }
                    }
                }
            }

            if (checkManager && managerManifestError != null) {
                val (errTag, err) = managerManifestError!!
                val errTagVer = extractVersionNameFromTag(errTag)
                val bestVer = manager?.versionName.orEmpty()
                if (manager == null || compareSemanticVersions(errTagVer, bestVer) >= 0) {
                    throw IllegalStateException(
                        "Failed to download release manifest for $errTag: ${err.message ?: "network error"}",
                        err
                    )
                }
            }

            if (checkCare && targetAppId == AppUpdateConstants.APP_ID_CARE && careManifestError != null) {
                val (errTag, err) = careManifestError!!
                val errTagVer = extractVersionNameFromTag(errTag)
                val bestVer = care?.versionName.orEmpty()
                if (care == null || compareSemanticVersions(errTagVer, bestVer) >= 0) {
                    throw IllegalStateException(
                        "Failed to download release manifest for $errTag: ${err.message ?: "network error"}",
                        err
                    )
                }
            }

            val latestTag: String
            val latestTitle: String
            val latestPublishedAt: String
            when {
                targetAppId == AppUpdateConstants.APP_ID_CARE -> {
                    latestTag = careMetaTag
                    latestTitle = careMetaTitle
                    latestPublishedAt = careMetaPublishedAt
                }
                managerMetaTag.isNotBlank() &&
                    (latestManagerCandidateTag.isBlank() ||
                        compareSemanticVersions(manager?.versionName.orEmpty(), latestManagerCandidateVersion) >= 0) -> {
                    latestTag = managerMetaTag
                    latestTitle = managerMetaTitle
                    latestPublishedAt = managerMetaPublishedAt
                }
                latestManagerCandidateTag.isNotBlank() -> {
                    latestTag = latestManagerCandidateTag
                    latestTitle = latestManagerCandidateTitle
                    latestPublishedAt = latestManagerCandidatePublishedAt
                }
                managerMetaTag.isNotBlank() -> {
                    latestTag = managerMetaTag
                    latestTitle = managerMetaTitle
                    latestPublishedAt = managerMetaPublishedAt
                }
                careMetaTag.isNotBlank() && targetAppId == null -> {
                    latestTag = careMetaTag
                    latestTitle = careMetaTitle
                    latestPublishedAt = careMetaPublishedAt
                }
                else -> {
                    latestTag = ""
                    latestTitle = ""
                    latestPublishedAt = ""
                }
            }

            Result.success(
                GitHubReleaseSnapshot(
                    repo = normalizedRepo,
                    tagName = latestTag,
                    releaseTitle = latestTitle,
                    publishedAt = latestPublishedAt,
                    managerRelease = manager,
                    careRelease = care
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun findManifestAssetUrl(
        releaseJson: String,
        appId: String = AppUpdateConstants.APP_ID_MANAGER
    ): String? {
        val root = runCatching { JSONObject(releaseJson) }.getOrNull() ?: return null
        val assets = root.optJSONArray("assets") ?: return null
        val candidateNames = when (appId) {
            AppUpdateConstants.APP_ID_MANAGER -> listOf(
                "manager-release-manifest.json",
                "release-manifest.json"
            )
            AppUpdateConstants.APP_ID_CARE -> listOf(
                "care-release-manifest.json",
                "release-manifest.json"
            )
            else -> listOf("release-manifest.json")
        }
        val urlsByName = mutableMapOf<String, String>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim().lowercase(Locale.US)
            val url = asset.optString("browser_download_url").trim()
            if (name.isNotEmpty() && url.startsWith("https://", ignoreCase = true) && name !in urlsByName) {
                urlsByName[name] = url
            }
        }
        for (preferred in candidateNames) {
            urlsByName[preferred]?.let { return it }
        }
        return null
    }

    fun parseGitHubReleaseJson(
        releaseJson: String,
        manifestJson: String?,
        repo: String,
        appId: String,
        currentVersionCode: Int,
        currentVersionName: String
    ): AppReleaseInfo? {
        val normalizedRepo = normalizeGitHubRepo(repo) ?: return null
        val root = runCatching { JSONObject(releaseJson) }.getOrNull() ?: return null
        if (root.optBoolean("draft", false)) return null
        if (root.optBoolean("prerelease", false)) return null

        val tagName = root.optString("tag_name").trim()
        val releaseName = root.optString("name").trim()
        val body = root.optString("body").trim()

        val defaultAppName = if (appId == AppUpdateConstants.APP_ID_CARE) "Rocket Care" else "Rocket ISP Manager"
        val defaultPkgName = if (appId == AppUpdateConstants.APP_ID_CARE) "com.rocketisp.customer" else "com.rocketisp.manager"

        val hasManifest = manifestJson != null
        val manifestApp = if (hasManifest) {
            val manifestRoot = runCatching { JSONObject(manifestJson.orEmpty()) }.getOrNull() ?: return null
            val entry = manifestRoot.optJSONObject("apps")?.optJSONObject(appId) ?: return null
            val entryAppId = entry.optString("appId").trim()
            if (entryAppId.isNotEmpty() && entryAppId != appId) return null
            val entryPkgName = entry.optString("packageName").trim()
            if (entryPkgName.isNotEmpty() && entryPkgName != defaultPkgName) return null
            if (entry.optInt("versionCode", 0) <= 0) return null
            entry
        } else {
            null
        }

        val manifestAssetName = manifestApp?.optString("assetName")?.trim().orEmpty()
        if (hasManifest && manifestAssetName.isEmpty()) return null

        val assets = root.optJSONArray("assets") ?: return null

        data class AssetCandidate(val name: String, val url: String, val size: Long)
        val apkAssets = mutableListOf<AssetCandidate>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim()
            val url = obj.optString("browser_download_url").trim()
            val size = obj.optLong("size", 0L)
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://", ignoreCase = true)) {
                apkAssets += AssetCandidate(name = name, url = url, size = size)
            }
        }
        if (apkAssets.isEmpty()) return null

        val matchedAsset = if (hasManifest) {
            apkAssets.firstOrNull { it.name.equals(manifestAssetName, ignoreCase = true) } ?: return null
        } else {
            selectApkAssetForApp(apkAssets.map { it.name to it }, appId) ?: return null
        }

        val tagVersion = extractVersionNameFromTag(tagName).ifBlank {
            extractVersionNameFromTag(releaseName).ifBlank { currentVersionName }
        }
        val resolvedVersionName = manifestApp?.optString("versionName")?.trim()?.takeIf { it.isNotEmpty() }
            ?: tagVersion
        val bodyVersionCode = extractVersionCodeFromBody(body, appId)
        val resolvedVersionCode = manifestApp?.optInt("versionCode", 0)?.takeIf { it > 0 }
            ?: bodyVersionCode
            ?: if (compareSemanticVersions(resolvedVersionName, currentVersionName) > 0) {
                (currentVersionCode + 1).coerceAtLeast(1)
            } else {
                currentVersionCode.coerceAtLeast(1)
            }

        val rawManifestSha = manifestApp?.optString("sha256")?.trim()?.lowercase(Locale.US).orEmpty()
        if (hasManifest && rawManifestSha.isNotEmpty() && !rawManifestSha.matches(Regex("^[a-f0-9]{64}$"))) {
            return null
        }
        val resolvedSha = rawManifestSha
            .takeIf { it.matches(Regex("^[a-f0-9]{64}$")) }
            ?: extractSha256FromBody(body, appId)
            ?: ""

        val resolvedSize = manifestApp?.optLong("sizeBytes", 0L)?.takeIf { it > 0L }
            ?: matchedAsset.size.coerceAtLeast(0L)

        val resolvedMandatory = manifestApp?.optBoolean("mandatory", false)
            ?: Regex("""(?im)^\s*[-*]?\s*mandatory\s*[:=]\s*true\b""").containsMatchIn(body)

        val resolvedNotes = manifestApp?.optString("releaseNotes")?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanReleaseNotes(body, releaseName, tagName)

        val rawManifestSigningCert = manifestApp?.optString("signingCertSha256")
            ?.trim()
            ?.replace(":", "")
            ?.lowercase(Locale.US)
            .orEmpty()
        if (hasManifest && rawManifestSigningCert.isNotEmpty() && !rawManifestSigningCert.matches(Regex("^[a-f0-9]{64}$"))) {
            return null
        }
        val resolvedSigningCert = rawManifestSigningCert
            .takeIf { it.matches(Regex("^[a-f0-9]{64}$")) }
            ?: ""
        val resolvedMinSupported = manifestApp?.optInt("minSupportedVersionCode", 0) ?: 0

        return AppReleaseInfo(
            appId = appId,
            appName = manifestApp?.optString("appName")?.trim()?.takeIf { it.isNotEmpty() } ?: defaultAppName,
            packageName = manifestApp?.optString("packageName")?.trim()?.takeIf { it.isNotEmpty() } ?: defaultPkgName,
            versionCode = resolvedVersionCode,
            versionName = resolvedVersionName.take(32),
            releaseTag = tagName,
            releaseNotes = resolvedNotes.take(2000),
            deliveryMode = AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS,
            packageBundleId = encodeGitHubBundleId(normalizedRepo),
            chunkCount = 0,
            apkSizeBytes = resolvedSize,
            apkSha256 = resolvedSha,
            signingCertSha256 = resolvedSigningCert,
            apkDownloadUrl = matchedAsset.url.take(512),
            isMandatory = resolvedMandatory,
            minSupportedVersionCode = resolvedMinSupported,
            releaseStatus = "ACTIVE",
            publishedByUid = "github:$normalizedRepo"
        )
    }

    private fun <T> selectApkAssetForApp(assets: List<Pair<String, T>>, appId: String): T? {
        val isCare = appId == AppUpdateConstants.APP_ID_CARE
        val preferred = if (isCare) {
            assets.firstOrNull { (name, _) ->
                val lower = name.lowercase(Locale.US)
                (lower.contains("care") || lower.contains("customer")) && !lower.contains("manager")
            }
        } else {
            assets.firstOrNull { (name, _) ->
                val lower = name.lowercase(Locale.US)
                (lower.contains("manager") || lower.contains("isp") || lower.contains("admin")) &&
                    !lower.contains("care") && !lower.contains("customer")
            }
        }
        if (preferred != null) return preferred.second
        if (assets.size == 1) {
            val onlyLower = assets[0].first.lowercase(Locale.US)
            val belongsToOther = if (isCare) {
                onlyLower.contains("manager")
            } else {
                onlyLower.contains("care") || onlyLower.contains("customer")
            }
            if (!belongsToOther) return assets[0].second
        }
        return null
    }

    fun extractVersionNameFromTag(tag: String): String {
        val cleaned = tag.trim()
            .removePrefix("refs/tags/")
            .replace(Regex("^(?i)(?:manager|care)-v"), "")
            .removePrefix("v")
            .removePrefix("V")
            .trim()
        val match = Regex("""(\d+(?:\.\d+)+)""").find(cleaned)
        return match?.groupValues?.getOrNull(1) ?: cleaned
    }

    fun extractVersionCodeFromBody(body: String, appId: String): Int? {
        if (body.isBlank()) return null
        val specificPrefix = if (appId == AppUpdateConstants.APP_ID_CARE) {
            "(?:rocket_care|care)"
        } else {
            "(?:rocket_isp_manager|manager)"
        }
        val specificMatch = Regex("""(?im)\b${specificPrefix}[_\s-]*version\s*code\s*[:=]\s*(\d+)""")
            .find(body)
        specificMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }

        val otherPrefix = if (appId == AppUpdateConstants.APP_ID_CARE) {
            "(?:rocket_isp_manager|manager)"
        } else {
            "(?:rocket_care|care)"
        }
        val genericMatch = Regex("""(?im)^\s*[-*]?\s*version\s*code\s*[:=]\s*(\d+)""")
            .find(body)
        if (genericMatch != null) {
            return genericMatch.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
        }
        val fallbackMatch = Regex("""(?im)(?<!${otherPrefix}[_\s-])\bversion\s*code\s*[:=]\s*(\d+)""")
            .find(body)
        return fallbackMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun extractSha256FromBody(body: String, appId: String): String? {
        if (body.isBlank()) return null
        val prefix = if (appId == AppUpdateConstants.APP_ID_CARE) "(?:rocket_care|care)" else "(?:rocket_isp_manager|manager)"
        val specific = Regex("""(?im)$prefix[_\s-]*sha256\s*[:=]\s*([a-f0-9]{64})""").find(body)
        return specific?.groupValues?.getOrNull(1)?.lowercase(Locale.US)
    }

    fun compareSemanticVersions(candidate: String, current: String): Int {
        val a = Regex("""\d+""").findAll(candidate).mapNotNull { it.value.toIntOrNull() }.toList()
        val b = Regex("""\d+""").findAll(current).mapNotNull { it.value.toIntOrNull() }.toList()
        if (a.isEmpty() || b.isEmpty()) return 0
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    private fun cleanReleaseNotes(body: String, releaseName: String, tagName: String): String {
        val filteredLines = body.lines()
            .filterNot { line ->
                val t = line.trim().lowercase(Locale.US)
                t.startsWith("- versioncode:") ||
                    t.startsWith("versioncode:") ||
                    t.startsWith("- versionname:") ||
                    t.startsWith("versionname:") ||
                    t.startsWith("- mandatory:") ||
                    t.startsWith("mandatory:")
            }
            .joinToString("\n")
            .trim()
        return filteredLines.ifBlank {
            releaseName.ifBlank { "GitHub Release $tagName" }
        }
    }

    private fun fetchHttpsResponse(urlString: String, acceptHeader: String): GitHubHttpResponse {
        var currentUrl = urlString
        var redirects = 0
        while (true) {
            require(currentUrl.startsWith("https://", ignoreCase = true)) {
                "Only secure HTTPS endpoints are permitted."
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", acceptHeader)
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location").orEmpty().trim()
                    require(location.startsWith("https://", ignoreCase = true)) {
                        "Blocked non-HTTPS GitHub redirect."
                    }
                    require(redirects < 5) { "Too many GitHub redirects." }
                    currentUrl = location
                    redirects += 1
                    continue
                }
                if (code == 404) {
                    throw IllegalStateException("GitHub repo or published release not found (HTTP 404). Push code or publish a Release first.")
                }
                if (code == 403) {
                    throw IllegalStateException("GitHub API rate limit or private repo access error (HTTP 403).")
                }
                if (code == 429) {
                    throw IllegalStateException("GitHub API rate limit exceeded (HTTP 429). Please retry later.")
                }
                require(code in 200..299) { "GitHub server returned HTTP $code." }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val linkHeader = conn.getHeaderField("Link").orEmpty()
                return GitHubHttpResponse(code = code, body = body, linkHeader = linkHeader)
            } finally {
                conn.disconnect()
            }
        }
    }
}
