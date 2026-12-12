package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.model.HomebrewApp
import com.example.model.HomebrewCategory
import com.example.model.Qm1Naming
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

data class HomebrewInstallResult(
    val appSlug: String,
    val extractedFiles: Int,
    val totalExtractedBytes: Long,
    val verifiedMd5: Boolean,
    val destinationSummary: String = "/apps/$appSlug/"
)

object HomebrewClient {

    private val OSC_CATALOG_MIRRORS = listOf(
        "https://hbb1.oscwii.org/api/v3/contents",
        "https://hbb2.oscwii.org/api/v3/contents"
    )

    private val httpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun fetchCatalog(): List<HomebrewApp> = withContext(Dispatchers.IO) {
        var lastException: Exception? = null
        for (url in OSC_CATALOG_MIRRORS) {
            for (attempt in 1..2) {
                currentCoroutineContext().ensureActive()
                try {
                    val request = Request.Builder()
                        .url(url)
                        .header("User-Agent", "TinyWiiManager-Android/1.1")
                        .header("Accept", "application/json")
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("Open Shop Channel API returned HTTP ${response.code}")
                        }
                        val bodyStr = response.body?.string()
                            ?: throw IOException("Empty response from Open Shop Channel API")
                        return@withContext parseCatalogJson(bodyStr)
                    }
                } catch (e: Exception) {
                    lastException = e
                    if (attempt < 2) delay(600L * attempt)
                }
            }
        }
        throw lastException ?: IOException("Unable to reach Open Shop Channel mirrors")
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
     * Streams a Homebrew ZIP or `.wii` / `.wad` / `.dol` download via HTTP with automatic retries,
     * Range resume support, Open Shop Channel mirror fallback, cached SAF directory lookup,
     * live progress in both Download and Extraction stages, and full atomic cleanup on error/cancel.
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
        val trimmedUrl = archiveUrl.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            throw IOException("Ungültige Download-URL (nur http/https erlaubt): $trimmedUrl")
        }

        val tempDownload = File.createTempFile("osc_${cleanSlug}_", ".part", context.cacheDir)
        val createdDocs = mutableListOf<DocumentFile>()
        val bufSize = ioBufferBytes.coerceIn(65_536, 524_288)

        try {
            // Stage 1: Resilient HTTP Download with Retries, Range-Resume & OSC Mirror Fallback
            val downloadOutcome = downloadWithRetriesAndResume(
                primaryUrl = trimmedUrl,
                destFile = tempDownload,
                labelName = cleanSlug,
                expectedSizeBytes = expectedSizeBytes,
                bufferSize = bufSize,
                progressListener = progressListener
            )

            // Verify MD5 if supplied by OSC API
            var verifiedMd5 = false
            if (!expectedMd5Hex.isNullOrBlank()) {
                val actualMd5 = computeFileMd5Hex(tempDownload, bufSize)
                if (!actualMd5.equals(expectedMd5Hex, ignoreCase = true)) {
                    throw IOException(
                        "MD5-Prüfsumme stimmt nicht für $cleanSlug: erwartet $expectedMd5Hex, erhalten $actualMd5"
                    )
                }
                verifiedMd5 = true
            }

            // Detect payload format via magic bytes + URL / Content-Disposition
            val isZipPayload = isZipFileSignature(tempDownload)
            if (isZipPayload) {
                extractZipFastToSaf(
                    context = context,
                    zipFile = tempDownload,
                    cleanSlug = cleanSlug,
                    targetRootUri = targetRootUri,
                    bufSize = bufSize,
                    createdDocs = createdDocs,
                    verifiedMd5 = verifiedMd5,
                    progressListener = progressListener
                )
            } else {
                installSingleBinaryPayloadToSaf(
                    context = context,
                    payloadFile = tempDownload,
                    cleanSlug = cleanSlug,
                    sourceUrl = trimmedUrl,
                    suggestedFileName = downloadOutcome.suggestedFileName,
                    targetRootUri = targetRootUri,
                    bufSize = bufSize,
                    createdDocs = createdDocs,
                    verifiedMd5 = verifiedMd5,
                    progressListener = progressListener
                )
            }
        } catch (t: Throwable) {
            createdDocs.asReversed().forEach { doc ->
                SafTreeHelper.deleteDocumentSafely(context, doc.uri)
            }
            throw t
        } finally {
            tempDownload.delete()
        }
    }

    private data class HttpDownloadOutcome(
        val bytesDownloaded: Long,
        val suggestedFileName: String?
    )

    private suspend fun downloadWithRetriesAndResume(
        primaryUrl: String,
        destFile: File,
        labelName: String,
        expectedSizeBytes: Long,
        bufferSize: Int,
        progressListener: TransferProgressListener?
    ): HttpDownloadOutcome {
        val urlsToTry = buildMirrorCandidateUrls(primaryUrl)
        val buf = ByteArray(bufferSize)
        var lastError: Throwable? = null

        for (url in urlsToTry) {
            for (attempt in 1..3) {
                currentCoroutineContext().ensureActive()
                val existingBytes = if (destFile.exists()) destFile.length() else 0L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "TinyWiiManager-Android/1.1")
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                try {
                    httpClient.newCall(reqBuilder.build()).execute().use { response ->
                        val code = response.code
                        if (code == 416 && existingBytes > 0L) {
                            // Requested range already beyond EOF; restart cleanly
                            destFile.delete()
                            throw RetryableHttpException("Range reset needed (HTTP 416)")
                        }
                        if (code == 429 || code in 500..599) {
                            throw RetryableHttpException("Server returned HTTP $code for $url")
                        }
                        if (!response.isSuccessful) {
                            throw IOException("Download fehlgeschlagen (HTTP $code) für $url")
                        }

                        val body = response.body ?: throw IOException("Leerer HTTP-Body für $url")
                        val isResumedPartial = (code == 206 && existingBytes > 0L)
                        val startOffset = if (isResumedPartial) existingBytes else 0L
                        val bodyLen = body.contentLength()
                        val totalExpected = when {
                            isResumedPartial && bodyLen > 0L -> startOffset + bodyLen
                            bodyLen > 0L -> bodyLen
                            expectedSizeBytes > 0L -> expectedSizeBytes
                            else -> 0L
                        }

                        val dispositionName = parseContentDispositionFilename(
                            response.header("Content-Disposition")
                        )
                        val reporter = ThrottledProgressReporter(
                            totalBytes = totalExpected.coerceAtLeast(startOffset + 1L),
                            listener = progressListener,
                            minIntervalMs = 80L
                        )

                        var downloaded = startOffset
                        body.byteStream().use { input ->
                            BufferedOutputStream(FileOutputStream(destFile, isResumedPartial), bufferSize).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    out.write(buf, 0, n)
                                    downloaded += n.toLong()
                                    val displayTotal = maxOf(totalExpected, downloaded)
                                    reporter.update(downloaded, "Download: $labelName")
                                    if (totalExpected <= 0L && downloaded > 0L) {
                                        progressListener?.onProgress(
                                            downloaded,
                                            displayTotal,
                                            0.0,
                                            null,
                                            "Download: $labelName"
                                        )
                                    }
                                }
                                out.flush()
                            }
                        }

                        if (downloaded <= 0L) {
                            throw IOException("0 Bytes heruntergeladen von $url")
                        }
                        reporter.update(downloaded, "Download: $labelName", force = true)
                        return HttpDownloadOutcome(downloaded, dispositionName)
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: RetryableHttpException) {
                    lastError = e
                    delay(750L * attempt)
                } catch (e: IOException) {
                    lastError = e
                    if (attempt < 3) {
                        delay(800L * attempt)
                    }
                }
            }
            // Before trying next mirror, reset partial file from failed mirror
            if (destFile.exists()) destFile.delete()
        }
        throw lastError ?: IOException("Download fehlgeschlagen für $primaryUrl")
    }

    private class RetryableHttpException(message: String) : IOException(message)

    internal fun buildMirrorCandidateUrls(primaryUrl: String): List<String> {
        val urls = mutableListOf(primaryUrl)
        if (primaryUrl.contains("hbb1.oscwii.org", ignoreCase = true)) {
            urls.add(primaryUrl.replace("hbb1.oscwii.org", "hbb2.oscwii.org", ignoreCase = true))
        } else if (primaryUrl.contains("hbb2.oscwii.org", ignoreCase = true)) {
            urls.add(primaryUrl.replace("hbb2.oscwii.org", "hbb1.oscwii.org", ignoreCase = true))
        }
        return urls.distinct()
    }

    private suspend fun extractZipFastToSaf(
        context: Context,
        zipFile: File,
        cleanSlug: String,
        targetRootUri: Uri,
        bufSize: Int,
        createdDocs: MutableList<DocumentFile>,
        verifiedMd5: Boolean,
        progressListener: TransferProgressListener?
    ): HomebrewInstallResult {
        val dirCache = HashMap<String, DocumentFile>()
        val childrenCache = HashMap<String, MutableMap<String, DocumentFile>>()

        val rootDir = DocumentFile.fromTreeUri(context, targetRootUri)
            ?: throw IOException("Zielordner nicht über SAF zugreifbar")
        dirCache[""] = rootDir

        fun getOrCreateDirCached(segments: List<String>): DocumentFile {
            val key = segments.joinToString("/")
            dirCache[key]?.let { return it }

            var current = rootDir
            var currentKey = ""
            for (seg in segments) {
                if (seg.isBlank()) continue
                val nextKey = if (currentKey.isEmpty()) seg else "$currentKey/$seg"
                val cached = dirCache[nextKey]
                if (cached != null) {
                    current = cached
                    currentKey = nextKey
                    continue
                }
                val children = childrenCache.getOrPut(currentKey) {
                    SafTreeHelper.queryDirectChildrenMap(context, targetRootUri, current.uri)
                }
                val existing = children[seg.lowercase()]
                val resolved = if (existing != null) {
                    existing
                } else {
                    val created = current.createDirectory(seg)
                        ?: throw IOException("Konnte Unterordner '$seg' nicht erstellen")
                    children[seg.lowercase()] = created
                    created
                }
                dirCache[nextKey] = resolved
                current = resolved
                currentKey = nextKey
            }
            return current
        }

        fun createOrReplaceCached(dirKey: String, dirDoc: DocumentFile, fileName: String): DocumentFile {
            val children = childrenCache.getOrPut(dirKey) {
                SafTreeHelper.queryDirectChildrenMap(context, targetRootUri, dirDoc.uri)
            }
            children[fileName.lowercase()]?.let { oldDoc ->
                SafTreeHelper.deleteDocumentSafely(context, oldDoc.uri)
                children.remove(fileName.lowercase())
            }
            val newDoc = dirDoc.createFile(guessMimeType(fileName), fileName)
                ?: throw IOException("Konnte Datei '$fileName' nicht erstellen")
            children[fileName.lowercase()] = newDoc
            return newDoc
        }

        val buf = ByteArray(bufSize)
        var extractedCount = 0
        var extractedBytes = 0L

        ZipFile(zipFile).use { zip ->
            val fileEntries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val totalUncompressed = fileEntries.sumOf { it.size.coerceAtLeast(0L) }.coerceAtLeast(1L)
            val reporter = ThrottledProgressReporter(totalUncompressed, progressListener, minIntervalMs = 80L)

            val preparedEntries = fileEntries.mapNotNull { entry ->
                val rel = normalizeHomebrewArchivePath(entry.name, cleanSlug) ?: return@mapNotNull null
                entry to rel
            }

            // Detect if archive already contains top-level special Wii folders (wii/, wad/, codes/) or standard /apps/<slug>/
            for ((idx, pair) in preparedEntries.withIndex()) {
                currentCoroutineContext().ensureActive()
                val (entry, normalizedRel) = pair
                val segments = normalizedRel.split('/').filter { it.isNotBlank() }
                if (segments.isEmpty()) continue

                val fileName = segments.last()
                val baseSegments = when {
                    segments.first().equals("wad", ignoreCase = true) ||
                        segments.first().equals("wads", ignoreCase = true) ||
                        segments.first().equals("codes", ignoreCase = true) ||
                        segments.first().equals("wii", ignoreCase = true) -> segments.dropLast(1)
                    else -> listOf("apps", cleanSlug) + segments.dropLast(1)
                }

                val parentDir = getOrCreateDirCached(baseSegments)
                val dirKey = baseSegments.joinToString("/")
                val outDoc = createOrReplaceCached(dirKey, parentDir, fileName)
                createdDocs.add(outDoc)

                zip.getInputStream(entry).use { zin ->
                    context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { pfd ->
                        BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), bufSize).use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = zin.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                extractedBytes += n.toLong()
                                reporter.update(
                                    extractedBytes,
                                    "Extract (${idx + 1}/${preparedEntries.size}): $fileName"
                                )
                            }
                            out.flush()
                        }
                    } ?: throw IOException("Konnte Datei nicht schreiben: $fileName")
                }
                extractedCount++
            }
            reporter.update(extractedBytes, "Extraction finished", force = true)
        }

        if (extractedCount == 0) {
            throw IOException("Archiv $cleanSlug enthielt keine entpackbaren Dateien")
        }

        return HomebrewInstallResult(
            appSlug = cleanSlug,
            extractedFiles = extractedCount,
            totalExtractedBytes = extractedBytes,
            verifiedMd5 = verifiedMd5,
            destinationSummary = "/apps/$cleanSlug/"
        )
    }

    private suspend fun installSingleBinaryPayloadToSaf(
        context: Context,
        payloadFile: File,
        cleanSlug: String,
        sourceUrl: String,
        suggestedFileName: String?,
        targetRootUri: Uri,
        bufSize: Int,
        createdDocs: MutableList<DocumentFile>,
        verifiedMd5: Boolean,
        progressListener: TransferProgressListener?
    ): HomebrewInstallResult {
        val urlName = Uri.parse(sourceUrl).lastPathSegment?.substringBefore('?')
        val rawName = Qm1Naming.sanitizeName(suggestedFileName ?: urlName ?: "$cleanSlug.wii")
        val ext = rawName.substringAfterLast('.', "").lowercase(Locale.US)

        val (targetSegments, outFileName) = when (ext) {
            "wad" -> listOf("wad") to rawName
            "wii", "wbfs", "iso", "ciso" -> listOf("wii") to rawName
            "dol" -> listOf("apps", cleanSlug) to "boot.dol"
            "elf" -> listOf("apps", cleanSlug) to "boot.elf"
            else -> listOf("wii") to (if (rawName.contains('.')) rawName else "$cleanSlug.wii")
        }

        val targetDir = SafTreeHelper.getOrCreateSubdirectory(context, targetRootUri, targetSegments)
        val outDoc = SafTreeHelper.createOrReplaceFile(
            context = context,
            directory = targetDir,
            fileName = outFileName,
            mimeType = guessMimeType(outFileName)
        )
        createdDocs.add(outDoc)

        val totalSize = payloadFile.length().coerceAtLeast(1L)
        val reporter = ThrottledProgressReporter(totalSize, progressListener, minIntervalMs = 80L)
        val buf = ByteArray(bufSize)
        var written = 0L

        FileInputStream(payloadFile).buffered(bufSize).use { input ->
            context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), bufSize).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n.toLong()
                        reporter.update(written, "Writing $outFileName")
                    }
                    out.flush()
                }
            } ?: throw IOException("Konnte $outFileName nicht auf Zielmedium schreiben")
        }
        reporter.update(written, outFileName, force = true)

        val destLabel = "/${targetSegments.joinToString("/")}/$outFileName"
        return HomebrewInstallResult(
            appSlug = cleanSlug,
            extractedFiles = 1,
            totalExtractedBytes = written,
            verifiedMd5 = verifiedMd5,
            destinationSummary = destLabel
        )
    }

    private fun isZipFileSignature(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                val read = fis.read(magic)
                read == 4 &&
                    magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    (magic[2] == 0x03.toByte() || magic[2] == 0x05.toByte())
            }
        }.getOrDefault(false)
    }

    private fun computeFileMd5Hex(file: File, bufSize: Int): String {
        val md5 = MessageDigest.getInstance("MD5")
        val buf = ByteArray(bufSize)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md5.update(buf, 0, n)
            }
        }
        return md5.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("filename\\*?=(?:UTF-8''|\"?)([^\";\\r\\n]+)", RegexOption.IGNORE_CASE)
            .find(header)
        return match?.groupValues?.getOrNull(1)?.trim()?.trim('"')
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
