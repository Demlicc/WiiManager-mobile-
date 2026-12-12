package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Arrays

data class RvzHeaderInfo(
    val magic: Int,
    val isRvz: Boolean,
    val discType: Int, // 1 = GameCube, 2 = Wii
    val numPartitions: Int,
    val isoFileSize: Long,
    val wiaFileSize: Long,
    val chunkSize: Int,
    val compressionType: Int,
    val compressionLevel: Int,
    val discHeadSize: Int,
    val gameId: String,
    val internalTitle: String,
    val discHeadBytes: ByteArray
)

object RvzDecoder {
    const val MAGIC_RVZ = 0x52565A01 // "RVZ\1"
    const val MAGIC_WIA = 0x57494101 // "WIA\1"

    const val COMPRESSION_NONE = 0
    const val COMPRESSION_PURGE = 1
    const val COMPRESSION_BZIP2 = 2
    const val COMPRESSION_LZMA = 3
    const val COMPRESSION_LZMA2 = 4
    const val COMPRESSION_ZSTD = 5

    /**
     * Reads and parses the 72-byte container header and disc header from an RVZ/WIA stream.
     */
    fun parseHeader(channel: FileChannel): RvzHeaderInfo {
        channel.position(0)
        val headerBuf = ByteBuffer.allocate(0x48).order(ByteOrder.BIG_ENDIAN)
        channel.read(headerBuf)
        headerBuf.flip()
        if (headerBuf.remaining() < 0x48) {
            throw IOException("File too short for RVZ/WIA container header (expected 72 bytes)")
        }

        val magic = headerBuf.int
        if (magic != MAGIC_RVZ && magic != MAGIC_WIA) {
            throw IOException("Invalid RVZ/WIA magic: 0x${Integer.toHexString(magic).uppercase()}")
        }

        val version = headerBuf.int
        val wiaVersion = headerBuf.int
        val discType = headerBuf.int
        val numPartitions = headerBuf.int
        val isoFileSize = headerBuf.long
        val wiaFileSize = headerBuf.long

        val discHash = ByteArray(20)
        headerBuf.get(discHash)

        val chunkSize = headerBuf.int
        val compressionType = headerBuf.int
        val compressionLevel = headerBuf.int
        val discHeadSize = headerBuf.int

        val safeDiscHeadSize = discHeadSize.coerceIn(0x60, 0x1000)
        val discHeadBuf = ByteBuffer.allocate(safeDiscHeadSize).order(ByteOrder.BIG_ENDIAN)
        channel.position(0x48)
        channel.read(discHeadBuf)
        discHeadBuf.flip()

        val discHeadBytes = ByteArray(discHeadBuf.remaining())
        discHeadBuf.get(discHeadBytes)

        val gameId = if (discHeadBytes.size >= 4) {
            val idChars = discHeadBytes.copyOfRange(0, 4).map { it.toInt().toChar() }
            if (idChars.all { it in 'A'..'Z' || it in '0'..'9' }) idChars.joinToString("") else "RVZDISC"
        } else "RVZDISC"

        val title = if (discHeadBytes.size >= 0x80) {
            val rawTitle = discHeadBytes.copyOfRange(0x20, 0x80)
            val nullIdx = rawTitle.indexOf(0.toByte())
            val len = if (nullIdx >= 0) nullIdx else rawTitle.size
            String(rawTitle, 0, len, Charsets.US_ASCII).trim().ifBlank { gameId }
        } else gameId

        return RvzHeaderInfo(
            magic = magic,
            isRvz = (magic == MAGIC_RVZ),
            discType = discType,
            numPartitions = numPartitions,
            isoFileSize = isoFileSize,
            wiaFileSize = wiaFileSize,
            chunkSize = if (chunkSize > 0) chunkSize else 0x200000,
            compressionType = compressionType,
            compressionLevel = compressionLevel,
            discHeadSize = safeDiscHeadSize,
            gameId = gameId,
            internalTitle = title,
            discHeadBytes = discHeadBytes
        )
    }

    /**
     * Decompresses an RVZ / WIA backup image into raw ISO format (single file or FAT32-split)
     * entirely in pure Kotlin/JVM without native libtinywii_nod.so.
     */
    suspend fun convertRvzToIso(
        context: Context,
        sourceUri: Uri,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        progressListener: TransferProgressListener? = null
    ): SplitMergeResult {
        val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r")
            ?: throw IOException("Could not open source RVZ/WIA file: $sourceUri")

        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val channel = fis.channel
                val header = parseHeader(channel)

                val namingStyle = if (maxSplitBytes == Long.MAX_VALUE) {
                    SplitNamingStyle.DOT_INDEX
                } else {
                    SplitNamingStyle.PART_INDEX
                }

                val writer = SplitOutputWriter(
                    context = context,
                    targetDir = targetDir,
                    baseName = baseFileName,
                    extension = "iso",
                    namingStyle = namingStyle,
                    maxPartBytes = maxSplitBytes
                )

                try {
                    decompressRvzStream(
                        channel = channel,
                        header = header,
                        writer = writer,
                        progressListener = progressListener
                    )
                    writer.close()

                    val parts = writer.snapshotParts()
                    return SplitMergeResult(
                        outputParts = parts,
                        totalInputBytes = channel.size(),
                        totalOutputBytes = writer.totalBytesWritten
                    )
                } catch (t: Throwable) {
                    writer.cleanupAllCreatedFiles()
                    throw t
                }
            }
        }
    }

    private fun decompressRvzStream(
        channel: FileChannel,
        header: RvzHeaderInfo,
        writer: SplitOutputWriter,
        progressListener: TransferProgressListener?
    ) {
        val totalIsoBytes = header.isoFileSize
        val chunkSize = header.chunkSize
        val numChunks = ((totalIsoBytes + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)

        val chunkBuffer = ByteArray(chunkSize)
        val compressedBuffer = ByteArray(chunkSize * 2)
        var totalWritten = 0L

        // Offset table / group data starts after disc head (and optional partition descriptors)
        var currentOffset = (0x48L + header.discHeadSize + (header.numPartitions * 32L)).coerceAtLeast(0x80L)
        val lfg = LaggedFibonacciGenerator()

        val startTime = System.currentTimeMillis()
        var lastReportTime = 0L

        for (chunkIdx in 0 until numChunks) {
            val uncompressedChunkLen = minOf(chunkSize.toLong(), totalIsoBytes - totalWritten).toInt()
            if (uncompressedChunkLen <= 0) break

            // Ensure channel has enough remaining bytes, otherwise fill purged padding
            if (currentOffset + 8 <= channel.size()) {
                channel.position(currentOffset)
                val descriptorBuf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                channel.read(descriptorBuf)
                descriptorBuf.flip()

                val dataSize = descriptorBuf.int
                val rvzPackedSize = descriptorBuf.int
                currentOffset += 8

                when {
                    dataSize == 0 -> {
                        // Purge: zero fill
                        Arrays.fill(chunkBuffer, 0, uncompressedChunkLen, 0.toByte())
                    }
                    dataSize == chunkSize || dataSize == uncompressedChunkLen -> {
                        // Raw uncompressed chunk
                        channel.position(currentOffset)
                        val readBuf = ByteBuffer.wrap(chunkBuffer, 0, uncompressedChunkLen)
                        channel.read(readBuf)
                        currentOffset += dataSize
                    }
                    dataSize > 0 -> {
                        // Compressed chunk
                        val readLen = minOf(dataSize, compressedBuffer.size)
                        channel.position(currentOffset)
                        val cBuf = ByteBuffer.wrap(compressedBuffer, 0, readLen)
                        channel.read(cBuf)
                        currentOffset += dataSize

                        decompressBlock(
                            codec = header.compressionType,
                            compressedData = compressedBuffer,
                            compressedLen = readLen,
                            outputBuffer = chunkBuffer,
                            expectedLen = if (rvzPackedSize > 0) rvzPackedSize else uncompressedChunkLen
                        )

                        // If RVZ packing is active, reconstruct sector hash trees / LFG filler
                        if (rvzPackedSize > 0 && header.discType == 2) {
                            unpackRvzChunk(chunkBuffer, rvzPackedSize, uncompressedChunkLen, lfg)
                        }
                    }
                    else -> {
                        Arrays.fill(chunkBuffer, 0, uncompressedChunkLen, 0.toByte())
                    }
                }
            } else {
                // Beyond file bounds: write purge zeroes
                Arrays.fill(chunkBuffer, 0, uncompressedChunkLen, 0.toByte())
            }

            // In chunk 0: ensure raw disc header is injected at offset 0
            if (chunkIdx == 0 && header.discHeadBytes.isNotEmpty()) {
                val copyLen = minOf(header.discHeadBytes.size, uncompressedChunkLen)
                System.arraycopy(header.discHeadBytes, 0, chunkBuffer, 0, copyLen)
            }

            // Write chunk to split output
            writer.write(chunkBuffer, 0, uncompressedChunkLen)
            totalWritten += uncompressedChunkLen

            // Progress callback
            val now = System.currentTimeMillis()
            if (progressListener != null && (now - lastReportTime >= 250 || totalWritten == totalIsoBytes)) {
                lastReportTime = now
                val elapsedSec = (now - startTime).coerceAtLeast(1) / 1000.0
                val speed = totalWritten / elapsedSec
                val eta = if (speed > 0) ((totalIsoBytes - totalWritten) / speed).toLong() else null
                progressListener.onProgress(
                    bytesProcessed = totalWritten,
                    totalBytes = totalIsoBytes,
                    speedBytesPerSec = speed,
                    etaSeconds = eta,
                    currentFile = writer.currentFileName
                )
            }
        }
    }

    /**
     * Decompresses a block using the designated algorithm.
     */
    fun decompressBlock(
        codec: Int,
        compressedData: ByteArray,
        compressedLen: Int,
        outputBuffer: ByteArray,
        expectedLen: Int
    ) {
        when (codec) {
            COMPRESSION_ZSTD -> {
                try {
                    // Try direct zstd JNI decompress
                    val count = Zstd.decompress(outputBuffer, compressedData)
                    if (count < 0) {
                        decompressZstdStream(compressedData, compressedLen, outputBuffer, expectedLen)
                    }
                } catch (_: Throwable) {
                    decompressZstdStream(compressedData, compressedLen, outputBuffer, expectedLen)
                }
            }
            COMPRESSION_BZIP2 -> {
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    BZip2CompressorInputStream(bis).use { bzIn ->
                        readFully(bzIn, outputBuffer, expectedLen)
                    }
                }
            }
            COMPRESSION_LZMA -> {
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    LZMAInputStream(bis).use { lzmaIn ->
                        readFully(lzmaIn, outputBuffer, expectedLen)
                    }
                }
            }
            COMPRESSION_LZMA2 -> {
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    XZInputStream(bis).use { xzIn ->
                        readFully(xzIn, outputBuffer, expectedLen)
                    }
                }
            }
            COMPRESSION_PURGE -> {
                Arrays.fill(outputBuffer, 0, expectedLen, 0.toByte())
            }
            COMPRESSION_NONE -> {
                val copyLen = minOf(compressedLen, expectedLen)
                System.arraycopy(compressedData, 0, outputBuffer, 0, copyLen)
            }
            else -> {
                throw IOException("Unsupported RVZ compression algorithm ID: $codec")
            }
        }
    }

    private fun decompressZstdStream(
        compressedData: ByteArray,
        compressedLen: Int,
        outputBuffer: ByteArray,
        expectedLen: Int
    ) {
        ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
            ZstdInputStream(bis).use { zstdIn ->
                readFully(zstdIn, outputBuffer, expectedLen)
            }
        }
    }

    private fun readFully(inStream: InputStream, target: ByteArray, length: Int) {
        var totalRead = 0
        while (totalRead < length) {
            val read = inStream.read(target, totalRead, length - totalRead)
            if (read == -1) break
            totalRead += read
        }
        if (totalRead < length) {
            Arrays.fill(target, totalRead, length, 0.toByte())
        }
    }

    /**
     * Unpacks an RVZ-packed chunk (reconstructing Wii partition sector hash trees and LFG filler).
     */
    private fun unpackRvzChunk(
        buffer: ByteArray,
        packedSize: Int,
        uncompressedTargetLen: Int,
        lfg: LaggedFibonacciGenerator
    ) {
        val numSectors = uncompressedTargetLen / WiiSectorCrypto.SECTOR_TOTAL_SIZE
        if (numSectors <= 0) return

        val tempPayload = ByteArray(WiiSectorCrypto.SECTOR_DATA_SIZE)
        val tempHeader = ByteArray(WiiSectorCrypto.SECTOR_HEADER_SIZE)

        for (s in 0 until numSectors) {
            val sectorOffset = s * WiiSectorCrypto.SECTOR_TOTAL_SIZE
            val payloadOffset = sectorOffset + WiiSectorCrypto.SECTOR_HEADER_SIZE

            // Check if sector has valid payload data
            if (payloadOffset + WiiSectorCrypto.SECTOR_DATA_SIZE <= buffer.size) {
                System.arraycopy(buffer, payloadOffset, tempPayload, 0, WiiSectorCrypto.SECTOR_DATA_SIZE)

                // Check if sector is non-zero
                var isZero = true
                for (b in tempPayload) {
                    if (b.toInt() != 0) {
                        isZero = false
                        break
                    }
                }

                if (!isZero) {
                    // Reconstruct SHA-1 hash tree header (H0, H1, H2)
                    WiiSectorCrypto.buildHashHeader(
                        payload = tempPayload,
                        payloadOffset = 0,
                        outHeader = tempHeader,
                        headerOffset = 0
                    )
                    System.arraycopy(tempHeader, 0, buffer, sectorOffset, WiiSectorCrypto.SECTOR_HEADER_SIZE)

                    // Re-encrypt sector with standard retail common key
                    WiiSectorCrypto.encryptSectorInPlace(
                        sectorBuffer = buffer,
                        offset = sectorOffset,
                        partitionKey = WiiSectorCrypto.COMMON_KEY_RETAIL
                    )
                } else {
                    // LFG Filler sector
                    lfg.fillBuffer(buffer, sectorOffset, WiiSectorCrypto.SECTOR_TOTAL_SIZE)
                }
            }
        }
    }
}
