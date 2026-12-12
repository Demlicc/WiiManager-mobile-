package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.model.HomebrewApp
import com.example.model.HomebrewCategory
import com.example.model.Qm1Naming
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

data class HomebrewInstallResult(
    val appSlug: String,
    val extractedFiles: Int,
    val totalExtractedBytes: Long,
    val verifiedMd5: Boolean
)

object HomebrewClient {

    private const val OSC_CONTENTS_URL = "https://hbb1.oscwii.org/api/v3/contents"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun fetchCatalog(): List<HomebrewApp> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(OSC_CONTENTS_URL)
            .header("User-Agent", "TinyWiiManager-Android/1.0")
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Open Shop Channel API returned HTTP ${response.code}")
            }
            val bodyStr = response.body?.string()
                ?: throw IOException("Empty response from Open Shop Channel API")
            parseCatalogJson(bodyStr)
        }
    }

    internal fun parseCatalogJson(jsonText: String): List<HomebrewApp> {
        val array = JSONArray(jsonText)
        val list = ArrayList<HomebrewApp>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val slug = obj.optString("slug").trim()
            val name = obj.optString("name").trim()
            if (slug.isEmpty() || name.isEmpty()) continue

            val descObj = obj.optJSONObject("description")
            val shortDesc = descObj?.optString("short")?.trim()
                ?: obj.optString("short_description").trim()
            val longDesc = descObj?.optString("long")?.trim()
                ?: obj.optString("long_description").trim()

            val assets = obj.optJSONObject("assets")
            val iconObj = assets?.optJSONObject("icon")
            val archiveObj = assets?.optJSONObject("archive")

            val archiveUrl = archiveObj?.optString("url")?.trim().orEmpty()
                .ifBlank { "https://hbb1.oscwii.org/api/contents/$slug/$slug.zip" }
            val iconUrl = iconObj?.optString("url")?.trim()?.takeIf { it.isNotBlank() }
                ?: "https://hbb1.oscwii.org/api/contents/$slug/icon.png"

            list.add(
                HomebrewApp(
                    slug = slug,
                    name = name,
                    author = obj.optString("author", "Unknown").ifBlank { "Unknown" },
                    version = obj.optString("version", "").ifBlank { "—" },
                    category = HomebrewCategory.fromApi(obj.optString("category", "utilities")),
                    shortDescription = shortDesc.ifBlank { longDesc.take(120) },
                    longDescription = longDesc.ifBlank { shortDesc },
                    downloadsCount = obj.optInt("downloads", 0),
                    iconUrl = iconUrl,
                    archiveUrl = archiveUrl,
                    archiveSizeBytes = archiveObj?.optLong("size", 0L) ?: 0L,
                    archiveMd5Hex = archiveObj?.optString("hash")?.trim()?.takeIf { it.isNotBlank() }
                )
            )
        }
        return list.sortedByDescending { it.downloadsCount }
    }

    /**
     * Streams a Homebrew ZIP archive via HTTP, optionally verifies MD5, and extracts files
     * directly into `<targetRoot>/apps/<appSlug>/` (normalizing boot.dol, meta.xml, icon.png).
     * Deletes every created file on cancellation or failure.
     */
    suspend fun downloadAndInstallZip(
        context: Context,
        appSlug: String,
        archiveUrl: String,
        expectedMd5Hex: String?,
        expectedSizeBytes: Long,
        targetRootUri: Uri,
        ioBufferBytes: Int = 262_144,
        progressListener: TransferProgressListener? = null
    ): HomebrewInstallResult = withContext(Dispatchers.IO) {
        val cleanSlug = Qm1Naming.sanitizeName(appSlug).ifBlank { "homebrew_app" }
        val tempZip = File.createTempFile("osc_${cleanSlug}_", ".zip", context.cacheDir)
        val createdDocs = mutableListOf<DocumentFile>()

        try {
            // Stage 1: Real HTTP Streaming Download + MD5 Computation
            val request = Request.Builder()
                .url(archiveUrl)
                .header("User-Agent", "TinyWiiManager-Android/1.0")
                .build()

            var verifiedMd5 = false
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed with HTTP ${response.code} for $archiveUrl")
                }
                val body = response.body ?: throw IOException("Empty download body")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedSizeBytes
                val reporter = ThrottledProgressReporter(totalBytes, progressListener)
                val md5 = MessageDigest.getInstance("MD5")
                val buf = ByteArray(ioBufferBytes.coerceIn(32_768, 524_288))
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempZip).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            md5.update(buf, 0, n)
                            downloaded += n.toLong()
                            reporter.update(downloaded, "$cleanSlug.zip")
                        }
                        out.flush()
                    }
                }
                reporter.update(downloaded, "$cleanSlug.zip", force = true)

                if (!expectedMd5Hex.isNullOrBlank()) {
                    val actualMd5 = md5.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
                    if (!actualMd5.equals(expectedMd5Hex, ignoreCase = true)) {
                        throw IOException("MD5 mismatch for $cleanSlug.zip: expected $expectedMd5Hex, got $actualMd5")
                    }
                    verifiedMd5 = true
                }
            }

            // Stage 2: Streaming ZIP Extraction into <TargetDrive>/apps/<cleanSlug>/
            val appsAppDir = SafTreeHelper.getOrCreateSubdirectory(
                context = context,
                rootTreeUri = targetRootUri,
                segments = listOf("apps", cleanSlug)
            )

            var extractedCount = 0
            var extractedBytes = 0L
            val buf = ByteArray(ioBufferBytes.coerceIn(32_768, 524_288))

            ZipInputStream(FileInputStream(tempZip).buffered()).use { zis ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zis.nextEntry ?: break
                    val normalizedRel = normalizeHomebrewArchivePath(entry.name, cleanSlug)
                    if (normalizedRel == null) {
                        zis.closeEntry()
                        continue
                    }

                    if (entry.isDirectory) {
                        val segments = normalizedRel.split('/').filter { it.isNotBlank() }
                        if (segments.isNotEmpty()) {
                            SafTreeHelper.getOrCreateSubdirectory(
                                context = context,
                                rootTreeUri = targetRootUri,
                                segments = listOf("apps", cleanSlug) + segments
                            )
                        }
                    } else {
                        val segments = normalizedRel.split('/').filter { it.isNotBlank() }
                        if (segments.isEmpty()) {
                            zis.closeEntry()
                            continue
                        }
                        val fileName = segments.last()
                        val subDirSegments = segments.dropLast(1)
                        val parentDir = if (subDirSegments.isEmpty()) {
                            appsAppDir
                        } else {
                            SafTreeHelper.getOrCreateSubdirectory(
                                context = context,
                                rootTreeUri = targetRootUri,
                                segments = listOf("apps", cleanSlug) + subDirSegments
                            )
                        }

                        val outDoc = SafTreeHelper.createOrReplaceFile(
                            context = context,
                            directory = parentDir,
                            fileName = fileName,
                            mimeType = guessMimeType(fileName)
                        )
                        createdDocs.add(outDoc)

                        context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { pfd ->
                            FileOutputStream(pfd.fileDescriptor).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    extractedBytes += n.toLong()
                                }
                                out.flush()
                            }
                        } ?: throw IOException("Unable to write extracted file: $fileName")
                        extractedCount++
                    }
                    zis.closeEntry()
                }
            }

            if (extractedCount == 0) {
                throw IOException("Archive $cleanSlug.zip contained no extractable files")
            }

            HomebrewInstallResult(
                appSlug = cleanSlug,
                extractedFiles = extractedCount,
                totalExtractedBytes = extractedBytes,
                verifiedMd5 = verifiedMd5
            )
        } catch (t: Throwable) {
            createdDocs.forEach { doc ->
                SafTreeHelper.deleteDocumentSafely(context, doc.uri)
            }
            throw t
        } finally {
            tempZip.delete()
        }
    }

    /**
     * Normalizes archive entry paths against Zip-Slip and strips redundant `apps/<slug>/`
     * prefixes so files always extract cleanly into `<target>/apps/<slug>/...`.
     */
    internal fun normalizeHomebrewArchivePath(rawEntryName: String, appSlug: String): String? {
        val clean = rawEntryName.replace('\\', '/').trimStart('/')
        if (clean.isBlank()) return null
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.any { it == ".." || it == "." }) {
            throw IOException("Blocked unsafe ZIP path traversal entry: $rawEntryName")
        }

        val stripped = when {
            parts.size >= 2 && parts[0].equals("apps", ignoreCase = true) && parts[1].equals(appSlug, ignoreCase = true) ->
                parts.drop(2)
            parts.size >= 2 && parts[0].equals("apps", ignoreCase = true) ->
                parts.drop(2)
            parts.isNotEmpty() && parts[0].equals(appSlug, ignoreCase = true) ->
                parts.drop(1)
            else -> parts
        }
        return if (stripped.isEmpty()) null else stripped.joinToString("/")
    }

    private fun guessMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "xml" -> "application/xml"
            "png" -> "image/png"
            "txt", "md" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
