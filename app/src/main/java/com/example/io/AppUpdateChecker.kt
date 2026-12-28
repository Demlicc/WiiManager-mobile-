package com.example.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class AppUpdateInfo(
    val tagName: String,
    val displayVersion: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val publishedAtIso: String,
    val publishedAtEpochMs: Long,
    val updateKey: String
)

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val info: AppUpdateInfo) : AppUpdateCheckResult
    data object UpToDate : AppUpdateCheckResult
    data class Skipped(val info: AppUpdateInfo) : AppUpdateCheckResult
    data class Error(
        val message: String,
        val isRateLimited: Boolean = false,
        val httpCode: Int? = null,
        val queriedUrl: String = ""
    ) : AppUpdateCheckResult
}

enum class ApkInstallLaunchResult {
    LAUNCHED_INSTALLER,
    NEEDS_INSTALL_PERMISSION,
    FAILED
}

object AppUpdateChecker {

    const val USER_AGENT = "WiiManagerMobile"
    const val AUTO_CHECK_COOLDOWN_MS = 1L * 60L * 60L * 1000L // 1 hour
    const val ROLLING_BUILD_BUFFER_MS = 5L * 60L * 1000L // 5 minutes
    private const val UPDATES_SUBDIR = "updates"
    private const val DEFAULT_APK_FILENAME = "WiiManagerMobile-latest.apk"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun releaseApiUrl(
        owner: String = BuildConfig.GITHUB_OWNER,
        repo: String = BuildConfig.GITHUB_REPO
    ): String = "https://api.github.com/repos/$owner/$repo/releases/latest"

    fun releasesListApiUrl(
        owner: String = BuildConfig.GITHUB_OWNER,
        repo: String = BuildConfig.GITHUB_REPO
    ): String = "https://api.github.com/repos/$owner/$repo/releases?per_page=5"

    fun releasePageUrl(
        owner: String = BuildConfig.GITHUB_OWNER,
        repo: String = BuildConfig.GITHUB_REPO
    ): String = "https://github.com/$owner/$repo/releases/latest"

    fun isSafeHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) && !trimmed.contains(' ')
    }

    /**
     * Extracts numeric SemVer parts (e.g. "v1.2.3" -> [1, 2, 3]). Returns null for rolling tags like "latest".
     */
    fun parseSemVer(raw: String): List<Int>? {
        val clean = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (clean.isBlank() || clean.equals("latest", ignoreCase = true)) return null
        val segments = clean.split('.')
        if (segments.isEmpty()) return null
        val nums = segments.map { seg -> seg.toIntOrNull() ?: return null }
        return if (nums.any { it < 0 }) null else nums
    }

    fun compareSemVer(a: List<Int>, b: List<Int>): Int {
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    /**
     * API 24-safe ISO-8601 UTC timestamp parser (e.g. "2026-12-27T14:30:00Z").
     */
    fun parseIso8601ToEpochMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        var normalized = raw.trim()
        // Strip fractional seconds if present (e.g. .123Z -> Z)
        normalized = normalized.replace(Regex("\\.\\d+(?=Z|[+-]\\d{2}:?\\d{2}$)"), "")
        if (normalized.endsWith("+00:00")) {
            normalized = normalized.removeSuffix("+00:00") + "Z"
        } else {
            // API 24 SimpleDateFormat "Z" expects +0200 instead of +02:00
            normalized = normalized.replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                    isLenient = false
                }.parse(normalized)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    fun formatReleaseDateShort(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        return DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(epochMs))
    }

    fun isNewerRelease(
        tagName: String,
        assetTimestampMs: Long,
        currentVersionName: String,
        currentBuildTimeMs: Long
    ): Boolean {
        val remoteSemVer = parseSemVer(tagName)
        val localSemVer = parseSemVer(currentVersionName)
        if (remoteSemVer != null && localSemVer != null) {
            val cmp = compareSemVer(remoteSemVer, localSemVer)
            if (cmp != 0) return cmp > 0
            // Identical SemVer (e.g. v1.0 == 1.0): compare APK updated_at against BUILD_TIME_EPOCH_MS + 5 min buffer
            if (assetTimestampMs <= 0L || currentBuildTimeMs <= 0L) return false
            return assetTimestampMs > (currentBuildTimeMs + ROLLING_BUILD_BUFFER_MS)
        }
        if (remoteSemVer != null) {
            if (assetTimestampMs <= 0L || currentBuildTimeMs <= 0L) return false
            return assetTimestampMs > (currentBuildTimeMs + ROLLING_BUILD_BUFFER_MS)
        }
        // Rolling "latest" tag: compare APK updated_at / published_at against build time + 5 min safety buffer
        if (assetTimestampMs <= 0L || currentBuildTimeMs <= 0L) return false
        return assetTimestampMs > (currentBuildTimeMs + ROLLING_BUILD_BUFFER_MS)
    }

    fun buildUpdateKey(
        tagName: String,
        assetTimestampMs: Long,
        currentVersionName: String? = null
    ): String {
        val semVer = parseSemVer(tagName)
        val localSemVer = currentVersionName?.let { parseSemVer(it) }
        return when {
            semVer != null && localSemVer != null && compareSemVer(semVer, localSemVer) == 0 ->
                "semver:${semVer.joinToString(".")}:$assetTimestampMs"
            semVer != null ->
                "semver:${semVer.joinToString(".")}"
            else ->
                "latest:$assetTimestampMs"
        }
    }

    suspend fun checkForUpdates(
        owner: String = BuildConfig.GITHUB_OWNER,
        repo: String = BuildConfig.GITHUB_REPO,
        currentVersionName: String = BuildConfig.VERSION_NAME,
        currentBuildTimeMs: Long = BuildConfig.BUILD_TIME_EPOCH_MS,
        skippedUpdateKey: String? = null,
        ignoreSkipped: Boolean = false
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val latestUrl = releaseApiUrl(owner, repo)
        val listUrl = releasesListApiUrl(owner, repo)
        val fallbackHtmlUrl = releasePageUrl(owner, repo)

        val latestFetch = fetchReleaseJson(latestUrl)
        val info = when (latestFetch) {
            is ReleaseFetchOutcome.Success -> {
                parseLatestReleaseJson(
                    jsonText = latestFetch.body,
                    fallbackHtmlUrl = fallbackHtmlUrl,
                    currentVersionName = currentVersionName
                )
            }
            is ReleaseFetchOutcome.HttpError -> {
                if (latestFetch.code != 404) {
                    val isRateLimited = latestFetch.isRateLimited
                    val detail = if (isRateLimited) {
                        "HTTP ${latestFetch.code} (rate limit) • $latestUrl"
                    } else {
                        "HTTP ${latestFetch.code} • $latestUrl"
                    }
                    return@withContext AppUpdateCheckResult.Error(
                        message = detail,
                        isRateLimited = isRateLimited,
                        httpCode = latestFetch.code,
                        queriedUrl = latestUrl
                    )
                }
                // Fallback: /releases/latest returned 404 (common for pre-releases or certain latest-tag setups)
                when (val listFetch = fetchReleaseJson(listUrl)) {
                    is ReleaseFetchOutcome.Success -> {
                        parseLatestReleaseFromListJson(
                            jsonText = listFetch.body,
                            fallbackHtmlUrl = fallbackHtmlUrl,
                            currentVersionName = currentVersionName
                        ) ?: return@withContext AppUpdateCheckResult.Error(
                            message = "No non-draft APK release found • $listUrl",
                            httpCode = 404,
                            queriedUrl = listUrl
                        )
                    }
                    is ReleaseFetchOutcome.HttpError -> {
                        val detail = if (listFetch.isRateLimited) {
                            "HTTP ${listFetch.code} (rate limit) • $listUrl"
                        } else {
                            "HTTP ${listFetch.code} (after /latest 404) • $listUrl"
                        }
                        return@withContext AppUpdateCheckResult.Error(
                            message = detail,
                            isRateLimited = listFetch.isRateLimited,
                            httpCode = listFetch.code,
                            queriedUrl = listUrl
                        )
                    }
                    is ReleaseFetchOutcome.Failure -> {
                        return@withContext AppUpdateCheckResult.Error(
                            message = "${listFetch.reason} • $listUrl",
                            queriedUrl = listUrl
                        )
                    }
                }
            }
            is ReleaseFetchOutcome.Failure -> {
                return@withContext AppUpdateCheckResult.Error(
                    message = "${latestFetch.reason} • $latestUrl",
                    queriedUrl = latestUrl
                )
            }
        }

        val isNewer = isNewerRelease(
            tagName = info.tagName,
            assetTimestampMs = info.publishedAtEpochMs,
            currentVersionName = currentVersionName,
            currentBuildTimeMs = currentBuildTimeMs
        )
        when {
            !isNewer -> AppUpdateCheckResult.UpToDate
            !ignoreSkipped && !skippedUpdateKey.isNullOrBlank() && skippedUpdateKey == info.updateKey ->
                AppUpdateCheckResult.Skipped(info)
            else -> AppUpdateCheckResult.UpdateAvailable(info)
        }
    }

    private sealed interface ReleaseFetchOutcome {
        data class Success(val body: String) : ReleaseFetchOutcome
        data class HttpError(val code: Int, val isRateLimited: Boolean) : ReleaseFetchOutcome
        data class Failure(val reason: String) : ReleaseFetchOutcome
    }

    private fun fetchReleaseJson(url: String): ReleaseFetchOutcome {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github+json")
            .build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                val code = resp.code
                val isRateLimited = code == 429 ||
                    code == 403 ||
                    (code == 403 && resp.header("X-RateLimit-Remaining") == "0")
                if (!resp.isSuccessful) {
                    return ReleaseFetchOutcome.HttpError(code = code, isRateLimited = isRateLimited)
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) {
                    return ReleaseFetchOutcome.Failure("Empty response")
                }
                ReleaseFetchOutcome.Success(body)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            ReleaseFetchOutcome.Failure(
                e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            )
        }
    }

    internal fun parseLatestReleaseJson(
        jsonText: String,
        fallbackHtmlUrl: String,
        currentVersionName: String? = null
    ): AppUpdateInfo {
        return parseReleaseObject(
            obj = JSONObject(jsonText),
            fallbackHtmlUrl = fallbackHtmlUrl,
            currentVersionName = currentVersionName
        )
    }

    internal fun parseLatestReleaseFromListJson(
        jsonText: String,
        fallbackHtmlUrl: String,
        currentVersionName: String? = null
    ): AppUpdateInfo? {
        val array = JSONArray(jsonText)
        var newestWithApk: AppUpdateInfo? = null
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            val info = parseReleaseObject(
                obj = obj,
                fallbackHtmlUrl = fallbackHtmlUrl,
                currentVersionName = currentVersionName
            )
            if (info.apkDownloadUrl.isNullOrBlank()) continue
            if (newestWithApk == null || info.publishedAtEpochMs > newestWithApk.publishedAtEpochMs) {
                newestWithApk = info
            }
        }
        return newestWithApk
    }

    private fun parseReleaseObject(
        obj: JSONObject,
        fallbackHtmlUrl: String,
        currentVersionName: String? = null
    ): AppUpdateInfo {
        val tagName = optClean(obj, "tag_name").ifBlank { "latest" }
        val releaseName = optClean(obj, "name")
        val releaseNotes = optClean(obj, "body")
        val htmlUrl = optClean(obj, "html_url").takeIf { isSafeHttpsUrl(it) } ?: fallbackHtmlUrl
        val releasePublishedIso = optClean(obj, "published_at").ifBlank { optClean(obj, "created_at") }
        val releasePublishedMs = parseIso8601ToEpochMs(releasePublishedIso)

        val assets = obj.optJSONArray("assets") ?: JSONArray()
        var chosenApk: JSONObject? = null
        var chosenName = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = optClean(asset, "name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = optClean(asset, "browser_download_url")
            if (!isSafeHttpsUrl(url)) continue
            val isPreferred = name.equals(DEFAULT_APK_FILENAME, ignoreCase = true)
            if (chosenApk == null || isPreferred) {
                chosenApk = asset
                chosenName = name
            }
        }

        val apkUrl = optClean(chosenApk, "browser_download_url").takeIf { isSafeHttpsUrl(it) }
        val apkSize = chosenApk?.optLong("size", 0L)?.coerceAtLeast(0L) ?: 0L
        val assetUpdatedIso = optClean(chosenApk, "updated_at").ifBlank { releasePublishedIso }
        val assetUpdatedMs = parseIso8601ToEpochMs(assetUpdatedIso).takeIf { it > 0L } ?: releasePublishedMs

        val displayVersion = when {
            parseSemVer(tagName) != null -> "v${tagName.removePrefix("v").removePrefix("V")}"
            releaseName.isNotBlank() -> releaseName
            else -> tagName
        }

        return AppUpdateInfo(
            tagName = tagName,
            displayVersion = displayVersion,
            releaseNotes = releaseNotes,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
            apkFileName = chosenName.ifBlank { DEFAULT_APK_FILENAME },
            apkSizeBytes = apkSize,
            publishedAtIso = assetUpdatedIso,
            publishedAtEpochMs = assetUpdatedMs,
            updateKey = buildUpdateKey(tagName, assetUpdatedMs, currentVersionName)
        )
    }

    suspend fun downloadApkToCache(
        context: Context,
        downloadUrl: String,
        fileName: String,
        expectedBytes: Long,
        onProgress: (fraction: Float, downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!isSafeHttpsUrl(downloadUrl)) {
            throw IOException("Only https:// APK URLs are allowed")
        }
        val updatesDir = File(context.cacheDir, UPDATES_SUBDIR).apply {
            if (!exists()) mkdirs()
            // Remove older cached APK files first
            listFiles()?.forEach { runCatching { it.delete() } }
        }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else DEFAULT_APK_FILENAME }
        val destFile = File(updatesDir, safeName)
        val tempFile = File(updatesDir, "$safeName.part")

        val req = Request.Builder()
            .url(downloadUrl.trim())
            .header("User-Agent", USER_AGENT)
            .build()

        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("APK download failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("Empty APK response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedBytes.coerceAtLeast(0L)
                val buf = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastReportMs = 0L

                body.byteStream().use { input ->
                    BufferedOutputStream(FileOutputStream(tempFile), 64 * 1024).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            out.write(buf, 0, n)
                            downloaded += n.toLong()
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 80L) {
                                lastReportMs = now
                                val frac = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                onProgress(frac, downloaded, totalBytes)
                            }
                        }
                        out.flush()
                    }
                }
                if (downloaded <= 0L || !tempFile.exists()) {
                    throw IOException("Downloaded APK is empty")
                }
                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(1f, downloaded, maxOf(downloaded, totalBytes))
                destFile
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            runCatching { destFile.delete() }
            throw t
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): ApkInstallLaunchResult {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                return ApkInstallLaunchResult.NEEDS_INSTALL_PERMISSION
            }
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            ApkInstallLaunchResult.LAUNCHED_INSTALLER
        } catch (_: Exception) {
            ApkInstallLaunchResult.FAILED
        }
    }

    fun openUrlInBrowser(context: Context, url: String) {
        if (!isSafeHttpsUrl(url)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun optClean(obj: JSONObject?, key: String): String {
        if (obj == null || obj.isNull(key)) return ""
        val value = obj.optString(key, "").trim()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }
}
