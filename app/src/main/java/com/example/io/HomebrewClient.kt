package com.example.io

import android.content.Context
import android.net.Uri
import com.example.model.HomebrewApp
import com.example.model.HomebrewCategory
import com.example.model.Mq1Naming
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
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
import org.json.JSONObject

data class HomebrewInstallResult(
    val appSlug: String,
    val extractedFiles: Int,
    val totalExtractedBytes: Long,
    val verifiedMd5: Boolean,
    val destinationSummary: String = "/apps/$appSlug/"
)

object HomebrewClient {

    private const val OSC_CATALOG_URL = "https://hbb1.oscwii.org/api/v3/contents"

    private val VALID_HASH_REGEX = Regex("^[0-9a-fA-F]{32}$|^[0-9a-fA-F]{64}$")

    private val httpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun fetchCatalog(): List<HomebrewApp> = withContext(Dispatchers.IO) {
        var lastException: Exception? = null
        for (attempt in 1..3) {
            currentCoroutineContext().ensureActive()
            try {
                val request = Request.Builder()
                    .url(OSC_CATALOG_URL)
                    .header("User-Agent", "TinyWiiManager-Android/1.2")
                    .header("Accept", "application/json")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Open Shop Channel API lieferte HTTP ${response.code}")
                    }
                    val bodyStr = response.body?.string()
                        ?: throw IOException("Leere Antwort von Open Shop Channel API")
                    return@withContext parseCatalogJson(bodyStr)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastException = e
                if (attempt < 3) delay(700L * attempt)
            }
        }
        throw lastException ?: IOException("Open Shop Channel nicht erreichbar ($OSC_CATALOG_URL)")
    }

    internal fun optCleanString(obj: JSONObject?, key: String): String {
        if (obj == null || obj.isNull(key)) return ""
        val value = obj.optString(key, "").trim()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }

    internal fun extractPositiveSizeBytes(vararg objs: JSONObject?): Long {
        val keys = arrayOf("zip_size", "file_size", "size", "uncompressed_size", "extracted_size")
        for (obj in objs) {
            if (obj == null) continue
            for (key in keys) {
                if (obj.isNull(key)) continue
                val value = obj.opt(key) ?: continue
                val parsed = when (value) {
                    is JSONObject -> extractPositiveSizeFromNestedObject(value)
                    else -> parsePositiveLongValue(value)
                }
                if (parsed > 0L) return parsed
            }
        }
        return 0L
    }

    private fun extractPositiveSizeFromNestedObject(obj: JSONObject): Long {
        val priorityKeys = arrayOf(
            "zip_compressed",
            "zip_size",
            "zip",
            "compressed",
            "archive",
            "download",
            "size",
            "bytes",
            "total",
            "uncompressed",
            "zip_uncompressed",
            "uncompressed_size",
            "extracted",
            "extracted_size"
        )
        for (key in priorityKeys) {
            if (obj.isNull(key)) continue
            val parsed = parsePositiveLongValue(obj.opt(key))
            if (parsed > 0L) return parsed
        }
        val iter = obj.keys()
        while (iter.hasNext()) {
            val key = iter.next()
            if (obj.isNull(key)) continue
            val nestedValue = obj.opt(key) ?: continue
            val parsed = if (nestedValue is JSONObject) {
                extractPositiveSizeFromNestedObject(nestedValue)
            } else {
                parsePositiveLongValue(nestedValue)
            }
            if (parsed > 0L) return parsed
        }
        return 0L
    }

    private fun parsePositiveLongValue(raw: Any?): Long {
        return when (raw) {
            is Long -> if (raw > 0L) raw else 0L
            is Int -> if (raw > 0) raw.toLong() else 0L
            is Number -> {
                val asLong = raw.toDouble().toLong()
                if (asLong > 0L) asLong else 0L
            }
            is String -> {
                val trimmed = raw.trim()
                val direct = trimmed.toLongOrNull()
                if (direct != null && direct > 0L) {
                    direct
                } else {
                    val asDouble = trimmed.toDoubleOrNull()
                    if (asDouble != null && asDouble > 0.0 && asDouble.isFinite()) asDouble.toLong() else 0L
                }
            }
            else -> 0L
        }
    }

    internal fun parseCatalogJson(jsonText: String): List<HomebrewApp> {
        val array = JSONArray(jsonText)
        val list = ArrayList<HomebrewApp>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val slug = optCleanString(obj, "slug")
            val name = optCleanString(obj, "name")
            if (slug.isEmpty() || name.isEmpty()) continue

            val descObj = obj.optJSONObject("description")
            val shortDesc = optCleanString(descObj, "short")
                .ifBlank { optCleanString(obj, "short_description") }
            val longDesc = optCleanString(descObj, "long")
                .ifBlank { optCleanString(obj, "long_description") }

            val assets = obj.optJSONObject("assets")
            val iconObj = assets?.optJSONObject("icon")
            val archiveObj = assets?.optJSONObject("archive")
            val binaryObj = assets?.optJSONObject("binary")
            val metaObj = assets?.optJSONObject("meta")

            val archiveUrl = optCleanString(archiveObj, "url")
                .ifBlank { "https://hbb1.oscwii.org/api/contents/$slug/$slug.zip" }
            val urlObj = obj.optJSONObject("url")
            val iconUrl = listOf(
                optCleanString(iconObj, "url"),
                optCleanString(obj, "icon_url"),
                optCleanString(urlObj, "icon"),
                HomebrewImageLoader.oscFallbackIconUrl(slug).orEmpty()
            ).firstNotNullOfOrNull { HomebrewImageLoader.normalizeIconUrl(it) }
            val binaryUrl = optCleanString(binaryObj, "url").takeIf { it.isNotBlank() }
            val metaUrl = optCleanString(metaObj, "url").takeIf { it.isNotBlank() }

            val rawHash = optCleanString(archiveObj, "hash")
                .takeIf { it.matches(VALID_HASH_REGEX) }

            list.add(
                HomebrewApp(
                    slug = slug,
                    name = name,
                    author = optCleanString(obj, "author").ifBlank { "Unbekannt" },
                    version = optCleanString(obj, "version").ifBlank { "—" },
                    category = HomebrewCategory.fromApi(optCleanString(obj, "category").ifBlank { "utilities" }),
                    shortDescription = shortDesc.ifBlank { longDesc.take(120) },
                    longDescription = longDesc.ifBlank { shortDesc },
                    downloadsCount = obj.optInt("downloads", 0),
                    iconUrl = iconUrl,
                    archiveUrl = archiveUrl,
                    archiveSizeBytes = extractPositiveSizeBytes(archiveObj, obj, binaryObj, assets),
                    archiveMd5Hex = rawHash,
                    binaryUrl = binaryUrl,
                    metaUrl = metaUrl
                )
            )
        }
        return list.sortedByDescending { it.downloadsCount }
    }

    /**
     * Downloads and extracts a Homebrew ZIP (or single .wii/.wad/.dol/.elf file) directly onto
     * the SAF target via DocumentsContract (never SingleDocumentFile), with pre-flight write-permission
     * checks, direct OSC asset fallback (`boot.dol` + `meta.xml` + `icon.png`), retries, and rollback.
     */
    suspend fun downloadAndInstallZip(
        context: Context,
        appSlug: String,
        archiveUrl: String,
        expectedMd5Hex: String?,
        expectedSizeBytes: Long,
        targetRootUri: Uri,
        ioBufferBytes: Int = 262_144,
        binaryFallbackUrl: String? = null,
        metaFallbackUrl: String? = null,
        iconFallbackUrl: String? = null,
        progressListener: TransferProgressListener? = null
    ): HomebrewInstallResult = withContext(Dispatchers.IO) {
        val cleanSlug = Mq1Naming.sanitizeName(appSlug).ifBlank { "homebrew_app" }
        val trimmedUrl = archiveUrl.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            throw IOException("Ungültige Download-URL (nur http/https erlaubt): $trimmedUrl")
        }

        if (!SafTreeHelper.hasTreeWritePermission(context, targetRootUri)) {
            throw IOException(
                "Keine Schreibrechte für den gewählten Zielordner. Bitte USB-Stick / SD-Karte erneut per SAF auswählen."
            )
        }

        val tempDownload = File.createTempFile("osc_${cleanSlug}_", ".part", context.cacheDir)
        val createdUris = mutableListOf<Uri>()
        val bufSize = ioBufferBytes.coerceIn(131_072, 524_288)

        try {
            val archiveUrls = buildMirrorCandidateUrls(trimmedUrl, appSlug)
            val downloadOutcome = try {
                downloadWithRetriesAndResume(
                    candidateUrls = archiveUrls,
                    destFile = tempDownload,
                    labelName = cleanSlug,
                    expectedSizeBytes = expectedSizeBytes,
                    bufferSize = bufSize,
                    progressListener = progressListener
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (archiveError: Exception) {
                val cleanBinaryUrl = binaryFallbackUrl?.trim()?.takeIf {
                    it.startsWith("http://") || it.startsWith("https://")
                }
                if (cleanBinaryUrl != null) {
                    return@withContext installDirectOscAssetsToSaf(
                        context = context,
                        cleanSlug = cleanSlug,
                        binaryUrl = cleanBinaryUrl,
                        metaUrl = metaFallbackUrl,
                        iconUrl = iconFallbackUrl,
                        targetRootUri = targetRootUri,
                        bufSize = bufSize,
                        createdUris = createdUris,
                        progressListener = progressListener
                    )
                }
                throw archiveError
            }

            // Verify checksum only when API supplied a real 32-char MD5 or 64-char SHA-256 hex digest
            var verifiedChecksum = false
            val validExpectedHash = expectedMd5Hex?.trim()?.takeIf { it.matches(VALID_HASH_REGEX) }
            if (validExpectedHash != null) {
                val algorithm = if (validExpectedHash.length == 64) "SHA-256" else "MD5"
                val actualHash = computeFileDigestHex(tempDownload, algorithm, bufSize)
                if (!actualHash.equals(validExpectedHash, ignoreCase = true)) {
                    throw IOException(
                        "$algorithm-Prüfsumme stimmt nicht für $cleanSlug: erwartet $validExpectedHash, erhalten $actualHash"
                    )
                }
                verifiedChecksum = true
            }

            if (isZipFileSignature(tempDownload)) {
                extractZipFastToSaf(
                    context = context,
                    zipFile = tempDownload,
                    cleanSlug = cleanSlug,
                    targetRootUri = targetRootUri,
                    bufSize = bufSize,
                    createdUris = createdUris,
                    verifiedMd5 = verifiedChecksum,
                    metaFallbackUrl = metaFallbackUrl,
                    iconFallbackUrl = iconFallbackUrl,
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
                    createdUris = createdUris,
                    verifiedMd5 = verifiedChecksum,
                    progressListener = progressListener
                )
            }
        } catch (t: Throwable) {
            createdUris.asReversed().forEach { uri ->
                SafTreeHelper.deleteDocumentSafely(context, uri)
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
        candidateUrls: List<String>,
        destFile: File,
        labelName: String,
        expectedSizeBytes: Long,
        bufferSize: Int,
        progressListener: TransferProgressListener?
    ): HttpDownloadOutcome {
        val buf = ByteArray(bufferSize)
        var lastError: Throwable? = null

        for (url in candidateUrls) {
            for (attempt in 1..3) {
                currentCoroutineContext().ensureActive()
                val existingBytes = if (destFile.exists()) destFile.length() else 0L
                val useRange = existingBytes >= 1024L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "TinyWiiManager-Android/1.2")
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")
                if (useRange) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                try {
                    httpClient.newCall(reqBuilder.build()).execute().use { response ->
                        val code = response.code
                        if (code == 416 && useRange) {
                            destFile.delete()
                            throw RetryableHttpException("Range-Reset erforderlich (HTTP 416)")
                        }
                        if (code == 429 || code in 500..599) {
                            throw RetryableHttpException("Server lieferte HTTP $code für $url")
                        }
                        if (!response.isSuccessful) {
                            throw IOException("Download fehlgeschlagen (HTTP $code) für $url")
                        }

                        val body = response.body ?: throw IOException("Leerer HTTP-Body für $url")
                        val isResumedPartial = (code == 206 && useRange)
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
                            totalBytes = totalExpected,
                            listener = progressListener,
                            minIntervalMs = 200L
                        )

                        var downloaded = startOffset
                        BufferedInputStream(body.byteStream(), bufferSize).use { input ->
                            BufferedOutputStream(FileOutputStream(destFile, isResumedPartial), bufferSize).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    out.write(buf, 0, n)
                                    downloaded += n.toLong()
                                    reporter.update(downloaded, "Download: $labelName")
                                }
                                out.flush()
                            }
                        }

                        if (downloaded <= 0L) {
                            throw IOException("0 Bytes heruntergeladen von $url")
                        }
                        reporter.update(downloaded, "Download abgeschlossen: $labelName", force = true)
                        return HttpDownloadOutcome(downloaded, dispositionName)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: RetryableHttpException) {
                    lastError = e
                    delay(750L * attempt)
                } catch (e: IOException) {
                    lastError = e
                    if (attempt < 3) {
                        delay(750L * attempt)
                    }
                }
            }
            if (destFile.exists()) destFile.delete()
        }
        throw lastError ?: IOException("Download fehlgeschlagen für ${candidateUrls.firstOrNull()}")
    }

    private class RetryableHttpException(message: String) : IOException(message)

    internal fun buildMirrorCandidateUrls(primaryUrl: String, appSlug: String? = null): List<String> {
        val urls = mutableListOf<String>()
        val trimmed = primaryUrl.trim()
        if (trimmed.isNotEmpty()) {
            urls.add(trimmed)
        }
        val cleanSlug = appSlug?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanSlug != null && trimmed.contains("oscwii.org", ignoreCase = true)) {
            val fallbackZip = "https://hbb1.oscwii.org/api/contents/$cleanSlug/$cleanSlug.zip"
            if (fallbackZip !in urls) {
                urls.add(fallbackZip)
            }
        }
        return urls.distinct()
    }

    private suspend fun extractZipFastToSaf(
        context: Context,
        zipFile: File,
        cleanSlug: String,
        targetRootUri: Uri,
        bufSize: Int,
        createdUris: MutableList<Uri>,
        verifiedMd5: Boolean,
        metaFallbackUrl: String?,
        iconFallbackUrl: String?,
        progressListener: TransferProgressListener?
    ): HomebrewInstallResult {
        val resolver = context.contentResolver
        val rootDocUri = SafTreeHelper.getRootDocumentUri(targetRootUri)
        val dirUriCache = HashMap<String, Uri>().apply {
            put("", rootDocUri)
        }
        val childrenCache = HashMap<String, MutableMap<String, SafChildNode>>()

        fun getOrCreateDirUriCached(segments: List<String>): Uri {
            val key = segments.joinToString("/")
            dirUriCache[key]?.let { return it }

            var currentUri = rootDocUri
            var currentKey = ""
            for (seg in segments) {
                if (seg.isBlank()) continue
                val nextKey = if (currentKey.isEmpty()) seg else "$currentKey/$seg"
                val cachedUri = dirUriCache[nextKey]
                if (cachedUri != null) {
                    currentUri = cachedUri
                    currentKey = nextKey
                    continue
                }
                val children = childrenCache.getOrPut(currentKey) {
                    SafTreeHelper.queryDirectChildrenEntries(context, targetRootUri, currentUri)
                }
                val existing = children[seg.lowercase()]
                val resolvedNode = when {
                    existing != null && existing.isDirectory -> existing
                    existing != null && !existing.isDirectory -> {
                        throw IOException("Pfadkonflikt: '$seg' existiert bereits als Datei")
                    }
                    else -> {
                        val created = SafTreeHelper.createDirectoryDirect(context, currentUri, seg)
                        children[seg.lowercase()] = created
                        created
                    }
                }
                dirUriCache[nextKey] = resolvedNode.uri
                currentUri = resolvedNode.uri
                currentKey = nextKey
            }
            return currentUri
        }

        fun createOrReplaceFileUriCached(dirKey: String, dirUri: Uri, fileName: String): Uri {
            val children = childrenCache.getOrPut(dirKey) {
                SafTreeHelper.queryDirectChildrenEntries(context, targetRootUri, dirUri)
            }
            return SafTreeHelper.createOrReplaceFileDirect(
                context = context,
                parentDocUri = dirUri,
                fileName = fileName,
                childrenCache = children
            )
        }

        val buf = ByteArray(bufSize)
        var extractedCount = 0
        var extractedBytes = 0L

        ZipFile(zipFile).use { zip ->
            val fileEntries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val archiveHasAppsRoot = fileEntries.any { entry ->
                val norm = entry.name.replace('\\', '/').trimStart('/')
                norm.startsWith("apps/", ignoreCase = true)
            }
            val preparedEntries = fileEntries.mapNotNull { entry ->
                val rel = if (archiveHasAppsRoot) {
                    normalizeArchiveRootPath(entry.name)
                } else {
                    normalizeHomebrewArchivePath(entry.name, cleanSlug)
                } ?: return@mapNotNull null
                entry to rel
            }
            val totalUncompressed = preparedEntries.sumOf { it.first.size.coerceAtLeast(0L) }.coerceAtLeast(0L)
            val reporter = ThrottledProgressReporter(totalUncompressed, progressListener, minIntervalMs = 200L)

            for ((idx, pair) in preparedEntries.withIndex()) {
                currentCoroutineContext().ensureActive()
                val (entry, normalizedRel) = pair
                val segments = normalizedRel.split('/').filter { it.isNotBlank() }
                if (segments.isEmpty()) continue

                val fileName = segments.last()
                val baseSegments = when {
                    archiveHasAppsRoot -> segments.dropLast(1)
                    segments.first().equals("wad", ignoreCase = true) ||
                        segments.first().equals("wads", ignoreCase = true) ||
                        segments.first().equals("codes", ignoreCase = true) ||
                        segments.first().equals("wii", ignoreCase = true) -> segments.dropLast(1)
                    else -> listOf("apps", cleanSlug) + segments.dropLast(1)
                }

                val dirKey = baseSegments.joinToString("/")
                val parentDirUri = getOrCreateDirUriCached(baseSegments)
                val outUri = createOrReplaceFileUriCached(dirKey, parentDirUri, fileName)
                createdUris.add(outUri)

                BufferedInputStream(zip.getInputStream(entry), bufSize).use { zin ->
                    val writtenViaPfd = resolver.openFileDescriptor(outUri, "w")?.use { pfd ->
                        BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), bufSize).use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = zin.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                extractedBytes += n.toLong()
                                reporter.update(
                                    extractedBytes,
                                    "USB/SD: ${idx + 1} / ${preparedEntries.size} • $fileName"
                                )
                            }
                            out.flush()
                        }
                        true
                    } ?: false

                    if (!writtenViaPfd) {
                        resolver.openOutputStream(outUri, "w")?.buffered(bufSize)?.use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = zin.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                extractedBytes += n.toLong()
                                reporter.update(
                                    extractedBytes,
                                    "USB/SD: ${idx + 1} / ${preparedEntries.size} • $fileName"
                                )
                            }
                            out.flush()
                        } ?: throw IOException("Konnte Ausgabedatei nicht öffnen: $fileName")
                    }
                }
                extractedCount++
            }
            reporter.update(extractedBytes, "Entpacken abgeschlossen", force = true)
        }

        if (extractedCount == 0) {
            throw IOException("Archiv $cleanSlug enthielt keine entpackbaren Dateien")
        }

        // Supplement missing meta.xml or icon.png inside /apps/<cleanSlug>/ if OSC API provides them
        val appDirSegments = listOf("apps", cleanSlug)
        val appDirKey = appDirSegments.joinToString("/")
        val appChildren = childrenCache[appDirKey]
        val appDirUri = dirUriCache[appDirKey]
        if (appDirUri != null && appChildren != null) {
            if (!appChildren.containsKey("meta.xml") && !metaFallbackUrl.isNullOrBlank()) {
                val bytes = downloadOptionalAssetToSaf(
                    context = context,
                    url = metaFallbackUrl,
                    parentDirUri = appDirUri,
                    fileName = "meta.xml",
                    childrenCache = appChildren,
                    createdUris = createdUris,
                    bufSize = bufSize
                )
                if (bytes > 0L) {
                    extractedCount++
                    extractedBytes += bytes
                }
            }
            if (!appChildren.containsKey("icon.png") && !iconFallbackUrl.isNullOrBlank()) {
                val bytes = downloadOptionalAssetToSaf(
                    context = context,
                    url = iconFallbackUrl,
                    parentDirUri = appDirUri,
                    fileName = "icon.png",
                    childrenCache = appChildren,
                    createdUris = createdUris,
                    bufSize = bufSize
                )
                if (bytes > 0L) {
                    extractedCount++
                    extractedBytes += bytes
                }
            }
        }

        return HomebrewInstallResult(
            appSlug = cleanSlug,
            extractedFiles = extractedCount,
            totalExtractedBytes = extractedBytes,
            verifiedMd5 = verifiedMd5,
            destinationSummary = "/apps/$cleanSlug/"
        )
    }

    /**
     * Direct OSC v3 asset fallback: downloads binary (`boot.dol`/`boot.elf`), `meta.xml`, and `icon.png`
     * straight into `/apps/<cleanSlug>/` if the ZIP archive mirror failed.
     */
    private suspend fun installDirectOscAssetsToSaf(
        context: Context,
        cleanSlug: String,
        binaryUrl: String,
        metaUrl: String?,
        iconUrl: String?,
        targetRootUri: Uri,
        bufSize: Int,
        createdUris: MutableList<Uri>,
        progressListener: TransferProgressListener?
    ): HomebrewInstallResult {
        val tempBinary = File.createTempFile("osc_bin_${cleanSlug}_", ".part", context.cacheDir)
        try {
            val binOutcome = downloadWithRetriesAndResume(
                candidateUrls = listOf(binaryUrl),
                destFile = tempBinary,
                labelName = "$cleanSlug (boot.dol)",
                expectedSizeBytes = 0L,
                bufferSize = bufSize,
                progressListener = progressListener
            )
            val ext = (binOutcome.suggestedFileName ?: Uri.parse(binaryUrl).lastPathSegment ?: "boot.dol")
                .substringAfterLast('.', "dol")
                .lowercase(Locale.US)
            val targetBinaryName = if (ext == "elf") "boot.elf" else "boot.dol"

            val appSegments = listOf("apps", cleanSlug)
            val appDirUri = getOrCreateSubdirUri(context, targetRootUri, appSegments)
            val appChildren = SafTreeHelper.queryDirectChildrenEntries(context, targetRootUri, appDirUri)

            val outBinUri = SafTreeHelper.createOrReplaceFileDirect(context, appDirUri, targetBinaryName, appChildren)
            createdUris.add(outBinUri)

            var totalBytes = writeLocalFileToSafUri(
                context = context,
                srcFile = tempBinary,
                destUri = outBinUri,
                displayLabel = targetBinaryName,
                bufSize = bufSize,
                progressListener = progressListener
            )
            var fileCount = 1

            if (!metaUrl.isNullOrBlank()) {
                val metaBytes = downloadOptionalAssetToSaf(
                    context, metaUrl, appDirUri, "meta.xml", appChildren, createdUris, bufSize
                )
                if (metaBytes > 0L) {
                    totalBytes += metaBytes
                    fileCount++
                }
            }
            if (!iconUrl.isNullOrBlank()) {
                val iconBytes = downloadOptionalAssetToSaf(
                    context, iconUrl, appDirUri, "icon.png", appChildren, createdUris, bufSize
                )
                if (iconBytes > 0L) {
                    totalBytes += iconBytes
                    fileCount++
                }
            }

            return HomebrewInstallResult(
                appSlug = cleanSlug,
                extractedFiles = fileCount,
                totalExtractedBytes = totalBytes,
                verifiedMd5 = false,
                destinationSummary = "/apps/$cleanSlug/"
            )
        } finally {
            tempBinary.delete()
        }
    }

    private suspend fun downloadOptionalAssetToSaf(
        context: Context,
        url: String,
        parentDirUri: Uri,
        fileName: String,
        childrenCache: MutableMap<String, SafChildNode>,
        createdUris: MutableList<Uri>,
        bufSize: Int
    ): Long {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return 0L
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "TinyWiiManager-Android/1.2")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use 0L
                val body = resp.body ?: return@use 0L
                val bytes = body.bytes()
                if (bytes.isEmpty()) return@use 0L
                val outUri = SafTreeHelper.createOrReplaceFileDirect(context, parentDirUri, fileName, childrenCache)
                createdUris.add(outUri)
                val writtenPfd = context.contentResolver.openFileDescriptor(outUri, "w")?.use { pfd ->
                    BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), bufSize).use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    true
                } ?: false
                if (!writtenPfd) {
                    context.contentResolver.openOutputStream(outUri, "w")?.use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                }
                bytes.size.toLong()
            }
        }.getOrDefault(0L)
    }

    private suspend fun installSingleBinaryPayloadToSaf(
        context: Context,
        payloadFile: File,
        cleanSlug: String,
        sourceUrl: String,
        suggestedFileName: String?,
        targetRootUri: Uri,
        bufSize: Int,
        createdUris: MutableList<Uri>,
        verifiedMd5: Boolean,
        progressListener: TransferProgressListener?
    ): HomebrewInstallResult {
        val urlName = Uri.parse(sourceUrl).lastPathSegment?.substringBefore('?')
        val rawName = Mq1Naming.sanitizeName(suggestedFileName ?: urlName ?: "$cleanSlug.wii")
        val ext = rawName.substringAfterLast('.', "").lowercase(Locale.US)

        val (targetSegments, outFileName) = when (ext) {
            "wad" -> listOf("wad") to rawName
            "wii", "wbfs", "iso", "ciso" -> listOf("wii") to rawName
            "dol" -> listOf("apps", cleanSlug) to "boot.dol"
            "elf" -> listOf("apps", cleanSlug) to "boot.elf"
            else -> listOf("wii") to (if (rawName.contains('.')) rawName else "$cleanSlug.wii")
        }

        val targetDirUri = getOrCreateSubdirUri(context, targetRootUri, targetSegments)
        val children = SafTreeHelper.queryDirectChildrenEntries(context, targetRootUri, targetDirUri)
        val outUri = SafTreeHelper.createOrReplaceFileDirect(context, targetDirUri, outFileName, children)
        createdUris.add(outUri)

        val written = writeLocalFileToSafUri(
            context = context,
            srcFile = payloadFile,
            destUri = outUri,
            displayLabel = outFileName,
            bufSize = bufSize,
            progressListener = progressListener
        )

        val destLabel = "/${targetSegments.joinToString("/")}/$outFileName"
        return HomebrewInstallResult(
            appSlug = cleanSlug,
            extractedFiles = 1,
            totalExtractedBytes = written,
            verifiedMd5 = verifiedMd5,
            destinationSummary = destLabel
        )
    }

    private fun getOrCreateSubdirUri(
        context: Context,
        targetRootUri: Uri,
        segments: List<String>
    ): Uri {
        var currentUri = SafTreeHelper.getRootDocumentUri(targetRootUri)
        for (seg in segments) {
            if (seg.isBlank()) continue
            val children = SafTreeHelper.queryDirectChildrenEntries(context, targetRootUri, currentUri)
            val existing = children[seg.lowercase()]
            currentUri = when {
                existing != null && existing.isDirectory -> existing.uri
                existing != null && !existing.isDirectory -> {
                    throw IOException("Pfadkonflikt: '$seg' existiert bereits als Datei")
                }
                else -> SafTreeHelper.createDirectoryDirect(context, currentUri, seg).uri
            }
        }
        return currentUri
    }

    private suspend fun writeLocalFileToSafUri(
        context: Context,
        srcFile: File,
        destUri: Uri,
        displayLabel: String,
        bufSize: Int,
        progressListener: TransferProgressListener?
    ): Long {
        val totalSize = srcFile.length().coerceAtLeast(1L)
        val reporter = ThrottledProgressReporter(totalSize, progressListener, minIntervalMs = 200L)
        val buf = ByteArray(bufSize)
        var written = 0L

        FileInputStream(srcFile).buffered(bufSize).use { input ->
            val pfdDone = context.contentResolver.openFileDescriptor(destUri, "w")?.use { pfd ->
                BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), bufSize).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n.toLong()
                        reporter.update(written, "Schreibe $displayLabel")
                    }
                    out.flush()
                }
                true
            } ?: false

            if (!pfdDone) {
                context.contentResolver.openOutputStream(destUri, "w")?.buffered(bufSize)?.use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n.toLong()
                        reporter.update(written, "Schreibe $displayLabel")
                    }
                    out.flush()
                } ?: throw IOException("Konnte $displayLabel nicht auf Zielmedium schreiben")
            }
        }
        reporter.update(written, displayLabel, force = true)
        return written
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

    private fun computeFileDigestHex(file: File, algorithm: String, bufSize: Int): String {
        val md = MessageDigest.getInstance(algorithm)
        val buf = ByteArray(bufSize)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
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

    /**
     * Validates and normalizes an archive entry path relative to the drive root when the ZIP
     * already contains a top-level `apps/` directory (blocks Zip-Slip `..` traversal).
     */
    internal fun normalizeArchiveRootPath(rawEntryName: String): String? {
        val clean = rawEntryName.replace('\\', '/').trimStart('/')
        if (clean.isBlank()) return null
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.any { it == ".." || it == "." }) {
            throw IOException("Blocked unsafe ZIP path traversal entry: $rawEntryName")
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }
}
