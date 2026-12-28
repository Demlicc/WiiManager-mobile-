package com.example.io

import android.content.Context
import com.example.model.CuratedGitHubRepo
import com.example.model.CustomHomebrewRepo
import com.example.model.GitHubFeedStatus
import com.example.model.HomebrewApp
import com.example.model.HomebrewCategory
import com.example.model.HomebrewSource
import com.example.model.Mq1Naming
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class GitHubReleasesFetchResult(
    val apps: List<HomebrewApp>,
    val status: GitHubFeedStatus,
    val fromCache: Boolean = false,
    val errorDetail: String? = null
)

data class CustomRepoFetchResult(
    val repo: CustomHomebrewRepo,
    val apps: List<HomebrewApp>,
    val errorDetail: String? = null
)

object HomebrewMultiSourceClient {

    const val USER_AGENT = "WiiManagerMobile"
    const val GITHUB_CACHE_TTL_MS = 45L * 60L * 1000L // 45 minutes
    private const val GITHUB_CACHE_FILE = "github_releases_cache_v1.json"

    val CURATED_GITHUB_REPOS: List<CuratedGitHubRepo> = listOf(
        CuratedGitHubRepo(
            owner = "wiidev",
            repo = "usbloadergx",
            slug = "usbloadergx",
            displayName = "USB Loader GX",
            category = HomebrewCategory.UTILITIES,
            fallbackDescription = "Launch Wii & GameCube backups from USB/SD with cover art and emuNAND support."
        ),
        CuratedGitHubRepo(
            owner = "DacoTaco",
            repo = "priiloader",
            slug = "priiloader",
            displayName = "Priiloader",
            category = HomebrewCategory.UTILITIES,
            fallbackDescription = "Boot-level brick protection and System Menu hacks for Wii."
        ),
        CuratedGitHubRepo(
            owner = "Extrems",
            repo = "Not64",
            slug = "not64",
            displayName = "Not64",
            category = HomebrewCategory.EMULATORS,
            fallbackDescription = "Enhanced Nintendo 64 emulator fork for Wii and GameCube."
        ),
        CuratedGitHubRepo(
            owner = "niuus",
            repo = "Snes9xRX",
            slug = "snes9xrx",
            displayName = "Snes9x RX",
            category = HomebrewCategory.EMULATORS,
            fallbackDescription = "Super Nintendo emulator fork with improved timing and Wii UI."
        ),
        CuratedGitHubRepo(
            owner = "niuus",
            repo = "FCEUltraRX",
            slug = "fceultrarx",
            displayName = "FCE Ultra RX",
            category = HomebrewCategory.EMULATORS,
            fallbackDescription = "NES / Famicom emulator fork based on FCE Ultra GX."
        ),
        CuratedGitHubRepo(
            owner = "wiiflow",
            repo = "WiiFlow_Lite",
            slug = "wiiflow_lite",
            displayName = "WiiFlow Lite",
            category = HomebrewCategory.UTILITIES,
            fallbackDescription = "CoverFlow-based Wii, GameCube & emulator loader."
        ),
        CuratedGitHubRepo(
            owner = "FIX94",
            repo = "Nintendont",
            slug = "nintendont",
            displayName = "Nintendont",
            category = HomebrewCategory.UTILITIES,
            fallbackDescription = "Run GameCube ISOs from USB/SD natively on Wii and vWii.",
            fallbackDirectDolUrl = "https://raw.githubusercontent.com/FIX94/Nintendont/master/loader/loader.dol"
        )
    )

    private val httpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 6
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    @Volatile
    private var memoryCacheTimestampMs: Long = 0L

    @Volatile
    private var memoryCachedApps: List<HomebrewApp> = emptyList()

    @Volatile
    private var lastRateLimitTimestampMs: Long = 0L

    fun isValidHttpsRepoUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val afterScheme = trimmed.substringAfter("://")
        return afterScheme.isNotBlank() && afterScheme.contains('.') && !afterScheme.contains(' ')
    }

    suspend fun fetchCuratedGitHubReleases(
        context: Context,
        forceRefresh: Boolean = false
    ): GitHubReleasesFetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // Try in-memory cache first
        if (!forceRefresh && memoryCachedApps.isNotEmpty() && (now - memoryCacheTimestampMs) < GITHUB_CACHE_TTL_MS) {
            return@withContext GitHubReleasesFetchResult(
                apps = memoryCachedApps,
                status = GitHubFeedStatus.OK,
                fromCache = true
            )
        }

        // Try disk cache if memory cache is cold
        val diskCache = readDiskCache(context)
        if (!forceRefresh && diskCache != null && (now - diskCache.first) < GITHUB_CACHE_TTL_MS && diskCache.second.isNotEmpty()) {
            memoryCacheTimestampMs = diskCache.first
            memoryCachedApps = diskCache.second
            return@withContext GitHubReleasesFetchResult(
                apps = diskCache.second,
                status = GitHubFeedStatus.OK,
                fromCache = true
            )
        }

        // Protect against rapid retry storms right after a 403/429 rate-limit response
        if (lastRateLimitTimestampMs > 0L && (now - lastRateLimitTimestampMs) < 90_000L) {
            val fallback = memoryCachedApps.ifEmpty { diskCache?.second.orEmpty() }
            return@withContext GitHubReleasesFetchResult(
                apps = fallback,
                status = GitHubFeedStatus.RATE_LIMITED,
                fromCache = fallback.isNotEmpty(),
                errorDetail = "HTTP 403/429"
            )
        }

        var hitRateLimit = false
        var rateLimitDetail: String? = null
        var lastError: String? = null

        val fetched = coroutineScope {
            CURATED_GITHUB_REPOS.map { spec ->
                async {
                    try {
                        fetchSingleGitHubRepo(spec)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (rl: GitHubRateLimitException) {
                        hitRateLimit = true
                        rateLimitDetail = rl.message
                        null
                    } catch (e: Exception) {
                        lastError = e.message
                        // Provide direct loader.dol fallback for Nintendont if API fails or no release exists
                        spec.fallbackDirectDolUrl?.let { buildDirectDolFallbackApp(spec, it) }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (hitRateLimit) {
            lastRateLimitTimestampMs = now
            val fallbackApps = if (fetched.isNotEmpty()) fetched else memoryCachedApps.ifEmpty { diskCache?.second.orEmpty() }
            return@withContext GitHubReleasesFetchResult(
                apps = fallbackApps,
                status = GitHubFeedStatus.RATE_LIMITED,
                fromCache = fetched.isEmpty() && fallbackApps.isNotEmpty(),
                errorDetail = rateLimitDetail ?: "HTTP 403/429"
            )
        }

        if (fetched.isEmpty()) {
            val cachedFallback = memoryCachedApps.ifEmpty { diskCache?.second.orEmpty() }
            return@withContext GitHubReleasesFetchResult(
                apps = cachedFallback,
                status = if (cachedFallback.isNotEmpty()) GitHubFeedStatus.OK else GitHubFeedStatus.ERROR,
                fromCache = cachedFallback.isNotEmpty(),
                errorDetail = lastError ?: "No GitHub releases reachable"
            )
        }

        memoryCacheTimestampMs = now
        memoryCachedApps = fetched
        writeDiskCache(context, now, fetched)
        GitHubReleasesFetchResult(
            apps = fetched,
            status = GitHubFeedStatus.OK,
            fromCache = false
        )
    }

    private fun fetchSingleGitHubRepo(spec: CuratedGitHubRepo): HomebrewApp? {
        val url = "https://api.github.com/repos/${spec.owner}/${spec.repo}/releases/latest"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github+json")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val code = resp.code
            if (code == 429 || (code == 403 && resp.header("X-RateLimit-Remaining") == "0")) {
                throw GitHubRateLimitException("GitHub API rate limit reached (HTTP $code)")
            }
            if (code == 403) {
                throw GitHubRateLimitException("GitHub API forbidden / rate limit (HTTP 403)")
            }
            if (code == 404) {
                return spec.fallbackDirectDolUrl?.let { buildDirectDolFallbackApp(spec, it) }
            }
            if (!resp.isSuccessful) {
                throw IOException("GitHub API HTTP $code for ${spec.owner}/${spec.repo}")
            }
            val bodyStr = resp.body?.string() ?: return spec.fallbackDirectDolUrl?.let {
                buildDirectDolFallbackApp(spec, it)
            }
            return parseGitHubReleaseJson(bodyStr, spec)
                ?: spec.fallbackDirectDolUrl?.let { buildDirectDolFallbackApp(spec, it) }
        }
    }

    internal fun parseGitHubReleaseJson(jsonText: String, spec: CuratedGitHubRepo): HomebrewApp? {
        val obj = JSONObject(jsonText)
        val rawTag = optClean(obj, "tag_name").ifBlank { optClean(obj, "name") }
        val version = rawTag.removePrefix("v").removePrefix("V").ifBlank { "latest" }
        val bodyText = optClean(obj, "body")
            .lineSequence()
            .map { it.trim().trimStart('#', '*', '-', ' ') }
            .firstOrNull { it.isNotBlank() && !it.startsWith("![") }
            ?.take(160)
            .orEmpty()

        val assets = obj.optJSONArray("assets") ?: JSONArray()
        val chosenAsset = selectBestReleaseAsset(assets)
        val directDolUrl = spec.fallbackDirectDolUrl

        if (chosenAsset == null) {
            return directDolUrl?.let { buildDirectDolFallbackApp(spec, it, versionOverride = version) }
        }

        val assetUrl = optClean(chosenAsset, "browser_download_url")
        val assetName = optClean(chosenAsset, "name").lowercase(Locale.US)
        val assetSize = HomebrewClient.extractPositiveSizeBytes(chosenAsset)
        if (assetUrl.isBlank()) {
            return directDolUrl?.let { buildDirectDolFallbackApp(spec, it, versionOverride = version) }
        }

        val authorObj = obj.optJSONObject("author")
        val resolvedIconUrl = HomebrewImageLoader.normalizeIconUrl(optClean(authorObj, "avatar_url"))
            ?: HomebrewImageLoader.githubOwnerAvatarUrl(spec.owner)

        val isDirectDol = assetName.endsWith(".dol") || assetName.endsWith(".elf")
        return HomebrewApp(
            slug = spec.slug,
            name = spec.displayName,
            author = spec.owner,
            version = version,
            category = spec.category,
            shortDescription = bodyText.ifBlank { spec.fallbackDescription },
            longDescription = optClean(obj, "body").ifBlank { spec.fallbackDescription },
            downloadsCount = chosenAsset.optInt("download_count", 0),
            iconUrl = resolvedIconUrl,
            archiveUrl = assetUrl,
            archiveSizeBytes = assetSize,
            archiveMd5Hex = null,
            binaryUrl = if (isDirectDol) assetUrl else directDolUrl,
            metaUrl = null,
            source = HomebrewSource.GITHUB,
            sourceBadgeLabel = HomebrewSource.GITHUB.defaultBadge,
            sourceRepoId = "${spec.owner}/${spec.repo}",
            assetIsDirectDol = isDirectDol
        )
    }

    private fun selectBestReleaseAsset(assets: JSONArray): JSONObject? {
        var bestZip: JSONObject? = null
        var bestDol: JSONObject? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = optClean(asset, "name").lowercase(Locale.US)
            val url = optClean(asset, "browser_download_url")
            if (url.isBlank()) continue

            val looksNonWii = name.contains("source") ||
                name.contains("debug") ||
                name.contains("win32") ||
                name.contains("windows") ||
                name.contains("linux") ||
                name.contains("macos") ||
                name.endsWith(".sha256") ||
                name.endsWith(".md5") ||
                name.endsWith(".txt")
            if (looksNonWii) continue

            when {
                name.endsWith(".zip") -> {
                    val isPreferred = name.contains("wii") || !name.contains("gc")
                    if (bestZip == null || isPreferred) bestZip = asset
                }
                name.endsWith(".dol") || name.endsWith(".elf") -> {
                    if (bestDol == null) bestDol = asset
                }
            }
        }
        return bestZip ?: bestDol
    }

    private fun buildDirectDolFallbackApp(
        spec: CuratedGitHubRepo,
        dolUrl: String,
        versionOverride: String = "latest"
    ): HomebrewApp = HomebrewApp(
        slug = spec.slug,
        name = spec.displayName,
        author = spec.owner,
        version = versionOverride,
        category = spec.category,
        shortDescription = spec.fallbackDescription,
        longDescription = spec.fallbackDescription,
        downloadsCount = 0,
        iconUrl = HomebrewImageLoader.githubOwnerAvatarUrl(spec.owner),
        archiveUrl = dolUrl,
        archiveSizeBytes = 0L,
        archiveMd5Hex = null,
        binaryUrl = dolUrl,
        metaUrl = null,
        source = HomebrewSource.GITHUB,
        sourceBadgeLabel = HomebrewSource.GITHUB.defaultBadge,
        sourceRepoId = "${spec.owner}/${spec.repo}",
        assetIsDirectDol = true
    )

    suspend fun fetchCustomRepos(repos: List<CustomHomebrewRepo>): List<CustomRepoFetchResult> =
        withContext(Dispatchers.IO) {
            val active = repos.filter { it.enabled }
            if (active.isEmpty()) return@withContext emptyList()
            coroutineScope {
                active.map { repo ->
                    async {
                        if (!isValidHttpsRepoUrl(repo.url)) {
                            return@async CustomRepoFetchResult(
                                repo = repo,
                                apps = emptyList(),
                                errorDetail = "HTTPS required"
                            )
                        }
                        try {
                            val req = Request.Builder()
                                .url(repo.url.trim())
                                .header("User-Agent", USER_AGENT)
                                .header("Accept", "application/json")
                                .build()
                            httpClient.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) {
                                    throw IOException("HTTP ${resp.code}")
                                }
                                val body = resp.body?.string().orEmpty()
                                if (body.isBlank()) {
                                    throw IOException("Empty JSON response")
                                }
                                val parsed = parseCustomRepoJson(body, repo)
                                CustomRepoFetchResult(repo = repo, apps = parsed)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            CustomRepoFetchResult(
                                repo = repo,
                                apps = emptyList(),
                                errorDetail = e.message ?: "Invalid JSON or network error"
                            )
                        }
                    }
                }.awaitAll()
            }
        }

    /**
     * Supports:
     * - OSC JSON array (`[{ slug, name, version, description: {short,long}, assets: {archive:{url}, icon:{url}} }]`)
     * - Generic JSON array (`[{ name/display_name, version, description, url/zip_url, icon_url, category }]`)
     * - Wrapper object (`{ "contents": [...] }`, `{ "apps": [...] }`, `{ "packages": [...] }`)
     */
    internal fun parseCustomRepoJson(jsonText: String, repo: CustomHomebrewRepo): List<HomebrewApp> {
        val trimmed = jsonText.trim()
        val array: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("contents")
                    ?: root.optJSONArray("apps")
                    ?: root.optJSONArray("packages")
                    ?: JSONArray().put(root)
            }
            else -> throw IOException("JSON must be an array or object")
        }

        val list = ArrayList<HomebrewApp>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = optClean(obj, "display_name")
                .ifBlank { optClean(obj, "name") }
            if (name.isBlank()) continue

            val assets = obj.optJSONObject("assets")
            val archiveUrl = optClean(obj, "url")
                .ifBlank { optClean(obj, "zip_url") }
                .ifBlank { optClean(obj, "archive_url") }
                .ifBlank { optClean(assets?.optJSONObject("archive"), "url") }
                .ifBlank { optClean(assets?.optJSONObject("binary"), "url") }
            if (archiveUrl.isBlank() || !archiveUrl.startsWith("https://", ignoreCase = true)) continue

            val rawSlug = optClean(obj, "slug")
                .ifBlank { Mq1Naming.sanitizeName(name).lowercase(Locale.US).replace(' ', '_') }
                .ifBlank { "custom_${i + 1}" }

            val descObj = obj.optJSONObject("description")
            val shortDesc = if (descObj != null) {
                optClean(descObj, "short").ifBlank { optClean(descObj, "long").take(120) }
            } else {
                optClean(obj, "description").ifBlank { optClean(obj, "short_description") }
            }
            val longDesc = if (descObj != null) {
                optClean(descObj, "long").ifBlank { shortDesc }
            } else {
                optClean(obj, "long_description").ifBlank { shortDesc }
            }

            val urlObj = obj.optJSONObject("url")
            val authorObj = obj.optJSONObject("author")
            val iconUrl = listOf(
                optClean(obj, "icon_url"),
                optClean(urlObj, "icon"),
                optClean(assets?.optJSONObject("icon"), "url"),
                optClean(authorObj, "avatar_url")
            ).firstNotNullOfOrNull { HomebrewImageLoader.normalizeIconUrl(it) }

            val binaryUrl = optClean(obj, "binary_url")
                .ifBlank { optClean(assets?.optJSONObject("binary"), "url") }
                .takeIf { it.startsWith("https://", ignoreCase = true) }

            val sizeBytes = HomebrewClient.extractPositiveSizeBytes(
                assets?.optJSONObject("archive"),
                obj,
                assets?.optJSONObject("binary"),
                assets
            )

            val isDol = archiveUrl.substringBefore('?').lowercase(Locale.US).let {
                it.endsWith(".dol") || it.endsWith(".elf")
            }

            list.add(
                HomebrewApp(
                    slug = rawSlug,
                    name = name,
                    author = optClean(obj, "author").ifBlank { repo.name },
                    version = optClean(obj, "version").ifBlank { "—" },
                    category = HomebrewCategory.fromApi(optClean(obj, "category").ifBlank { "utilities" }),
                    shortDescription = shortDesc,
                    longDescription = longDesc,
                    downloadsCount = obj.optInt("downloads", 0),
                    iconUrl = iconUrl,
                    archiveUrl = archiveUrl,
                    archiveSizeBytes = sizeBytes,
                    archiveMd5Hex = optClean(assets?.optJSONObject("archive"), "hash").takeIf { it.isNotBlank() },
                    binaryUrl = binaryUrl,
                    metaUrl = optClean(assets?.optJSONObject("meta"), "url").takeIf { it.startsWith("https://", ignoreCase = true) },
                    source = HomebrewSource.CUSTOM,
                    sourceBadgeLabel = HomebrewSource.CUSTOM.defaultBadge,
                    sourceRepoId = repo.id,
                    assetIsDirectDol = isDol
                )
            )
        }
        return list
    }

    private fun optClean(obj: JSONObject?, key: String): String {
        if (obj == null || obj.isNull(key)) return ""
        val value = obj.optString(key, "").trim()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }

    private fun readDiskCache(context: Context): Pair<Long, List<HomebrewApp>>? = runCatching {
        val file = File(context.cacheDir, GITHUB_CACHE_FILE)
        if (!file.exists()) return@runCatching null
        val root = JSONObject(file.readText())
        val ts = root.optLong("timestamp", 0L)
        val arr = root.optJSONArray("apps") ?: return@runCatching null
        val list = ArrayList<HomebrewApp>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                HomebrewApp(
                    slug = o.optString("slug"),
                    name = o.optString("name"),
                    author = o.optString("author"),
                    version = o.optString("version"),
                    category = HomebrewCategory.fromApi(o.optString("category")),
                    shortDescription = o.optString("shortDescription"),
                    longDescription = o.optString("longDescription"),
                    downloadsCount = o.optInt("downloadsCount", 0),
                    iconUrl = HomebrewImageLoader.normalizeIconUrl(optClean(o, "iconUrl"))
                        ?: HomebrewImageLoader.githubOwnerAvatarUrl(o.optString("author")),
                    archiveUrl = o.optString("archiveUrl"),
                    archiveSizeBytes = o.optLong("archiveSizeBytes", 0L),
                    archiveMd5Hex = null,
                    binaryUrl = optClean(o, "binaryUrl").takeIf { it.isNotBlank() },
                    source = HomebrewSource.GITHUB,
                    sourceBadgeLabel = HomebrewSource.GITHUB.defaultBadge,
                    sourceRepoId = optClean(o, "sourceRepoId").takeIf { it.isNotBlank() },
                    assetIsDirectDol = o.optBoolean("assetIsDirectDol", false)
                )
            )
        }
        ts to list
    }.getOrNull()

    private fun writeDiskCache(context: Context, timestampMs: Long, apps: List<HomebrewApp>) {
        runCatching {
            val arr = JSONArray()
            apps.forEach { app ->
                arr.put(
                    JSONObject().apply {
                        put("slug", app.slug)
                        put("name", app.name)
                        put("author", app.author)
                        put("version", app.version)
                        put("category", app.category.apiSlug)
                        put("shortDescription", app.shortDescription)
                        put("longDescription", app.longDescription)
                        put("downloadsCount", app.downloadsCount)
                        put("iconUrl", app.iconUrl.orEmpty())
                        put("archiveUrl", app.archiveUrl)
                        put("archiveSizeBytes", app.archiveSizeBytes)
                        put("binaryUrl", app.binaryUrl.orEmpty())
                        put("sourceRepoId", app.sourceRepoId.orEmpty())
                        put("assetIsDirectDol", app.assetIsDirectDol)
                    }
                )
            }
            val root = JSONObject().apply {
                put("timestamp", timestampMs)
                put("apps", arr)
            }
            File(context.cacheDir, GITHUB_CACHE_FILE).writeText(root.toString())
        }
    }

    private class GitHubRateLimitException(message: String) : IOException(message)
}
