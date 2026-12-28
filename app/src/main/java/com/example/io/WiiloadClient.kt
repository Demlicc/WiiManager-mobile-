package com.example.io

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Error categories returned by [WiiloadClient] so the UI layer can display
 * crisp localized messages without hardcoding language-specific strings in I/O code.
 */
enum class WiiloadErrorKind {
    INVALID_ADDRESS,
    INVALID_PORT,
    TIMEOUT,
    CONNECTION_REFUSED,
    UNREACHABLE,
    UNKNOWN_HOST,
    FILE_TOO_LARGE,
    EMPTY_PAYLOAD,
    IO_ERROR
}

class WiiloadException(
    val kind: WiiloadErrorKind,
    override val message: String,
    cause: Throwable? = null
) : IOException(message, cause)

sealed interface WiiloadTestResult {
    data class Connected(val host: String, val port: Int, val latencyMs: Long) : WiiloadTestResult
    data class Failed(val kind: WiiloadErrorKind, val detail: String) : WiiloadTestResult
}

data class WiiloadPreparedPayload(
    val displayFileName: String,
    val argsString: String,
    val payloadBytes: ByteArray,
    val uncompressedSize: Int,
    val isCompressed: Boolean,
    val extractedFromZip: Boolean
) {
    val compressedSize: Int get() = payloadBytes.size
}

data class WiiloadSendResult(
    val host: String,
    val port: Int,
    val fileName: String,
    val sentBytes: Long,
    val originalBytes: Long,
    val compressed: Boolean,
    val extractedFromZip: Boolean
)

/**
 * Official Homebrew Channel Wiiload v0.5 TCP client (default port 4299).
 *
 * Wire format (all multi-byte integers are Big-Endian):
 *  - [0..3]   Magic: "HAXX" (0x48, 0x41, 0x58, 0x58)
 *  - [4]      Version Major: 0x00
 *  - [5]      Version Minor: 0x05
 *  - [6..7]   argsLen (Unsigned Short BE): byte length of null-terminated UTF-8 args
 *  - [8..11]  compressedSize (Unsigned Int BE): byte length of payload transmitted
 *  - [12..15] uncompressedSize (Unsigned Int BE): original byte size before zlib, or 0 if uncompressed (.zip)
 *  - [payload] compressedSize bytes (streamed in 16 KiB chunks)
 *  - [args]    argsLen bytes (UTF-8, null-terminated)
 */
object WiiloadClient {

    const val DEFAULT_PORT: Int = 4299
    const val CONNECT_TIMEOUT_MS: Int = 5_000
    const val IO_TIMEOUT_MS: Int = 15_000
    const val TEST_TIMEOUT_MS: Int = 2_500
    const val STREAM_CHUNK_BYTES: Int = 16_384 // 16 KiB per Wiiload v0.5 spec
    const val HEADER_SIZE_BYTES: Int = 16
    const val VERSION_MAJOR: Byte = 0x00
    const val VERSION_MINOR: Byte = 0x05
    const val MAX_PAYLOAD_BYTES: Long = 128L * 1024L * 1024L // 128 MiB safety guard (Wii MEM1/MEM2)
    private const val PROGRESS_INTERVAL_MS: Long = 180L
    private const val DOWNLOAD_BUFFER_BYTES: Int = 262_144 // 256 KiB

    private val IPV4_STRICT_REGEX = Regex(
        "^(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)$"
    )
    private val NUMERIC_DOT_REGEX = Regex("^[0-9.]+$")
    private val HOSTNAME_REGEX = Regex(
        "^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*$"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun normalizeHost(rawHost: String): String = rawHost.trim()

    fun isValidHostOrIp(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || host.length > 253) return false
        return if (NUMERIC_DOT_REGEX.matches(host)) {
            IPV4_STRICT_REGEX.matches(host)
        } else {
            HOSTNAME_REGEX.matches(host)
        }
    }

    fun parsePort(rawPort: String, fallback: Int = DEFAULT_PORT): Int? {
        val trimmed = rawPort.trim()
        if (trimmed.isEmpty()) return fallback
        val parsed = trimmed.toIntOrNull() ?: return null
        return if (parsed in 1..65535) parsed else null
    }

    /**
     * Builds the exact 16-byte Wiiload v0.5 Big-Endian header.
     */
    fun buildHeader(
        argsLen: Int,
        compressedSize: Long,
        uncompressedSize: Long
    ): ByteArray {
        require(argsLen in 0..0xFFFF) { "argsLen out of U16 range: $argsLen" }
        require(compressedSize in 0L..0xFFFF_FFFFL) { "compressedSize out of U32 range: $compressedSize" }
        require(uncompressedSize in 0L..0xFFFF_FFFFL) { "uncompressedSize out of U32 range: $uncompressedSize" }

        val header = ByteArray(HEADER_SIZE_BYTES)
        header[0] = 0x48 // 'H'
        header[1] = 0x41 // 'A'
        header[2] = 0x58 // 'X'
        header[3] = 0x58 // 'X'
        header[4] = VERSION_MAJOR
        header[5] = VERSION_MINOR
        BinaryUtils.writeU16BE(header, 6, argsLen)
        BinaryUtils.writeU32BE(header, 8, compressedSize)
        BinaryUtils.writeU32BE(header, 12, uncompressedSize)
        return header
    }

    /**
     * Compresses bytes using standard Zlib format (with 2-byte zlib header + Adler-32 trailer,
     * NOT raw deflate), matching official Homebrew Channel Wiiload v0.5 expectations.
     */
    fun compressZlib(rawBytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, /* nowrap = */ false)
        return try {
            deflater.setInput(rawBytes)
            deflater.finish()
            val baos = ByteArrayOutputStream((rawBytes.size / 2).coerceAtLeast(1024))
            val buffer = ByteArray(STREAM_CHUNK_BYTES)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) {
                    baos.write(buffer, 0, count)
                }
            }
            baos.toByteArray()
        } finally {
            deflater.end()
        }
    }

    /**
     * Prepares a [WiiloadPreparedPayload] from raw bytes and filename:
     * - `.dol` / `.elf`: zlib-compressed with `uncompressedSize = rawBytes.size` and `args = "<filename>\u0000"`.
     * - `.zip`: uncompressed with `uncompressedSize = 0` and `args = "<filename>.zip\u0000"`.
     */
    fun preparePayloadFromBytes(
        fileName: String,
        rawBytes: ByteArray,
        extractedFromZip: Boolean = false
    ): WiiloadPreparedPayload {
        if (rawBytes.isEmpty()) {
            throw WiiloadException(WiiloadErrorKind.EMPTY_PAYLOAD, "Payload file is empty: $fileName")
        }
        if (rawBytes.size.toLong() > MAX_PAYLOAD_BYTES) {
            throw WiiloadException(
                WiiloadErrorKind.FILE_TOO_LARGE,
                "Payload exceeds ${BinaryUtils.formatByteSize(MAX_PAYLOAD_BYTES)}: $fileName"
            )
        }

        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\')
            .replace("\u0000", "")
            .trim()
            .ifBlank { "boot.dol" }
        val lower = cleanName.lowercase(Locale.US)

        return if (lower.endsWith(".zip")) {
            val zipName = cleanName
            WiiloadPreparedPayload(
                displayFileName = zipName,
                argsString = "$zipName\u0000",
                payloadBytes = rawBytes,
                uncompressedSize = 0,
                isCompressed = false,
                extractedFromZip = false
            )
        } else {
            val compressed = compressZlib(rawBytes)
            WiiloadPreparedPayload(
                displayFileName = cleanName,
                argsString = "$cleanName\u0000",
                payloadBytes = compressed,
                uncompressedSize = rawBytes.size,
                isCompressed = true,
                extractedFromZip = extractedFromZip
            )
        }
    }

    /**
     * Prepares a Wiiload payload from a local file:
     * - If the file is a ZIP archive, searches for `boot.dol` or `boot.elf` (preferring `apps/<app>/boot.dol`,
     *   then any `boot.dol`, then `boot.elf`, then any `.dol`/`.elf`) so Homebrew launches immediately
     *   in Wii RAM. Falls back to sending the `.zip` uncompressed if no binary is found.
     * - Rejects unsafe Zip-Slip (`..`) entries.
     */
    fun preparePayloadFromFile(
        file: File,
        suggestedFileName: String
    ): WiiloadPreparedPayload {
        if (!file.exists() || file.length() <= 0L) {
            throw WiiloadException(WiiloadErrorKind.EMPTY_PAYLOAD, "File missing or empty: $suggestedFileName")
        }
        if (file.length() > MAX_PAYLOAD_BYTES) {
            throw WiiloadException(
                WiiloadErrorKind.FILE_TOO_LARGE,
                "File exceeds ${BinaryUtils.formatByteSize(MAX_PAYLOAD_BYTES)}"
            )
        }

        val cleanSuggested = suggestedFileName.substringAfterLast('/').substringAfterLast('\\')
            .replace("\u0000", "")
            .trim()
            .ifBlank { file.name }

        if (isZipSignature(file)) {
            val binaryEntry = extractPreferredExecutableFromZip(file)
            if (binaryEntry != null) {
                return preparePayloadFromBytes(
                    fileName = binaryEntry.first,
                    rawBytes = binaryEntry.second,
                    extractedFromZip = true
                )
            }
            val zipName = if (cleanSuggested.lowercase(Locale.US).endsWith(".zip")) {
                cleanSuggested
            } else {
                "$cleanSuggested.zip"
            }
            val zipBytes = file.readBytes()
            return preparePayloadFromBytes(zipName, zipBytes, extractedFromZip = false)
        }

        val lower = cleanSuggested.lowercase(Locale.US)
        val finalName = when {
            lower.endsWith(".dol") || lower.endsWith(".elf") -> cleanSuggested
            else -> "$cleanSuggested.dol"
        }
        val rawBytes = file.readBytes()
        return preparePayloadFromBytes(finalName, rawBytes, extractedFromZip = false)
    }

    /**
     * Scans a ZIP archive for the best bootable Wii executable (`boot.dol` / `boot.elf`).
     * Returns `(entryFileName, bytes)` or `null` when no executable is present.
     */
    internal fun extractPreferredExecutableFromZip(zipFile: File): Pair<String, ByteArray>? {
        ZipFile(zipFile).use { zip ->
            val candidates = zip.entries().asSequence()
                .filter { !it.isDirectory }
                .mapNotNull { entry ->
                    val normalized = entry.name.replace('\\', '/').trimStart('/')
                    if (normalized.isBlank()) return@mapNotNull null
                    val parts = normalized.split('/').filter { it.isNotBlank() }
                    if (parts.any { it == ".." || it == "." }) return@mapNotNull null
                    val leaf = parts.lastOrNull()?.lowercase(Locale.US) ?: return@mapNotNull null
                    val priority = when {
                        leaf == "boot.dol" && parts.size == 3 && parts[0].equals("apps", ignoreCase = true) -> 0
                        leaf == "boot.dol" -> 1
                        leaf == "boot.elf" && parts.size == 3 && parts[0].equals("apps", ignoreCase = true) -> 2
                        leaf == "boot.elf" -> 3
                        leaf.endsWith(".dol") -> 4
                        leaf.endsWith(".elf") -> 5
                        else -> return@mapNotNull null
                    }
                    Triple(priority, parts.last(), entry)
                }
                .sortedWith(compareBy({ it.first }, { it.third.name.length }))
                .toList()

            val chosen = candidates.firstOrNull() ?: return null
            val entry = chosen.third
            if (entry.size > MAX_PAYLOAD_BYTES) {
                throw WiiloadException(
                    WiiloadErrorKind.FILE_TOO_LARGE,
                    "Executable inside archive exceeds ${BinaryUtils.formatByteSize(MAX_PAYLOAD_BYTES)}"
                )
            }
            val bytes = BufferedInputStream(zip.getInputStream(entry), STREAM_CHUNK_BYTES).use { input ->
                val baos = ByteArrayOutputStream(entry.size.coerceIn(1024L, 16L * 1024L * 1024L).toInt())
                val buf = ByteArray(STREAM_CHUNK_BYTES)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n.toLong()
                    if (total > MAX_PAYLOAD_BYTES) {
                        throw WiiloadException(
                            WiiloadErrorKind.FILE_TOO_LARGE,
                            "Executable inside archive exceeds ${BinaryUtils.formatByteSize(MAX_PAYLOAD_BYTES)}"
                        )
                    }
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
            val targetLeaf = when {
                chosen.second.equals("boot.elf", ignoreCase = true) -> "boot.elf"
                chosen.second.equals("boot.dol", ignoreCase = true) -> "boot.dol"
                else -> chosen.second
            }
            return targetLeaf to bytes
        }
    }

    /**
     * Quick TCP reachability check against the Homebrew Channel Wiiload listener (2.5s timeout).
     */
    suspend fun testConnection(
        rawHost: String,
        port: Int = DEFAULT_PORT,
        timeoutMs: Int = TEST_TIMEOUT_MS
    ): WiiloadTestResult = withContext(Dispatchers.IO) {
        val host = normalizeHost(rawHost)
        if (!isValidHostOrIp(host)) {
            return@withContext WiiloadTestResult.Failed(WiiloadErrorKind.INVALID_ADDRESS, host)
        }
        if (port !in 1..65535) {
            return@withContext WiiloadTestResult.Failed(WiiloadErrorKind.INVALID_PORT, port.toString())
        }
        val startNs = System.nanoTime()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            WiiloadTestResult.Connected(host, port, latencyMs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val mapped = mapNetworkException(t, host, port)
            WiiloadTestResult.Failed(mapped.kind, mapped.message)
        }
    }

    /**
     * Transmits a prepared Wiiload v0.5 payload strictly on [Dispatchers.IO]:
     * 16-byte Big-Endian header -> payload in 16 KiB chunks (with progress) -> null-terminated args -> flush & close.
     */
    suspend fun sendPayload(
        rawHost: String,
        port: Int = DEFAULT_PORT,
        payload: WiiloadPreparedPayload,
        progressLabel: String = payload.displayFileName,
        progressListener: TransferProgressListener? = null
    ): WiiloadSendResult = withContext(Dispatchers.IO) {
        val host = normalizeHost(rawHost)
        if (!isValidHostOrIp(host)) {
            throw WiiloadException(WiiloadErrorKind.INVALID_ADDRESS, "Invalid IP/host: $host")
        }
        if (port !in 1..65535) {
            throw WiiloadException(WiiloadErrorKind.INVALID_PORT, "Invalid port: $port")
        }

        val argsBytes = payload.argsString.toByteArray(Charsets.UTF_8)
        val header = buildHeader(
            argsLen = argsBytes.size,
            compressedSize = payload.payloadBytes.size.toLong(),
            uncompressedSize = payload.uncompressedSize.toLong()
        )
        val totalBytes = payload.payloadBytes.size.toLong()
        val reporter = ThrottledProgressReporter(
            totalBytes = totalBytes,
            listener = progressListener,
            minIntervalMs = PROGRESS_INTERVAL_MS
        )

        try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.soTimeout = IO_TIMEOUT_MS
                socket.sendBufferSize = 65_536
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)

                BufferedOutputStream(socket.getOutputStream(), STREAM_CHUNK_BYTES).use { out ->
                    out.write(header)
                    out.flush()

                    var offset = 0
                    val total = payload.payloadBytes.size
                    while (offset < total) {
                        currentCoroutineContext().ensureActive()
                        val chunk = minOf(STREAM_CHUNK_BYTES, total - offset)
                        out.write(payload.payloadBytes, offset, chunk)
                        offset += chunk
                        reporter.update(offset.toLong(), "Wiiload → $host: $progressLabel")
                    }

                    out.write(argsBytes)
                    out.flush()
                }
            }
            reporter.update(totalBytes, "Wiiload OK: $progressLabel", force = true)
            WiiloadSendResult(
                host = host,
                port = port,
                fileName = payload.displayFileName,
                sentBytes = totalBytes,
                originalBytes = if (payload.uncompressedSize > 0) payload.uncompressedSize.toLong() else totalBytes,
                compressed = payload.isCompressed,
                extractedFromZip = payload.extractedFromZip
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (we: WiiloadException) {
            throw we
        } catch (t: Throwable) {
            throw mapNetworkException(t, host, port)
        }
    }

    /**
     * Downloads a remote Homebrew archive/binary into a temporary file inside [Context.cacheDir]
     * with 256 KiB buffered I/O and throttled live MB/speed progress.
     * Caller MUST delete the returned file in a `finally` block.
     */
    suspend fun downloadToTempCache(
        context: Context,
        primaryUrl: String,
        fallbackBinaryUrl: String?,
        appSlug: String,
        expectedSizeBytes: Long,
        progressListener: TransferProgressListener? = null
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val cleanSlug = appSlug.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "wiiload_app" }
        val candidates = buildList {
            HomebrewClient.buildMirrorCandidateUrls(primaryUrl, appSlug).forEach { add(it) }
            fallbackBinaryUrl?.trim()?.takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            }?.let { fb ->
                if (fb !in this) add(fb)
            }
        }
        val tempFile = File.createTempFile("wiiload_${cleanSlug}_", ".part", context.cacheDir)
        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
        var lastError: Throwable? = null

        try {
            for (url in candidates) {
                currentCoroutineContext().ensureActive()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "TinyWiiManager-Android/1.2")
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "identity")
                        .build()

                    httpClient.newCall(req).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IOException("Empty HTTP body")
                        val bodyLen = body.contentLength()
                        val totalExpected = when {
                            bodyLen > 0L -> bodyLen
                            expectedSizeBytes > 0L -> expectedSizeBytes
                            else -> 0L
                        }
                        val reporter = ThrottledProgressReporter(
                            totalBytes = totalExpected,
                            listener = progressListener,
                            minIntervalMs = PROGRESS_INTERVAL_MS
                        )
                        var downloaded = 0L
                        BufferedInputStream(body.byteStream(), DOWNLOAD_BUFFER_BYTES).use { input ->
                            BufferedOutputStream(FileOutputStream(tempFile, false), DOWNLOAD_BUFFER_BYTES).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    out.write(buffer, 0, n)
                                    downloaded += n.toLong()
                                    reporter.update(downloaded, "Download: $cleanSlug")
                                }
                                out.flush()
                            }
                        }
                        if (downloaded <= 0L) {
                            throw IOException("0 bytes downloaded")
                        }
                        reporter.update(downloaded, "Download OK: $cleanSlug", force = true)
                        val urlLeaf = url.substringBefore('?').substringAfterLast('/').ifBlank { "$cleanSlug.zip" }
                        val dispositionName = parseContentDispositionName(response.header("Content-Disposition"))
                        return@withContext tempFile to (dispositionName ?: urlLeaf)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            throw lastError ?: IOException("Download failed")
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private fun parseContentDispositionName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("filename\\*?=(?:UTF-8''|\"?)([^\";\\r\\n]+)", RegexOption.IGNORE_CASE)
            .find(header)
        return match?.groupValues?.getOrNull(1)?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }

    private fun isZipSignature(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                fis.read(magic) == 4 &&
                    magic[0] == 0x50.toByte() &&
                    magic[1] == 0x4B.toByte() &&
                    (magic[2] == 0x03.toByte() || magic[2] == 0x05.toByte())
            }
        }.getOrDefault(false)
    }

    private fun mapNetworkException(t: Throwable, host: String, port: Int): WiiloadException = when (t) {
        is UnknownHostException -> WiiloadException(
            WiiloadErrorKind.UNKNOWN_HOST,
            "Unknown host: $host",
            t
        )
        is SocketTimeoutException -> WiiloadException(
            WiiloadErrorKind.TIMEOUT,
            "Timeout connecting to $host:$port",
            t
        )
        is ConnectException -> WiiloadException(
            WiiloadErrorKind.CONNECTION_REFUSED,
            "Connection refused at $host:$port (HBC not open?)",
            t
        )
        is NoRouteToHostException -> WiiloadException(
            WiiloadErrorKind.UNREACHABLE,
            "Wii unreachable at $host:$port",
            t
        )
        else -> WiiloadException(
            WiiloadErrorKind.IO_ERROR,
            t.message ?: "${t::class.java.simpleName} ($host:$port)",
            t
        )
    }
}
