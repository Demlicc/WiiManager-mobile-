package com.example.cloud

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.ftp.WiiFtpManager
import com.example.io.BinaryUtils
import com.example.io.HomebrewMultiSourceClient
import com.example.model.LogSeverity
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient

/**
 * Streaming upload engine for Game Saves and Game Backups to:
 * - Cloud folders via Android SAF (`DocumentFile` + 64 KiB stream copy)
 * - WebDAV (HTTPS-only streaming HTTP `PUT` with automatic `MKCOL` folder creation)
 * - Home NAS FTP servers (Binary Mode + `PASV`/Active 64 KiB stream upload)
 *
 * Also packages picked local Save folders into a temporary ZIP backup inside
 * `cacheDir/wmm_cloud_tmp/` using a 64 KiB buffer (never loads whole files into RAM).
 */
object CloudNasUploadClient {

    private const val PROGRESS_INTERVAL_MS = 120L
    private const val MAX_SAVE_ZIP_FILES = 2000
    private val OCTET_STREAM_MEDIA_TYPE: MediaType = "application/octet-stream".toMediaType()

    /**
     * Normalizes a user-edited target folder path (e.g. `/WiiSaves/` or `WiiGames`).
     * Strips `..` segments and control characters to keep remote paths clean and safe.
     */
    internal fun sanitizeTargetFolderPath(rawPath: String, fallback: String): String {
        val segments = rawPath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." && WiiFtpManager.isValidRemoteName(it) }
        if (segments.isEmpty()) {
            return if (fallback == "/") "/" else WiiFtpManager.normalizeDirPath(fallback)
        }
        return "/" + segments.joinToString("/")
    }

    /**
     * Computes clean relative folder segments for creating nested directories under a SAF root
     * or WebDAV/FTP server path.
     */
    internal fun folderSegments(targetFolderPath: String): List<String> =
        sanitizeTargetFolderPath(targetFolderPath, "/")
            .split('/')
            .filter { it.isNotEmpty() }

    /**
     * Streams a picked local Android SAF Save folder into a `.zip` archive inside
     * `cacheDir/wmm_cloud_tmp/` so an entire Wii/GameCube save folder can be backed up in one upload.
     * Caller MUST clean up the returned [CloudUploadSource.LocalTempFile.file] via
     * [CloudNasClient.deleteTempFileQuietly] in a `finally` block.
     */
    suspend fun packageSafFolderToTempZip(
        context: Context,
        folderTreeUri: Uri,
        handle: CloudNasClient.DownloadHandle,
        onLog: (LogSeverity, String) -> Unit
    ): Result<CloudUploadSource.LocalTempFile> = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, folderTreeUri)
            ?: return@withContext Result.failure(IOException("Selected save folder is not readable"))
        if (!rootDoc.canRead()) {
            return@withContext Result.failure(IOException("Missing read permission for selected save folder"))
        }

        val folderLabel = WiiFtpManager.sanitizeRemoteFileName(
            rootDoc.name?.takeIf { it.isNotBlank() } ?: "wii_save"
        ).trimEnd('.')
        val zipName = "${folderLabel.ifBlank { "wii_save" }}_save.zip"

        // Estimate folder byte size for StatFs pre-check
        var estimatedBytes = 0L
        val filesToZip = ArrayList<Pair<String, DocumentFile>>()
        fun collect(doc: DocumentFile, prefix: String) {
            if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
            val children = doc.listFiles()
            for (child in children) {
                if (filesToZip.size >= MAX_SAVE_ZIP_FILES) break
                val name = child.name?.trim().orEmpty()
                if (name.isBlank() || name == "." || name == "..") continue
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (child.isDirectory) {
                    collect(child, rel)
                } else if (child.isFile) {
                    filesToZip.add(rel to child)
                    estimatedBytes += child.length().coerceAtLeast(0L)
                }
            }
        }

        var tempZip: File? = null
        var fos: FileOutputStream? = null
        var zos: ZipOutputStream? = null
        try {
            collect(rootDoc, "")
            if (filesToZip.isEmpty()) {
                return@withContext Result.failure(IOException("Selected save folder is empty"))
            }
            when (val space = CloudNasClient.checkCacheSpace(context, estimatedBytes)) {
                is CloudStorageCheckResult.InsufficientSpace -> {
                    return@withContext Result.failure(
                        IOException(
                            "Insufficient cache space for save archive (need ${BinaryUtils.formatByteSize(space.requiredBytes)}, free ${BinaryUtils.formatByteSize(space.availableBytes)})"
                        )
                    )
                }
                is CloudStorageCheckResult.EnoughSpace -> Unit
            }

            tempZip = CloudNasClient.createSafeTempFile(context, zipName)
            fos = FileOutputStream(tempZip)
            zos = ZipOutputStream(BufferedOutputStream(fos, CloudNasClient.STREAM_BUFFER_BYTES))
            val buffer = ByteArray(CloudNasClient.STREAM_BUFFER_BYTES)

            for ((entryPath, doc) in filesToZip) {
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                val safeEntryPath = entryPath.replace('\\', '/').trimStart('/')
                zos.putNextEntry(ZipEntry(safeEntryPath))
                context.contentResolver.openInputStream(doc.uri)?.use { input ->
                    handle.activeStream.set(input)
                    while (true) {
                        if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                    handle.activeStream.set(null)
                }
                zos.closeEntry()
            }
            zos.flush()
            zos.close()
            zos = null
            fos = null

            val finalSize = tempZip.length().coerceAtLeast(0L)
            onLog(
                LogSeverity.INFO,
                "Packaged save folder '$folderLabel' (${filesToZip.size} files, ${BinaryUtils.formatByteSize(finalSize)})"
            )
            Result.success(
                CloudUploadSource.LocalTempFile(
                    file = tempZip,
                    fileName = zipName,
                    sizeBytes = finalSize,
                    bundledFileCount = filesToZip.size
                )
            )
        } catch (ce: CancellationException) {
            CloudNasClient.deleteTempFileQuietly(tempZip)
            throw ce
        } catch (e: Exception) {
            CloudNasClient.deleteTempFileQuietly(tempZip)
            val msg = e.message ?: "Failed to package save folder"
            onLog(LogSeverity.ERROR, "Save folder packaging failed: $msg")
            Result.failure(if (e is CloudNasClient.DownloadCancelledException) e else IOException(msg, e))
        } finally {
            handle.activeStream.set(null)
            runCatching { zos?.close() }
            runCatching { fos?.close() }
        }
    }

    // --- A) Android SAF Cloud Folder Streaming Upload (64 KiB buffer) ---

    suspend fun uploadToSafFolder(
        context: Context,
        baseFolderUri: Uri,
        targetFolderPath: String,
        source: CloudUploadSource,
        handle: CloudNasClient.DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val safeName = WiiFtpManager.sanitizeRemoteFileName(source.fileName)
        val segments = folderSegments(targetFolderPath)
        val displayTarget = if (segments.isEmpty()) "/$safeName" else "/${segments.joinToString("/")}/$safeName"
        val startMs = System.currentTimeMillis()
        var uploaded = 0L

        onLog(
            LogSeverity.INFO,
            "Cloud SAF upload started: $displayTarget (${if (source.sizeBytes > 0L) BinaryUtils.formatByteSize(source.sizeBytes) else "unknown size"})"
        )

        var input: InputStream? = null
        var output: OutputStream? = null
        var createdDoc: DocumentFile? = null
        try {
            var dirDoc = DocumentFile.fromTreeUri(context, baseFolderUri)
                ?: throw IOException("Linked cloud folder is no longer accessible")
            if (!dirDoc.canWrite()) {
                throw IOException("Cloud folder is read-only. Re-link the folder with write permission in your Cloud app.")
            }

            // Navigate or create target subfolder(s) like WiiSaves / WiiGames
            for (seg in segments) {
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                val existing = dirDoc.findFile(seg)
                dirDoc = when {
                    existing != null && existing.isDirectory -> existing
                    existing == null -> dirDoc.createDirectory(seg)
                        ?: throw IOException("Cloud provider refused creating folder '$seg'")
                    else -> throw IOException("A file named '$seg' blocks creating folder '$seg'")
                }
            }

            // Replace existing file of same name if present
            dirDoc.findFile(safeName)?.takeIf { it.isFile }?.let { existingFile ->
                runCatching { existingFile.delete() }
            }

            createdDoc = dirDoc.createFile("application/octet-stream", safeName)
                ?: throw IOException("Cloud provider refused creating '$safeName'")

            input = openSourceStream(context, source)
            output = context.contentResolver.openOutputStream(createdDoc.uri, "w")
                ?: throw IOException("Could not open cloud upload stream")
            handle.activeStream.set(output)

            val buffer = ByteArray(CloudNasClient.STREAM_BUFFER_BYTES)
            var lastEmit = startMs
            while (true) {
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                val read = input.read(buffer)
                if (read <= 0) break
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                output.write(buffer, 0, read)
                uploaded += read

                val now = System.currentTimeMillis()
                if (now - lastEmit >= PROGRESS_INTERVAL_MS || (source.sizeBytes > 0L && uploaded >= source.sizeBytes)) {
                    lastEmit = now
                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    onProgress(
                        CloudDownloadProgress(
                            fileName = safeName,
                            bytesDownloaded = uploaded,
                            totalBytes = source.sizeBytes,
                            bytesPerSecond = (uploaded / elapsedSec).toLong().coerceAtLeast(0L),
                            isCancelling = handle.cancelRequested.get(),
                            direction = CloudTransferDirection.UPLOAD
                        )
                    )
                }
            }
            output.flush()
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgBps = (uploaded / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "Cloud SAF upload finished: $displayTarget (${BinaryUtils.formatByteSize(uploaded)}, ${WiiFtpManager.formatSpeed(avgBps)})"
            )
            Result.success(uploaded)
        } catch (ce: CancellationException) {
            runCatching { createdDoc?.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { createdDoc?.delete() }
            if (handle.cancelRequested.get() || e is CloudNasClient.DownloadCancelledException) {
                onLog(LogSeverity.WARNING, "Cloud SAF upload cancelled: $displayTarget")
                Result.failure(CloudNasClient.DownloadCancelledException())
            } else {
                val msg = e.message ?: "Cloud SAF upload failed"
                onLog(LogSeverity.ERROR, "Cloud SAF upload failed ($displayTarget): $msg")
                Result.failure(IOException(msg, e))
            }
        } finally {
            handle.activeStream.set(null)
            runCatching { input?.close() }
            runCatching { output?.close() }
        }
    }

    // --- B) Server Upload Dispatcher (WebDAV HTTPS & NAS FTP) ---

    suspend fun uploadToServer(
        context: Context,
        server: SavedCloudServer,
        targetFolderPath: String,
        source: CloudUploadSource,
        handle: CloudNasClient.DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<Long> = when (server.protocol) {
        CloudServerProtocol.WEBDAV_HTTPS -> uploadToWebDav(
            context = context,
            server = server,
            targetFolderPath = targetFolderPath,
            source = source,
            handle = handle,
            onProgress = onProgress,
            onLog = onLog
        )
        CloudServerProtocol.FTP -> uploadToFtpServer(
            context = context,
            server = server,
            targetFolderPath = targetFolderPath,
            source = source,
            handle = handle,
            onProgress = onProgress,
            onLog = onLog
        )
    }

    // --- B1) WebDAV (HTTPS) Streaming HTTP PUT Upload ---

    private suspend fun uploadToWebDav(
        context: Context,
        server: SavedCloudServer,
        targetFolderPath: String,
        source: CloudUploadSource,
        handle: CloudNasClient.DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val normalizedFolder = sanitizeTargetFolderPath(targetFolderPath, server.startPath)
        val safeName = WiiFtpManager.sanitizeRemoteFileName(source.fileName)
        val fileUrl = CloudNasClient.buildWebDavFileUrl(server, normalizedFolder, safeName)
            ?: return@withContext Result.failure(IOException("Invalid HTTPS WebDAV upload URL"))

        val startMs = System.currentTimeMillis()
        var uploaded = 0L
        onLog(
            LogSeverity.INFO,
            "WebDAV PUT upload started (${server.name}): $normalizedFolder/$safeName (${if (source.sizeBytes > 0L) BinaryUtils.formatByteSize(source.sizeBytes) else "unknown size"})"
        )

        try {
            // Ensure remote folder chain exists via WebDAV MKCOL (best-effort; ignores already-existing dirs)
            ensureWebDavFolders(server, normalizedFolder, handle)

            val streamingBody = createStreamingUploadBody(
                openInput = { openSourceStream(context, source) },
                fileName = safeName,
                totalBytes = source.sizeBytes,
                handle = handle,
                onBytesWritten = { written, bps ->
                    uploaded = written
                    onProgress(
                        CloudDownloadProgress(
                            fileName = safeName,
                            bytesDownloaded = written,
                            totalBytes = source.sizeBytes,
                            bytesPerSecond = bps,
                            isCancelling = handle.cancelRequested.get(),
                            direction = CloudTransferDirection.UPLOAD
                        )
                    )
                }
            )

            val reqBuilder = Request.Builder()
                .url(fileUrl)
                .put(streamingBody)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
            if (server.username.isNotBlank() || server.password.isNotEmpty()) {
                reqBuilder.header("Authorization", Credentials.basic(server.username.trim(), server.password))
            }

            val call = CloudNasClient.webDavClient.newCall(reqBuilder.build())
            handle.activeCall.set(call)
            call.execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 201 && resp.code != 204) {
                    val err = when (resp.code) {
                        401, 403 -> "Authentication or write permission denied (HTTP ${resp.code})"
                        409 -> "Target folder does not exist on server (HTTP 409)"
                        507 -> "Insufficient storage on WebDAV server (HTTP 507)"
                        else -> "WebDAV PUT failed (HTTP ${resp.code})"
                    }
                    throw IOException(err)
                }
            }

            val finalBytes = if (uploaded > 0L) uploaded else source.sizeBytes
            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgBps = (finalBytes / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "WebDAV PUT upload finished (${server.name}): $normalizedFolder/$safeName (${BinaryUtils.formatByteSize(finalBytes)}, ${WiiFtpManager.formatSpeed(avgBps)})"
            )
            Result.success(finalBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (handle.cancelRequested.get() || e is CloudNasClient.DownloadCancelledException) {
                onLog(LogSeverity.WARNING, "WebDAV upload cancelled (${server.name}): $safeName")
                Result.failure(CloudNasClient.DownloadCancelledException())
            } else {
                val safeMsg = WiiFtpManager.sanitizeLogText(e.message, server.password)
                onLog(LogSeverity.ERROR, "WebDAV upload failed (${server.name}, $safeName): $safeMsg")
                Result.failure(IOException(safeMsg.ifBlank { "WebDAV upload failed" }, e))
            }
        } finally {
            handle.activeCall.set(null)
            handle.activeStream.set(null)
        }
    }

    private fun ensureWebDavFolders(
        server: SavedCloudServer,
        normalizedFolder: String,
        handle: CloudNasClient.DownloadHandle
    ) {
        val segments = folderSegments(normalizedFolder)
        if (segments.isEmpty()) return
        val builtPath = StringBuilder()
        for (seg in segments) {
            if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
            builtPath.append('/').append(seg)
            val dirUrl = CloudNasClient.buildWebDavUrl(server, builtPath.toString()) ?: continue
            val reqBuilder = Request.Builder()
                .url(dirUrl)
                .method("MKCOL", null)
                .header("User-Agent", HomebrewMultiSourceClient.USER_AGENT)
            if (server.username.isNotBlank() || server.password.isNotEmpty()) {
                reqBuilder.header("Authorization", Credentials.basic(server.username.trim(), server.password))
            }
            val call = CloudNasClient.webDavClient.newCall(reqBuilder.build())
            handle.activeCall.set(call)
            runCatching {
                call.execute().use { /* 201 Created, 405 Already Exists, or server-managed parent */ }
            }
            handle.activeCall.set(null)
        }
    }

    /**
     * OkHttp streaming [RequestBody] that reads from [openInput] in 64 KiB chunks directly
     * onto the HTTP socket without buffering the file in RAM. Pure helper testable in JVM tests.
     */
    internal fun createStreamingUploadBody(
        openInput: () -> InputStream,
        fileName: String,
        totalBytes: Long,
        handle: CloudNasClient.DownloadHandle,
        onBytesWritten: (writtenBytes: Long, bytesPerSecond: Long) -> Unit
    ): RequestBody = object : RequestBody() {
        override fun contentType(): MediaType = OCTET_STREAM_MEDIA_TYPE

        override fun contentLength(): Long = if (totalBytes > 0L) totalBytes else -1L

        override fun isOneShot(): Boolean = true

        override fun writeTo(sink: BufferedSink) {
            val startMs = System.currentTimeMillis()
            var written = 0L
            var lastEmit = startMs
            var input: InputStream? = null
            try {
                input = openInput()
                handle.activeStream.set(input)
                val buffer = ByteArray(CloudNasClient.STREAM_BUFFER_BYTES)
                while (true) {
                    if (handle.cancelRequested.get()) {
                        throw CloudNasClient.DownloadCancelledException()
                    }
                    val read = input.read(buffer)
                    if (read <= 0) break
                    if (handle.cancelRequested.get()) {
                        throw CloudNasClient.DownloadCancelledException()
                    }
                    sink.write(buffer, 0, read)
                    written += read
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= PROGRESS_INTERVAL_MS || (totalBytes > 0L && written >= totalBytes)) {
                        lastEmit = now
                        val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                        val bps = (written / elapsedSec).toLong().coerceAtLeast(0L)
                        onBytesWritten(written, bps)
                    }
                }
                sink.flush()
                val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                onBytesWritten(written, (written / elapsedSec).toLong().coerceAtLeast(0L))
            } finally {
                handle.activeStream.set(null)
                runCatching { input?.close() }
            }
        }
    }

    // --- B2) Home NAS FTP Streaming Upload (Binary Mode + PASV/Active) ---

    private suspend fun uploadToFtpServer(
        context: Context,
        server: SavedCloudServer,
        targetFolderPath: String,
        source: CloudUploadSource,
        handle: CloudNasClient.DownloadHandle,
        onProgress: (CloudDownloadProgress) -> Unit,
        onLog: (LogSeverity, String) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val normalizedFolder = sanitizeTargetFolderPath(targetFolderPath, server.startPath)
        val safeName = WiiFtpManager.sanitizeRemoteFileName(source.fileName)
        val remoteFullPath = WiiFtpManager.joinRemotePath(normalizedFolder, safeName)
        val startMs = System.currentTimeMillis()
        var uploaded = 0L
        var client: FTPClient? = null
        var input: InputStream? = null
        var remoteOut: OutputStream? = null

        onLog(
            LogSeverity.INFO,
            "NAS FTP upload started (${server.name}): $remoteFullPath (${if (source.sizeBytes > 0L) BinaryUtils.formatByteSize(source.sizeBytes) else "unknown size"})"
        )
        try {
            client = CloudNasClient.openConnectedFtp(server)
            ensureFtpDirectoryPath(client, normalizedFolder)
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (server.passiveMode) client.enterLocalPassiveMode() else client.enterLocalActiveMode()

            input = openSourceStream(context, source)
            remoteOut = client.storeFileStream(safeName)
                ?: throw IOException("FTP server refused upload (FTP ${client.replyCode})")
            handle.activeStream.set(remoteOut)

            val buffer = ByteArray(CloudNasClient.STREAM_BUFFER_BYTES)
            var lastEmit = startMs
            while (true) {
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                val read = input.read(buffer)
                if (read <= 0) break
                if (handle.cancelRequested.get()) throw CloudNasClient.DownloadCancelledException()
                remoteOut.write(buffer, 0, read)
                uploaded += read

                val now = System.currentTimeMillis()
                if (now - lastEmit >= PROGRESS_INTERVAL_MS || (source.sizeBytes > 0L && uploaded >= source.sizeBytes)) {
                    lastEmit = now
                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    onProgress(
                        CloudDownloadProgress(
                            fileName = safeName,
                            bytesDownloaded = uploaded,
                            totalBytes = source.sizeBytes,
                            bytesPerSecond = (uploaded / elapsedSec).toLong().coerceAtLeast(0L),
                            isCancelling = handle.cancelRequested.get(),
                            direction = CloudTransferDirection.UPLOAD
                        )
                    )
                }
            }
            remoteOut.flush()
            remoteOut.close()
            handle.activeStream.set(null)
            remoteOut = null

            if (!client.completePendingCommand()) {
                throw IOException("FTP server did not confirm upload (FTP ${client.replyCode})")
            }

            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            val avgBps = (uploaded / elapsedSec).toLong().coerceAtLeast(0L)
            onLog(
                LogSeverity.SUCCESS,
                "NAS FTP upload finished (${server.name}): $remoteFullPath (${BinaryUtils.formatByteSize(uploaded)}, ${WiiFtpManager.formatSpeed(avgBps)})"
            )
            Result.success(uploaded)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (handle.cancelRequested.get() || e is CloudNasClient.DownloadCancelledException) {
                runCatching { client?.abort() }
                onLog(LogSeverity.WARNING, "NAS FTP upload cancelled (${server.name}): $safeName")
                Result.failure(CloudNasClient.DownloadCancelledException())
            } else {
                val safeMsg = WiiFtpManager.sanitizeLogText(e.message, server.password)
                onLog(LogSeverity.ERROR, "NAS FTP upload failed (${server.name}, $safeName): $safeMsg")
                Result.failure(IOException(safeMsg.ifBlank { "FTP upload failed" }, e))
            }
        } finally {
            handle.activeStream.set(null)
            runCatching { input?.close() }
            runCatching { remoteOut?.close() }
            CloudNasClient.closeFtpSafely(client)
        }
    }

    private fun ensureFtpDirectoryPath(client: FTPClient, normalizedDir: String) {
        if (client.changeWorkingDirectory(normalizedDir)) return
        if (!client.changeWorkingDirectory("/")) {
            throw IOException("Cannot access FTP root (FTP ${client.replyCode})")
        }
        for (segment in folderSegments(normalizedDir)) {
            if (!client.changeWorkingDirectory(segment)) {
                client.makeDirectory(segment)
                if (!client.changeWorkingDirectory(segment)) {
                    throw IOException("Cannot create or enter FTP folder '$segment' (FTP ${client.replyCode})")
                }
            }
        }
    }

    private fun openSourceStream(context: Context, source: CloudUploadSource): InputStream = when (source) {
        is CloudUploadSource.SafDocument -> {
            context.contentResolver.openInputStream(Uri.parse(source.uriString))
                ?: throw IOException("Could not open selected file")
        }
        is CloudUploadSource.LocalTempFile -> FileInputStream(source.file)
    }
}
