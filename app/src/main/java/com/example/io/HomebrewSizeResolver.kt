package com.example.io

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Lightweight, cached HTTP HEAD / Range-GET size resolver for Homebrew apps whose catalog feed
 * did not supply a positive byte size. Persists results in SharedPreferences keyed by URL + version
 * and caps concurrent requests via Semaphore(4) to keep scrolling smooth and avoid rate limits.
 */
object HomebrewSizeResolver {

    private const val PREFS_NAME = "homebrew_size_cache_v1"
    private const val KEY_CACHE_JSON = "sizes_json"
    private const val NEGATIVE_CACHE_TTL_MS = 60L * 60L * 1000L // 1 hour
    private const val MAX_CACHE_ENTRIES = 1_000
    private const val USER_AGENT = "WiiManagerMobile"

    private val probeSemaphore = Semaphore(4)
    private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+(?:\d+-\d+|\*)/(\d+)""", RegexOption.IGNORE_CASE)

    private data class CacheEntry(
        val sizeBytes: Long,
        val updatedAtMs: Long
    )

    @Volatile
    private var cacheLoaded = false
    private val memoryCache = ConcurrentHashMap<String, CacheEntry>()
    private val cacheLock = Any()

    private val httpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 4
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(4, 3, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .build()
    }

    internal fun buildCacheKey(downloadUrl: String, version: String): String {
        return "${downloadUrl.trim()}|${version.trim()}"
    }

    internal fun parseContentLengthHeader(header: String?): Long {
        if (header.isNullOrBlank()) return 0L
        val parsed = header.trim().toLongOrNull() ?: return 0L
        return if (parsed > 0L) parsed else 0L
    }

    internal fun parseContentRangeTotalBytes(header: String?): Long {
        if (header.isNullOrBlank()) return 0L
        val match = CONTENT_RANGE_TOTAL_REGEX.find(header.trim()) ?: return 0L
        val total = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return 0L
        return if (total > 0L) total else 0L
    }

    /**
     * Returns:
     * - `> 0L` if a valid cached byte size exists
     * - `0L` if we already probed recently and the server did not expose a size
     * - `null` if no valid cache entry exists yet
     */
    fun getCachedSize(context: Context, downloadUrl: String, version: String): Long? {
        val key = buildCacheKey(downloadUrl, version)
        ensureCacheLoaded(context)
        val entry = memoryCache[key] ?: return null
        if (entry.sizeBytes > 0L) return entry.sizeBytes
        val age = System.currentTimeMillis() - entry.updatedAtMs
        return if (age < NEGATIVE_CACHE_TTL_MS) 0L else null
    }

    /**
     * Resolves the remote archive size using HTTP HEAD (and minimal `Range: bytes=0-0` GET fallback
     * when HEAD is rejected or omits Content-Length). Never throws on network/server failures.
     */
    suspend fun resolveSizeBytes(
        context: Context,
        downloadUrl: String,
        version: String
    ): Long = withContext(Dispatchers.IO) {
        val trimmedUrl = downloadUrl.trim()
        if (!trimmedUrl.startsWith("http://", ignoreCase = true) &&
            !trimmedUrl.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext 0L
        }

        getCachedSize(context, trimmedUrl, version)?.let { cached ->
            return@withContext cached
        }

        val key = buildCacheKey(trimmedUrl, version)
        probeSemaphore.withPermit {
            // Re-check after acquiring permit in case another coroutine resolved it concurrently
            getCachedSize(context, trimmedUrl, version)?.let { cached ->
                return@withPermit cached
            }

            val resolvedSize = try {
                probeRemoteSizeBytes(trimmedUrl)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                0L
            }

            storeCacheEntry(context, key, resolvedSize)
            resolvedSize
        }
    }

    private fun probeRemoteSizeBytes(url: String): Long {
        val headSize = runCatching {
            val headRequest = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "identity")
                .build()
            httpClient.newCall(headRequest).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use 0L
                }
                parseContentLengthHeader(resp.header("Content-Length"))
            }
        }.getOrDefault(0L)

        if (headSize > 0L) return headSize

        // Fallback: minimal 1-byte Range GET to extract total size from Content-Range header
        return runCatching {
            val rangeRequest = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=0-0")
                .build()
            httpClient.newCall(rangeRequest).execute().use { resp ->
                val rangeTotal = parseContentRangeTotalBytes(resp.header("Content-Range"))
                if (rangeTotal > 0L) {
                    return@use rangeTotal
                }
                if (resp.code == 200) {
                    // Server ignored Range and returned full length header — read header only and close body immediately
                    parseContentLengthHeader(resp.header("Content-Length"))
                } else {
                    0L
                }
            }
        }.getOrDefault(0L)
    }

    private fun ensureCacheLoaded(context: Context) {
        if (cacheLoaded) return
        synchronized(cacheLock) {
            if (cacheLoaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val rawJson = prefs.getString(KEY_CACHE_JSON, null)
            if (!rawJson.isNullOrBlank()) {
                runCatching {
                    val root = JSONObject(rawJson)
                    val iter = root.keys()
                    while (iter.hasNext()) {
                        val k = iter.next()
                        val obj = root.optJSONObject(k)
                        if (obj != null) {
                            val size = obj.optLong("s", 0L).coerceAtLeast(0L)
                            val updatedAt = obj.optLong("t", 0L).coerceAtLeast(0L)
                            memoryCache[k] = CacheEntry(sizeBytes = size, updatedAtMs = updatedAt)
                        } else {
                            val legacySize = root.optLong(k, 0L).coerceAtLeast(0L)
                            if (legacySize > 0L) {
                                memoryCache[k] = CacheEntry(sizeBytes = legacySize, updatedAtMs = System.currentTimeMillis())
                            }
                        }
                    }
                }
            }
            cacheLoaded = true
        }
    }

    private fun storeCacheEntry(context: Context, key: String, sizeBytes: Long) {
        val safeSize = sizeBytes.coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            memoryCache[key] = CacheEntry(sizeBytes = safeSize, updatedAtMs = now)
            // Keep cache bounded by evicting oldest negative entries first, then oldest entries
            if (memoryCache.size > MAX_CACHE_ENTRIES) {
                val toRemove = memoryCache.entries
                    .sortedWith(compareBy<Map.Entry<String, CacheEntry>> { it.value.sizeBytes > 0L }.thenBy { it.value.updatedAtMs })
                    .take(memoryCache.size - MAX_CACHE_ENTRIES)
                toRemove.forEach { memoryCache.remove(it.key) }
            }
            runCatching {
                val root = JSONObject()
                memoryCache.forEach { (k, v) ->
                    if (v.sizeBytes > 0L || (now - v.updatedAtMs) < NEGATIVE_CACHE_TTL_MS) {
                        root.put(
                            k,
                            JSONObject()
                                .put("s", v.sizeBytes)
                                .put("t", v.updatedAtMs)
                        )
                    }
                }
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CACHE_JSON, root.toString())
                    .apply()
            }
        }
    }
}
