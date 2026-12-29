package com.example.io

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/**
 * Shared Coil ImageLoader and URL normalization helpers for Homebrew icons/banners
 * (Open Shop Channel, GitHub Releases, and Custom Repositories).
 *
 * Ensures redirects (incl. HTTP->HTTPS/host changes), proper User-Agent, bounded
 * concurrency, memory + disk caching, and NO permanent caching of failed requests.
 */
object HomebrewImageLoader {

    const val USER_AGENT = "WiiManagerMobile"
    const val DISK_CACHE_DIR = "homebrew_images"
    const val LEGACY_COIL_DEFAULT_CACHE_DIR = "image_cache"
    const val DISK_CACHE_BYTES = 25L * 1024L * 1024L // 25 MiB strict disk cache cap

    @Volatile
    private var cachedLoader: ImageLoader? = null

    @Volatile
    private var globalLoaderInstalled: Boolean = false

    private val okHttpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 12
            maxRequestsPerHost = 6
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    /**
     * Registers this bounded 25 MiB ImageLoader as Coil's global singleton so every
     * AsyncImage (cover art, detail dialogs, Homebrew cards) shares one capped disk cache
     * and never spawns Coil's unconfigured default cache (up to 250 MB in cacheDir/image_cache/).
     */
    fun installAsGlobalImageLoader(context: Context) {
        if (globalLoaderInstalled) return
        val appContext = context.applicationContext
        synchronized(this) {
            if (globalLoaderInstalled) return
            coil.Coil.setImageLoader { get(appContext) }
            globalLoaderInstalled = true
        }
    }

    /**
     * Removes any leftover legacy Coil default cacheDir/image_cache directory created before
     * the global bounded ImageLoader was installed.
     */
    fun cleanupLegacyDefaultCoilCache(context: Context): Long {
        val legacyDir = File(context.cacheDir, LEGACY_COIL_DEFAULT_CACHE_DIR)
        if (!legacyDir.exists()) return 0L
        var freedBytes = 0L
        runCatching {
            legacyDir.walkBottomUp().forEach { entry ->
                if (entry.isFile) {
                    val len = entry.length().coerceAtLeast(0L)
                    if (entry.delete()) freedBytes += len
                } else {
                    entry.delete()
                }
            }
        }
        return freedBytes
    }

    fun get(context: Context): ImageLoader {
        cachedLoader?.let { return it }
        return synchronized(this) {
            cachedLoader ?: buildImageLoader(context.applicationContext).also {
                cachedLoader = it
            }
        }
    }

    private fun buildImageLoader(appContext: Context): ImageLoader {
        return ImageLoader.Builder(appContext)
            .okHttpClient(okHttpClient)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(appContext.cacheDir, DISK_CACHE_DIR))
                    .maxSizeBytes(DISK_CACHE_BYTES)
                    .build()
            }
            // Allow caching images with short/missing CDN headers while never caching failures.
            .respectCacheHeaders(false)
            .crossfade(160)
            .build()
    }

    /**
     * Normalizes an icon URL: trims whitespace, upgrades http:// to https://,
     * encodes spaces as %20, and returns null for empty or non-HTTPS strings.
     */
    fun normalizeIconUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var cleaned = raw.trim()
            .replace("\r", "")
            .replace("\n", "")
            .replace("\t", "")
        if (cleaned.equals("null", ignoreCase = true) || cleaned.isEmpty()) return null
        if (cleaned.startsWith("//")) {
            cleaned = "https:$cleaned"
        } else if (cleaned.startsWith("http://", ignoreCase = true)) {
            cleaned = "https://" + cleaned.substring(7)
        }
        if (!cleaned.startsWith("https://", ignoreCase = true)) return null
        return cleaned.replace(" ", "%20")
    }

    fun oscFallbackIconUrl(slug: String): String? {
        val cleanSlug = slug.trim().replace(" ", "%20")
        if (cleanSlug.isEmpty()) return null
        return "https://hbb1.oscwii.org/api/v3/contents/$cleanSlug/icon.png"
    }

    fun githubOwnerAvatarUrl(owner: String?): String? {
        val cleanOwner = owner?.trim()?.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains(' ') }
            ?: return null
        return "https://github.com/$cleanOwner.png?size=128"
    }
}
