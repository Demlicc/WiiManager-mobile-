package com.example.cloud

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Xml
import androidx.documentfile.provider.DocumentFile
import com.example.ftp.WiiFtpManager
import com.example.io.BinaryUtils
import com.example.io.HomebrewMultiSourceClient
import com.example.model.LogSeverity
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.xmlpull.v1.XmlPullParser

/**
 * Real Cloud (Android SAF) & Home-NAS (WebDAV HTTPS + FTP) browser and 64 KiB streaming downloader.
 *
 * - Strictly enforces HTTPS for WebDAV (no silent HTTPS -> HTTP downgrade).
 * - Checks free cache space with [StatFs] before downloading into `cacheDir/wmm_cloud_tmp/`.
 * - Streams all downloads with a fixed 64 KiB buffer and supports immediate cancellation.
 * - Never writes passwords to logs or error messages.
 */
object CloudNasClient {

    const val TEMP_CACHE_SUBDIR = "wmm_cloud_tmp"
    const val STREAM_BUFFER_BYTES = 64 * 1024 // 64 KiB
    const val SPACE_SAFETY_MARGIN_BYTES = 32L * 1024L * 1024L // 32 MiB headroom
    const val UNKNOWN_SIZE_MIN_FREE_BYTES = 128L * 1024L * 1024L // 128 MiB minimum when size unknown
    private const val PROGRESS_INTERVAL_MS = 120L
    private const val STALE_TEMP_AGE_MS = 24L * 60L * 60L * 1000L

    private val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"""
        .toRequestBody("application/xml; charset=utf-8".toMediaType())

    internal val webDavClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(true)
            .followSslRedirects(false) // Never silently downgrade HTTPS -> HTTP
            .build()
    }

    class DownloadHandle {
        val cancelRequested = AtomicBoolean(false)
        val activeCall = AtomicReference<Call?>(null)
        val activeStream = AtomicReference<Closeable?>(null)

        fun cancel() {
            cancelRequested.set(true)
            activeCall.getAndSet(null)?.let { runCatching { it.cancel() } }
            activeStream.getAndSet(null)?.let { runCatching { it.close() } }
        }
    }

    class DownloadCancelledException : IOException("Download cancelled by user")

    fun tempCacheDir(context: Context): File {
        val dir = File(context.cacheDir, TEMP_CACHE_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Checks free cache space via [StatFs] before downloading a file into `cacheDir/wmm_cloud_tmp/`.
     */
    fun checkCacheSpace(context: Context, expectedFileBytes: Long): CloudStorageCheckResult {
        val dir = tempCacheDir(context)
        val available = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
        return evaluateStorageSpace(availableBytes = available, expectedFileBytes = expectedFileBytes)
    }

    internal fun evaluateStorageSpace(
        availableBytes: Long,
        expectedFileBytes: Long
    ): CloudStorageCheckResult {
        val required = if (expectedFileBytes > 0L) {
            expectedFileBytes + SPACE_SAFETY_MARGIN_BYTES
        } else {
            UNKNOWN_SIZE_MIN_FREE_BYTES
        }
        return if (availableBytes >= required) {
            CloudStorageCheckResult.EnoughSpace(availableBytes, required)
        } else {
            CloudStorageCheckResult.InsufficientSpace(availableBytes, required)
        }
    }

    /**
     * Creates a strictly confined temp file under `cacheDir/wmm_cloud_tmp/<runId>/<safeName>`
     * so the original game/ROM filename & extension are preserved without collisions or path traversal.
     */
    fun createSafeTempFile(context: Context, rawFileName: String): File {
        val rootDir = tempCacheDir(context)
        val safeName = WiiFtpManager.sanitizeRemoteFileName(rawFileName)
        val runDir = File(rootDir, UUID.randomUUID().toString().take(8)).apply { mkdirs() }
        val target = File(runDir, safeName)
        val rootCanonical = rootDir.canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith(rootCanonical + File.separator)) {
            throw SecurityException("Blocked path traversal for temp file")
        }
        return target
    }

    fun deleteTempFileQuietly(file: File?) {
        if (file == null) return
        runCatching {
            val parent = file.parentFile
            if (file.exists()) file.delete()
            if (parent != null && parent.parentFile?.name == TEMP_CACHE_SUBDIR) {
                val remaining = parent.listFiles()
                if (remaining == null || remaining.isEmpty()) {
                    parent.delete()
                }
            }
        }
    }

    fun cleanupStaleTempFiles(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val dir = File(context.cacheDir, TEMP_CACHE_SUBDIR)
        if (!dir.exists() || !dir.isDirectory) return 0
        var removed = 0
        dir.listFiles()?.forEach { child ->
            val age = nowMs - child.lastModified()
            if (age >= STALE_TEMP_AGE_MS) {
                if (child.deleteRecursively()) removed++
            }
        }
        return removed
    }

    /**
     * Deletes all orphaned files inside `cacheDir/wmm_cloud_tmp/` during cold app launch,
     * when no Cloud/NAS/FTP download or upload session can be active yet.
     */
    fun cleanupAllTempFilesOnStartup(context: Context): Int {
        val dir = File(context.cacheDir, TEMP_CACHE_SUBDIR)
        if (!dir.exists() || !dir.isDirectory) return 0
        var removed = 0
        dir.listFiles()?.forEach { child ->
            if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
    }

    fun validateServerConfig(server: SavedCloudServer): String? {
        val host = server.hostOrUrl.trim()
        if (host.isBlank() || host.any { it.isWhitespace() || it.isISOControl() }) {
            return "Invalid server address"
        }
        if (server.port !in 1..65535) {
            return "Port must be between 1 and 65535"
        }
        return when (server.protocol) {
            CloudServerProtocol.WEBDAV_HTTPS -> {
                val url = buildWebDavUrl(server, server.startPath)
                if (url == null) "WebDAV requires a valid https:// URL" else null
            }
            CloudServerProtocol.FTP -> {
                if (host.contains("://")) "Enter host or IP without protocol prefix for FTP" else null
            }
        }
    }

    internal fun buildWebDavUrl(server: SavedCloudServer, path: String): String? {
        val raw = server.hostOrUrl.trim()
        if (raw.startsWith("http://", ignoreCase = true)) return null
        val withScheme = if (raw.startsWith("https://", ignoreCase = true)) raw else "https://$raw"
        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.host.isBlank()) return null

        val builder = parsed.newBuilder()
        // Respect custom port if user provided non-default port and URL had default 443
        if (server.port != 443 && parsed.port == 443 && !raw.contains(":${server.port}")) {
            builder.port(server.port)
        }
        val cleanPath = WiiFtpManager.normalizeDirPath(path)
        val basePath = parsed.encodedPath.trimEnd('/')
        val combinedPath = when {
            cleanPath == "/" -> if (basePath.isBlank()) "/" else "$basePath/"
            basePath.isNotBlank() && cleanPath.startsWith(basePath) -> cleanPath
            else -> "$basePath$cleanPath"
        }
        val normalizedFinal = if (combinedPath.endsWith("/")) combinedPath else "$combinedPath/"
        val encodedSegments = normalizedFinal
            .split('/')
            .filter { it.isNotEmpty() }
        builder.encodedPath("/")
        encodedSegments.forEach { seg ->
            val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
            builder.addPathSegment(decoded)
        }
        val result = builder.build().toString()
        return if (result.endsWith("/")) result else "$result/"
    }

    internal fun buildWebDavFileUrl(
        server: SavedCloudServer,
        folderPath: String,
        fileName: String
    ): String? {
        val safeName = WiiFtpManager.sanitizeRemoteFileName(fileName)
        if (!WiiFtpManager.isValidRemoteName(safeName)) return null
        val dirUrl = buildWebDavUrl(server, folderPath) ?: return null
        val parsed = dirUrl.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps) return null
        return parsed.newBuilder()
            .addPathSegment(safeName)
            .build()
            .toString()
    }

    // --- A) Android SAF Cloud Folder Browser & Streaming Copy ---

    suspend fun listSafFolder(
        context: Context,
        folderUri: Uri,
        onLog: (LogSeverity, String) -> Unit
    ): Result<List<RemoteBrowserFile>> = withContext(Dispatchers.IO) {
        try {
            val root = DocumentFile.fromTreeUri(context, folderUri)
                ?: DocumentFile.fromSingleUri(context, folderUri)
                ?: return@withContext Result.failure(IOException("Cloud folder is no longer accessible"))
            if (!root.canRead()) {
                return@withContext Result.failure(IOException("Permission missing for linked cloud folder"))
            }
            val children = root.listFiles()
            val mapped = children.mapNotNull { doc ->
                val name = doc.name?.trim().orEmpty()
                if (name.isBlank()) return@mapNotNull null
                val isDir = doc.isDirectory
                if (!isDir && !CloudSupportedExtensions.isBrowsableFile(name)) return@mapNotNull null
                RemoteBrowserFile(
                    id = doc.uri.toString(),
                    name = name,
                    fullPath = name,
                    isDirectory = isDir,
                    sizeBytes = doc.length().coerceAtLeast(0L),
                    sourceKind = RemoteSourceKind.SAF_CLOUD,
                    safUriString = doc.uri.toString()
                )
            }.sortedWith(compareBy<RemoteBrowserFile>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            onLog(LogSeverity.INFO, "Cloud SAF listed ${mapped.size} item(s) in '${root.name ?: "folder"}'")
            Result.success(mapped)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to read cloud folder"
            onLog(LogSeverity.ERROR, "Cloud SAF read failed: $msg")
            Result.failure(IOException(msg, e))
        }
    }

    suspend fun downloadSafFileToTemp(
        context: Context,
        file: RemoteBrowserFile,
        handle: DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val uriStr = file.safUriString ?: return@withContext Result.failure(IOException("Missing SAF URI"))
        val srcUri = Uri.parse(uriStr)
        val tempFile = createSafeTempFile(context, file.name)
        val startMs = System.currentTimeMillis()
        var downloaded = 0L

        onLog(
            LogSeverity.INFO,
            "Cloud SAF download started: ${file.name} (${if (file.sizeBytes > 0L) BinaryUtils.formatByteSize(file.sizeBytes) else "unknown size"})"
        )
        var input: java.io.InputStream? = null
        var output: FileOutputStream? = null
        try {
            input = context.contentResolver.openInputStream(srcUri)
                ?: throw IOException("Could not open cloud file stream")
            handle.activeStream.set(input)
            output = FileOutputStream(tempFile)

            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var lastEmit = startMs
            while (true) {
                if (handle.cancelRequested.get()) throw DownloadCancelledException()
                val read = input.read(buffer)
                if (read <= 0) break
                if (handle.cancelRequested.get()) throw DownloadCancelledException()
                output.write(buffer, 0, read)
                downloaded += read

                val now = System.currentTimeMillis()
                if (now - lastEmit >= PROGRESS_INTERVAL_MS || (file.sizeBytes > 0L && downloaded >= file.sizeBytes)) {
                    lastEmit = now
                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    onProgress(
                        CloudDownloadProgress(
                            fileName = file.name,
                            bytesDownloaded = downloaded,
                            totalBytes = file.sizeBytes,
                            bytesPerSecond = (downloaded / elapsedSec).toLong().coerceAtLeast(0L),
                            isCancelling = handle.cancelRequested.get()
                        )
                    )
                }
            }
            output.flush()
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgSpeed = (downloaded / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "Cloud SAF download finished: ${file.name} (${BinaryUtils.formatByteSize(downloaded)}, ${WiiFtpManager.formatSpeed(avgSpeed)})"
            )
            Result.success(tempFile)
        } catch (ce: CancellationException) {
            deleteTempFileQuietly(tempFile)
            throw ce
        } catch (e: Exception) {
            deleteTempFileQuietly(tempFile)
            if (handle.cancelRequested.get() || e is DownloadCancelledException) {
                onLog(LogSeverity.WARNING, "Cloud SAF download cancelled: ${file.name}")
                Result.failure(DownloadCancelledException())
            } else {
                val msg = e.message ?: "Cloud download failed"
                onLog(LogSeverity.ERROR, "Cloud SAF download failed (${file.name}): $msg")
                Result.failure(IOException(msg, e))
            }
        } finally {
            handle.activeStream.set(null)
            runCatching { input?.close() }
            runCatching { output?.close() }
        }
    }

    // --- B) WebDAV (HTTPS) Browser & Streaming Downloader ---

    suspend fun listServerDirectory(
        server: SavedCloudServer,
        path: String,
        onLog: (LogSeverity, String) -> Unit
    ): Result<List<RemoteBrowserFile>> = when (server.protocol) {
        CloudServerProtocol.WEBDAV_HTTPS -> listWebDavDirectory(server, path, onLog)
        CloudServerProtocol.FTP -> listFtpServerDirectory(server, path, onLog)
    }

    suspend fun downloadServerFileToTemp(
        context: Context,
        server: SavedCloudServer,
        file: RemoteBrowserFile,
        handle: DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<File> = when (server.protocol) {
        CloudServerProtocol.WEBDAV_HTTPS -> downloadWebDavFileToTemp(context, server, file, handle, onProgress, onLog)
        CloudServerProtocol.FTP -> downloadFtpServerFileToTemp(context, server, file, handle, onProgress, onLog)
    }

    private suspend fun listWebDavDirectory(
        server: SavedCloudServer,
        path: String,
        onLog: (LogSeverity, String) -> Unit
    ): Result<List<RemoteBrowserFile>> = withContext(Dispatchers.IO) {
        val dirUrl = buildWebDavUrl(server, path)
            ?: return@withContext Result.failure(IOException("Invalid HTTPS WebDAV URL"))
        onLog(LogSeverity.INFO, "WebDAV PROPFIND ${server.name}: $path")
        try {
            val reqBuilder = Request.Builder()
                .url(dirUrl)
                .method("PROPFIND", PROPFIND_BODY)
                .header("Depth", "1")
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
            if (server.username.isNotBlank() || server.password.isNotEmpty()) {
                reqBuilder.header("Authorization", Credentials.basic(server.username.trim(), server.password))
            }
            webDavClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 207) {
                    val err = when (resp.code) {
                        401, 403 -> "Authentication failed (HTTP ${resp.code})"
                        404 -> "Folder not found (HTTP 404)"
                        else -> "WebDAV HTTP ${resp.code}"
                    }
                    onLog(LogSeverity.ERROR, "WebDAV error (${server.name}): $err")
                    return@withContext Result.failure(IOException(err))
                }
                val xml = resp.body?.string().orEmpty()
                val entries = parseWebDavPropfindXml(xml, dirUrl)
                onLog(LogSeverity.SUCCESS, "WebDAV listed ${entries.size} item(s) in $path")
                Result.success(entries)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safe = WiiFtpManager.sanitizeLogText(e.message, server.password)
            onLog(LogSeverity.ERROR, "WebDAV connect error (${server.name}): $safe")
            Result.failure(IOException(safe.ifBlank { "WebDAV connection failed" }, e))
        }
    }

    /**
     * Parses WebDAV `PROPFIND` (207 Multi-Status) XML safely using Android's [XmlPullParser]
     * (no external entity resolution). Pure helper testable in JVM unit tests.
     */
    internal fun parseWebDavPropfindXml(
        xmlText: String,
        requestDirUrl: String
    ): List<RemoteBrowserFile> {
        val baseParsed = requestDirUrl.toHttpUrlOrNull() ?: return emptyList()
        val requestPathNorm = baseParsed.encodedPath.trimEnd('/').ifEmpty { "/" }
        val origin = "https://${baseParsed.host}" + if (baseParsed.port != 443) ":${baseParsed.port}" else ""

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(StringReader(xmlText))

        val results = ArrayList<RemoteBrowserFile>()
        var inResponse = false
        var currentHref = ""
        var currentSize = 0L
        var currentIsCollection = false
        var currentTag: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.lowercase(Locale.US).orEmpty()
                    when (local) {
                        "response" -> {
                            inResponse = true
                            currentHref = ""
                            currentSize = 0L
                            currentIsCollection = false
                        }
                        "collection" -> if (inResponse) currentIsCollection = true
                        "href", "getcontentlength" -> if (inResponse) currentTag = local
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inResponse && currentTag != null) {
                        val txt = parser.text.orEmpty().trim()
                        if (txt.isNotEmpty()) {
                            when (currentTag) {
                                "href" -> currentHref += txt
                                "getcontentlength" -> currentSize = txt.toLongOrNull()?.coerceAtLeast(0L) ?: currentSize
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.lowercase(Locale.US).orEmpty()
                    if (local == currentTag) currentTag = null
                    if (local == "response" && inResponse) {
                        inResponse = false
                        val rawHref = currentHref.trim()
                        if (rawHref.isNotEmpty()) {
                            val resolvedUrl = when {
                                rawHref.startsWith("https://", ignoreCase = true) -> rawHref
                                rawHref.startsWith("/") -> "$origin$rawHref"
                                else -> null
                            }
                            val hrefUrl = resolvedUrl?.toHttpUrlOrNull()
                            if (hrefUrl != null && hrefUrl.isHttps) {
                                val entryPathNorm = hrefUrl.encodedPath.trimEnd('/').ifEmpty { "/" }
                                // Skip self-directory entry
                                if (!entryPathNorm.equals(requestPathNorm, ignoreCase = true)) {
                                    val isDir = currentIsCollection || rawHref.endsWith("/")
                                    val rawLastSeg = entryPathNorm.substringAfterLast('/')
                                    val decodedName = runCatching {
                                        URLDecoder.decode(rawLastSeg, "UTF-8")
                                    }.getOrDefault(rawLastSeg)
                                    if (WiiFtpManager.isValidRemoteName(decodedName) &&
                                        (isDir || CloudSupportedExtensions.isBrowsableFile(decodedName))
                                    ) {
                                        val decodedPath = runCatching {
                                            URLDecoder.decode(entryPathNorm, "UTF-8")
                                        }.getOrDefault(entryPathNorm)
                                        results.add(
                                            RemoteBrowserFile(
                                                id = resolvedUrl,
                                                name = decodedName,
                                                fullPath = WiiFtpManager.normalizeDirPath(decodedPath),
                                                isDirectory = isDir,
                                                sizeBytes = if (isDir) 0L else currentSize,
                                                sourceKind = RemoteSourceKind.WEBDAV_HTTPS,
                                                downloadUrl = resolvedUrl
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return results.sortedWith(compareBy<RemoteBrowserFile>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
    }

    private suspend fun downloadWebDavFileToTemp(
        context: Context,
        server: SavedCloudServer,
        file: RemoteBrowserFile,
        handle: DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val url = file.downloadUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: return@withContext Result.failure(IOException("Missing HTTPS download URL"))
        val tempFile = createSafeTempFile(context, file.name)
        val startMs = System.currentTimeMillis()
        var downloaded = 0L

        onLog(
            LogSeverity.INFO,
            "WebDAV download started (${server.name}): ${file.name} (${if (file.sizeBytes > 0L) BinaryUtils.formatByteSize(file.sizeBytes) else "unknown size"})"
        )
        var output: FileOutputStream? = null
        try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
            if (server.username.isNotBlank() || server.password.isNotEmpty()) {
                reqBuilder.header("Authorization", Credentials.basic(server.username.trim(), server.password))
            }
            val call = webDavClient.newCall(reqBuilder.build())
            handle.activeCall.set(call)
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("WebDAV HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty WebDAV response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: file.sizeBytes
                val input = body.byteStream()
                handle.activeStream.set(input)
                output = FileOutputStream(tempFile)

                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var lastEmit = startMs
                while (true) {
                    if (handle.cancelRequested.get()) throw DownloadCancelledException()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    if (handle.cancelRequested.get()) throw DownloadCancelledException()
                    output.write(buffer, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= PROGRESS_INTERVAL_MS || (totalBytes > 0L && downloaded >= totalBytes)) {
                        lastEmit = now
                        val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                        onProgress(
                            CloudDownloadProgress(
                                fileName = file.name,
                                bytesDownloaded = downloaded,
                                totalBytes = totalBytes,
                                bytesPerSecond = (downloaded / elapsedSec).toLong().coerceAtLeast(0L),
                                isCancelling = handle.cancelRequested.get()
                            )
                        )
                    }
                }
                output.flush()
            }
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgSpeed = (downloaded / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "WebDAV download finished (${server.name}): ${file.name} (${BinaryUtils.formatByteSize(downloaded)}, ${WiiFtpManager.formatSpeed(avgSpeed)})"
            )
            Result.success(tempFile)
        } catch (ce: CancellationException) {
            deleteTempFileQuietly(tempFile)
            throw ce
        } catch (e: Exception) {
            deleteTempFileQuietly(tempFile)
            if (handle.cancelRequested.get() || e is DownloadCancelledException) {
                onLog(LogSeverity.WARNING, "WebDAV download cancelled: ${file.name}")
                Result.failure(DownloadCancelledException())
            } else {
                val safe = WiiFtpManager.sanitizeLogText(e.message, server.password)
                onLog(LogSeverity.ERROR, "WebDAV download failed (${file.name}): $safe")
                Result.failure(IOException(safe.ifBlank { "WebDAV download failed" }, e))
            }
        } finally {
            handle.activeCall.set(null)
            handle.activeStream.set(null)
            runCatching { output?.close() }
        }
    }

    // --- C) FTP Server Browser & Streaming Downloader ---

    private suspend fun listFtpServerDirectory(
        server: SavedCloudServer,
        path: String,
        onLog: (LogSeverity, String) -> Unit
    ): Result<List<RemoteBrowserFile>> = withContext(Dispatchers.IO) {
        val cleanHost = server.hostOrUrl.trim()
        val normalizedPath = WiiFtpManager.normalizeDirPath(path)
        onLog(LogSeverity.INFO, "NAS FTP listing ${server.name} ($cleanHost:${server.port}$normalizedPath)")
        var client: FTPClient? = null
        try {
            client = openConnectedFtp(server)
            if (!client.changeWorkingDirectory(normalizedPath)) {
                throw IOException("Folder not found (FTP ${client.replyCode})")
            }
            if (server.passiveMode) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
            val files = client.listFiles() ?: emptyArray()
            val entries = files.mapNotNull { f ->
                val name = f?.name?.trim().orEmpty()
                if (!WiiFtpManager.isValidRemoteName(name)) return@mapNotNull null
                val isDir = f.isDirectory
                if (!isDir && !CloudSupportedExtensions.isBrowsableFile(name)) return@mapNotNull null
                val full = WiiFtpManager.joinRemotePath(normalizedPath, name)
                RemoteBrowserFile(
                    id = "ftp_${server.id}_$full",
                    name = name,
                    fullPath = full,
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else f.size.coerceAtLeast(0L),
                    sourceKind = RemoteSourceKind.FTP
                )
            }.sortedWith(compareBy<RemoteBrowserFile>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            onLog(LogSeverity.SUCCESS, "NAS FTP listed ${entries.size} item(s) in $normalizedPath")
            Result.success(entries)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safe = WiiFtpManager.sanitizeLogText(e.message, server.password)
            onLog(LogSeverity.ERROR, "NAS FTP error (${server.name}): $safe")
            Result.failure(IOException(safe.ifBlank { "FTP connection failed" }, e))
        } finally {
            closeFtpSafely(client)
        }
    }

    private suspend fun downloadFtpServerFileToTemp(
        context: Context,
        server: SavedCloudServer,
        file: RemoteBrowserFile,
        handle: DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val tempFile = createSafeTempFile(context, file.name)
        val startMs = System.currentTimeMillis()
        var downloaded = 0L
        var client: FTPClient? = null
        var remoteIn: java.io.InputStream? = null
        var output: FileOutputStream? = null

        onLog(
            LogSeverity.INFO,
            "NAS FTP download started (${server.name}): ${file.fullPath} (${if (file.sizeBytes > 0L) BinaryUtils.formatByteSize(file.sizeBytes) else "unknown size"})"
        )
        try {
            client = openConnectedFtp(server)
            val parentDir = WiiFtpManager.parentRemotePath(file.fullPath)
            if (!client.changeWorkingDirectory(parentDir)) {
                throw IOException("Cannot open $parentDir (FTP ${client.replyCode})")
            }
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (server.passiveMode) client.enterLocalPassiveMode() else client.enterLocalActiveMode()

            remoteIn = client.retrieveFileStream(file.name)
                ?: throw IOException("Server refused download (FTP ${client.replyCode})")
            handle.activeStream.set(remoteIn)
            output = FileOutputStream(tempFile)

            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var lastEmit = startMs
            while (true) {
                if (handle.cancelRequested.get()) throw DownloadCancelledException()
                val read = remoteIn.read(buffer)
                if (read <= 0) break
                if (handle.cancelRequested.get()) throw DownloadCancelledException()
                output.write(buffer, 0, read)
                downloaded += read

                val now = System.currentTimeMillis()
                if (now - lastEmit >= PROGRESS_INTERVAL_MS || (file.sizeBytes > 0L && downloaded >= file.sizeBytes)) {
                    lastEmit = now
                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    onProgress(
                        CloudDownloadProgress(
                            fileName = file.name,
                            bytesDownloaded = downloaded,
                            totalBytes = file.sizeBytes,
                            bytesPerSecond = (downloaded / elapsedSec).toLong().coerceAtLeast(0L),
                            isCancelling = handle.cancelRequested.get()
                        )
                    )
                }
            }
            output.flush()
            remoteIn.close()
            handle.activeStream.set(null)
            remoteIn = null

            if (!client.completePendingCommand()) {
                throw IOException("FTP server did not confirm download (FTP ${client.replyCode})")
            }

            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgSpeed = (downloaded / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "NAS FTP download finished (${server.name}): ${file.name} (${BinaryUtils.formatByteSize(downloaded)}, ${WiiFtpManager.formatSpeed(avgSpeed)})"
            )
            Result.success(tempFile)
        } catch (ce: CancellationException) {
            deleteTempFileQuietly(tempFile)
            throw ce
        } catch (e: Exception) {
            deleteTempFileQuietly(tempFile)
            if (handle.cancelRequested.get() || e is DownloadCancelledException) {
                runCatching { client?.abort() }
                onLog(LogSeverity.WARNING, "NAS FTP download cancelled: ${file.name}")
                Result.failure(DownloadCancelledException())
            } else {
                val safe = WiiFtpManager.sanitizeLogText(e.message, server.password)
                onLog(LogSeverity.ERROR, "NAS FTP download failed (${file.name}): $safe")
                Result.failure(IOException(safe.ifBlank { "FTP download failed" }, e))
            }
        } finally {
            handle.activeStream.set(null)
            runCatching { remoteIn?.close() }
            runCatching { output?.close() }
            closeFtpSafely(client)
        }
    }

    internal fun openConnectedFtp(server: SavedCloudServer): FTPClient {
        val client = FTPClient().apply {
            controlEncoding = "UTF-8"
            connectTimeout = WiiFtpManager.CONNECT_TIMEOUT_MS
            defaultTimeout = WiiFtpManager.DEFAULT_TIMEOUT_MS
        }
        client.connect(server.hostOrUrl.trim(), server.port)
        client.soTimeout = WiiFtpManager.SOCKET_TIMEOUT_MS
        @Suppress("DEPRECATION")
        client.setDataTimeout(WiiFtpManager.DATA_TIMEOUT_MS)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) {
            val code = client.replyCode
            closeFtpSafely(client)
            throw IOException("Connection refused (FTP $code)")
        }
        val user = server.effectiveUsername
        val pass = if (server.username.isBlank() && server.password.isEmpty()) "anonymous@" else server.password
        if (!client.login(user, pass)) {
            val code = client.replyCode
            closeFtpSafely(client)
            throw IOException("Login failed (FTP $code)")
        }
        runCatching { client.sendCommand("OPTS", "UTF8 ON") }
        client.setFileType(FTP.BINARY_FILE_TYPE)
        if (server.passiveMode) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
        return client
    }

    internal fun closeFtpSafely(client: FTPClient?) {
        if (client == null) return
        try {
            if (client.isConnected) runCatching { client.logout() }
        } finally {
            runCatching { if (client.isConnected) client.disconnect() }
        }
    }
}
