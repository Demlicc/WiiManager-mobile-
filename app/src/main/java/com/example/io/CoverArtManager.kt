package com.example.io

import android.content.Context
import com.example.model.ConsoleSystem
import com.example.model.DiscRegion
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

enum class CoverArtType(val apiDir: String) {
    COVER_3D("cover3D"),
    COVER_2D("cover"),
    COVER_FULL("coverfull"),
    DISC("disc")
}

data class CachedCoverRecord(
    val gameId: String,
    val title: String,
    val system: String,
    val region: String,
    val localPath: String,
    val remoteUrl: String
)

object CoverArtManager {

    private const val GAMETDB_BASE = "https://art.gametdb.com/wii"
    private const val INDEX_FILE_NAME = "covers_index.json"

    private val indexMutex = Mutex()
    private val failedSessionKeys = Collections.synchronizedSet(HashSet<String>())

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getCoversDir(context: Context): File {
        val dir = File(context.filesDir, "covers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLocalCoverFile(context: Context, gameId: String, type: CoverArtType): File? {
        if (!isValidGameId(gameId)) return null
        val file = File(getCoversDir(context), "${gameId.uppercase()}_${type.apiDir}.png")
        return if (file.exists() && file.length() > 256L) file else null
    }

    fun countCachedCovers(context: Context): Int {
        return readCachedIndex(context).size
    }

    fun resolveRegionCandidates(gameId: String, region: DiscRegion): List<String> {
        val idRegionChar = gameId.getOrNull(3)?.uppercaseChar()
        return when {
            idRegionChar == 'E' || region == DiscRegion.USA -> listOf("US", "EN")
            idRegionChar == 'D' || region == DiscRegion.PAL_DE -> listOf("DE", "EN", "US")
            idRegionChar == 'F' || region == DiscRegion.PAL_FR -> listOf("FR", "EN", "US")
            idRegionChar == 'S' || region == DiscRegion.PAL_ES -> listOf("ES", "EN", "US")
            idRegionChar == 'I' || region == DiscRegion.PAL_IT -> listOf("IT", "EN", "US")
            idRegionChar == 'P' || idRegionChar == 'X' || idRegionChar == 'Y' ||
                region == DiscRegion.PAL || region == DiscRegion.PAL_OTHER -> listOf("EN", "DE", "FR", "US")
            idRegionChar == 'J' || region == DiscRegion.JAPAN -> listOf("JA", "EN", "US")
            idRegionChar == 'K' || region == DiscRegion.KOREA -> listOf("KO", "EN", "US")
            idRegionChar == 'W' || region == DiscRegion.TAIWAN -> listOf("ZH", "JA", "EN", "US")
            else -> listOf("EN", "US", "JA")
        }
    }

    fun buildCandidateUrls(gameId: String, region: DiscRegion, type: CoverArtType): List<String> {
        val id = gameId.trim().uppercase()
        if (!isValidGameId(id)) return emptyList()
        return resolveRegionCandidates(id, region).map { reg ->
            "$GAMETDB_BASE/${type.apiDir}/$reg/$id.png"
        }
    }

    suspend fun getOrFetchCover(
        context: Context,
        gameId: String,
        title: String,
        system: ConsoleSystem,
        region: DiscRegion,
        artType: CoverArtType,
        forceRefresh: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        val cleanId = gameId.trim().uppercase()
        if (!isValidGameId(cleanId)) return@withContext null

        if (!forceRefresh) {
            getLocalCoverFile(context, cleanId, artType)?.let { return@withContext it }
        }

        val sessionKey = "${cleanId}_${artType.apiDir}"
        if (!forceRefresh && sessionKey in failedSessionKeys) {
            return@withContext null
        }

        val candidates = buildCandidateUrls(cleanId, region, artType)
        for (url in candidates) {
            val downloaded = tryDownloadToCache(context, cleanId, artType, url)
            if (downloaded != null) {
                if (artType == CoverArtType.COVER_3D || artType == CoverArtType.COVER_2D || artType == CoverArtType.COVER_FULL) {
                    upsertIndexRecord(
                        context,
                        CachedCoverRecord(
                            gameId = cleanId,
                            title = title.ifBlank { cleanId },
                            system = system.label,
                            region = region.shortCode,
                            localPath = downloaded.absolutePath,
                            remoteUrl = url
                        )
                    )
                }
                failedSessionKeys.remove(sessionKey)
                return@withContext downloaded
            }
        }

        failedSessionKeys.add(sessionKey)
        null
    }

    private fun tryDownloadToCache(
        context: Context,
        gameId: String,
        artType: CoverArtType,
        url: String
    ): File? {
        var tmpFile: File? = null
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "TinyWiiManager-Android/1.0")
                .build()
            httpClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return null
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() && !contentType.startsWith("image/")) return null
                val body = response.body ?: return null

                val dir = getCoversDir(context)
                val target = File(dir, "${gameId}_${artType.apiDir}.png")
                val tmp = File(dir, "${gameId}_${artType.apiDir}.tmp")
                tmpFile = tmp

                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        input.copyTo(out, bufferSize = 16_384)
                        out.flush()
                    }
                }

                if (tmp.length() <= 256L) {
                    return null
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                } else {
                    tmpFile = null
                }
                target
            }
        } catch (_: Exception) {
            null
        } finally {
            tmpFile?.let { f ->
                if (f.exists()) runCatching { f.delete() }
            }
        }
    }

    suspend fun upsertIndexRecord(context: Context, record: CachedCoverRecord) {
        indexMutex.withLock {
            val existing = readCachedIndex(context).toMutableList()
            val idx = existing.indexOfFirst { it.gameId == record.gameId }
            if (idx >= 0) {
                // Keep higher-res / 3D/full path if already stored unless replacing with newer
                existing[idx] = record
            } else {
                existing.add(record)
            }
            writeIndex(context, existing)
        }
    }

    fun readCachedIndex(context: Context): List<CachedCoverRecord> {
        val file = File(getCoversDir(context), INDEX_FILE_NAME)
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            val out = ArrayList<CachedCoverRecord>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val localPath = obj.optString("localPath")
                if (localPath.isBlank() || !File(localPath).exists()) continue
                out.add(
                    CachedCoverRecord(
                        gameId = obj.optString("gameId"),
                        title = obj.optString("title"),
                        system = obj.optString("system"),
                        region = obj.optString("region"),
                        localPath = localPath,
                        remoteUrl = obj.optString("remoteUrl")
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(context: Context, records: List<CachedCoverRecord>) {
        val array = JSONArray()
        records.forEach { rec ->
            array.put(
                JSONObject().apply {
                    put("gameId", rec.gameId)
                    put("title", rec.title)
                    put("system", rec.system)
                    put("region", rec.region)
                    put("localPath", rec.localPath)
                    put("remoteUrl", rec.remoteUrl)
                }
            )
        }
        val file = File(getCoversDir(context), INDEX_FILE_NAME)
        val tmp = File(getCoversDir(context), "$INDEX_FILE_NAME.tmp")
        tmp.writeText(array.toString())
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun isValidGameId(gameId: String): Boolean {
        val clean = gameId.trim()
        return clean.length in 4..6 && clean.all { it.isLetterOrDigit() }
    }
}
