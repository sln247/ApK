package com.rocketisp.customer.updater

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class GitHubReleaseCheckResult(
    val repo: String,
    val latestTag: String,
    val releaseTitle: String,
    val publishedAt: String,
    val releaseNotes: String,
    val release: AppReleaseInfo?
)

object GitHubReleaseUpdater {
    private const val PREFS_NAME = "rocket_care_github_updater"
    private const val KEY_GITHUB_REPO = "github_releases_repo"
    private const val USER_AGENT = "RocketCare-Updater/1.3"
    private const val RELEASES_PER_PAGE = 100
    private const val MAX_RELEASE_PAGES = 5

    internal data class GitHubHttpResponse(
        val code: Int,
        val body: String,
        val linkHeader: String = ""
    )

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

    suspend fun fetchLatestReleaseForApp(
        repo: String,
        appId: String = AppUpdateConstants.APP_ID_CARE,
        currentVersionCode: Int,
        currentVersionName: String
    ): Result<AppReleaseInfo?> =
        fetchLatestReleaseCheckForApp(
            repo = repo,
            appId = appId,
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName
        ).map { it.release }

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

    suspend fun fetchLatestReleaseCheckForApp(
        repo: String,
        appId: String = AppUpdateConstants.APP_ID_CARE,
        currentVersionCode: Int,
        currentVersionName: String
    ): Result<GitHubReleaseCheckResult> = withContext(Dispatchers.IO) {
        fetchLatestReleaseCheckForAppWithFetcher(
            repo = repo,
            appId = appId,
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName,
            fetcher = { url, acceptHeader ->
                fetchHttpsResponse(url, acceptHeader)
            }
        )
    }

    internal suspend fun fetchLatestReleaseCheckForAppWithFetcher(
        repo: String,
        appId: String = AppUpdateConstants.APP_ID_CARE,
        currentVersionCode: Int,
        currentVersionName: String,
        fetcher: suspend (url: String, acceptHeader: String) -> GitHubHttpResponse
    ): Result<GitHubReleaseCheckResult> {
        return try {
            val normalizedRepo = normalizeGitHubRepo(repo)
                ?: throw IllegalArgumentException("GitHub repository is not configured in project settings.")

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

            if (candidateObjects.isNotEmpty()) {
                var fallbackTag = ""
                var fallbackTitle = ""
                var fallbackPublishedAt = ""
                var fallbackNotes = ""
                var latestTagCandidate = ""
                var latestCandidateTitle = ""
                var latestCandidatePublishedAt = ""
                var latestCandidateVersion = ""
                var bestCandidate: AppReleaseInfo? = null
                var bestTag = ""
                var bestTitle = ""
                var bestPublishedAt = ""
                var manifestError: Pair<String, Throwable>? = null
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
                    if (appId == AppUpdateConstants.APP_ID_CARE && tag.startsWith("manager-", ignoreCase = true)) {
                        continue
                    }
                    if (appId == AppUpdateConstants.APP_ID_MANAGER && tag.startsWith("care-", ignoreCase = true)) {
                        continue
                    }
                    val title = obj.optString("name").trim().ifBlank { tag }
                    val publishedAt = obj.optString("published_at").trim()
                    if (fallbackTag.isBlank()) {
                        fallbackTag = tag
                        fallbackTitle = title
                        fallbackPublishedAt = publishedAt
                        fallbackNotes = obj.optString("body").trim()
                    }
                    val appPrefix = if (appId == AppUpdateConstants.APP_ID_CARE) "care-" else "manager-"
                    if (tag.startsWith(appPrefix, ignoreCase = true)) {
                        val candidateSemver = extractVersionNameFromTag(tag)
                        if (latestTagCandidate.isBlank() ||
                            compareSemanticVersions(candidateSemver, latestCandidateVersion) > 0
                        ) {
                            latestTagCandidate = tag
                            latestCandidateTitle = title
                            latestCandidatePublishedAt = publishedAt
                            latestCandidateVersion = candidateSemver
                        }
                    }

                    val releaseJson = obj.toString()
                    val manifestUrl = findManifestAssetUrl(releaseJson, appId)
                    val manifestJson = if (!manifestUrl.isNullOrBlank()) {
                        val fetched = loadManifest(manifestUrl)
                        if (fetched.isFailure) {
                            val err = fetched.exceptionOrNull()
                                ?: IllegalStateException("Failed to fetch manifest for $tag.")
                            val errTagVer = extractVersionNameFromTag(tag)
                            val curErrVer = manifestError?.first?.let { extractVersionNameFromTag(it) }.orEmpty()
                            if (manifestError == null || compareSemanticVersions(errTagVer, curErrVer) > 0) {
                                manifestError = tag to err
                            }
                            continue
                        }
                        fetched.getOrThrow()
                    } else null

                    val candidate = parseGitHubReleaseJson(
                        releaseJson = releaseJson,
                        manifestJson = manifestJson,
                        repo = normalizedRepo,
                        appId = appId,
                        currentVersionCode = currentVersionCode,
                        currentVersionName = currentVersionName
                    )
                    if (candidate != null) {
                        val chosen = pickBestRelease(bestCandidate, candidate)
                        if (chosen === candidate) {
                            bestCandidate = candidate
                            bestTag = tag.ifBlank { candidate.releaseTag }
                            bestTitle = title
                            bestPublishedAt = publishedAt
                        }
                    }
                }

                if (manifestError != null) {
                    val (errTag, err) = manifestError!!
                    val errTagVer = extractVersionNameFromTag(errTag)
                    val bestVer = bestCandidate?.versionName.orEmpty()
                    if (bestCandidate == null || compareSemanticVersions(errTagVer, bestVer) >= 0) {
                        throw IllegalStateException(
                            "Failed to download release manifest for $errTag: ${err.message ?: "network error"}",
                            err
                        )
                    }
                }

                if (bestCandidate != null) {
                    val displayTag = if (latestTagCandidate.isNotBlank() &&
                        compareSemanticVersions(latestCandidateVersion, bestCandidate.versionName) > 0
                    ) {
                        latestTagCandidate
                    } else {
                        bestTag
                    }
                    val displayTitle = if (displayTag == latestTagCandidate) latestCandidateTitle else bestTitle
                    val displayPublishedAt = if (displayTag == latestTagCandidate) latestCandidatePublishedAt else bestPublishedAt
                    return Result.success(
                        GitHubReleaseCheckResult(
                            repo = normalizedRepo,
                            latestTag = displayTag,
                            releaseTitle = displayTitle,
                            publishedAt = displayPublishedAt,
                            releaseNotes = bestCandidate.releaseNotes,
                            release = bestCandidate
                        )
                    )
                }
                return Result.success(
                    GitHubReleaseCheckResult(
                        repo = normalizedRepo,
                        latestTag = latestTagCandidate.ifBlank { fallbackTag },
                        releaseTitle = if (latestTagCandidate.isNotBlank()) latestCandidateTitle else fallbackTitle,
                        publishedAt = if (latestTagCandidate.isNotBlank()) latestCandidatePublishedAt else fallbackPublishedAt,
                        releaseNotes = fallbackNotes,
                        release = null
                    )
                )
            }

            val apiUrl = "https://api.github.com/repos/$normalizedRepo/releases/latest"
            val releaseResp = withTimeout(18_000L) {
                fetcher(apiUrl, "application/vnd.github+json")
            }
            val releaseJson = releaseResp.body
            val manifestUrl = findManifestAssetUrl(releaseJson, appId)
            val manifestJson = if (!manifestUrl.isNullOrBlank()) {
                withTimeout(15_000L) {
                    fetcher(manifestUrl, "application/json").body
                }
            } else {
                null
            }
            val root = JSONObject(releaseJson)
            val latestTag = root.optString("tag_name").trim()
            val parsed = parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = manifestJson,
                repo = normalizedRepo,
                appId = appId,
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName
            )
            Result.success(
                GitHubReleaseCheckResult(
                    repo = normalizedRepo,
                    latestTag = latestTag,
                    releaseTitle = root.optString("name").trim().ifBlank { latestTag },
                    publishedAt = root.optString("published_at").trim(),
                    releaseNotes = parsed?.releaseNotes ?: root.optString("body").trim(),
                    release = parsed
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
        appId: String = AppUpdateConstants.APP_ID_CARE
    ): String? {
        val root = runCatching { JSONObject(releaseJson) }.getOrNull() ?: return null
        val assets = root.optJSONArray("assets") ?: return null
        val candidateNames = when (appId) {
            AppUpdateConstants.APP_ID_CARE -> listOf(
                "care-release-manifest.json",
                "release-manifest.json"
            )
            AppUpdateConstants.APP_ID_MANAGER -> listOf(
                "manager-release-manifest.json",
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
                    throw IllegalStateException("GitHub release not found yet (HTTP 404).")
                }
                if (code == 403 || code == 429) {
                    throw IllegalStateException("GitHub API rate limit reached (HTTP $code).")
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
