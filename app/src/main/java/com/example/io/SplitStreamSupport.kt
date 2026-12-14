package com.example.io

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.example.model.DiscPart
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

const val DEFAULT_STREAM_BUFFER_BYTES = 4 * 1024 * 1024 // 4 MiB
const val MAX_STREAM_BUFFER_BYTES = 8 * 1024 * 1024     // 8 MiB
const val MIN_STREAM_BUFFER_BYTES = 256 * 1024          // 256 KiB

interface TransferProgressListener {
    fun onProgress(bytesProcessed: Long, totalBytes: Long, speedBytesPerSec: Double, etaSeconds: Long?, currentFile: String)
}

/**
 * Throttles UI progress callbacks to 350 ms intervals and computes a smooth sliding-window
 * moving average throughput (over the last ~6 samples / ~2 s) to prevent speed spikes & UI churn.
 */
class ThrottledProgressReporter(
    private val totalBytes: Long,
    private val listener: TransferProgressListener?,
    private val minIntervalMs: Long = 350L
) {
    private val startTimeNs = System.nanoTime()
    private var lastReportNs = 0L

    // Sliding ring buffer of recent (timestampNs, bytesProcessed) samples for steady moving average
    private val windowSize = 6
    private val sampleTimesNs = LongArray(windowSize)
    private val sampleBytes = LongArray(windowSize)
    private var sampleCount = 0
    private var sampleCursor = 0
    private var smoothedSpeed = 0.0

    fun update(bytesProcessed: Long, currentFile: String, force: Boolean = false) {
        if (listener == null) return
        val now = System.nanoTime()
        if (!force && lastReportNs != 0L) {
            val elapsedSinceLastMs = (now - lastReportNs) / 1_000_000L
            if (elapsedSinceLastMs < minIntervalMs) return
        }

        val windowSpeed = if (sampleCount == 0) {
            val totalElapsedNs = (now - startTimeNs).coerceAtLeast(1L)
            (bytesProcessed.coerceAtLeast(0L) * 1_000_000_000.0) / totalElapsedNs.toDouble()
        } else {
            val oldestIdx = if (sampleCount < windowSize) 0 else sampleCursor
            val oldestTime = sampleTimesNs[oldestIdx]
            val oldestBytes = sampleBytes[oldestIdx]
            val deltaNs = (now - oldestTime).coerceAtLeast(1L)
            val deltaBytes = (bytesProcessed - oldestBytes).coerceAtLeast(0L)
            (deltaBytes * 1_000_000_000.0) / deltaNs.toDouble()
        }

        sampleTimesNs[sampleCursor] = now
        sampleBytes[sampleCursor] = bytesProcessed
        sampleCursor = (sampleCursor + 1) % windowSize
        if (sampleCount < windowSize) sampleCount++

        smoothedSpeed = if (smoothedSpeed <= 0.0) {
            windowSpeed
        } else {
            smoothedSpeed * 0.45 + windowSpeed * 0.55
        }

        val remainingBytes = (totalBytes - bytesProcessed).coerceAtLeast(0L)
        val etaSeconds = if (smoothedSpeed > 1024.0 && totalBytes > 0L) {
            (remainingBytes / smoothedSpeed).toLong()
        } else {
            null
        }
        lastReportNs = now
        listener.onProgress(bytesProcessed, totalBytes, smoothedSpeed, etaSeconds, currentFile)
    }
}

/**
 * Virtual contiguous buffered InputStream spanning 1..N split DiscPart URIs without loading files into RAM.
 * Uses a 4–8 MiB read buffer to minimize SAF/USB syscall overhead.
 */
class SplitInputStream(
    private val context: Context,
    private val parts: List<DiscPart>,
    bufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES
) : InputStream() {

    private val readBufferBytes = bufferSizeBytes.coerceIn(MIN_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
    private var partIndex = 0
    private var currentPfd: ParcelFileDescriptor? = null
    private var currentRawStream: FileInputStream? = null
    private var currentStream: BufferedInputStream? = null
    private var currentPartRemaining = 0L
    private var closed = false

    val totalLength: Long = parts.sumOf { it.sizeBytes }
    var currentFileName: String = parts.firstOrNull()?.fileName ?: ""
        private set

    private fun ensureOpenPart(): Boolean {
        if (closed) throw IOException("SplitInputStream is closed")
        while (currentStream == null || currentPartRemaining <= 0L) {
            closeCurrentPart()
            if (partIndex >= parts.size) return false
            val part = parts[partIndex]
            currentFileName = part.fileName
            val uri = Uri.parse(part.uriString)
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IOException("Unable to open read descriptor for ${part.fileName}")
            val raw = FileInputStream(pfd.fileDescriptor)
            currentPfd = pfd
            currentRawStream = raw
            currentStream = BufferedInputStream(raw, readBufferBytes)
            currentPartRemaining = if (part.sizeBytes > 0L) part.sizeBytes else pfd.statSize.coerceAtLeast(0L)
            partIndex++
            if (currentPartRemaining == 0L) {
                closeCurrentPart()
            }
        }
        return true
    }

    private fun closeCurrentPart() {
        runCatching { currentStream?.close() }
        runCatching { currentRawStream?.close() }
        runCatching { currentPfd?.close() }
        currentStream = null
        currentRawStream = null
        currentPfd = null
        currentPartRemaining = 0L
    }

    override fun read(): Int {
        val single = ByteArray(1)
        val n = read(single, 0, 1)
        return if (n <= 0) -1 else (single[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            if (!ensureOpenPart()) return -1
            val toRead = minOf(len.toLong(), currentPartRemaining).toInt()
            val n = currentStream!!.read(b, off, toRead)
            if (n > 0) {
                currentPartRemaining -= n.toLong()
                return n
            }
            if (n == 0) continue
            // Part ended slightly earlier than metadata reported; advance to next part
            currentPartRemaining = 0L
        }
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        var remaining = n
        var skippedTotal = 0L
        while (remaining > 0L && ensureOpenPart()) {
            val step = minOf(remaining, currentPartRemaining)
            val actual = currentStream!!.skip(step)
            if (actual <= 0L) break
            currentPartRemaining -= actual
            remaining -= actual
            skippedTotal += actual
        }
        return skippedTotal
    }

    override fun close() {
        closed = true
        closeCurrentPart()
    }
}

/**
 * Random-access reader spanning multi-part split files (.wbfs + .wbf1 + .wbf2) via FileChannel.
 */
class SplitRandomAccessReader(
    context: Context,
    val parts: List<DiscPart>
) : Closeable {

    private data class MappedPart(
        val part: DiscPart,
        val startOffset: Long,
        val endOffsetExclusive: Long,
        val pfd: ParcelFileDescriptor,
        val stream: FileInputStream,
        val channel: FileChannel
    )

    private val mappedParts: List<MappedPart>
    val totalLength: Long

    init {
        val list = ArrayList<MappedPart>(parts.size)
        var cursor = 0L
        try {
            for (part in parts) {
                val uri = Uri.parse(part.uriString)
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IOException("Cannot open file descriptor for ${part.fileName}")
                val stream = FileInputStream(pfd.fileDescriptor)
                val channel = stream.channel
                val actualSize = runCatching { channel.size() }.getOrElse { part.sizeBytes }
                    .let { if (it > 0L) it else part.sizeBytes }
                list.add(
                    MappedPart(
                        part = part,
                        startOffset = cursor,
                        endOffsetExclusive = cursor + actualSize,
                        pfd = pfd,
                        stream = stream,
                        channel = channel
                    )
                )
                cursor += actualSize
            }
        } catch (t: Throwable) {
            list.forEach {
                runCatching { it.channel.close() }
                runCatching { it.stream.close() }
                runCatching { it.pfd.close() }
            }
            throw t
        }
        mappedParts = list
        totalLength = cursor
    }

    fun readFully(virtualOffset: Long, dest: ByteArray, destOffset: Int = 0, length: Int = dest.size - destOffset) {
        if (length == 0) return
        if (virtualOffset < 0L || virtualOffset + length > totalLength) {
            throw EOFException("Read out of bounds: offset=$virtualOffset, len=$length, total=$totalLength")
        }
        var cursor = virtualOffset
        var remaining = length
        var outPos = destOffset

        while (remaining > 0) {
            val part = mappedParts.firstOrNull { cursor >= it.startOffset && cursor < it.endOffsetExclusive }
                ?: throw EOFException("No split part covers offset $cursor")
            val localOffset = cursor - part.startOffset
            val availLong = (part.endOffsetExclusive - cursor).coerceAtLeast(0L)
            val chunk = minOf(remaining.toLong(), availLong).toInt()

            val bb = ByteBuffer.wrap(dest, outPos, chunk)
            var localPos = localOffset
            while (bb.hasRemaining()) {
                val read = part.channel.read(bb, localPos)
                if (read < 0) throw EOFException("Unexpected EOF in ${part.part.fileName} at $localPos")
                if (read == 0) continue
                localPos += read.toLong()
            }

            cursor += chunk.toLong()
            outPos += chunk
            remaining -= chunk
        }
    }

    fun partNameForOffset(virtualOffset: Long): String {
        return mappedParts.firstOrNull { virtualOffset >= it.startOffset && virtualOffset < it.endOffsetExclusive }
            ?.part?.fileName ?: parts.firstOrNull()?.fileName.orEmpty()
    }

    override fun close() {
        mappedParts.forEach {
            runCatching { it.channel.close() }
            runCatching { it.stream.close() }
            runCatching { it.pfd.close() }
        }
    }
}

enum class SplitNamingStyle {
    WBFS,       // base.wbfs, base.wbf1, base.wbf2...
    DOT_INDEX,  // base.ext.0, base.ext.1...
    PART_INDEX  // base.part0.ext, base.part1.ext...
}

/**
 * Streaming split-aware writer backed by a large (4–8 MiB) BufferedOutputStream so SAF/USB writes
 * coalesce into large sequential bursts with ZERO mid-loop flush()/fd.sync() calls (flushed & synced
 * exactly once when closing each output file). Tracks every created SAF document for atomic cleanup.
 */
class SplitOutputWriter(
    private val context: Context,
    private val targetDir: DocumentFile,
    private val baseName: String,
    private val extension: String,
    private val namingStyle: SplitNamingStyle,
    private val maxPartBytes: Long,
    bufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES
) : Closeable {

    data class WrittenPart(val file: DocumentFile, val fileName: String, val bytesWritten: Long)

    private val writeBufferBytes = bufferSizeBytes.coerceIn(1024 * 1024, MAX_STREAM_BUFFER_BYTES)
    private val createdParts = ArrayList<WrittenPart>()
    private var currentIndex = 0
    private var currentDoc: DocumentFile? = null
    private var currentPfd: ParcelFileDescriptor? = null
    private var currentRawOut: FileOutputStream? = null
    private var currentOut: BufferedOutputStream? = null
    private var currentPartBytes = 0L

    var totalBytesWritten: Long = 0L
        private set

    var currentFileName: String = ""
        private set

    val partCount: Int get() = createdParts.size

    private fun formatPartFileName(index: Int): String {
        return when (namingStyle) {
            SplitNamingStyle.WBFS -> {
                if (index == 0) "$baseName.wbfs" else "$baseName.wbf$index"
            }
            SplitNamingStyle.DOT_INDEX -> {
                if (maxPartBytes == Long.MAX_VALUE && index == 0) {
                    if (extension.isNotBlank()) "$baseName.$extension" else baseName
                } else {
                    val full = if (extension.isNotBlank()) "$baseName.$extension" else baseName
                    "$full.$index"
                }
            }
            SplitNamingStyle.PART_INDEX -> {
                if (maxPartBytes == Long.MAX_VALUE && index == 0) {
                    if (extension.isNotBlank()) "$baseName.$extension" else baseName
                } else {
                    if (extension.isNotBlank()) "$baseName.part$index.$extension" else "$baseName.part$index"
                }
            }
        }
    }

    private fun openNextPart() {
        closeCurrentStreamOnly()
        val fileName = formatPartFileName(currentIndex)
        currentFileName = fileName
        val doc = SafTreeHelper.createOrReplaceFile(context, targetDir, fileName)
        val pfd = context.contentResolver.openFileDescriptor(doc.uri, "w")
            ?: throw IOException("Cannot open write descriptor for $fileName")
        val rawOut = FileOutputStream(pfd.fileDescriptor)
        val bufferedOut = BufferedOutputStream(rawOut, writeBufferBytes)
        currentDoc = doc
        currentPfd = pfd
        currentRawOut = rawOut
        currentOut = bufferedOut
        currentPartBytes = 0L
        createdParts.add(WrittenPart(doc, fileName, 0L))
        currentIndex++
    }

    private fun closeCurrentStreamOnly() {
        if (currentOut != null && createdParts.isNotEmpty()) {
            val lastIdx = createdParts.lastIndex
            createdParts[lastIdx] = createdParts[lastIdx].copy(bytesWritten = currentPartBytes)
        }
        runCatching { currentOut?.flush() }
        runCatching { currentPfd?.fileDescriptor?.sync() }
        runCatching { currentOut?.close() }
        runCatching { currentRawOut?.close() }
        runCatching { currentPfd?.close() }
        currentOut = null
        currentRawOut = null
        currentPfd = null
    }

    fun write(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size - offset) {
        var pos = offset
        var remaining = length
        while (remaining > 0) {
            if (currentOut == null || currentPartBytes >= maxPartBytes) {
                openNextPart()
            }
            val spaceInPart = if (maxPartBytes == Long.MAX_VALUE) {
                remaining.toLong()
            } else {
                (maxPartBytes - currentPartBytes).coerceAtLeast(0L)
            }
            val chunk = minOf(remaining.toLong(), spaceInPart).toInt()
            try {
                currentOut!!.write(buffer, pos, chunk)
            } catch (ioe: IOException) {
                if (isFileTooLargeError(ioe)) {
                    throw IOException(
                        "Dateisystem-Limit erreicht (EFBIG / FAT32 max. 4 GiB) bei '$currentFileName' " +
                            "nach ${BinaryUtils.formatByteSize(currentPartBytes)}. " +
                            "Bitte FAT32-Splitting (4 GiB) aktivieren oder ein exFAT/NTFS-Laufwerk wählen.",
                        ioe
                    )
                }
                throw ioe
            }
            pos += chunk
            remaining -= chunk
            currentPartBytes += chunk.toLong()
            totalBytesWritten += chunk.toLong()
        }
    }

    /**
     * Attempts direct zero-copy FileChannel.transferTo into the active output channel for pure copy/split/merge.
     * Returns the number of bytes transferred (>= 0), or -1L if the provider does not support transferTo.
     */
    fun tryTransferFromChannel(sourceChannel: FileChannel, sourcePosition: Long, requestedBytes: Long): Long {
        if (requestedBytes <= 0L) return 0L
        if (currentOut == null || currentPartBytes >= maxPartBytes) {
            openNextPart()
        }
        val spaceInPart = if (maxPartBytes == Long.MAX_VALUE) {
            requestedBytes
        } else {
            (maxPartBytes - currentPartBytes).coerceAtLeast(0L)
        }
        val toTransfer = minOf(requestedBytes, spaceInPart)
        if (toTransfer <= 0L) return 0L
        return try {
            // Ensure BufferedOutputStream has no unflushed bytes ahead of direct channel writes
            currentOut?.flush()
            val outChannel = currentRawOut?.channel ?: return -1L
            val transferred = sourceChannel.transferTo(sourcePosition, toTransfer, outChannel)
            if (transferred > 0L) {
                currentPartBytes += transferred
                totalBytesWritten += transferred
                transferred
            } else {
                -1L
            }
        } catch (ioe: IOException) {
            if (isFileTooLargeError(ioe)) {
                throw IOException(
                    "Dateisystem-Limit erreicht (EFBIG / FAT32 max. 4 GiB) bei '$currentFileName' " +
                        "nach ${BinaryUtils.formatByteSize(currentPartBytes)}. " +
                        "Bitte FAT32-Splitting (4 GiB) aktivieren oder ein exFAT/NTFS-Laufwerk wählen.",
                    ioe
                )
            }
            -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun isFileTooLargeError(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is android.system.ErrnoException && cur.errno == android.system.OsConstants.EFBIG) {
                return true
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("EFBIG", ignoreCase = true) || msg.contains("File too large", ignoreCase = true)) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun firstPartDocument(): DocumentFile? = createdParts.firstOrNull()?.file

    fun snapshotParts(): List<WrittenPart> {
        if (createdParts.isNotEmpty()) {
            val lastIdx = createdParts.lastIndex
            createdParts[lastIdx] = createdParts[lastIdx].copy(bytesWritten = currentPartBytes)
        }
        return createdParts.toList()
    }

    fun cleanupAllCreatedFiles() {
        close()
        createdParts.forEach { part ->
            SafTreeHelper.deleteDocumentSafely(context, part.file.uri)
        }
        createdParts.clear()
    }

    override fun close() {
        closeCurrentStreamOnly()
    }
}

suspend fun copyStreamWithProgress(
    input: InputStream,
    output: SplitOutputWriter,
    bufferSizeBytes: Int,
    totalBytes: Long,
    progressListener: TransferProgressListener?
) {
    val effectiveBufSize = bufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
    val buffer = ByteArray(effectiveBufSize)
    val reporter = ThrottledProgressReporter(totalBytes, progressListener)
    var processed = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        output.write(buffer, 0, read)
        processed += read.toLong()
        reporter.update(processed, output.currentFileName)
    }
    reporter.update(processed, output.currentFileName, force = true)
}

/**
 * High-throughput pure copy / split / merge across 1..N source DiscParts using FileChannel.transferTo
 * in 4–8 MiB chunks with seamless fallback to a 4–8 MiB reusable ByteArray buffer loop.
 */
suspend fun copyPartsWithProgress(
    context: Context,
    sourceParts: List<DiscPart>,
    output: SplitOutputWriter,
    bufferSizeBytes: Int,
    totalBytes: Long,
    progressListener: TransferProgressListener?
) {
    val chunkBytes = bufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
    val reporter = ThrottledProgressReporter(totalBytes, progressListener)
    var fallbackBuffer: ByteArray? = null
    var allowTransferTo = true
    var processed = 0L

    for (part in sourceParts) {
        currentCoroutineContext().ensureActive()
        val uri = Uri.parse(part.uriString)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("Unable to open read descriptor for ${part.fileName}")
        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val srcChannel = fis.channel
                val partSize = if (part.sizeBytes > 0L) {
                    part.sizeBytes
                } else {
                    runCatching { srcChannel.size() }.getOrDefault(descriptor.statSize.coerceAtLeast(0L))
                }
                var pos = 0L
                while (pos < partSize) {
                    currentCoroutineContext().ensureActive()
                    val step = minOf(chunkBytes.toLong(), partSize - pos)
                    if (allowTransferTo) {
                        val transferred = output.tryTransferFromChannel(srcChannel, pos, step)
                        if (transferred > 0L) {
                            pos += transferred
                            processed += transferred
                            reporter.update(processed, output.currentFileName)
                            continue
                        }
                        // Fallback cleanly if SAF FUSE provider rejects transferTo
                        allowTransferTo = false
                    }
                    val buf = fallbackBuffer ?: ByteArray(chunkBytes).also { fallbackBuffer = it }
                    val bb = ByteBuffer.wrap(buf, 0, step.toInt())
                    var readPos = pos
                    while (bb.hasRemaining()) {
                        val n = srcChannel.read(bb, readPos)
                        if (n < 0) break
                        if (n == 0) continue
                        readPos += n.toLong()
                    }
                    val got = bb.position()
                    if (got <= 0) break
                    output.write(buf, 0, got)
                    pos += got.toLong()
                    processed += got.toLong()
                    reporter.update(processed, output.currentFileName)
                }
            }
        }
    }
    reporter.update(processed, output.currentFileName, force = true)
}
