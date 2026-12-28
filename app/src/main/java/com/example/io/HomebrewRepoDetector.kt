package com.example.io

import com.example.model.HomebrewRepoType
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class RepoDetectionErrorKind {
    HTTP_NOT_ALLOWED,
    INVALID_URL,
    PLAIN_WEBSITE_HTML,
    HTTP_STATUS,
    TIMEOUT_OR_OFFLINE,
    INVALID_JSON,
    PRIVATE_OR_UNSUPPORTED_FORGE
}

sealed interface RepoDetectionResult {
    data class SupportedRepo(
        val detectedType: HomebrewRepoType,
        val originalUrl: String,
        val resolvedApiUrl: String,
        val suggestedName: String,
        val previewCount: Int,
        val isWiiUOnly: Boolean = false
    ) : RepoDetectionResult

    data class DirectDownloadFile(
        val url: String,
        val suggestedSlug: String,
        val fileExtension: String
    ) : RepoDetectionResult

    data class Unsupported(
        val errorKind: RepoDetectionErrorKind,
        val httpCode: Int? = null,
        val detail: String? = null
    ) : RepoDetectionResult
}

/**
 * Smart Link & API Auto-Detector for custom Homebrew repositories.
 *
 * Detection priority:
 * A) OSC / libget / generic JSON feed
 * B) GitHub Repository / Releases / Search API
 * C) GitLab / Codeberg / Gitea Releases REST API
 * D) MediaWiki sites (e.g., WiiBrew or any wiki with generator="MediaWiki" or /w/api.php)
 * E) Direct .zip / .dol / .elf / .wad / .wii download link -> route to .ZIP importer
 * F) Plain HTML website without supported store/JSON/Wiki API -> clear localized explanation
 */
object HomebrewRepoDetector {

    private const val MAX_PROBE_BODY_BYTES = 512 * 1024 // 512 KiB safety cap
    private val DIRECT_FILE_EXTENSIONS = setOf(".zip", ".dol", ".elf", ".wad", ".wii")
    private val GITHUB_WEB_REGEX = Regex(
        """^https://(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?(?:/releases(?:/.*)?)?/?$""",
        RegexOption.IGNORE_CASE
    )
    private val GITLAB_WEB_REGEX = Regex(
        """^https://(?:www\.)?gitlab\.com/([A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+?)(?:\.git)?(?:/-/releases(?:/.*)?|/releases(?:/.*)?)?/?$""",
        RegexOption.IGNORE_CASE
    )
    private val CODEBERG_WEB_REGEX = Regex(
        """^https://(?:www\.)?codeberg\.org/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?(?:/releases(?:/.*)?)?/?$""",
        RegexOption.IGNORE_CASE
    )
    private val MEDIAWIKI_RSD_REGEX = Regex(
        """href\s*=\s*["']([^"']*api\.php)\?action=rsd["']""",
        RegexOption.IGNORE_CASE
    )
    private val MEDIAWIKI_META_REGEX = Regex(
        """generator["']\s+content\s*=\s*["']MediaWiki""",
        RegexOption.IGNORE_CASE
    )
    private val MEDIAWIKI_META_ALT_REGEX = Regex(
        """content\s*=\s*["']MediaWiki[^"']*["'][^>]*name\s*=\s*["']generator""",
        RegexOption.IGNORE_CASE
    )
    private val HTML_TITLE_REGEX = Regex(
        """<title[^>]*>([^<]{1,120})</title>""",
        RegexOption.IGNORE_CASE
    )

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(true)
            .followSslRedirects(false) // Never silently downgrade HTTPS -> HTTP
            .build()
    }

    /**
     * Validates that the input is strictly an HTTPS URL with a valid host.
     */
    fun validateHttpsUrl(rawUrl: String): RepoDetectionErrorKind? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return RepoDetectionErrorKind.INVALID_URL
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return RepoDetectionErrorKind.HTTP_NOT_ALLOWED
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return RepoDetectionErrorKind.INVALID_URL
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return RepoDetectionErrorKind.INVALID_URL
        val host = parsed.host
        if (host.isBlank() || !host.contains('.') || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            return RepoDetectionErrorKind.INVALID_URL
        }
        return null
    }

    /**
     * Pure helper for testing URL-based classification (GitHub / GitLab / Codeberg / Direct file / MediaWiki api.php).
     */
    internal fun resolveForgeApiUrl(cleanUrl: String): Pair<HomebrewRepoType, Pair<String, String>>? {
        val noFragment = cleanUrl.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')

        // GitHub Search API direct link
        if (noQuery.equals("https://api.github.com/search/repositories", ignoreCase = true)) {
            return HomebrewRepoType.GITHUB_SEARCH to (noFragment to "GitHub Search")
        }

        // GitHub Releases API direct link
        val ghApiMatch = Regex(
            """^https://api\.github\.com/repos/([^/]+)/([^/]+)/releases(?:/latest)?/?$""",
            RegexOption.IGNORE_CASE
        ).find(noQuery)
        if (ghApiMatch != null) {
            val repoName = ghApiMatch.groupValues[2]
            return HomebrewRepoType.GITHUB_RELEASES to (noFragment to repoName)
        }

        // GitHub Web URL -> API URL
        val ghWebMatch = GITHUB_WEB_REGEX.find(noQuery)
        if (ghWebMatch != null) {
            val owner = ghWebMatch.groupValues[1]
            val repo = ghWebMatch.groupValues[2]
            val apiUrl = "https://api.github.com/repos/$owner/$repo/releases"
            return HomebrewRepoType.GITHUB_RELEASES to (apiUrl to repo)
        }

        // GitLab Web URL -> API v4 Releases URL
        val glWebMatch = GITLAB_WEB_REGEX.find(noQuery)
        if (glWebMatch != null) {
            val projectPath = glWebMatch.groupValues[1].trimEnd('/')
            val repoName = projectPath.substringAfterLast('/')
            val encodedPath = URLEncoder.encode(projectPath, "UTF-8")
            val apiUrl = "https://gitlab.com/api/v4/projects/$encodedPath/releases"
            return HomebrewRepoType.GITLAB_RELEASES to (apiUrl to repoName)
        }

        // Codeberg Web URL -> Gitea/Forgejo API v1 Releases URL
        val cbWebMatch = CODEBERG_WEB_REGEX.find(noQuery)
        if (cbWebMatch != null) {
            val owner = cbWebMatch.groupValues[1]
            val repo = cbWebMatch.groupValues[2]
            val apiUrl = "https://codeberg.org/api/v1/repos/$owner/$repo/releases"
            return HomebrewRepoType.CODEBERG_RELEASES to (apiUrl to repo)
        }

        return null
    }

    internal fun matchDirectFileExtension(cleanUrl: String): String? {
        val pathLower = cleanUrl.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return DIRECT_FILE_EXTENSIONS.firstOrNull { pathLower.endsWith(it) }
    }

    internal fun suggestSlugFromUrl(cleanUrl: String): String {
        val lastSeg = cleanUrl.substringBefore('?').substringBefore('#')
            .substringAfterLast('/')
            .substringBeforeLast('.')
        return lastSeg.replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').ifBlank { "homebrew_app" }
    }

    internal fun isLikelyWiiUFeed(url: String, bodySample: String = ""): Boolean {
        val u = url.lowercase(Locale.US)
        if (u.contains("wiiu.cdn.fortheusers.org") || u.contains("/wiiu/")) return true
        val b = bodySample.take(4096).lowercase(Locale.US)
        return b.contains("\"wiiu\"") && b.contains("\"packages\"")
    }

    /**
     * Pure classification of a fetched HTTP payload (used by both live HTTP probe and unit tests).
     */
    internal fun classifyPayload(
        originalUrl: String,
        contentType: String?,
        body: String
    ): RepoDetectionResult {
        val ct = contentType?.lowercase(Locale.US).orEmpty()
        val trimmed = body.trim()

        // E) Direct archive/binary Content-Type
        if (ct.contains("application/zip") ||
            ct.contains("application/x-zip") ||
            ct.contains("application/octet-stream")
        ) {
            val ext = matchDirectFileExtension(originalUrl) ?: ".zip"
            return RepoDetectionResult.DirectDownloadFile(
                url = originalUrl,
                suggestedSlug = suggestSlugFromUrl(originalUrl),
                fileExtension = ext
            )
        }

        // A) JSON Feed (OSC, libget, GitHub JSON, generic array/object)
        if (ct.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return classifyJsonPayload(originalUrl, trimmed)
        }

        // D) MediaWiki HTML markers
        if (looksLikeMediaWikiHtml(trimmed)) {
            val apiUrl = extractMediaWikiApiUrl(originalUrl, trimmed)
            val title = extractHtmlTitle(trimmed) ?: hostDisplayName(originalUrl)
            if (apiUrl != null) {
                return RepoDetectionResult.SupportedRepo(
                    detectedType = HomebrewRepoType.MEDIAWIKI,
                    originalUrl = originalUrl,
                    resolvedApiUrl = apiUrl,
                    suggestedName = title,
                    previewCount = 0
                )
            }
        }

        // F) Plain HTML webpage without supported API
        if (ct.contains("text/html") ||
            trimmed.startsWith("<!doctype html", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            return RepoDetectionResult.Unsupported(RepoDetectionErrorKind.PLAIN_WEBSITE_HTML)
        }

        return RepoDetectionResult.Unsupported(RepoDetectionErrorKind.PLAIN_WEBSITE_HTML)
    }

    internal fun classifyJsonPayload(originalUrl: String, trimmedJson: String): RepoDetectionResult {
        return try {
            val hostName = hostDisplayName(originalUrl)
            when {
                trimmedJson.startsWith("[") -> {
                    val arr = JSONArray(trimmedJson)
                    if (arr.length() == 0) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.OSC_JSON,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = hostName,
                            previewCount = 0
                        )
                    }
                    val first = arr.optJSONObject(0)
                    if (first != null && first.has("tag_name") && first.has("assets")) {
                        val type = when {
                            originalUrl.contains("gitlab.com", ignoreCase = true) -> HomebrewRepoType.GITLAB_RELEASES
                            originalUrl.contains("codeberg.org", ignoreCase = true) -> HomebrewRepoType.CODEBERG_RELEASES
                            else -> HomebrewRepoType.GITHUB_RELEASES
                        }
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = type,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = hostName,
                            previewCount = arr.length()
                        )
                    }
                    RepoDetectionResult.SupportedRepo(
                        detectedType = HomebrewRepoType.OSC_JSON,
                        originalUrl = originalUrl,
                        resolvedApiUrl = originalUrl,
                        suggestedName = hostName,
                        previewCount = arr.length()
                    )
                }

                trimmedJson.startsWith("{") -> {
                    val root = JSONObject(trimmedJson)
                    // MediaWiki siteinfo/query JSON
                    if (root.has("query") && originalUrl.contains("api.php", ignoreCase = true)) {
                        val siteName = root.optJSONObject("query")
                            ?.optJSONObject("general")
                            ?.optString("sitename")
                            ?.takeIf { it.isNotBlank() }
                            ?: hostName
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.MEDIAWIKI,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl.substringBefore('?'),
                            suggestedName = siteName,
                            previewCount = 0
                        )
                    }
                    // libget JSON (`{ "packages": [...] }`)
                    val packages = root.optJSONArray("packages")
                    if (packages != null) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.LIBGET_JSON,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = root.optString("name").ifBlank { hostName },
                            previewCount = packages.length(),
                            isWiiUOnly = isLikelyWiiUFeed(originalUrl, trimmedJson)
                        )
                    }
                    // GitHub Search JSON (`{ "items": [...] }`)
                    val items = root.optJSONArray("items")
                    if (items != null && originalUrl.contains("api.github.com", ignoreCase = true)) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.GITHUB_SEARCH,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = "GitHub Search",
                            previewCount = items.length()
                        )
                    }
                    // GitHub single release JSON
                    if (root.has("tag_name") && root.has("assets")) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.GITHUB_RELEASES,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = hostName,
                            previewCount = 1
                        )
                    }
                    // OSC / generic wrapper (`contents` / `apps` / single app object with URL)
                    val listArr = root.optJSONArray("contents") ?: root.optJSONArray("apps")
                    if (listArr != null) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.OSC_JSON,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = root.optString("name").ifBlank { hostName },
                            previewCount = listArr.length()
                        )
                    }
                    if (root.has("name") && (root.has("url") || root.has("zip_url") || root.has("assets"))) {
                        return RepoDetectionResult.SupportedRepo(
                            detectedType = HomebrewRepoType.OSC_JSON,
                            originalUrl = originalUrl,
                            resolvedApiUrl = originalUrl,
                            suggestedName = root.optString("name").ifBlank { hostName },
                            previewCount = 1
                        )
                    }
                    RepoDetectionResult.Unsupported(RepoDetectionErrorKind.INVALID_JSON)
                }

                else -> RepoDetectionResult.Unsupported(RepoDetectionErrorKind.INVALID_JSON)
            }
        } catch (_: JSONException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.INVALID_JSON)
        }
    }

    internal fun looksLikeMediaWikiHtml(html: String): Boolean {
        if (html.isBlank()) return false
        return MEDIAWIKI_META_REGEX.containsMatchIn(html) ||
            MEDIAWIKI_META_ALT_REGEX.containsMatchIn(html) ||
            html.contains("/w/api.php", ignoreCase = true) ||
            MEDIAWIKI_RSD_REGEX.containsMatchIn(html)
    }

    internal fun extractMediaWikiApiUrl(pageUrl: String, html: String): String? {
        val parsed = pageUrl.toHttpUrlOrNull() ?: return null
        val origin = "https://${parsed.host}" + if (parsed.port != 443) ":${parsed.port}" else ""

        val rsdHref = MEDIAWIKI_RSD_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()
        if (!rsdHref.isNullOrBlank()) {
            val resolved = when {
                rsdHref.startsWith("https://", ignoreCase = true) -> rsdHref
                rsdHref.startsWith("//") -> "https:$rsdHref"
                rsdHref.startsWith("/") -> "$origin$rsdHref"
                else -> "$origin/$rsdHref"
            }
            if (validateHttpsUrl(resolved) == null) return resolved
        }

        if (html.contains("/w/api.php", ignoreCase = true)) {
            return "$origin/w/api.php"
        }
        return "$origin/w/api.php"
    }

    /**
     * Performs real live HTTPS probing (timeout 6–8 s) and auto-detects the source type in order A–F.
     */
    suspend fun detect(rawUrl: String): RepoDetectionResult = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        val validationError = validateHttpsUrl(cleanUrl)
        if (validationError != null) {
            return@withContext RepoDetectionResult.Unsupported(validationError)
        }

        // E) Direct .zip / .dol / .elf / .wad / .wii URL check first (HEAD / tiny probe)
        val directExt = matchDirectFileExtension(cleanUrl)
        if (directExt != null) {
            return@withContext probeDirectFile(cleanUrl, directExt)
        }

        // B & C) Known GitHub / GitLab / Codeberg URL patterns
        val forgeMatch = resolveForgeApiUrl(cleanUrl)
        if (forgeMatch != null) {
            val (forgeType, apiAndName) = forgeMatch
            val (apiUrl, defaultName) = apiAndName
            return@withContext probeForgeEndpoint(cleanUrl, forgeType, apiUrl, defaultName)
        }

        // D) Direct MediaWiki api.php endpoint
        if (cleanUrl.substringBefore('?').endsWith("/api.php", ignoreCase = true)) {
            return@withContext probeMediaWikiApi(cleanUrl, cleanUrl.substringBefore('?'))
        }

        // General HTTPS probe (handles A: OSC/libget JSON, D: MediaWiki HTML, E: binary Content-Type, F: plain HTML)
        try {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
                .header("Accept", "application/json, text/html;q=0.8, */*;q=0.5")
                .build()

            probeClient.newCall(req).execute().use { resp ->
                if (resp.isRedirect) {
                    val loc = resp.header("Location").orEmpty()
                    if (loc.startsWith("http://", ignoreCase = true)) {
                        return@withContext RepoDetectionResult.Unsupported(RepoDetectionErrorKind.HTTP_NOT_ALLOWED)
                    }
                }
                if (!resp.isSuccessful) {
                    return@withContext RepoDetectionResult.Unsupported(
                        errorKind = RepoDetectionErrorKind.HTTP_STATUS,
                        httpCode = resp.code
                    )
                }
                val contentType = resp.header("Content-Type")
                val ctLower = contentType?.lowercase(Locale.US).orEmpty()
                if (ctLower.contains("application/zip") ||
                    ctLower.contains("application/x-zip") ||
                    ctLower.contains("application/octet-stream")
                ) {
                    return@withContext RepoDetectionResult.DirectDownloadFile(
                        url = cleanUrl,
                        suggestedSlug = suggestSlugFromUrl(cleanUrl),
                        fileExtension = matchDirectFileExtension(cleanUrl) ?: ".zip"
                    )
                }

                val snippet = readBoundedUtf8(resp)
                val initial = classifyPayload(cleanUrl, contentType, snippet)

                // If MediaWiki HTML was detected, verify its discovered api.php live!
                if (initial is RepoDetectionResult.SupportedRepo &&
                    initial.detectedType == HomebrewRepoType.MEDIAWIKI
                ) {
                    return@withContext probeMediaWikiApi(cleanUrl, initial.resolvedApiUrl)
                }
                initial
            }
        } catch (e: SocketTimeoutException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        } catch (e: UnknownHostException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        } catch (e: IOException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        } catch (e: Exception) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.PLAIN_WEBSITE_HTML, detail = e.message)
        }
    }

    private fun probeDirectFile(cleanUrl: String, ext: String): RepoDetectionResult {
        return try {
            val headReq = Request.Builder()
                .url(cleanUrl)
                .head()
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
                .build()
            probeClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 405) {
                    RepoDetectionResult.DirectDownloadFile(
                        url = cleanUrl,
                        suggestedSlug = suggestSlugFromUrl(cleanUrl),
                        fileExtension = ext
                    )
                } else {
                    RepoDetectionResult.Unsupported(
                        errorKind = RepoDetectionErrorKind.HTTP_STATUS,
                        httpCode = resp.code
                    )
                }
            }
        } catch (e: IOException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        }
    }

    private fun probeForgeEndpoint(
        originalUrl: String,
        forgeType: HomebrewRepoType,
        apiUrl: String,
        defaultName: String
    ): RepoDetectionResult {
        return try {
            val accept = when (forgeType) {
                HomebrewRepoType.GITHUB_RELEASES, HomebrewRepoType.GITHUB_SEARCH -> "application/vnd.github+json"
                else -> "application/json"
            }
            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
                .header("Accept", accept)
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val kind = if (forgeType == HomebrewRepoType.GITLAB_RELEASES ||
                        forgeType == HomebrewRepoType.CODEBERG_RELEASES
                    ) {
                        RepoDetectionErrorKind.PRIVATE_OR_UNSUPPORTED_FORGE
                    } else {
                        RepoDetectionErrorKind.HTTP_STATUS
                    }
                    return RepoDetectionResult.Unsupported(kind, httpCode = resp.code)
                }
                val body = readBoundedUtf8(resp).trim()
                val count = when {
                    forgeType == HomebrewRepoType.GITHUB_SEARCH -> {
                        val root = JSONObject(body)
                        root.optJSONArray("items")?.length() ?: 0
                    }
                    body.startsWith("[") -> JSONArray(body).length()
                    body.startsWith("{") -> 1
                    else -> return RepoDetectionResult.Unsupported(RepoDetectionErrorKind.INVALID_JSON)
                }
                RepoDetectionResult.SupportedRepo(
                    detectedType = forgeType,
                    originalUrl = originalUrl,
                    resolvedApiUrl = apiUrl,
                    suggestedName = defaultName,
                    previewCount = count
                )
            }
        } catch (_: JSONException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.INVALID_JSON)
        } catch (e: IOException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        }
    }

    private fun probeMediaWikiApi(originalUrl: String, apiBaseUrl: String): RepoDetectionResult {
        return try {
            val probeUrl = "$apiBaseUrl?action=query&meta=siteinfo&format=json"
            val req = Request.Builder()
                .url(probeUrl)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
                .header("Accept", "application/json")
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return RepoDetectionResult.Unsupported(
                        errorKind = RepoDetectionErrorKind.HTTP_STATUS,
                        httpCode = resp.code
                    )
                }
                val body = readBoundedUtf8(resp).trim()
                val root = JSONObject(body)
                val general = root.optJSONObject("query")?.optJSONObject("general")
                    ?: return RepoDetectionResult.Unsupported(RepoDetectionErrorKind.PLAIN_WEBSITE_HTML)
                val siteName = general.optString("sitename").ifBlank { hostDisplayName(originalUrl) }
                RepoDetectionResult.SupportedRepo(
                    detectedType = HomebrewRepoType.MEDIAWIKI,
                    originalUrl = originalUrl,
                    resolvedApiUrl = apiBaseUrl,
                    suggestedName = siteName,
                    previewCount = 0
                )
            }
        } catch (_: JSONException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.PLAIN_WEBSITE_HTML)
        } catch (e: IOException) {
            RepoDetectionResult.Unsupported(RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE, detail = e.message)
        }
    }

    private fun readBoundedUtf8(resp: okhttp3.Response): String {
        val source = resp.body?.source() ?: return ""
        source.request(MAX_PROBE_BODY_BYTES.toLong())
        val buffer = source.buffer.clone()
        val toRead = minOf(buffer.size, MAX_PROBE_BODY_BYTES.toLong())
        return buffer.readUtf8(toRead)
    }

    private fun extractHtmlTitle(html: String): String? {
        return HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun hostDisplayName(url: String): String {
        val host = url.toHttpUrlOrNull()?.host ?: return "Custom Repo"
        return host.removePrefix("www.").substringBefore('.').replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
        }
    }
}
