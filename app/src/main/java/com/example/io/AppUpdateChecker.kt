package com.example.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.BuildConfig
import java.io.IOException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

enum class ReleaseNoteLineKind {
    HEADING,
    BULLET,
    PARAGRAPH
}

data class FormattedReleaseNoteLine(
    val kind: ReleaseNoteLineKind,
    val text: String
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

object AppUpdateChecker {

    const val USER_AGENT = "WiiManagerMobile"
    const val AUTO_CHECK_COOLDOWN_MS = 1L * 60L * 60L * 1000L // 1 hour
    const val ROLLING_BUILD_BUFFER_MS = 5L * 60L * 1000L // 5 minutes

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
     * Accepts only signed APK asset names (ending in .apk, excluding *-unsigned.apk).
     */
    fun isValidSignedApkAssetName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val trimmed = name.trim()
        if (!trimmed.endsWith(".apk", ignoreCase = true)) return false
        if (trimmed.endsWith("-unsigned.apk", ignoreCase = true)) return false
        if (trimmed.contains("unsigned", ignoreCase = true)) return false
        return true
    }

    /**
     * Extracts numeric SemVer parts (e.g. "v1.0.10" -> [1, 0, 10]). Returns null for rolling tags like "latest".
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

    /**
     * Converts raw GitHub Release Markdown (`body`) into compact, readable lines
     * for the in-app "What's new?" changelog box. Strips `#`, `**`, backticks,
     * link URLs, HTML comments, and redundant top "What's new?" headers.
     */
    fun formatReleaseNotes(rawBody: String, maxLines: Int = 40): List<FormattedReleaseNoteLine> {
        if (rawBody.isBlank()) return emptyList()
        val withoutHtmlComments = rawBody
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL)), "")

        val headingRegex = Regex("^#{1,6}\\s+(.+)$")
        val bulletRegex = Regex("^\\s*(?:[-*+•]|\\d+[.)])\\s+(.+)$")
        val quoteRegex = Regex("^\\s*>+\\s*(.*)$")
        val hrRegex = Regex("^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")

        val result = mutableListOf<FormattedReleaseNoteLine>()
        for (rawLine in withoutHtmlComments.lineSequence()) {
            if (result.size >= maxLines) break
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || hrRegex.matches(trimmed)) continue

            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                val cleaned = cleanInlineMarkdown(headingMatch.groupValues[1])
                if (cleaned.isEmpty()) continue
                // Avoid duplicating the dialog's own "What's new in vX.X.X?" header as the first line
                if (result.isEmpty() && isRedundantWhatsNewHeading(cleaned)) continue
                if (result.lastOrNull()?.let { it.kind == ReleaseNoteLineKind.HEADING && it.text.equals(cleaned, ignoreCase = true) } == true) {
                    continue
                }
                result += FormattedReleaseNoteLine(ReleaseNoteLineKind.HEADING, cleaned)
                continue
            }

            val bulletMatch = bulletRegex.matchEntire(rawLine)
            if (bulletMatch != null) {
                val cleaned = cleanInlineMarkdown(bulletMatch.groupValues[1])
                if (cleaned.isNotEmpty()) {
                    result += FormattedReleaseNoteLine(ReleaseNoteLineKind.BULLET, cleaned)
                }
                continue
            }

            val quoteMatch = quoteRegex.matchEntire(rawLine)
            val contentSource = quoteMatch?.groupValues?.get(1) ?: trimmed
            val cleaned = cleanInlineMarkdown(contentSource)
            if (cleaned.isNotEmpty()) {
                result += FormattedReleaseNoteLine(ReleaseNoteLineKind.PARAGRAPH, cleaned)
            }
        }
        return result
    }

    private fun isRedundantWhatsNewHeading(heading: String): Boolean {
        val normalized = heading.lowercase(Locale.ROOT).trim().trimEnd('?', ':', '!')
        return normalized == "was ist neu" ||
            normalized == "what's new" ||
            normalized == "whats new" ||
            normalized == "what's changed" ||
            normalized == "whats changed" ||
            normalized == "neuerungen" ||
            normalized == "changelog"
    }

    internal fun cleanInlineMarkdown(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        // Images ![alt](url) -> alt
        text = text.replace(Regex("!\\[([^\\]]*)\\]\\([^)]+\\)"), "$1")
        // Links [label](url) -> label
        text = text.replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
        // Inline code `code` -> code
        text = text.replace(Regex("`([^`]+)`"), "$1")
        // Bold **text** or __text__ -> text
        text = text.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        text = text.replace(Regex("__(.+?)__"), "$1")
        // Strikethrough ~~text~~ -> text
        text = text.replace(Regex("~~(.+?)~~"), "$1")
        // Italic *text* -> text (avoid breaking standalone math/wildcards)
        text = text.replace(Regex("(?<!\\*)\\*([^*\\s][^*]*?[^*\\s]|[^*\\s])\\*(?!\\*)"), "$1")
        // Strip leftover leading/trailing markdown markers & normalize spaces
        text = text.replace(Regex("\\s{2,}"), " ").trim()
        return text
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
            // Identical SemVer: compare APK updated_at against BUILD_TIME_EPOCH_MS + 5 min buffer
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
        var resolvedInfo: AppUpdateInfo? = null
        var shouldTryListFallback = false

        when (latestFetch) {
            is ReleaseFetchOutcome.Success -> {
                val latestObj = runCatching { JSONObject(latestFetch.body) }.getOrNull()
                if (latestObj == null || latestObj.optBoolean("draft", false)) {
                    shouldTryListFallback = true
                } else {
                    val parsed = parseReleaseObject(
                        obj = latestObj,
                        fallbackHtmlUrl = fallbackHtmlUrl,
                        currentVersionName = currentVersionName
                    )
                    if (parsed.apkDownloadUrl.isNullOrBlank()) {
                        // Latest release has no valid signed APK asset -> scan recent releases list
                        shouldTryListFallback = true
                    } else {
                        resolvedInfo = parsed
                    }
                }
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
                shouldTryListFallback = true
            }
            is ReleaseFetchOutcome.Failure -> {
                return@withContext AppUpdateCheckResult.Error(
                    message = "${latestFetch.reason} • $latestUrl",
                    queriedUrl = latestUrl
                )
            }
        }

        if (shouldTryListFallback) {
            when (val listFetch = fetchReleaseJson(listUrl)) {
                is ReleaseFetchOutcome.Success -> {
                    resolvedInfo = parseLatestReleaseFromListJson(
                        jsonText = listFetch.body,
                        fallbackHtmlUrl = fallbackHtmlUrl,
                        currentVersionName = currentVersionName
                    ) ?: return@withContext AppUpdateCheckResult.UpToDate
                }
                is ReleaseFetchOutcome.HttpError -> {
                    val detail = if (listFetch.isRateLimited) {
                        "HTTP ${listFetch.code} (rate limit) • $listUrl"
                    } else {
                        "HTTP ${listFetch.code} (fallback) • $listUrl"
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

        val info = resolvedInfo ?: return@withContext AppUpdateCheckResult.UpToDate
        if (info.apkDownloadUrl.isNullOrBlank()) {
            return@withContext AppUpdateCheckResult.UpToDate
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
            if (newestWithApk == null || isCandidateNewer(info, newestWithApk)) {
                newestWithApk = info
            }
        }
        return newestWithApk
    }

    private fun isCandidateNewer(candidate: AppUpdateInfo, existing: AppUpdateInfo): Boolean {
        val candSemVer = parseSemVer(candidate.tagName)
        val existSemVer = parseSemVer(existing.tagName)
        if (candSemVer != null && existSemVer != null) {
            val cmp = compareSemVer(candSemVer, existSemVer)
            if (cmp != 0) return cmp > 0
        }
        return candidate.publishedAtEpochMs > existing.publishedAtEpochMs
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
            if (!isValidSignedApkAssetName(name)) continue
            val url = optClean(asset, "browser_download_url")
            if (!isSafeHttpsUrl(url)) continue
            if (chosenApk == null) {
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
            apkFileName = chosenName,
            apkSizeBytes = apkSize,
            publishedAtIso = assetUpdatedIso,
            publishedAtEpochMs = assetUpdatedMs,
            updateKey = buildUpdateKey(tagName, assetUpdatedMs, currentVersionName)
        )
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
