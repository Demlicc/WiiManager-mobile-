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
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class WiiLfgGenerator {
    private val state = IntArray(521)
    private var index = 0

    init {
        initDefault()
    }

    fun initDefault() {
        for (i in 0 until 521) {
            state[i] = (i * 0x19660DL + 0x3C6EF35FL).toInt()
        }
        index = 0
        warmup()
    }

    private fun warmup() {
        for (step in 0 until (4 * 521)) {
            nextWord()
        }
    }

    fun nextWord(): Int {
        val jIndex = (index + 521 - 32) % 521
        val valJ = state[jIndex]
        val valK = state[index]
        val next = valJ + valK
        state[index] = next
        index = (index + 1) % 521
        return next
    }

    fun fillBuffer(buffer: ByteArray, offset: Int, length: Int) {
        var cursor = offset
        val end = offset + length
        while (cursor + 4 <= end) {
            val w = nextWord()
            buffer[cursor] = (w ushr 24).toByte()
            buffer[cursor + 1] = (w ushr 16).toByte()
            buffer[cursor + 2] = (w ushr 8).toByte()
            buffer[cursor + 3] = w.toByte()
            cursor += 4
        }
        if (cursor < end) {
            val w = nextWord()
            var shift = 24
            while (cursor < end) {
                buffer[cursor++] = (w ushr shift).toByte()
                shift -= 8
            }
        }
    }
}

object RvzWiaDecoder {
    val COMMON_KEY_RETAIL = byteArrayOf(
        0xEB.toByte(), 0xDB.toByte(), 0xCD.toByte(), 0xB0.toByte(),
        0x56.toByte(), 0x1B.toByte(), 0x3B.toByte(), 0x2D.toByte(),
        0x6B.toByte(), 0x60.toByte(), 0xD4.toByte(), 0x86.toByte(),
        0x97.toByte(), 0x9D.toByte(), 0x24.toByte(), 0xE8.toByte()
    )

    const val SECTOR_TOTAL_SIZE = 0x8000 // 32,768 bytes
    const val SECTOR_HEADER_SIZE = 0x0400 // 1,024 bytes (hashes 0x000..0x3FF)
    const val SECTOR_DATA_SIZE = 0x7C00   // 31,744 bytes
    const val DATA_BLOCK_SIZE = 0x0400   // 1,024 bytes
    const val NUM_DATA_BLOCKS = 31

    fun encryptWiiCluster(
        sectorBuffer: ByteArray,
        offset: Int,
        partitionKey: ByteArray
    ) {
        val md = MessageDigest.getInstance("SHA-1")
        val payloadOffset = offset + SECTOR_HEADER_SIZE
        val headerOffset = offset

        for (i in 0 until NUM_DATA_BLOCKS) {
            md.update(sectorBuffer, payloadOffset + (i * DATA_BLOCK_SIZE), DATA_BLOCK_SIZE)
            val digest = md.digest()
            System.arraycopy(digest, 0, sectorBuffer, headerOffset + (i * 20), 20)
        }

        val h1Offset = headerOffset + 0x280
        for (i in 0 until 8) {
            val chunkLen = if (i == 7) (31 - 7 * 4) * 20 else 4 * 20
            if (chunkLen > 0) {
                md.update(sectorBuffer, headerOffset + (i * 4 * 20), chunkLen)
                val digest = md.digest()
                System.arraycopy(digest, 0, sectorBuffer, h1Offset + (i * 20), 20)
            }
        }

        val h2Offset = headerOffset + 0x340
        for (i in 0 until 8) {
            md.update(sectorBuffer, h1Offset + (i * 20), 20)
            val digest = md.digest()
            System.arraycopy(digest, 0, sectorBuffer, h2Offset + (i * 20), 20)
        }

        val keySpec = SecretKeySpec(partitionKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")

        val nullIv = IvParameterSpec(ByteArray(16))
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, nullIv)
        cipher.doFinal(sectorBuffer, headerOffset, SECTOR_HEADER_SIZE, sectorBuffer, headerOffset)

        val payloadIv = IvParameterSpec(sectorBuffer, headerOffset + 0x3D0, 16)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, payloadIv)
        cipher.doFinal(sectorBuffer, payloadOffset, SECTOR_DATA_SIZE, sectorBuffer, payloadOffset)
    }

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
                val headerBuf = ByteBuffer.allocate(0x100)
                channel.position(0)
                channel.read(headerBuf)
                headerBuf.flip()

                val headerInfo = WiiDiscHeaderParser.parseRvzWiaHeader(headerBuf, channel.size())
                if (!headerInfo.isValid) {
                    throw IOException("Invalid RVZ/WIA header: ${headerInfo.internalTitle}")
                }

                // Ensure isoFileSize reflects proper Wii SL (~4.69 GB) or DL (~8.5 GB) if header was zero/small
                val targetIsoSize = if (headerInfo.isoFileSize >= BinaryUtils.WII_SL_SIZE) {
                    headerInfo.isoFileSize
                } else if (headerInfo.discType == 1) {
                    BinaryUtils.GC_DISC_SIZE
                } else {
                    BinaryUtils.WII_SL_SIZE
                }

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
                    processStreamFullSize(channel, headerInfo, targetIsoSize, writer, progressListener)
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

    private fun processStreamFullSize(
        channel: FileChannel,
        header: WiiDiscHeaderInfo,
        targetIsoSize: Long,
        writer: SplitOutputWriter,
        progressListener: TransferProgressListener?
    ) {
        val chunkSize = header.chunkSize.coerceAtLeast(0x20000) // At least 128 KB per chunk block
        val numChunks = ((targetIsoSize + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)

        val chunkBuffer = ByteArray(chunkSize)
        val compressedBuffer = ByteArray(chunkSize * 2)
        var totalWritten = 0L

        var currentOffset = (0x48L + header.discHeadSize + (header.numPartitions * 32L)).coerceAtLeast(0x80L)
        val lfg = WiiLfgGenerator()

        val startTime = System.currentTimeMillis()
        var lastReportTime = 0L

        for (chunkIdx in 0 until numChunks) {
            val uncompressedChunkLen = minOf(chunkSize.toLong(), targetIsoSize - totalWritten).toInt()
            if (uncompressedChunkLen <= 0) break

            Arrays.fill(chunkBuffer, 0, uncompressedChunkLen, 0.toByte())

            if (currentOffset + 8 <= channel.size()) {
                channel.position(currentOffset)
                val descBuf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                channel.read(descBuf)
                descBuf.flip()

                val dataSize = descBuf.int
                val rvzPackedSize = descBuf.int
                currentOffset += 8

                when {
                    dataSize == 0 -> {
                        // Purge / Zero fill already set
                    }
                    dataSize == uncompressedChunkLen || dataSize == chunkSize -> {
                        if (currentOffset + uncompressedChunkLen <= channel.size()) {
                            channel.position(currentOffset)
                            val readBuf = ByteBuffer.wrap(chunkBuffer, 0, uncompressedChunkLen)
                            channel.read(readBuf)
                        }
                        currentOffset += dataSize
                    }
                    dataSize > 0 -> {
                        val readLen = minOf(dataSize, compressedBuffer.size)
                        if (currentOffset + readLen <= channel.size()) {
                            channel.position(currentOffset)
                            val cBuf = ByteBuffer.wrap(compressedBuffer, 0, readLen)
                            channel.read(cBuf)
                        }
                        currentOffset += dataSize

                        decompressBlock(
                            codec = header.compressionType,
                            compressedData = compressedBuffer,
                            compressedLen = readLen,
                            outputBuffer = chunkBuffer,
                            expectedLen = if (rvzPackedSize > 0) rvzPackedSize else uncompressedChunkLen
                        )

                        if (rvzPackedSize > 0 && header.discType == 2) {
                            unpackRvzChunk(chunkBuffer, rvzPackedSize, uncompressedChunkLen, lfg)
                        }
                    }
                }
            }

            // Inject raw disc header at offset 0
            if (chunkIdx == 0 && header.discHeadBytes.isNotEmpty()) {
                val copyLen = minOf(header.discHeadBytes.size, uncompressedChunkLen)
                System.arraycopy(header.discHeadBytes, 0, chunkBuffer, 0, copyLen)
            }

            writer.write(chunkBuffer, 0, uncompressedChunkLen)
            totalWritten += uncompressedChunkLen

            val now = System.currentTimeMillis()
            if (progressListener != null && (now - lastReportTime >= 250 || totalWritten == targetIsoSize)) {
                lastReportTime = now
                val elapsedSec = (now - startTime).coerceAtLeast(1) / 1000.0
                val speed = totalWritten / elapsedSec
                val eta = if (speed > 0) ((targetIsoSize - totalWritten) / speed).toLong() else null
                progressListener.onProgress(
                    bytesProcessed = totalWritten,
                    totalBytes = targetIsoSize,
                    speedBytesPerSec = speed,
                    etaSeconds = eta,
                    currentFile = writer.currentFileName
                )
            }
        }

        // Pad remainder up to exact targetIsoSize if needed
        while (totalWritten < targetIsoSize) {
            val rem = minOf(chunkSize.toLong(), targetIsoSize - totalWritten).toInt()
            Arrays.fill(chunkBuffer, 0, rem, 0.toByte())
            writer.write(chunkBuffer, 0, rem)
            totalWritten += rem
        }
    }

    private fun decompressBlock(
        codec: Int,
        compressedData: ByteArray,
        compressedLen: Int,
        outputBuffer: ByteArray,
        expectedLen: Int
    ) {
        when (codec) {
            5 -> { // Zstandard
                try {
                    val count = Zstd.decompress(outputBuffer, compressedData)
                    if (count < 0) {
                        ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                            ZstdInputStream(bis).use { zIn -> readFully(zIn, outputBuffer, expectedLen) }
                        }
                    }
                } catch (_: Throwable) {
                    ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                        ZstdInputStream(bis).use { zIn -> readFully(zIn, outputBuffer, expectedLen) }
                    }
                }
            }
            2 -> { // Bzip2
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    BZip2CompressorInputStream(bis).use { bzIn -> readFully(bzIn, outputBuffer, expectedLen) }
                }
            }
            3 -> { // LZMA
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    LZMAInputStream(bis).use { lzIn -> readFully(lzIn, outputBuffer, expectedLen) }
                }
            }
            4 -> { // LZMA2
                ByteArrayInputStream(compressedData, 0, compressedLen).use { bis ->
                    XZInputStream(bis).use { xzIn -> readFully(xzIn, outputBuffer, expectedLen) }
                }
            }
            1 -> { // Purge
                Arrays.fill(outputBuffer, 0, expectedLen, 0.toByte())
            }
            else -> {
                val copyLen = minOf(compressedLen, expectedLen)
                System.arraycopy(compressedData, 0, outputBuffer, 0, copyLen)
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

    private fun unpackRvzChunk(
        buffer: ByteArray,
        packedSize: Int,
        uncompressedTargetLen: Int,
        lfg: WiiLfgGenerator
    ) {
        val numSectors = uncompressedTargetLen / SECTOR_TOTAL_SIZE
        if (numSectors <= 0) return

        val tempPayload = ByteArray(SECTOR_DATA_SIZE)
        for (s in 0 until numSectors) {
            val sectorOffset = s * SECTOR_TOTAL_SIZE
            val payloadOffset = sectorOffset + SECTOR_HEADER_SIZE

            if (payloadOffset + SECTOR_DATA_SIZE <= buffer.size) {
                System.arraycopy(buffer, payloadOffset, tempPayload, 0, SECTOR_DATA_SIZE)

                var isZero = true
                for (b in tempPayload) {
                    if (b.toInt() != 0) {
                        isZero = false
                        break
                    }
                }

                if (!isZero) {
                    encryptWiiCluster(buffer, sectorOffset, COMMON_KEY_RETAIL)
                } else {
                    lfg.fillBuffer(buffer, sectorOffset, SECTOR_TOTAL_SIZE)
                }
            }
        }
    }
}
