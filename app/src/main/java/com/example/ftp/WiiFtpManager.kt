package com.example.ftp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.io.BinaryUtils
import com.example.model.LogSeverity
import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply

/**
 * Real Apache Commons Net FTP client manager for Wii (WiiXplorer / ftpii) & NAS transfers.
 *
 * - Runs all socket & SAF stream I/O on [Dispatchers.IO].
 * - Uses Binary Mode ([FTP.BINARY_FILE_TYPE]), best-effort UTF-8, and short timeouts (8-10s).
 * - Streams uploads & downloads with a fixed 64 KiB buffer (never loads full files into RAM).
 * - Never writes passwords to logs or error messages.
 */
class WiiFtpManager(
    private val preferences: FtpPreferences,
    private val onLog: (LogSeverity, String) -> Unit,
    initialFallbackHost: String = ""
) {
    private val sessionMutex = Mutex()
    private val cancelRequested = AtomicBoolean(false)
    private val activeDataStream = AtomicReference<Closeable?>(null)

    @Volatile
    private var ftpClient: FTPClient? = null

    private val _state = MutableStateFlow(
        FtpUiState(config = preferences.loadConfig(fallbackHost = initialFallbackHost))
    )
    val state: StateFlow<FtpUiState> = _state.asStateFlow()

    fun updateConfig(transform: (FtpConnectionConfig) -> FtpConnectionConfig) {
        val updated = transform(_state.value.config)
        _state.update { it.copy(config = updated) }
        preferences.saveConfig(updated)
    }

    fun clearBanner() {
        _state.update { it.copy(statusBannerMessage = null, statusBannerIsError = false) }
    }

    suspend fun connect(config: FtpConnectionConfig = _state.value.config): Boolean {
        preferences.saveConfig(config)
        _state.update { it.copy(config = config, statusBannerMessage = null, statusBannerIsError = false) }

        val validationError = validateConfig(config)
        if (validationError != null) {
            _state.update { it.copy(status = FtpConnectionStatus.Error(validationError)) }
            onLog(LogSeverity.WARNING, "FTP validation failed: $validationError")
            return false
        }

        return withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                closeClientSafely(logDisconnect = false)

                val cleanHost = config.host.trim()
                val modeLabel = if (config.passiveMode) "PASV" else "ACTIVE"
                val userLabel = config.effectiveUsername
                _state.update {
                    it.copy(
                        status = FtpConnectionStatus.Connecting,
                        entries = emptyList(),
                        currentPath = "/"
                    )
                }
                onLog(LogSeverity.INFO, "FTP connecting to $cleanHost:${config.port} (user=$userLabel, mode=$modeLabel)")

                var client: FTPClient? = null
                try {
                    val created = FTPClient().apply {
                        controlEncoding = "UTF-8"
                        connectTimeout = CONNECT_TIMEOUT_MS
                        defaultTimeout = DEFAULT_TIMEOUT_MS
                    }
                    client = created
                    created.connect(cleanHost, config.port)
                    created.soTimeout = SOCKET_TIMEOUT_MS
                    @Suppress("DEPRECATION")
                    created.setDataTimeout(DATA_TIMEOUT_MS)

                    val replyCode = created.replyCode
                    if (!FTPReply.isPositiveCompletion(replyCode)) {
                        val replyMsg = sanitizeLogText(created.replyString, config.password)
                        onLog(LogSeverity.ERROR, "FTP server rejected connection ($replyCode): $replyMsg")
                        _state.update {
                            it.copy(status = FtpConnectionStatus.Error(FtpErrorKind.CONNECTION_REFUSED, "FTP $replyCode"))
                        }
                        closeInstanceSafely(created)
                        return@withLock false
                    }

                    val loginPassword = if (config.isAnonymous && config.password.isEmpty()) {
                        "anonymous@"
                    } else {
                        config.password
                    }
                    val loggedIn = created.login(userLabel, loginPassword)
                    if (!loggedIn) {
                        val code = created.replyCode
                        onLog(LogSeverity.ERROR, "FTP login failed for user=$userLabel on $cleanHost:${config.port} (FTP $code)")
                        _state.update {
                            it.copy(status = FtpConnectionStatus.Error(FtpErrorKind.LOGIN_FAILED, "FTP $code"))
                        }
                        closeInstanceSafely(created)
                        return@withLock false
                    }

                    // Best-effort UTF-8 activation (safe if older Wii servers like ftpii ignore it)
                    runCatching { created.sendCommand("OPTS", "UTF8 ON") }
                    created.setFileType(FTP.BINARY_FILE_TYPE)
                    applyTransferMode(created, config.passiveMode)

                    val pwd = runCatching { created.printWorkingDirectory() }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "/"
                    val normalizedPwd = normalizeDirPath(pwd)
                    val entries = readDirectoryEntries(created, normalizedPwd, config.passiveMode)

                    ftpClient = created
                    _state.update {
                        it.copy(
                            status = FtpConnectionStatus.Connected(
                                host = cleanHost,
                                port = config.port,
                                username = userLabel,
                                passiveMode = config.passiveMode
                            ),
                            currentPath = normalizedPwd,
                            entries = entries,
                            isLoadingDirectory = false
                        )
                    }
                    onLog(
                        LogSeverity.SUCCESS,
                        "FTP connected to $cleanHost:${config.port} ($normalizedPwd, ${entries.size} entries)"
                    )
                    true
                } catch (ce: CancellationException) {
                    closeInstanceSafely(client)
                    throw ce
                } catch (e: Exception) {
                    closeInstanceSafely(client)
                    val errorKind = classifyException(e)
                    val safeDetail = sanitizeLogText(e.message, config.password)
                    onLog(LogSeverity.ERROR, "FTP connect error ($cleanHost:${config.port}): $errorKind — $safeDetail")
                    _state.update {
                        it.copy(
                            status = FtpConnectionStatus.Error(errorKind, safeDetail.ifBlank { null }),
                            isLoadingDirectory = false
                        )
                    }
                    false
                }
            }
        }
    }

    suspend fun disconnect() {
        cancelCurrentTransfer()
        withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                closeClientSafely(logDisconnect = true)
                _state.update {
                    it.copy(
                        status = FtpConnectionStatus.Disconnected,
                        entries = emptyList(),
                        currentPath = "/",
                        isLoadingDirectory = false,
                        transfer = null
                    )
                }
            }
        }
    }

    suspend fun refreshDirectory() {
        changeDirectory(_state.value.currentPath)
    }

    suspend fun openFolder(entry: FtpRemoteEntry) {
        if (!entry.isDirectory) return
        changeDirectory(entry.fullPath)
    }

    suspend fun navigateUp() {
        val current = _state.value.currentPath
        if (current == "/") return
        changeDirectory(parentRemotePath(current))
    }

    suspend fun changeDirectory(targetPath: String) {
        val normalizedTarget = normalizeDirPath(targetPath)
        withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                val client = ftpClient
                if (client == null || !client.isConnected) {
                    handleConnectionLost("Not connected")
                    return@withLock
                }
                val passive = _state.value.config.passiveMode
                _state.update { it.copy(isLoadingDirectory = true, statusBannerMessage = null) }
                try {
                    if (!client.changeWorkingDirectory(normalizedTarget)) {
                        val code = client.replyCode
                        onLog(LogSeverity.WARNING, "FTP CWD failed for $normalizedTarget (FTP $code)")
                        _state.update {
                            it.copy(
                                isLoadingDirectory = false,
                                statusBannerMessage = "CWD $normalizedTarget failed (FTP $code)",
                                statusBannerIsError = true
                            )
                        }
                        return@withLock
                    }
                    val actualPath = runCatching { client.printWorkingDirectory() }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { normalizeDirPath(it) }
                        ?: normalizedTarget
                    val entries = readDirectoryEntries(client, actualPath, passive)
                    _state.update {
                        it.copy(
                            currentPath = actualPath,
                            entries = entries,
                            isLoadingDirectory = false
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val safeDetail = sanitizeLogText(e.message, _state.value.config.password)
                    onLog(LogSeverity.ERROR, "FTP directory error ($normalizedTarget): $safeDetail")
                    handleConnectionLost(safeDetail)
                }
            }
        }
    }

    suspend fun createFolder(folderName: String): Boolean {
        val cleanName = folderName.trim()
        if (!isValidRemoteName(cleanName)) {
            _state.update {
                it.copy(statusBannerMessage = "Invalid folder name", statusBannerIsError = true)
            }
            return false
        }
        return withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                val client = ftpClient
                if (client == null || !client.isConnected) {
                    handleConnectionLost("Not connected")
                    return@withLock false
                }
                val passive = _state.value.config.passiveMode
                val currentPath = _state.value.currentPath
                _state.update { it.copy(isLoadingDirectory = true, statusBannerMessage = null) }
                try {
                    val ok = client.makeDirectory(cleanName)
                    if (!ok) {
                        val code = client.replyCode
                        onLog(LogSeverity.WARNING, "FTP MKD '$cleanName' in $currentPath failed (FTP $code)")
                        _state.update {
                            it.copy(
                                isLoadingDirectory = false,
                                statusBannerMessage = "MKD '$cleanName' failed (FTP $code)",
                                statusBannerIsError = true
                            )
                        }
                        return@withLock false
                    }
                    onLog(LogSeverity.SUCCESS, "FTP folder created: ${joinRemotePath(currentPath, cleanName)}")
                    val entries = readDirectoryEntries(client, currentPath, passive)
                    _state.update {
                        it.copy(
                            entries = entries,
                            isLoadingDirectory = false
                        )
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val safeDetail = sanitizeLogText(e.message, _state.value.config.password)
                    onLog(LogSeverity.ERROR, "FTP MKD error ('$cleanName'): $safeDetail")
                    handleConnectionLost(safeDetail)
                    false
                }
            }
        }
    }

    suspend fun deleteRemoteFile(entry: FtpRemoteEntry): Boolean {
        if (entry.isDirectory || !isValidRemoteName(entry.name)) return false
        return withContext(Dispatchers.IO) {
            sessionMutex.withLock {
                val client = ftpClient
                if (client == null || !client.isConnected) {
                    handleConnectionLost("Not connected")
                    return@withLock false
                }
                val passive = _state.value.config.passiveMode
                val currentPath = _state.value.currentPath
                _state.update { it.copy(isLoadingDirectory = true, statusBannerMessage = null) }
                try {
                    val ok = client.deleteFile(entry.name)
                    if (!ok) {
                        val code = client.replyCode
                        onLog(LogSeverity.WARNING, "FTP DELE '${entry.fullPath}' failed (FTP $code)")
                        _state.update {
                            it.copy(
                                isLoadingDirectory = false,
                                statusBannerMessage = "Delete '${entry.name}' failed (FTP $code)",
                                statusBannerIsError = true
                            )
                        }
                        return@withLock false
                    }
                    onLog(LogSeverity.WARNING, "FTP deleted remote file: ${entry.fullPath}")
                    val entries = readDirectoryEntries(client, currentPath, passive)
                    _state.update {
                        it.copy(
                            entries = entries,
                            isLoadingDirectory = false
                        )
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val safeDetail = sanitizeLogText(e.message, _state.value.config.password)
                    onLog(LogSeverity.ERROR, "FTP delete error ('${entry.fullPath}'): $safeDetail")
                    handleConnectionLost(safeDetail)
                    false
                }
            }
        }
    }

    fun cancelCurrentTransfer() {
        cancelRequested.set(true)
        _state.update { s ->
            val current = s.transfer ?: return@update s
            s.copy(transfer = current.copy(isCancelling = true))
        }
        // Close active data stream immediately so a blocked socket read/write unblocks promptly
        val stream = activeDataStream.getAndSet(null)
        if (stream != null) {
            runCatching { stream.close() }
        }
    }

    /**
     * Streams a local SAF file directly into the currently open FTP directory using a 64 KiB buffer.
     * Never loads the full file into RAM.
     */
    suspend fun uploadFile(
        context: Context,
        sourceUri: Uri,
        fileName: String,
        totalBytes: Long,
        targetRemoteDir: String? = null
    ): Result<Long> = uploadStreamInternal(
        openInput = {
            context.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Could not open selected file")
        },
        fileName = fileName,
        totalBytes = totalBytes,
        targetRemoteDir = targetRemoteDir
    )

    suspend fun uploadLocalFile(
        localFile: java.io.File,
        fileName: String,
        targetRemoteDir: String? = null
    ): Result<Long> = uploadStreamInternal(
        openInput = { java.io.FileInputStream(localFile) },
        fileName = fileName,
        totalBytes = localFile.length().coerceAtLeast(0L),
        targetRemoteDir = targetRemoteDir
    )

    private suspend fun uploadStreamInternal(
        openInput: () -> java.io.InputStream,
        fileName: String,
        totalBytes: Long,
        targetRemoteDir: String?
    ): Result<Long> = withContext(Dispatchers.IO) {
        val safeName = sanitizeRemoteFileName(fileName)
        sessionMutex.withLock {
            val client = ftpClient
            if (client == null || !client.isConnected) {
                handleConnectionLost("Not connected")
                return@withLock Result.failure(IOException("FTP not connected"))
            }

            cancelRequested.set(false)
            val passive = _state.value.config.passiveMode
            val originalPath = _state.value.currentPath
            val desiredDir = targetRemoteDir?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { normalizeDirPath(it) }
                ?: originalPath
            val remoteFullPath = joinRemotePath(desiredDir, safeName)
            val startMs = System.currentTimeMillis()
            var transferred = 0L

            onLog(
                LogSeverity.INFO,
                "FTP upload started: $remoteFullPath (${if (totalBytes > 0L) BinaryUtils.formatByteSize(totalBytes) else "unknown size"})"
            )
            _state.update {
                it.copy(
                    statusBannerMessage = null,
                    statusBannerIsError = false,
                    transfer = FtpTransferProgress(
                        direction = FtpTransferDirection.UPLOAD,
                        fileName = safeName,
                        bytesTransferred = 0L,
                        totalBytes = totalBytes,
                        bytesPerSecond = 0L
                    )
                )
            }

            var inputStream: java.io.InputStream? = null
            var remoteOut: java.io.OutputStream? = null
            var connectionBroken = false
            try {
                if (desiredDir != originalPath) {
                    ensureDirectoryOnClient(client, desiredDir)
                }
                client.setFileType(FTP.BINARY_FILE_TYPE)
                applyTransferMode(client, passive)

                inputStream = openInput()

                remoteOut = client.storeFileStream(safeName)
                    ?: throw IOException("Server refused upload (FTP ${client.replyCode})")
                activeDataStream.set(remoteOut)

                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var lastEmitMs = startMs
                while (true) {
                    if (cancelRequested.get()) {
                        throw TransferCancelledException()
                    }
                    val read = inputStream.read(buffer)
                    if (read <= 0) break
                    if (cancelRequested.get()) {
                        throw TransferCancelledException()
                    }
                    remoteOut.write(buffer, 0, read)
                    transferred += read

                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS || (totalBytes > 0L && transferred >= totalBytes)) {
                        lastEmitMs = now
                        val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                        val bps = (transferred / elapsedSec).toLong().coerceAtLeast(0L)
                        _state.update { s ->
                            s.copy(
                                transfer = FtpTransferProgress(
                                    direction = FtpTransferDirection.UPLOAD,
                                    fileName = safeName,
                                    bytesTransferred = transferred,
                                    totalBytes = totalBytes,
                                    bytesPerSecond = bps,
                                    isCancelling = cancelRequested.get()
                                )
                            )
                        }
                    }
                }
                remoteOut.flush()
                remoteOut.close()
                activeDataStream.set(null)
                remoteOut = null

                val completed = client.completePendingCommand()
                if (!completed) {
                    throw IOException("Server did not confirm upload (FTP ${client.replyCode})")
                }

                val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                val avgBps = (transferred / elapsedSec).toLong().coerceAtLeast(0L)
                onLog(
                    LogSeverity.SUCCESS,
                    "FTP upload finished: $remoteFullPath (${BinaryUtils.formatByteSize(transferred)}, ${formatSpeed(avgBps)})"
                )
                val updatedEntries = runCatching { readDirectoryEntries(client, desiredDir, passive) }
                    .getOrElse { _state.value.entries }
                _state.update {
                    it.copy(
                        currentPath = desiredDir,
                        entries = updatedEntries,
                        transfer = null
                    )
                }
                Result.success(transferred)
            } catch (cancelled: TransferCancelledException) {
                onLog(
                    LogSeverity.WARNING,
                    "FTP upload cancelled: $remoteFullPath after ${BinaryUtils.formatByteSize(transferred)}"
                )
                runCatching { remoteOut?.close() }
                activeDataStream.set(null)
                // Abort / resync control channel cleanly; if server drops control channel, disconnect cleanly
                val resynced = runCatching {
                    client.abort()
                    client.completePendingCommand()
                }.getOrDefault(false)
                if (!resynced && !client.isConnected) {
                    connectionBroken = true
                }
                _state.update { it.copy(transfer = null) }
                if (!connectionBroken) {
                    runCatching {
                        client.changeWorkingDirectory(originalPath)
                        readDirectoryEntries(client, originalPath, passive)
                    }.onSuccess { list ->
                        _state.update { it.copy(currentPath = originalPath, entries = list) }
                    }
                }
                Result.failure(cancelled)
            } catch (ce: CancellationException) {
                connectionBroken = true
                throw ce
            } catch (e: Exception) {
                if (cancelRequested.get()) {
                    onLog(
                        LogSeverity.WARNING,
                        "FTP upload cancelled: $remoteFullPath after ${BinaryUtils.formatByteSize(transferred)}"
                    )
                    runCatching { client.abort() }
                    if (!client.isConnected) connectionBroken = true
                    _state.update { it.copy(transfer = null) }
                    Result.failure(TransferCancelledException())
                } else {
                    val safeDetail = sanitizeLogText(e.message, _state.value.config.password)
                    onLog(LogSeverity.ERROR, "FTP upload failed ($remoteFullPath): $safeDetail")
                    connectionBroken = true
                    _state.update { it.copy(transfer = null) }
                    Result.failure(IOException(safeDetail, e))
                }
            } finally {
                activeDataStream.set(null)
                runCatching { inputStream?.close() }
                runCatching { remoteOut?.close() }
                if (connectionBroken) {
                    handleConnectionLost("Transfer interrupted")
                }
            }
        }
    }

    private fun ensureDirectoryOnClient(client: FTPClient, targetDir: String) {
        val normalized = normalizeDirPath(targetDir)
        if (client.changeWorkingDirectory(normalized)) return
        if (!client.changeWorkingDirectory("/")) {
            throw IOException("Cannot access FTP root (FTP ${client.replyCode})")
        }
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        for (segment in segments) {
            if (!isValidRemoteName(segment)) {
                throw IOException("Invalid folder name: $segment")
            }
            if (!client.changeWorkingDirectory(segment)) {
                client.makeDirectory(segment)
                if (!client.changeWorkingDirectory(segment)) {
                    throw IOException("Could not create or open folder '$segment' (FTP ${client.replyCode})")
                }
            }
        }
    }

    /**
     * Streams a remote FTP file into a local SAF destination Uri using a 64 KiB buffer.
     */
    suspend fun downloadFile(
        context: Context,
        entry: FtpRemoteEntry,
        destUri: Uri
    ): Result<Long> = withContext(Dispatchers.IO) {
        if (entry.isDirectory || !isValidRemoteName(entry.name)) {
            return@withContext Result.failure(IOException("Invalid remote file"))
        }
        sessionMutex.withLock {
            val client = ftpClient
            if (client == null || !client.isConnected) {
                handleConnectionLost("Not connected")
                return@withLock Result.failure(IOException("FTP not connected"))
            }

            cancelRequested.set(false)
            val passive = _state.value.config.passiveMode
            val totalBytes = entry.sizeBytes.coerceAtLeast(0L)
            val startMs = System.currentTimeMillis()
            var transferred = 0L

            onLog(
                LogSeverity.INFO,
                "FTP download started: ${entry.fullPath} (${if (totalBytes > 0L) BinaryUtils.formatByteSize(totalBytes) else "unknown size"})"
            )
            _state.update {
                it.copy(
                    statusBannerMessage = null,
                    statusBannerIsError = false,
                    transfer = FtpTransferProgress(
                        direction = FtpTransferDirection.DOWNLOAD,
                        fileName = entry.name,
                        bytesTransferred = 0L,
                        totalBytes = totalBytes,
                        bytesPerSecond = 0L
                    )
                )
            }

            var remoteIn: java.io.InputStream? = null
            var localOut: java.io.OutputStream? = null
            var connectionBroken = false
            try {
                client.setFileType(FTP.BINARY_FILE_TYPE)
                applyTransferMode(client, passive)

                localOut = context.contentResolver.openOutputStream(destUri, "w")
                    ?: throw IOException("Could not open destination file")

                remoteIn = client.retrieveFileStream(entry.name)
                    ?: throw IOException("Server refused download (FTP ${client.replyCode})")
                activeDataStream.set(remoteIn)

                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var lastEmitMs = startMs
                while (true) {
                    if (cancelRequested.get()) {
                        throw TransferCancelledException()
                    }
                    val read = remoteIn.read(buffer)
                    if (read <= 0) break
                    if (cancelRequested.get()) {
                        throw TransferCancelledException()
                    }
                    localOut.write(buffer, 0, read)
                    transferred += read

                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS || (totalBytes > 0L && transferred >= totalBytes)) {
                        lastEmitMs = now
                        val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                        val bps = (transferred / elapsedSec).toLong().coerceAtLeast(0L)
                        _state.update { s ->
                            s.copy(
                                transfer = FtpTransferProgress(
                                    direction = FtpTransferDirection.DOWNLOAD,
                                    fileName = entry.name,
                                    bytesTransferred = transferred,
                                    totalBytes = totalBytes,
                                    bytesPerSecond = bps,
                                    isCancelling = cancelRequested.get()
                                )
                            )
                        }
                    }
                }
                localOut.flush()
                remoteIn.close()
                activeDataStream.set(null)
                remoteIn = null

                val completed = client.completePendingCommand()
                if (!completed) {
                    throw IOException("Server did not confirm download (FTP ${client.replyCode})")
                }

                val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                val avgBps = (transferred / elapsedSec).toLong().coerceAtLeast(0L)
                onLog(
                    LogSeverity.SUCCESS,
                    "FTP download finished: ${entry.fullPath} (${BinaryUtils.formatByteSize(transferred)}, ${formatSpeed(avgBps)})"
                )
                _state.update { it.copy(transfer = null) }
                Result.success(transferred)
            } catch (cancelled: TransferCancelledException) {
                onLog(
                    LogSeverity.WARNING,
                    "FTP download cancelled: ${entry.fullPath} after ${BinaryUtils.formatByteSize(transferred)}"
                )
                runCatching { remoteIn?.close() }
                activeDataStream.set(null)
                val resynced = runCatching {
                    client.abort()
                    client.completePendingCommand()
                }.getOrDefault(false)
                if (!resynced && !client.isConnected) {
                    connectionBroken = true
                }
                _state.update { it.copy(transfer = null) }
                Result.failure(cancelled)
            } catch (ce: CancellationException) {
                connectionBroken = true
                throw ce
            } catch (e: Exception) {
                if (cancelRequested.get()) {
                    onLog(
                        LogSeverity.WARNING,
                        "FTP download cancelled: ${entry.fullPath} after ${BinaryUtils.formatByteSize(transferred)}"
                    )
                    runCatching { client.abort() }
                    if (!client.isConnected) connectionBroken = true
                    _state.update { it.copy(transfer = null) }
                    Result.failure(TransferCancelledException())
                } else {
                    val safeDetail = sanitizeLogText(e.message, _state.value.config.password)
                    onLog(LogSeverity.ERROR, "FTP download failed (${entry.fullPath}): $safeDetail")
                    connectionBroken = true
                    _state.update { it.copy(transfer = null) }
                    Result.failure(IOException(safeDetail, e))
                }
            } finally {
                activeDataStream.set(null)
                runCatching { remoteIn?.close() }
                runCatching { localOut?.close() }
                if (connectionBroken) {
                    handleConnectionLost("Download interrupted")
                }
            }
        }
    }

    /**
     * Streams a remote FTP file into `cacheDir/wmm_cloud_tmp/` using a 64 KiB buffer
     * for direct handoff to the existing Wii/GC/Retro converter pipeline.
     */
    suspend fun downloadFileToTemp(
        context: Context,
        entry: FtpRemoteEntry
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        if (entry.isDirectory || !isValidRemoteName(entry.name)) {
            return@withContext Result.failure(IOException("Invalid remote file"))
        }
        val tempFile = com.example.cloud.CloudNasClient.createSafeTempFile(context, entry.name)
        val res = downloadFile(context, entry, Uri.fromFile(tempFile))
        res.fold(
            onSuccess = { Result.success(tempFile) },
            onFailure = { err ->
                com.example.cloud.CloudNasClient.deleteTempFileQuietly(tempFile)
                Result.failure(err)
            }
        )
    }

    private fun readDirectoryEntries(
        client: FTPClient,
        currentDir: String,
        passiveMode: Boolean
    ): List<FtpRemoteEntry> {
        applyTransferMode(client, passiveMode)
        val rawFiles = client.listFiles() ?: emptyArray()
        return rawFiles
            .mapNotNull { file ->
                val name = file?.name?.trim().orEmpty()
                if (!isValidRemoteName(name)) return@mapNotNull null
                FtpRemoteEntry(
                    name = name,
                    fullPath = joinRemotePath(currentDir, name),
                    isDirectory = file.isDirectory,
                    sizeBytes = file.size.coerceAtLeast(0L),
                    timestampMs = file.timestamp?.timeInMillis
                )
            }
            .sortedWith(compareBy<FtpRemoteEntry>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
    }

    private fun applyTransferMode(client: FTPClient, passiveMode: Boolean) {
        if (passiveMode) {
            client.enterLocalPassiveMode()
        } else {
            client.enterLocalActiveMode()
        }
    }

    private fun handleConnectionLost(detail: String) {
        closeClientSafely(logDisconnect = false)
        _state.update {
            it.copy(
                status = FtpConnectionStatus.Error(FtpErrorKind.IO_ERROR, detail.ifBlank { null }),
                isLoadingDirectory = false,
                transfer = null
            )
        }
    }

    private fun closeClientSafely(logDisconnect: Boolean) {
        val current = ftpClient
        ftpClient = null
        if (current != null) {
            closeInstanceSafely(current)
            if (logDisconnect) {
                onLog(LogSeverity.INFO, "FTP disconnected")
            }
        }
    }

    private fun closeInstanceSafely(client: FTPClient?) {
        if (client == null) return
        try {
            if (client.isConnected) {
                runCatching { client.logout() }
            }
        } finally {
            runCatching {
                if (client.isConnected) {
                    client.disconnect()
                }
            }
        }
    }

    class TransferCancelledException : IOException("Transfer cancelled by user")

    companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val DEFAULT_TIMEOUT_MS = 9_000
        const val SOCKET_TIMEOUT_MS = 10_000
        const val DATA_TIMEOUT_MS = 10_000
        const val STREAM_BUFFER_BYTES = 64 * 1024 // 64 KiB streaming buffer
        const val LARGE_FILE_WARNING_BYTES = 100L * 1024L * 1024L // 100 MB
        private const val PROGRESS_EMIT_INTERVAL_MS = 120L

        fun validateConfig(config: FtpConnectionConfig): FtpErrorKind? {
            val host = config.host.trim()
            if (host.isBlank() || host.any { it.isWhitespace() || it.isISOControl() } || host.contains("://")) {
                return FtpErrorKind.INVALID_HOST
            }
            if (config.port !in 1..65535) {
                return FtpErrorKind.INVALID_PORT
            }
            return null
        }

        fun isLargeFileWarningRequired(sizeBytes: Long): Boolean = sizeBytes > LARGE_FILE_WARNING_BYTES

        fun isValidRemoteName(name: String): Boolean {
            if (name.isBlank()) return false
            if (name == "." || name == "..") return false
            if (name.contains('/') || name.contains('\\')) return false
            if (name.any { it.isISOControl() }) return false
            return true
        }

        fun sanitizeRemoteFileName(rawName: String): String {
            val stripped = rawName
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .filterNot { it.isISOControl() }
                .trim()
            return if (isValidRemoteName(stripped)) stripped else "upload.bin"
        }

        fun normalizeDirPath(path: String): String {
            val cleaned = path.trim().replace('\\', '/')
            if (cleaned.isBlank() || cleaned == "/") return "/"
            val parts = cleaned.split('/').filter { it.isNotBlank() && it != "." }
            val stack = ArrayDeque<String>()
            for (part in parts) {
                if (part == "..") {
                    if (stack.isNotEmpty()) stack.removeLast()
                } else {
                    stack.addLast(part)
                }
            }
            return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
        }

        fun joinRemotePath(dirPath: String, childName: String): String {
            val base = normalizeDirPath(dirPath)
            val safeChild = childName.trim().trim('/')
            if (safeChild.isEmpty()) return base
            return if (base == "/") "/$safeChild" else "$base/$safeChild"
        }

        fun parentRemotePath(dirPath: String): String {
            val normalized = normalizeDirPath(dirPath)
            if (normalized == "/") return "/"
            val idx = normalized.lastIndexOf('/')
            return if (idx <= 0) "/" else normalized.substring(0, idx)
        }

        fun formatSpeed(bytesPerSecond: Long): String {
            val bps = bytesPerSecond.coerceAtLeast(0L)
            return if (bps >= 1024L * 1024L) {
                String.format(Locale.US, "%.2f MB/s", bps / (1024.0 * 1024.0))
            } else {
                String.format(Locale.US, "%.0f KB/s", bps / 1024.0)
            }
        }

        fun sanitizeLogText(raw: String?, password: String): String {
            var text = raw?.replace(Regex("[\r\n]+"), " ")?.trim().orEmpty()
            if (password.isNotEmpty() && text.contains(password)) {
                text = text.replace(password, "***")
            }
            return text.take(220)
        }

        fun classifyException(e: Throwable): FtpErrorKind = when (e) {
            is SocketTimeoutException -> FtpErrorKind.TIMEOUT
            is ConnectException, is NoRouteToHostException -> FtpErrorKind.CONNECTION_REFUSED
            is UnknownHostException -> FtpErrorKind.UNKNOWN_HOST
            else -> FtpErrorKind.IO_ERROR
        }

        fun querySafFileMeta(context: Context, uri: Uri): PendingFtpUpload {
            var name = "file.bin"
            var size = -1L
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
            }
            if (size <= 0L) {
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.length > 0L) size = afd.length
                    }
                }
            }
            return PendingFtpUpload(
                uri = uri,
                fileName = sanitizeRemoteFileName(name),
                sizeBytes = size
            )
        }
    }
}
