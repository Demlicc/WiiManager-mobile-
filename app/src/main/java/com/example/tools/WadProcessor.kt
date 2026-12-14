package com.example.tools

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.io.SplitInputStream
import com.example.io.SplitNamingStyle
import com.example.io.SplitOutputWriter
import com.example.io.ThrottledProgressReporter
import com.example.io.TransferProgressListener
import com.example.io.copyStreamWithProgress
import com.example.model.DiscPart
import com.example.model.DiscRegion
import com.example.model.Mq1Naming
import com.example.model.WadContentRecord
import com.example.model.WadFileInfo
import com.example.model.WadTitleCategory
import com.example.model.WadType
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class WadSplitChunkResult(
    val outputParts: List<SplitOutputWriter.WrittenPart>,
    val totalBytes: Long
)

data class WadUnpackResult(
    val titleIdHex: String,
    val createdFiles: List<String>,
    val totalBytesWritten: Long
)

object WadProcessor {

    const val WAD_HEADER_ALIGNED_SIZE = 64L

    fun align64(value: Long): Long = (value + 63L) and -64L

    /**
     * Pure JVM-testable parser for Wii WAD header (first 64 bytes) and optional TMD bytes.
     */
    fun parseWadMetadata(
        headerBytes: ByteArray,
        tmdBytes: ByteArray?,
        fileSizeBytes: Long,
        uriString: String,
        fileName: String
    ): WadFileInfo {
        val diagnostics = mutableListOf<String>()
        if (headerBytes.size < 0x20) {
            return invalidWadInfo(uriString, fileName, fileSizeBytes, listOf("File shorter than 32-byte WAD header"))
        }

        val headerSize = BinaryUtils.readU32BE(headerBytes, 0x00)
        val typeMagic = BinaryUtils.readI32BE(headerBytes, 0x04)
        val wadType = WadType.fromMagic(typeMagic)
        val certSize = BinaryUtils.readU32BE(headerBytes, 0x08)
        val ticketSize = BinaryUtils.readU32BE(headerBytes, 0x10)
        val tmdSize = BinaryUtils.readU32BE(headerBytes, 0x14)
        val dataSize = BinaryUtils.readU32BE(headerBytes, 0x18)
        val footerSize = BinaryUtils.readU32BE(headerBytes, 0x1C)

        if (headerSize != 0x20L) {
            diagnostics.add("Unexpected WAD header size: 0x${headerSize.toString(16)}")
        }
        if (wadType == WadType.UNKNOWN) {
            diagnostics.add("Unknown WAD type signature: 0x${typeMagic.toString(16)}")
        }

        val expectedMinSize = align64(headerSize) +
            align64(certSize) +
            align64(ticketSize) +
            align64(tmdSize) +
            align64(dataSize)
        if (fileSizeBytes in 1L until expectedMinSize) {
            diagnostics.add(
                "Truncated WAD: size ${BinaryUtils.formatByteSize(fileSizeBytes)} < expected ${BinaryUtils.formatByteSize(expectedMinSize)}"
            )
        }

        var titleIdHex = "0000000000000000"
        var shortCode = "????"
        var category = WadTitleCategory.OTHER
        var region = DiscRegion.UNKNOWN
        var titleVersion = 0
        var requiredIos = 0
        val contents = mutableListOf<WadContentRecord>()

        if (tmdBytes != null && tmdBytes.size >= 0x1E4) {
            val sysVerLow = BinaryUtils.readU32BE(tmdBytes, 0x188)
            requiredIos = sysVerLow.toInt().coerceIn(0, 999)

            val tidBytes = tmdBytes.copyOfRange(0x18C, 0x194)
            titleIdHex = tidBytes.joinToString("") { String.format(Locale.US, "%02X", it) }

            val highTid = BinaryUtils.readU32BE(tmdBytes, 0x18C)
            category = when (highTid) {
                0x00000001L -> WadTitleCategory.IOS_SYSTEM
                0x00010001L -> WadTitleCategory.DOWNLOADABLE_CHANNEL
                0x00010002L -> WadTitleCategory.SYSTEM_CHANNEL
                0x00010004L -> WadTitleCategory.DISC_CHANNEL
                0x00010005L -> WadTitleCategory.DLC
                0x00010008L -> WadTitleCategory.HIDDEN_CHANNEL
                else -> WadTitleCategory.OTHER
            }

            val asciiCandidate = tidBytes.copyOfRange(4, 8)
            shortCode = if (asciiCandidate.all { b -> val c = b.toInt() and 0xFF; c in 0x30..0x5A }) {
                String(asciiCandidate, Charsets.US_ASCII)
            } else {
                titleIdHex.takeLast(4)
            }
            region = DiscRegion.fromGameId(shortCode)

            titleVersion = BinaryUtils.readU16BE(tmdBytes, 0x1DC)
            val numContents = BinaryUtils.readU16BE(tmdBytes, 0x1DE)
            val maxRecords = minOf(numContents, (tmdBytes.size - 0x1E4) / 36)
            for (i in 0 until maxRecords) {
                val base = 0x1E4 + i * 36
                val contentId = BinaryUtils.readU32BE(tmdBytes, base)
                val index = BinaryUtils.readU16BE(tmdBytes, base + 4)
                val cType = BinaryUtils.readU16BE(tmdBytes, base + 6)
                val cSize = BinaryUtils.readU64BE(tmdBytes, base + 8)
                val sha1 = tmdBytes.copyOfRange(base + 16, base + 36)
                    .joinToString("") { String.format(Locale.US, "%02x", it) }
                contents.add(
                    WadContentRecord(
                        contentIdHex = String.format(Locale.US, "%08x", contentId),
                        index = index,
                        typeFlags = cType,
                        sizeBytes = cSize,
                        sha1Hex = sha1
                    )
                )
            }
        } else if (tmdSize > 0L) {
            diagnostics.add("TMD section could not be read cleanly")
        }

        val isValid = headerSize == 0x20L &&
            wadType != WadType.UNKNOWN &&
            certSize > 0L &&
            ticketSize > 0L &&
            tmdSize >= 0x1E4L &&
            diagnostics.isEmpty()

        return WadFileInfo(
            uriString = uriString,
            fileName = fileName,
            fileSizeBytes = fileSizeBytes,
            wadType = wadType,
            titleIdHex = titleIdHex,
            shortTitleCode = shortCode,
            category = category,
            region = region,
            titleVersion = titleVersion,
            requiredIosNumber = requiredIos,
            certSize = certSize,
            ticketSize = ticketSize,
            tmdSize = tmdSize,
            dataSize = dataSize,
            footerSize = footerSize,
            contents = contents,
            isValid = isValid,
            diagnostics = diagnostics
        )
    }

    private fun invalidWadInfo(
        uriString: String,
        fileName: String,
        fileSizeBytes: Long,
        diagnostics: List<String>
    ) = WadFileInfo(
        uriString = uriString,
        fileName = fileName,
        fileSizeBytes = fileSizeBytes,
        wadType = WadType.UNKNOWN,
        titleIdHex = "0000000000000000",
        shortTitleCode = "????",
        category = WadTitleCategory.OTHER,
        region = DiscRegion.UNKNOWN,
        titleVersion = 0,
        requiredIosNumber = 0,
        certSize = 0L,
        ticketSize = 0L,
        tmdSize = 0L,
        dataSize = 0L,
        footerSize = 0L,
        contents = emptyList(),
        isValid = false,
        diagnostics = diagnostics
    )

    suspend fun inspectWad(
        context: Context,
        uri: Uri,
        knownFileName: String? = null
    ): WadFileInfo = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromSingleUri(context, uri)
        val fileName = knownFileName ?: doc?.name ?: uri.lastPathSegment ?: "title.wad"
        val declaredSize = doc?.length()?.takeIf { it > 0L } ?: 0L

        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val fileSize = declaredSize.takeIf { it > 0L } ?: pfd.statSize.coerceAtLeast(0L)
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val header = ByteArray(64)
                val readHeader = readExactOrLess(fis, header, 64)
                if (readHeader < 32) {
                    return@withContext invalidWadInfo(
                        uri.toString(),
                        fileName,
                        fileSize,
                        listOf("Unable to read 32-byte WAD header")
                    )
                }

                val headerSize = BinaryUtils.readU32BE(header, 0x00)
                val certSize = BinaryUtils.readU32BE(header, 0x08)
                val ticketSize = BinaryUtils.readU32BE(header, 0x10)
                val tmdSize = BinaryUtils.readU32BE(header, 0x14)

                var tmdBytes: ByteArray? = null
                if (headerSize == 0x20L && tmdSize in 0x1E4L..1_048_576L) {
                    val toSkip = align64(certSize) + align64(ticketSize)
                    skipFully(fis, toSkip)
                    val buf = ByteArray(tmdSize.toInt())
                    val actuallyRead = readExactOrLess(fis, buf, buf.size)
                    if (actuallyRead == buf.size) {
                        tmdBytes = buf
                    }
                }
                parseWadMetadata(header, tmdBytes, fileSize, uri.toString(), fileName)
            }
        } ?: throw IOException("Cannot open WAD file: $fileName")
    }

    /**
     * Splits any `.wad` file losslessly into numbered chunks (`<base>.wad.0`, `<base>.wad.1`, ...)
     * using fixed-buffer streaming and atomic cleanup on error/cancel.
     */
    suspend fun splitWadIntoChunks(
        context: Context,
        sourceUri: Uri,
        sourceFileName: String,
        sourceSizeBytes: Long,
        targetDir: DocumentFile,
        maxChunkBytes: Long,
        ioBufferSizeBytes: Int = 262_144,
        progressListener: TransferProgressListener? = null
    ): WadSplitChunkResult = withContext(Dispatchers.IO) {
        val baseName = Mq1Naming.sanitizeName(sourceFileName.substringBeforeLast('.')).ifBlank { "title" }
        val effectiveChunkBytes = maxChunkBytes.coerceAtLeast(65_536L)
        val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r")
            ?: throw IOException("Cannot open WAD source: $sourceFileName")
        val actualSize = sourceSizeBytes.takeIf { it > 0L } ?: pfd.statSize.coerceAtLeast(0L)
        pfd.close()

        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseName,
            extension = "wad",
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = effectiveChunkBytes
        )
        try {
            val part = DiscPart(
                uriString = sourceUri.toString(),
                fileName = sourceFileName,
                sizeBytes = actualSize,
                partIndex = 0
            )
            SplitInputStream(context, listOf(part)).use { input ->
                copyStreamWithProgress(
                    input = input,
                    output = writer,
                    bufferSizeBytes = ioBufferSizeBytes,
                    totalBytes = actualSize,
                    progressListener = progressListener
                )
            }
            writer.close()
            WadSplitChunkResult(
                outputParts = writer.snapshotParts(),
                totalBytes = writer.totalBytesWritten
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Merges `.wad.0`, `.wad.1`, ... chunks back into a single verified `<base>.wad`.
     */
    suspend fun mergeWadChunks(
        context: Context,
        chunkParts: List<DiscPart>,
        targetDir: DocumentFile,
        mergedBaseName: String,
        ioBufferSizeBytes: Int = 262_144,
        progressListener: TransferProgressListener? = null
    ): WadSplitChunkResult = withContext(Dispatchers.IO) {
        val sorted = chunkParts.sortedBy { it.partIndex }
        if (sorted.isEmpty()) throw IOException("No WAD chunk parts selected")
        val totalBytes = sorted.sumOf { it.sizeBytes }
        val cleanBase = Mq1Naming.sanitizeName(mergedBaseName).ifBlank { "merged_title" }

        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = cleanBase,
            extension = "wad",
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = Long.MAX_VALUE
        )
        try {
            SplitInputStream(context, sorted).use { input ->
                copyStreamWithProgress(
                    input = input,
                    output = writer,
                    bufferSizeBytes = ioBufferSizeBytes,
                    totalBytes = totalBytes,
                    progressListener = progressListener
                )
            }
            writer.close()
            WadSplitChunkResult(
                outputParts = writer.snapshotParts(),
                totalBytes = writer.totalBytesWritten
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Unpacks/splits a Wii WAD container into its 64-byte-aligned structural components:
     * `cert.cert`, `ticket.tik`, `tmd.tmd`, individual `<contentId>.app` files, and optional `footer.bin`.
     */
    suspend fun unpackWadToComponents(
        context: Context,
        wadInfo: WadFileInfo,
        targetSubDir: DocumentFile,
        ioBufferSizeBytes: Int = 262_144,
        progressListener: TransferProgressListener? = null
    ): WadUnpackResult = withContext(Dispatchers.IO) {
        if (wadInfo.wadType == WadType.UNKNOWN || wadInfo.tmdSize < 0x1E4L) {
            throw IOException("Invalid WAD header — cannot split into Wii components")
        }

        val sourceUri = Uri.parse(wadInfo.uriString)
        val createdDocs = mutableListOf<DocumentFile>()
        val createdNames = mutableListOf<String>()
        val buf = ByteArray(ioBufferSizeBytes.coerceIn(32_768, 524_288))
        val reporter = ThrottledProgressReporter(wadInfo.fileSizeBytes.coerceAtLeast(1L), progressListener)
        var bytesDone = 0L

        try {
            context.contentResolver.openFileDescriptor(sourceUri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).buffered(buf.size).use { input ->
                    // Skip aligned 64-byte WAD header
                    skipFully(input, WAD_HEADER_ALIGNED_SIZE)
                    bytesDone += WAD_HEADER_ALIGNED_SIZE

                    suspend fun extractSection(fileName: String, exactSize: Long) {
                        if (exactSize <= 0L) return
                        val doc = SafTreeHelper.createOrReplaceFile(context, targetSubDir, fileName)
                        createdDocs.add(doc)
                        createdNames.add(fileName)
                        context.contentResolver.openFileDescriptor(doc.uri, "w")?.use { outPfd ->
                            BufferedOutputStream(FileOutputStream(outPfd.fileDescriptor), buf.size).use { out ->
                                var remaining = exactSize
                                while (remaining > 0L) {
                                    currentCoroutineContext().ensureActive()
                                    val toRead = minOf(remaining, buf.size.toLong()).toInt()
                                    val n = input.read(buf, 0, toRead)
                                    if (n <= 0) throw EOFException("Unexpected EOF while extracting $fileName")
                                    out.write(buf, 0, n)
                                    remaining -= n.toLong()
                                    bytesDone += n.toLong()
                                    reporter.update(bytesDone, fileName)
                                }
                                out.flush()
                            }
                        } ?: throw IOException("Unable to open output for $fileName")

                        val pad = align64(exactSize) - exactSize
                        if (pad > 0L) {
                            skipFully(input, pad)
                            bytesDone += pad
                        }
                    }

                    extractSection("cert.cert", wadInfo.certSize)
                    extractSection("ticket.tik", wadInfo.ticketSize)
                    extractSection("tmd.tmd", wadInfo.tmdSize)

                    if (wadInfo.contents.isNotEmpty() && wadInfo.dataSize > 0L) {
                        var dataCursor = 0L
                        for (record in wadInfo.contents) {
                            val appName = "${record.contentIdHex}.app"
                            val avail = (wadInfo.dataSize - dataCursor).coerceAtLeast(0L)
                            val readLen = minOf(record.sizeBytes, avail)
                            if (readLen <= 0L) break

                            val doc = SafTreeHelper.createOrReplaceFile(context, targetSubDir, appName)
                            createdDocs.add(doc)
                            createdNames.add(appName)
                            context.contentResolver.openFileDescriptor(doc.uri, "w")?.use { outPfd ->
                                BufferedOutputStream(FileOutputStream(outPfd.fileDescriptor), buf.size).use { out ->
                                    var rem = readLen
                                    while (rem > 0L) {
                                        currentCoroutineContext().ensureActive()
                                        val step = minOf(rem, buf.size.toLong()).toInt()
                                        val n = input.read(buf, 0, step)
                                        if (n <= 0) throw EOFException("Unexpected EOF reading $appName")
                                        out.write(buf, 0, n)
                                        rem -= n.toLong()
                                        bytesDone += n.toLong()
                                        reporter.update(bytesDone, appName)
                                    }
                                    out.flush()
                                }
                            } ?: throw IOException("Unable to open output for $appName")

                            val alignedRecordSpan = align64(record.sizeBytes)
                            val stepPad = minOf(alignedRecordSpan - readLen, (wadInfo.dataSize - dataCursor - readLen).coerceAtLeast(0L))
                            if (stepPad > 0L) {
                                skipFully(input, stepPad)
                                bytesDone += stepPad
                            }
                            dataCursor += readLen + stepPad
                        }
                        val tailPad = align64(wadInfo.dataSize) - dataCursor
                        if (tailPad > 0L) {
                            skipFully(input, tailPad)
                            bytesDone += tailPad
                        }
                    } else if (wadInfo.dataSize > 0L) {
                        extractSection("data.bin", wadInfo.dataSize)
                    }

                    if (wadInfo.footerSize > 0L) {
                        extractSection("footer.bin", wadInfo.footerSize)
                    }
                }
            } ?: throw IOException("Cannot open WAD file for unpacking")

            reporter.update(wadInfo.fileSizeBytes, createdNames.lastOrNull() ?: wadInfo.fileName, force = true)
            WadUnpackResult(
                titleIdHex = wadInfo.titleIdHex,
                createdFiles = createdNames,
                totalBytesWritten = bytesDone
            )
        } catch (t: Throwable) {
            createdDocs.forEach { SafTreeHelper.deleteDocumentSafely(context, it.uri) }
            throw t
        }
    }

    private fun readExactOrLess(input: InputStream, dest: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val n = input.read(dest, total, count - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var rem = bytes
        val trash = ByteArray(8192)
        while (rem > 0L) {
            val skipped = input.skip(rem)
            if (skipped > 0L) {
                rem -= skipped
            } else {
                val read = input.read(trash, 0, minOf(rem, trash.size.toLong()).toInt())
                if (read <= 0) throw EOFException("Unexpected EOF while skipping $bytes bytes")
                rem -= read.toLong()
            }
        }
    }
}
