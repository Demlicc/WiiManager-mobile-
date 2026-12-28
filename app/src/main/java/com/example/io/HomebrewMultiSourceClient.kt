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
            .followSslRedirects(false)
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
                        fetchSingleCustomRepo(repo)
                    }
                }.awaitAll()
            }
        }

    internal suspend fun fetchSingleCustomRepo(repo: CustomHomebrewRepo): CustomRepoFetchResult =
        withContext(Dispatchers.IO) {
            val targetUrl = repo.effectiveApiUrl.trim()
            if (!isValidHttpsRepoUrl(targetUrl)) {
                return@withContext CustomRepoFetchResult(
                    repo = repo,
                    apps = emptyList(),
                    errorDetail = "HTTPS required"
                )
            }
            try {
                when (repo.repoType) {
                    com.example.model.HomebrewRepoType.MEDIAWIKI -> {
                        val wikiApps = fetchMediaWikiRepo(repo, targetUrl)
                        CustomRepoFetchResult(repo = repo, apps = wikiApps)
                    }

                    com.example.model.HomebrewRepoType.GITHUB_RELEASES -> {
                        val apps = fetchGitHubCustomReleases(repo, targetUrl)
                        CustomRepoFetchResult(repo = repo, apps = apps)
                    }

                    com.example.model.HomebrewRepoType.GITHUB_SEARCH -> {
                        val apps = fetchGitHubSearchRepos(repo, targetUrl)
                        CustomRepoFetchResult(repo = repo, apps = apps)
                    }

                    com.example.model.HomebrewRepoType.GITLAB_RELEASES -> {
                        val apps = fetchGitLabCustomReleases(repo, targetUrl)
                        CustomRepoFetchResult(repo = repo, apps = apps)
                    }

                    com.example.model.HomebrewRepoType.CODEBERG_RELEASES -> {
                        val apps = fetchCodebergCustomReleases(repo, targetUrl)
                        CustomRepoFetchResult(repo = repo, apps = apps)
                    }

                    com.example.model.HomebrewRepoType.LIBGET_JSON -> {
                        val body = executeJsonGet(targetUrl, accept = "application/json")
                        val parsed = parseLibgetRepoJson(body, repo)
                        CustomRepoFetchResult(repo = repo, apps = parsed)
                    }

                    com.example.model.HomebrewRepoType.UNSUPPORTED,
                    com.example.model.HomebrewRepoType.DIRECT_FILE -> {
                        CustomRepoFetchResult(
                            repo = repo,
                            apps = emptyList(),
                            errorDetail = "Unsupported source type"
                        )
                    }

                    com.example.model.HomebrewRepoType.OSC_JSON -> {
                        // Also allow smart URL resolution if a legacy repo saved a github.com/owner/repo URL
                        val forgeFallback = HomebrewRepoDetector.resolveForgeApiUrl(targetUrl)
                        if (forgeFallback != null) {
                            val resolvedRepo = repo.copy(
                                repoType = forgeFallback.first,
                                resolvedApiUrl = forgeFallback.second.first
                            )
                            return@withContext fetchSingleCustomRepo(resolvedRepo)
                        }
                        val body = executeJsonGet(targetUrl, accept = "application/json")
                        val trimmed = body.trim()
                        if (trimmed.startsWith("<!doctype html", ignoreCase = true) ||
                            trimmed.startsWith("<html", ignoreCase = true)
                        ) {
                            throw IOException("HTML webpage without supported Store/JSON/Wiki API")
                        }
                        val parsed = if (trimmed.startsWith("{") && JSONObject(trimmed).has("packages")) {
                            parseLibgetRepoJson(trimmed, repo)
                        } else {
                            parseCustomRepoJson(trimmed, repo)
                        }
                        CustomRepoFetchResult(repo = repo, apps = parsed)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                CustomRepoFetchResult(
                    repo = repo,
                    apps = emptyList(),
                    errorDetail = e.message ?: "Invalid response or network error"
                )
            }
        }

    private fun executeJsonGet(url: String, accept: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", accept)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) {
                throw IOException("Empty response")
            }
            return body
        }
    }

    private fun fetchGitHubCustomReleases(repo: CustomHomebrewRepo, apiUrl: String): List<HomebrewApp> {
        val body = executeJsonGet(apiUrl, accept = "application/vnd.github+json").trim()
        val releaseObjects = when {
            body.startsWith("[") -> {
                val arr = JSONArray(body)
                (0 until minOf(arr.length(), 8)).mapNotNull { arr.optJSONObject(it) }
            }
            body.startsWith("{") -> listOf(JSONObject(body))
            else -> throw IOException("Invalid GitHub Releases JSON")
        }
        val repoWebUrl = repo.url.takeIf {
            it.startsWith("https://github.com/", ignoreCase = true)
        } ?: extractGitHubWebFromApiUrl(apiUrl)
        val ownerFallback = repoWebUrl
            ?.removePrefix("https://github.com/")
            ?.substringBefore('/')
            ?.takeIf { it.isNotBlank() }
            ?: repo.name

        val results = ArrayList<HomebrewApp>()
        for (obj in releaseObjects) {
            if (obj.optBoolean("draft", false)) continue
            val assets = obj.optJSONArray("assets") ?: JSONArray()
            val chosenAsset = selectBestReleaseAsset(assets) ?: continue
            val assetUrl = optClean(chosenAsset, "browser_download_url")
            if (!assetUrl.startsWith("https://", ignoreCase = true)) continue
            val assetName = optClean(chosenAsset, "name").lowercase(Locale.US)
            val rawTag = optClean(obj, "tag_name").ifBlank { optClean(obj, "name") }
            val version = rawTag.removePrefix("v").removePrefix("V").ifBlank { "latest" }
            val bodyRaw = optClean(obj, "body")
            val shortDesc = bodyRaw.lineSequence()
                .map { it.trim().trimStart('#', '*', '-', ' ') }
                .firstOrNull { it.isNotBlank() && !it.startsWith("![") }
                ?.take(160)
                .orEmpty()
                .ifBlank { repo.name }
            val authorObj = obj.optJSONObject("author")
            val iconUrl = HomebrewImageLoader.normalizeIconUrl(optClean(authorObj, "avatar_url"))
                ?: HomebrewImageLoader.githubOwnerAvatarUrl(ownerFallback)
            val isDirectDol = assetName.endsWith(".dol") || assetName.endsWith(".elf")
            val slugBase = Mq1Naming.sanitizeName(repo.name).lowercase(Locale.US).replace(' ', '_')
                .ifBlank { "github_app" }
            val slug = if (results.isEmpty()) slugBase else "${slugBase}_${version.replace(Regex("[^A-Za-z0-9_]"), "_")}"
            results.add(
                HomebrewApp(
                    slug = slug,
                    name = if (results.isEmpty()) repo.name else "${repo.name} ($rawTag)",
                    author = optClean(authorObj, "login").ifBlank { ownerFallback },
                    version = version,
                    category = HomebrewCategory.UTILITIES,
                    shortDescription = shortDesc,
                    longDescription = bodyRaw.ifBlank { shortDesc },
                    downloadsCount = chosenAsset.optInt("download_count", 0),
                    iconUrl = iconUrl,
                    archiveUrl = assetUrl,
                    archiveSizeBytes = HomebrewClient.extractPositiveSizeBytes(chosenAsset),
                    archiveMd5Hex = null,
                    binaryUrl = if (isDirectDol) assetUrl else null,
                    metaUrl = null,
                    source = HomebrewSource.CUSTOM,
                    sourceBadgeLabel = "GitHub",
                    sourceRepoId = repo.id,
                    assetIsDirectDol = isDirectDol,
                    pageUrl = optClean(obj, "html_url").takeIf { it.startsWith("https://", ignoreCase = true) }
                        ?: repoWebUrl,
                    isWiiUOnly = repo.isWiiUOnly
                )
            )
            // Keep latest matching release cleanly (avoid flooding list with 8 duplicates of same app)
            break
        }
        return results
    }

    private fun fetchGitHubSearchRepos(repo: CustomHomebrewRepo, apiUrl: String): List<HomebrewApp> {
        val urlWithPaging = if (apiUrl.contains("per_page=", ignoreCase = true)) {
            apiUrl
        } else {
            val sep = if (apiUrl.contains('?')) "&" else "?"
            "${apiUrl}${sep}sort=stars&order=desc&per_page=25"
        }
        val body = executeJsonGet(urlWithPaging, accept = "application/vnd.github+json")
        return parseGitHubSearchJson(body, repo)
    }

    internal fun parseGitHubSearchJson(jsonText: String, repo: CustomHomebrewRepo): List<HomebrewApp> {
        val root = JSONObject(jsonText)
        val items = root.optJSONArray("items") ?: return emptyList()
        val isPreset = repo.id.startsWith("preset_")
        val list = ArrayList<HomebrewApp>(items.length())
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val name = optClean(obj, "name")
            val fullName = optClean(obj, "full_name")
            val htmlUrl = optClean(obj, "html_url")
            if (name.isBlank() || !htmlUrl.startsWith("https://", ignoreCase = true)) continue
            val ownerObj = obj.optJSONObject("owner")
            val owner = optClean(ownerObj, "login").ifBlank { fullName.substringBefore('/') }
            val avatar = HomebrewImageLoader.normalizeIconUrl(optClean(ownerObj, "avatar_url"))
                ?: HomebrewImageLoader.githubOwnerAvatarUrl(owner)
            val desc = optClean(obj, "description").ifBlank { fullName }
            val stars = obj.optInt("stargazers_count", 0)
            val slug = Mq1Naming.sanitizeName(name).lowercase(Locale.US).replace(' ', '_')
                .ifBlank { "gh_search_$i" }
            val topics = obj.optJSONArray("topics")
            val category = inferCategoryFromTopics(topics, desc)
            list.add(
                HomebrewApp(
                    slug = slug,
                    name = name,
                    author = owner,
                    version = if (stars > 0) "★$stars" else "GitHub",
                    category = category,
                    shortDescription = desc,
                    longDescription = desc,
                    downloadsCount = stars,
                    iconUrl = avatar,
                    archiveUrl = "", // Discovery entry: open Releases page cleanly instead of broken download
                    archiveSizeBytes = 0L,
                    archiveMd5Hex = null,
                    binaryUrl = null,
                    metaUrl = null,
                    source = if (isPreset) HomebrewSource.GITHUB else HomebrewSource.CUSTOM,
                    sourceBadgeLabel = "GitHub",
                    sourceRepoId = if (isPreset) fullName.ifBlank { repo.id } else repo.id,
                    assetIsDirectDol = false,
                    isWikiEntry = false,
                    pageUrl = "$htmlUrl/releases",
                    isWiiUOnly = repo.isWiiUOnly
                )
            )
        }
        return list
    }

    private fun fetchGitLabCustomReleases(repo: CustomHomebrewRepo, apiUrl: String): List<HomebrewApp> {
        val body = executeJsonGet(apiUrl, accept = "application/json").trim()
        if (!body.startsWith("[")) throw IOException("Invalid GitLab Releases response")
        val arr = JSONArray(body)
        for (i in 0 until minOf(arr.length(), 5)) {
            val rel = arr.optJSONObject(i) ?: continue
            val tag = optClean(rel, "tag_name").removePrefix("v").removePrefix("V").ifBlank { "latest" }
            val desc = optClean(rel, "description").ifBlank { repo.name }
            val assets = rel.optJSONObject("assets")
            val links = assets?.optJSONArray("links")
            var chosenUrl: String? = null
            if (links != null) {
                for (j in 0 until links.length()) {
                    val link = links.optJSONObject(j) ?: continue
                    val u = optClean(link, "direct_asset_url").ifBlank { optClean(link, "url") }
                    val lower = u.substringBefore('?').lowercase(Locale.US)
                    if (u.startsWith("https://", ignoreCase = true) &&
                        (lower.endsWith(".zip") || lower.endsWith(".dol") || lower.endsWith(".elf"))
                    ) {
                        chosenUrl = u
                        break
                    }
                }
            }
            val pageUrl = optClean(rel.optJSONObject("_links"), "self")
                .takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: repo.url
            val isDirectDol = chosenUrl?.substringBefore('?')?.lowercase(Locale.US)?.let {
                it.endsWith(".dol") || it.endsWith(".elf")
            } ?: false
            val slug = Mq1Naming.sanitizeName(repo.name).lowercase(Locale.US).replace(' ', '_')
                .ifBlank { "gitlab_app" }
            return listOf(
                HomebrewApp(
                    slug = slug,
                    name = repo.name,
                    author = optClean(rel.optJSONObject("author"), "username").ifBlank { "GitLab" },
                    version = tag,
                    category = HomebrewCategory.UTILITIES,
                    shortDescription = desc.lineSequence().firstOrNull { it.isNotBlank() }?.take(160).orEmpty().ifBlank { repo.name },
                    longDescription = desc,
                    downloadsCount = 0,
                    iconUrl = HomebrewImageLoader.normalizeIconUrl(optClean(rel.optJSONObject("author"), "avatar_url")),
                    archiveUrl = chosenUrl.orEmpty(),
                    archiveSizeBytes = 0L,
                    archiveMd5Hex = null,
                    binaryUrl = if (isDirectDol) chosenUrl else null,
                    source = HomebrewSource.CUSTOM,
                    sourceBadgeLabel = "GitLab",
                    sourceRepoId = repo.id,
                    assetIsDirectDol = isDirectDol,
                    pageUrl = pageUrl,
                    isWiiUOnly = repo.isWiiUOnly
                )
            )
        }
        return emptyList()
    }

    private fun fetchCodebergCustomReleases(repo: CustomHomebrewRepo, apiUrl: String): List<HomebrewApp> {
        val body = executeJsonGet(apiUrl, accept = "application/json").trim()
        if (!body.startsWith("[")) throw IOException("Invalid Codeberg/Gitea Releases response")
        val arr = JSONArray(body)
        for (i in 0 until minOf(arr.length(), 5)) {
            val rel = arr.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = optClean(rel, "tag_name").removePrefix("v").removePrefix("V").ifBlank { "latest" }
            val desc = optClean(rel, "body").ifBlank { repo.name }
            val assets = rel.optJSONArray("assets") ?: JSONArray()
            val chosen = selectBestReleaseAsset(assets)
            val assetUrl = optClean(chosen, "browser_download_url")
                .takeIf { it.startsWith("https://", ignoreCase = true) }
                .orEmpty()
            val isDirectDol = assetUrl.substringBefore('?').lowercase(Locale.US).let {
                it.endsWith(".dol") || it.endsWith(".elf")
            }
            val authorObj = rel.optJSONObject("author")
            val slug = Mq1Naming.sanitizeName(repo.name).lowercase(Locale.US).replace(' ', '_')
                .ifBlank { "codeberg_app" }
            return listOf(
                HomebrewApp(
                    slug = slug,
                    name = repo.name,
                    author = optClean(authorObj, "login").ifBlank { optClean(authorObj, "username").ifBlank { "Codeberg" } },
                    version = tag,
                    category = HomebrewCategory.UTILITIES,
                    shortDescription = desc.lineSequence().firstOrNull { it.isNotBlank() }?.take(160).orEmpty().ifBlank { repo.name },
                    longDescription = desc,
                    downloadsCount = chosen?.optInt("download_count", 0) ?: 0,
                    iconUrl = HomebrewImageLoader.normalizeIconUrl(optClean(authorObj, "avatar_url")),
                    archiveUrl = assetUrl,
                    archiveSizeBytes = HomebrewClient.extractPositiveSizeBytes(chosen),
                    archiveMd5Hex = null,
                    binaryUrl = if (isDirectDol) assetUrl else null,
                    source = HomebrewSource.CUSTOM,
                    sourceBadgeLabel = "Codeberg",
                    sourceRepoId = repo.id,
                    assetIsDirectDol = isDirectDol,
                    pageUrl = optClean(rel, "html_url").takeIf { it.startsWith("https://", ignoreCase = true) }
                        ?: repo.url,
                    isWiiUOnly = repo.isWiiUOnly
                )
            )
        }
        return emptyList()
    }

    private fun fetchMediaWikiRepo(repo: CustomHomebrewRepo, apiBaseUrl: String): List<HomebrewApp> {
        val cleanBase = apiBaseUrl.substringBefore('?')
        // 1) Try WiiBrew's Category:Homebrew_applications first, fallback to general wiki pages
        val catUrl = "$cleanBase?action=query&list=categorymembers&cmtitle=Category:Homebrew_applications&cmnamespace=0&cmlimit=35&format=json"
        val catBody = executeJsonGet(catUrl, accept = "application/json")
        val catMembers = JSONObject(catBody).optJSONObject("query")?.optJSONArray("categorymembers")

        val pageIds = ArrayList<Int>()
        val fallbackTitles = LinkedHashMap<Int, String>()
        if (catMembers != null && catMembers.length() > 0) {
            for (i in 0 until catMembers.length()) {
                val m = catMembers.optJSONObject(i) ?: continue
                val pid = m.optInt("pageid", -1)
                val title = optClean(m, "title")
                if (pid > 0 && title.isNotBlank() && !title.startsWith("List of ", ignoreCase = true)) {
                    pageIds.add(pid)
                    fallbackTitles[pid] = title
                }
            }
        } else {
            val allPagesUrl = "$cleanBase?action=query&list=allpages&apnamespace=0&aplimit=25&format=json"
            val allBody = executeJsonGet(allPagesUrl, accept = "application/json")
            val allPages = JSONObject(allBody).optJSONObject("query")?.optJSONArray("allpages")
            if (allPages != null) {
                for (i in 0 until allPages.length()) {
                    val m = allPages.optJSONObject(i) ?: continue
                    val pid = m.optInt("pageid", -1)
                    val title = optClean(m, "title")
                    if (pid > 0 && title.isNotBlank()) {
                        pageIds.add(pid)
                        fallbackTitles[pid] = title
                    }
                }
            }
        }
        if (pageIds.isEmpty()) return emptyList()

        // 2) Batched info + plain-text intro extracts in one request (max 25 ids per batch)
        val idsParam = pageIds.take(25).joinToString("|")
        val detailsUrl = "$cleanBase?action=query&pageids=$idsParam&prop=extracts|info&exintro=1&explaintext=1&exchars=240&inprop=url&format=json"
        val detailsBody = executeJsonGet(detailsUrl, accept = "application/json")
        val pagesObj = JSONObject(detailsBody).optJSONObject("query")?.optJSONObject("pages")

        val list = ArrayList<HomebrewApp>()
        for (pid in pageIds.take(25)) {
            val page = pagesObj?.optJSONObject(pid.toString())
            val title = optClean(page, "title").ifBlank { fallbackTitles[pid].orEmpty() }
            if (title.isBlank()) continue
            val fullUrl = optClean(page, "fullurl")
                .takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: "${cleanBase.substringBefore("/w/api.php")}/wiki/${title.replace(' ', '_')}"
            val extract = optClean(page, "extract")
            val slug = Mq1Naming.sanitizeName(title).lowercase(Locale.US).replace(' ', '_')
                .ifBlank { "wiki_$pid" }
            list.add(
                HomebrewApp(
                    slug = slug,
                    name = title,
                    author = repo.name,
                    version = "Wiki",
                    category = inferCategoryFromTopics(null, "$title $extract"),
                    shortDescription = extract.take(150).ifBlank { fullUrl },
                    longDescription = extract.ifBlank { fullUrl },
                    downloadsCount = 0,
                    iconUrl = null,
                    archiveUrl = "", // Wiki entry: opens wiki page cleanly, never triggers broken download
                    archiveSizeBytes = 0L,
                    archiveMd5Hex = null,
                    binaryUrl = null,
                    metaUrl = null,
                    source = HomebrewSource.WIKI,
                    sourceBadgeLabel = "Wiki",
                    sourceRepoId = repo.id,
                    assetIsDirectDol = false,
                    isWikiEntry = true,
                    pageUrl = fullUrl,
                    isWiiUOnly = repo.isWiiUOnly
                )
            )
        }
        return list
    }

    /**
     * Parses `libget` JSON repositories (e.g. ForTheUsers `repo.json` with `{ "packages": [...] }`).
     */
    internal fun parseLibgetRepoJson(jsonText: String, repo: CustomHomebrewRepo): List<HomebrewApp> {
        val root = JSONObject(jsonText.trim())
        val packages = root.optJSONArray("packages") ?: return emptyList()
        val baseUrl = repo.effectiveApiUrl.substringBefore('?').substringBeforeLast('/')
        val isWiiU = repo.isWiiUOnly || HomebrewRepoDetector.isLikelyWiiUFeed(repo.url, jsonText)

        val list = ArrayList<HomebrewApp>(packages.length())
        for (i in 0 until packages.length()) {
            val obj = packages.optJSONObject(i) ?: continue
            val pkgSlug = optClean(obj, "name")
            val title = optClean(obj, "title").ifBlank { pkgSlug }
            if (title.isBlank()) continue

            val cleanSlug = pkgSlug.ifBlank {
                Mq1Naming.sanitizeName(title).lowercase(Locale.US).replace(' ', '_')
            }.ifBlank { "pkg_${i + 1}" }

            val rawUrlField = optClean(obj, "url")
            val explicitZip = optClean(obj, "zip_url").ifBlank { optClean(obj, "archive_url") }
            val archiveUrl = when {
                explicitZip.startsWith("https://", ignoreCase = true) -> explicitZip
                rawUrlField.startsWith("https://", ignoreCase = true) &&
                    rawUrlField.substringBefore('?').lowercase(Locale.US).let {
                        it.endsWith(".zip") || it.endsWith(".dol") || it.endsWith(".elf")
                    } -> rawUrlField
                baseUrl.startsWith("https://", ignoreCase = true) && pkgSlug.isNotBlank() ->
                    "$baseUrl/zips/$pkgSlug.zip"
                else -> ""
            }
            if (!archiveUrl.startsWith("https://", ignoreCase = true)) continue

            val iconUrl = listOf(
                optClean(obj, "icon_url"),
                if (baseUrl.startsWith("https://", ignoreCase = true) && pkgSlug.isNotBlank()) {
                    "$baseUrl/packages/$pkgSlug/icon.png"
                } else {
                    ""
                }
            ).firstNotNullOfOrNull { HomebrewImageLoader.normalizeIconUrl(it) }

            val pageUrl = rawUrlField.takeIf { it.startsWith("https://", ignoreCase = true) }
            val shortDesc = optClean(obj, "description").ifBlank { optClean(obj, "details").take(140) }
            val longDesc = optClean(obj, "details").ifBlank { shortDesc }
            val filesizeKb = obj.optLong("filesize", 0L)
            val approxBytes = if (filesizeKb in 1L..5_000_000L) filesizeKb * 1024L else 0L

            list.add(
                HomebrewApp(
                    slug = cleanSlug,
                    name = title,
                    author = optClean(obj, "author").ifBlank { repo.name },
                    version = optClean(obj, "version").ifBlank { "—" },
                    category = HomebrewCategory.fromApi(optClean(obj, "category").ifBlank { "utilities" }),
                    shortDescription = shortDesc,
                    longDescription = longDesc,
                    downloadsCount = obj.optInt("app_dls", obj.optInt("downloads", 0)),
                    iconUrl = iconUrl,
                    archiveUrl = archiveUrl,
                    archiveSizeBytes = approxBytes,
                    archiveMd5Hex = null,
                    binaryUrl = null,
                    metaUrl = null,
                    source = HomebrewSource.CUSTOM,
                    sourceBadgeLabel = if (isWiiU) "Wii U" else "libget",
                    sourceRepoId = repo.id,
                    assetIsDirectDol = false,
                    isWikiEntry = false,
                    pageUrl = pageUrl,
                    isWiiUOnly = isWiiU
                )
            )
        }
        return list
    }

    private fun extractGitHubWebFromApiUrl(apiUrl: String): String? {
        val m = Regex("""^https://api\.github\.com/repos/([^/]+)/([^/]+)""", RegexOption.IGNORE_CASE)
            .find(apiUrl) ?: return null
        return "https://github.com/${m.groupValues[1]}/${m.groupValues[2]}"
    }

    private fun inferCategoryFromTopics(topics: JSONArray?, text: String): HomebrewCategory {
        val combined = buildString {
            append(text.lowercase(Locale.US))
            if (topics != null) {
                for (i in 0 until topics.length()) {
                    append(' ')
                    append(topics.optString(i).lowercase(Locale.US))
                }
            }
        }
        return when {
            combined.contains("emulator") || combined.contains("snes") || combined.contains("n64") ||
                combined.contains("gba") || combined.contains("nes") -> HomebrewCategory.EMULATORS
            combined.contains("game") && !combined.contains("gamecube") -> HomebrewCategory.GAMES
            combined.contains("media") || combined.contains("player") || combined.contains("music") -> HomebrewCategory.MEDIA
            combined.contains("demo") -> HomebrewCategory.DEMOS
            else -> HomebrewCategory.UTILITIES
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
                    assetIsDirectDol = isDol,
                    isWiiUOnly = repo.isWiiUOnly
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
