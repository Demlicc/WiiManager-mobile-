package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.model.ConsoleSystem
import com.example.model.DiscPart
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class WbfsBootVerification(
    val wbfsMagicOk: Boolean,
    val headerFieldsOk: Boolean,
    val wlbaZeroValid: Boolean,
    val wlbaTableBoundsOk: Boolean,
    val discMagicInBlockZeroOk: Boolean,
    val partitionTableOk: Boolean,
    val regionHeaderPresent: Boolean = false,
    val dataPartitionOffset: Long?,
    val firstClusterCryptoOk: Boolean,
    val firstClusterH3Ok: Boolean,
    val apploaderCryptoOk: Boolean = true,
    val apploaderH3Ok: Boolean = true,
    val mainDolOffset: Long? = null,
    val mainDolCryptoOk: Boolean = true,
    val mainDolH3Ok: Boolean = true,
    val mainDolHeaderValid: Boolean = true,
    val fstOffset: Long? = null,
    val fstCryptoOk: Boolean = true,
    val fstH3Ok: Boolean = true,
    val rvzH3CheckedSubgroups: Int = 0,
    val rvzH3Mismatches: Int = 0,
    val rvzH3FirstMismatchDetail: String? = null,
    val rvzUpdateH3Mismatches: Int = 0,
    val rvzUpdateH3Detail: String? = null,
    val diagnosticDetail: String
) {
    val allChecksPassed: Boolean
        get() = wbfsMagicOk &&
            headerFieldsOk &&
            wlbaZeroValid &&
            wlbaTableBoundsOk &&
            discMagicInBlockZeroOk &&
            partitionTableOk &&
            firstClusterCryptoOk &&
            firstClusterH3Ok &&
            apploaderCryptoOk &&
            apploaderH3Ok &&
            mainDolCryptoOk &&
            mainDolH3Ok &&
            mainDolHeaderValid &&
            fstCryptoOk &&
            fstH3Ok &&
            rvzH3Mismatches == 0
}

data class ConversionResult(
    val outputParts: List<SplitOutputWriter.WrittenPart>,
    val bytesRead: Long,
    val bytesWritten: Long,
    val allocatedBlocks: Int,
    val totalBlocks: Int,
    val bootVerification: WbfsBootVerification? = null
)

object WbfsCodec {

    internal data class RvzH3StatsSnapshot(
        val checkedSubgroups: Int = 0,
        val mismatches: Int = 0,
        val firstMismatchDetail: String? = null,
        val updateMismatches: Int = 0,
        val firstUpdateMismatchDetail: String? = null
    )

    internal data class WbfsStreamBlockSummary(
        val discHeader: ByteArray,
        val wlbaTable: IntArray,
        val hdSecShift: Int,
        val wbfsSecShift: Int,
        val nextPhysicalBlock: Int,
        val totalLogicalBlocks: Int,
        val streamedDiscBytes: Long
    )

    data class WiiPartitionSpan(
        val partOffset: Long,
        val dataOffset: Long,
        val dataSize: Long,
        val partType: Int
    ) {
        val headerEndOffset: Long get() = partOffset + dataOffset
        val endOffset: Long get() = partOffset + dataOffset + dataSize
    }

    data class WiiPartitionLayout(
        val updatePartitions: List<WiiPartitionSpan>,
        val keptPartitions: List<WiiPartitionSpan>
    )

    /**
     * Aligns any WBFS split boundary strictly down to a multiple of the 32 KiB Wii sector size
     * (`0x8000`, also a multiple of 512 B `hd_sec_sz`). For FAT32 4 GiB max (`0xFFFF_FFFF`),
     * this produces the standard `0xFFFF_8000` (4 GiB - 32 KiB = 4,294,934,528 B) boundary.
     */
    fun alignWbfsSplitBytes(requestedBytes: Long): Long {
        if (requestedBytes == Long.MAX_VALUE) return Long.MAX_VALUE
        val mask = BinaryUtils.WII_SECTOR_SIZE - 1L // 0x7FFF
        val aligned = requestedBytes and mask.inv()
        return maxOf(BinaryUtils.WII_SECTOR_SIZE, aligned)
    }

    /**
     * Canonical pure-streaming 1:1 Disc -> WBFS 2 MiB (SL) / 4 MiB (DL) block mapper.
     *
     * Rules strictly enforced for 100% real-Wii boot compatibility:
     * - Logical block 0 (`0x000000..0x1FFFFF`: disc header, partition table `0x40000`, region info `0x4E000`)
     *   is ALWAYS written (`wlba_table[0] == 1`) and NEVER mutated.
     * - No aggressive scrubbing: EVERY non-completely-zero 2 MiB/4 MiB block is preserved intact
     *   (all `raw_data`, Ticket, TMD, Certs, H3 hash tables, `pd[0]`, `pd[1]`, Apploader, `main.dol`, FST).
     * - Physical block indices in `wlba_table` strictly start at `1` (never `0`, since `0` = unused
     *   and physical block `0` is the WBFS header itself).
     */
    private data class PooledWbfsBlock(
        val data: ByteArray,
        val length: Int,
        val streamedDiscBytes: Long
    )

    internal suspend fun streamDiscToWbfsBlocks(
        expectedDiscSize: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        acquireBlockBuffer: (suspend () -> ByteArray)? = null,
        releaseBlockBuffer: ((ByteArray) -> Unit)? = null,
        streamDisc: suspend (emitChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit) -> Long,
        onBlockReady: suspend (blockIdx: Int, physBlock: Int, data: ByteArray, length: Int, streamedDiscBytes: Long) -> Unit
    ): WbfsStreamBlockSummary {
        val isDualLayer = expectedDiscSize > BinaryUtils.WII_SL_SIZE
        val virtualDiscSize = if (isDualLayer) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
        val wbfsSecShift = if (isDualLayer) {
            maxOf(requestedSectorShift, 22)
        } else {
            requestedSectorShift.coerceIn(21, 23)
        }
        val wbfsSecSize = 1 shl wbfsSecShift
        val hdSecShift = 9 // 512 B
        val totalLogicalBlocks = ((virtualDiscSize + wbfsSecSize.toLong() - 1L) / wbfsSecSize.toLong()).toInt()
        val wlbaTable = IntArray(totalLogicalBlocks)
        val discHeader = ByteArray(256)
        var sectorBuffer = acquireBlockBuffer?.invoke() ?: ByteArray(wbfsSecSize)

        var sectorFill = 0
        var currentBlockIdx = 0
        var nextPhysicalBlock = 1 // Strictly starts at 1 (block 0 is WBFS header; 0 in wlba_table = unused)

        suspend fun emitCompletedBlock(streamedBytesSoFar: Long) {
            if (currentBlockIdx >= totalLogicalBlocks) return
            val mustKeep = currentBlockIdx == 0 ||
                !scrubEmptyBlocks ||
                !BinaryUtils.isBufferAllZero(sectorBuffer, wbfsSecSize)
            if (mustKeep) {
                if (nextPhysicalBlock > 0xFFFF) {
                    throw IOException("WBFS physical block index exceeded 16-bit wlba_table capacity")
                }
                wlbaTable[currentBlockIdx] = nextPhysicalBlock
                val handoffBuffer = sectorBuffer
                onBlockReady(currentBlockIdx, nextPhysicalBlock, handoffBuffer, wbfsSecSize, streamedBytesSoFar)
                nextPhysicalBlock++
                if (acquireBlockBuffer != null) {
                    sectorBuffer = acquireBlockBuffer.invoke()
                }
            }
            currentBlockIdx++
            sectorFill = 0
        }

        try {
            val streamedBytes = streamDisc { discOffset, bytes, length ->
                if (discOffset < 256L) {
                    val destOff = discOffset.toInt()
                    val copyLen = minOf(256 - destOff, length)
                    if (copyLen > 0) {
                        System.arraycopy(bytes, 0, discHeader, destOff, copyLen)
                    }
                }
                var srcOff = 0
                while (srcOff < length) {
                    val take = minOf(wbfsSecSize - sectorFill, length - srcOff)
                    System.arraycopy(bytes, srcOff, sectorBuffer, sectorFill, take)
                    sectorFill += take
                    srcOff += take
                    if (sectorFill == wbfsSecSize) {
                        emitCompletedBlock(discOffset + srcOff.toLong())
                    }
                }
            }

            if (expectedDiscSize > 0L && streamedBytes != expectedDiscSize) {
                throw IOException(
                    "1:1 disc stream truncated during WBFS conversion: expected=$expectedDiscSize B, streamed=$streamedBytes B"
                )
            }

            // Flush final partial logical block (e.g., Wii SL ends mid-2 MiB block)
            if (sectorFill > 0 && currentBlockIdx < totalLogicalBlocks) {
                sectorBuffer.fill(0, sectorFill, wbfsSecSize)
                emitCompletedBlock(streamedBytes)
            }

            return WbfsStreamBlockSummary(
                discHeader = discHeader,
                wlbaTable = wlbaTable,
                hdSecShift = hdSecShift,
                wbfsSecShift = wbfsSecShift,
                nextPhysicalBlock = nextPhysicalBlock,
                totalLogicalBlocks = totalLogicalBlocks,
                streamedDiscBytes = streamedBytes
            )
        } finally {
            releaseBlockBuffer?.invoke(sectorBuffer)
        }
    }

    /**
     * Single canonical SAF-backed WBFS writer shared by BOTH ISO->WBFS and RVZ/WIA->1:1-Disc-Stream->WBFS.
     * Guarantees identical byte layout, FAT32 split alignment (`0xFFFF_8000`), non-aggressive block
     * preservation, in-place header patching, and automatic post-write WBFS bootability verification.
     */
    internal suspend fun convertDiscStreamToWbfs(
        context: Context,
        expectedDiscSize: Long,
        sourceBytesRead: Long,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
        progressListener: TransferProgressListener? = null,
        h3StatsProvider: (() -> RvzH3StatsSnapshot)? = null,
        streamDisc: suspend (emitChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit) -> Long
    ): ConversionResult {
        val isDualLayer = expectedDiscSize > BinaryUtils.WII_SL_SIZE
        val virtualDiscSize = if (isDualLayer) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
        val wbfsSecShift = if (isDualLayer) {
            maxOf(requestedSectorShift, 22)
        } else {
            requestedSectorShift.coerceIn(21, 23)
        }
        val wbfsSecSize = 1 shl wbfsSecShift
        val blockZero = ByteArray(wbfsSecSize)
        val alignedSplitBytes = alignWbfsSplitBytes(maxSplitBytes)
        val effectiveBufferBytes = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)

        // Remove any stale split parts (.wbf1..9) from an older conversion in the same game folder
        cleanupStaleWbfsSplitParts(context, targetDir, baseFileName)

        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "wbfs",
            namingStyle = SplitNamingStyle.WBFS,
            maxPartBytes = alignedSplitBytes,
            bufferSizeBytes = effectiveBufferBytes
        )

        val reporter = ThrottledProgressReporter(virtualDiscSize, progressListener)

        try {
            // Physical block 0: reserved for wbfs_head_t (0x000) + wbfs_disc_info_t (0x200) + wlba_table (0x300)
            writer.write(blockZero, 0, wbfsSecSize)

            // Bounded producer-consumer pipeline (capacity = 5 blocks) with reusable ByteArray pool
            // so CPU decompression/hashing/AES (Dispatchers.Default) and USB/SD writes (Dispatchers.IO)
            // run concurrently without blocking each other or churning 2 MiB GC allocations.
            val pipelineCapacity = if (wbfsSecSize <= 2_097_152) 5 else 4
            val bufferPool = Channel<ByteArray>(capacity = pipelineCapacity + 2)
            repeat(pipelineCapacity + 1) {
                bufferPool.trySend(ByteArray(wbfsSecSize))
            }
            val writeChannel = Channel<PooledWbfsBlock>(capacity = pipelineCapacity)

            val summary = coroutineScope {
                val writerJob = launch(Dispatchers.IO) {
                    for (block in writeChannel) {
                        try {
                            writer.write(block.data, 0, block.length)
                            reporter.update(minOf(block.streamedDiscBytes, virtualDiscSize), writer.currentFileName)
                        } finally {
                            bufferPool.trySend(block.data)
                        }
                    }
                }

                try {
                    val produced = withContext(Dispatchers.Default) {
                        streamDiscToWbfsBlocks(
                            expectedDiscSize = expectedDiscSize,
                            requestedSectorShift = wbfsSecShift,
                            scrubEmptyBlocks = scrubEmptyBlocks,
                            acquireBlockBuffer = { bufferPool.receive() },
                            releaseBlockBuffer = { buf -> bufferPool.trySend(buf) },
                            streamDisc = streamDisc
                        ) { _, _, blockData, blockLen, streamedDiscBytes ->
                            writeChannel.send(PooledWbfsBlock(blockData, blockLen, streamedDiscBytes))
                        }
                    }
                    writeChannel.close()
                    writerJob.join()
                    produced
                } catch (t: Throwable) {
                    writeChannel.close(t)
                    writerJob.cancel()
                    throw t
                } finally {
                    bufferPool.close()
                }
            }

            writer.close()

            val totalWbfsBytes = summary.nextPhysicalBlock.toLong() * (1L shl summary.wbfsSecShift)
            val allocatedBlocks = summary.nextPhysicalBlock - 1
            if (allocatedBlocks <= 0) {
                throw IOException("WBFS conversion produced 0 allocated disc blocks")
            }
            if (summary.wlbaTable.isEmpty() || summary.wlbaTable[0] < 1) {
                throw IOException("WBFS wlba_table[0] invalid (${summary.wlbaTable.firstOrNull()}); expected >= 1")
            }
            if (writer.totalBytesWritten != totalWbfsBytes) {
                throw IOException(
                    "WBFS output size mismatch: expected=$totalWbfsBytes B, written=${writer.totalBytesWritten} B"
                )
            }

            val hdSecSize = 1 shl summary.hdSecShift
            val nHdSec = totalWbfsBytes / hdSecSize.toLong()
            populateWbfsHeaderBlock(
                blockZero = blockZero,
                nHdSec = nHdSec,
                hdSecShift = summary.hdSecShift,
                wbfsSecShift = summary.wbfsSecShift,
                discHeader = summary.discHeader,
                wlbaTable = summary.wlbaTable
            )

            val firstDoc = writer.firstPartDocument()
                ?: throw IOException("No WBFS output file was created")
            // Patch at least the full libwbfs wbfs_disc_info_t range (0x000..0x27FF) so trailing
            // DL wlba_table slots are guaranteed zeroed on disk.
            val patchLen = minOf(
                blockZero.size,
                maxOf(hdSecSize + 256 + summary.wlbaTable.size * 2, hdSecSize + 0x2600)
            )
            val patched = tryPatchWbfsHeaderInPlace(context, firstDoc.uri, blockZero, patchLen)
            if (!patched) {
                throw IOException("Storage provider rejected random-write header patching on ${firstDoc.name}")
            }

            val writtenParts = writer.snapshotParts()
            val actualTotalPartBytes = writtenParts.sumOf { it.bytesWritten }
            if (actualTotalPartBytes != totalWbfsBytes || actualTotalPartBytes % wbfsSecSize.toLong() != 0L) {
                throw IOException(
                    "WBFS padding/alignment mismatch: partsTotal=$actualTotalPartBytes B, " +
                        "expected=$totalWbfsBytes B (wbfs_sec_sz=$wbfsSecSize B)"
                )
            }
            val h3Snapshot = h3StatsProvider?.invoke() ?: RvzH3StatsSnapshot()
            val bootCheck = verifyWrittenWbfsBootability(
                context = context,
                writtenParts = writtenParts,
                rvzH3CheckedSubgroups = h3Snapshot.checkedSubgroups,
                rvzH3Mismatches = h3Snapshot.mismatches,
                rvzH3FirstMismatchDetail = h3Snapshot.firstMismatchDetail,
                rvzUpdateH3Mismatches = h3Snapshot.updateMismatches,
                rvzUpdateH3Detail = h3Snapshot.firstUpdateMismatchDetail
            )
            if (!bootCheck.allChecksPassed) {
                throw IOException(bootCheck.diagnosticDetail)
            }

            reporter.update(virtualDiscSize, firstDoc.name ?: "$baseFileName.wbfs", force = true)
            return ConversionResult(
                outputParts = writtenParts,
                bytesRead = sourceBytesRead,
                bytesWritten = totalWbfsBytes,
                allocatedBlocks = allocatedBlocks,
                totalBlocks = summary.totalLogicalBlocks,
                bootVerification = bootCheck
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Converts a raw Wii ISO to authentic WBFS format (single or FAT32-split .wbfs/.wbf1/.wbf2...)
     * through the canonical unified WBFS writer with post-write bootability verification.
     */
    suspend fun convertIsoToWbfs(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        @Suppress("UNUSED_PARAMETER") scrubUpdatePartitions: Boolean = false,
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val sourceTotalSize = sourceParts.sumOf { it.sizeBytes }
        val discHeader = ByteArray(256)
        SplitInputStream(context, sourceParts, bufferSizeBytes = MIN_STREAM_BUFFER_BYTES).use { raw ->
            readExact(raw, discHeader, 256)
        }
        val parsedDisc = DiscHeaderParser.parseNintendoDiscHeader(discHeader, 0)
        if (parsedDisc.system == ConsoleSystem.GAMECUBE) {
            throw IOException("GameCube discs should remain in ISO/CISO format for Nintendont; WBFS is Wii-only.")
        }

        val chunkBufSize = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
        return convertDiscStreamToWbfs(
            context = context,
            expectedDiscSize = sourceTotalSize,
            sourceBytesRead = sourceTotalSize,
            targetDir = targetDir,
            baseFileName = baseFileName,
            maxSplitBytes = maxSplitBytes,
            requestedSectorShift = requestedSectorShift,
            scrubEmptyBlocks = scrubEmptyBlocks,
            ioBufferSizeBytes = chunkBufSize,
            progressListener = progressListener
        ) { emitChunk ->
            var offset = 0L
            val readBuf = ByteArray(chunkBufSize)
            SplitInputStream(context, sourceParts, bufferSizeBytes = chunkBufSize).use { input ->
                while (offset < sourceTotalSize) {
                    currentCoroutineContext().ensureActive()
                    val step = minOf(chunkBufSize.toLong(), sourceTotalSize - offset).toInt()
                    val n = input.read(readBuf, 0, step)
                    if (n < 0) break
                    if (n == 0) continue
                    emitChunk(offset, readBuf, n)
                    offset += n.toLong()
                }
            }
            offset
        }
    }

    /**
     * Reconstructs a full 1:1 Wii ISO (SL or DL) from single or split WBFS parts.
     */
    suspend fun convertWbfsToIso(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long = Long.MAX_VALUE,
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val effectiveBuf = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)
        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "iso",
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = maxSplitBytes,
            bufferSizeBytes = effectiveBuf
        )

        try {
            SplitRandomAccessReader(context, sourceParts).use { reader ->
                val head = ByteArray(16)
                reader.readFully(0L, head)
                val magic = BinaryUtils.readI32BE(head, 0)
                if (magic != BinaryUtils.WBFS_MAGIC_BE) {
                    throw IOException("Invalid WBFS magic bytes")
                }

                val hdSecShift = head[8].toInt() and 0xFF
                val wbfsSecShift = head[9].toInt() and 0xFF
                val hdSecSize = 1 shl hdSecShift
                val wbfsSecSize = 1 shl wbfsSecShift

                val slBlocks = ((BinaryUtils.WII_SL_SIZE + wbfsSecSize - 1L) / wbfsSecSize).toInt()
                val dlBlocks = ((BinaryUtils.WII_DL_SIZE + wbfsSecSize - 1L) / wbfsSecSize).toInt()
                val wlbaRaw = ByteArray(dlBlocks * 2)
                val availWlbaBytes = minOf(wlbaRaw.size.toLong(), reader.totalLength - (hdSecSize + 0x100L)).toInt()
                reader.readFully(hdSecSize.toLong() + 0x100L, wlbaRaw, 0, availWlbaBytes)

                val wlba = IntArray(dlBlocks)
                var hasDlBlocks = false
                val parsedEntries = availWlbaBytes / 2
                for (i in 0 until parsedEntries) {
                    val v = BinaryUtils.readU16BE(wlbaRaw, i * 2)
                    wlba[i] = v
                    if (i >= slBlocks && v != 0) hasDlBlocks = true
                }

                val totalBlocks = if (hasDlBlocks) dlBlocks else slBlocks
                val targetIsoSize = if (hasDlBlocks) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
                val reporter = ThrottledProgressReporter(targetIsoSize, progressListener)

                val copyBuf = ByteArray(minOf(effectiveBuf, wbfsSecSize))
                val zeroBuf = ByteArray(copyBuf.size)
                var writtenTotal = 0L
                var allocatedCount = 0

                for (i in 0 until totalBlocks) {
                    currentCoroutineContext().ensureActive()
                    val remainingDiscBytes = targetIsoSize - writtenTotal
                    if (remainingDiscBytes <= 0L) break
                    val sectorWriteBytes = minOf(wbfsSecSize.toLong(), remainingDiscBytes).toInt()
                    val physBlock = wlba[i]

                    if (physBlock != 0) {
                        allocatedCount++
                        val physOffset = physBlock.toLong() * wbfsSecSize.toLong()
                        var inner = 0
                        while (inner < sectorWriteBytes) {
                            currentCoroutineContext().ensureActive()
                            val chunk = minOf(copyBuf.size, sectorWriteBytes - inner)
                            reader.readFully(physOffset + inner.toLong(), copyBuf, 0, chunk)
                            writer.write(copyBuf, 0, chunk)
                            inner += chunk
                            writtenTotal += chunk.toLong()
                        }
                    } else {
                        var inner = 0
                        while (inner < sectorWriteBytes) {
                            currentCoroutineContext().ensureActive()
                            val chunk = minOf(zeroBuf.size, sectorWriteBytes - inner)
                            writer.write(zeroBuf, 0, chunk)
                            inner += chunk
                            writtenTotal += chunk.toLong()
                        }
                    }
                    reporter.update(writtenTotal, writer.currentFileName)
                }

                writer.close()
                if (writtenTotal != targetIsoSize || writer.totalBytesWritten != targetIsoSize) {
                    throw IOException(
                        "WBFS→ISO size verification failed: expected=$targetIsoSize B, written=${writer.totalBytesWritten} B"
                    )
                }
                reporter.update(targetIsoSize, writer.currentFileName, force = true)
                return ConversionResult(
                    outputParts = writer.snapshotParts(),
                    bytesRead = reader.totalLength,
                    bytesWritten = writtenTotal,
                    allocatedBlocks = allocatedCount,
                    totalBlocks = totalBlocks
                )
            }
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Converts a raw Wii or GameCube ISO to CISO (2 MiB block size, 0x8000 header).
     */
    suspend fun convertIsoToCiso(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long = Long.MAX_VALUE,
        blockSize: Int = 2_097_152, // 2 MiB
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val sourceTotalSize = sourceParts.sumOf { it.sizeBytes }
        val totalBlocks = ((sourceTotalSize + blockSize - 1L) / blockSize).toInt()
            .coerceAtMost(BinaryUtils.CISO_MAX_BLOCKS)

        val cisoHeader = ByteArray(BinaryUtils.CISO_HEADER_SIZE)
        BinaryUtils.writeU32BE(cisoHeader, 0, BinaryUtils.CISO_MAGIC_BE.toLong())
        BinaryUtils.writeU32LE(cisoHeader, 4, blockSize.toLong())

        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "ciso",
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = maxSplitBytes
        )
        val reporter = ThrottledProgressReporter(sourceTotalSize, progressListener)
        val blockBuf = ByteArray(blockSize)
        var usedBlocks = 0
        var processed = 0L

        try {
            writer.write(cisoHeader, 0, cisoHeader.size)

            SplitInputStream(context, sourceParts).use { input ->
                for (i in 0 until totalBlocks) {
                    currentCoroutineContext().ensureActive()
                    val toRead = minOf(blockSize.toLong(), sourceTotalSize - processed).toInt()
                    var got = 0
                    while (got < toRead) {
                        val n = input.read(blockBuf, got, toRead - got)
                        if (n < 0) break
                        if (n == 0) continue
                        got += n
                    }
                    if (got < blockSize) blockBuf.fill(0, got, blockSize)

                    if (i == 0 || !BinaryUtils.isBufferAllZero(blockBuf, blockSize)) {
                        cisoHeader[8 + i] = 1
                        usedBlocks++
                        writer.write(blockBuf, 0, blockSize)
                    } else {
                        cisoHeader[8 + i] = 0
                    }
                    processed += got.toLong()
                    reporter.update(processed, writer.currentFileName)
                }
            }

            writer.close()
            val firstDoc = writer.firstPartDocument()
                ?: throw IOException("No CISO output file created")
            if (!tryPatchWbfsHeaderInPlace(context, firstDoc.uri, cisoHeader, cisoHeader.size)) {
                throw IOException("Failed to patch CISO block map header")
            }

            reporter.update(sourceTotalSize, firstDoc.name ?: "$baseFileName.ciso", force = true)
            return ConversionResult(
                outputParts = writer.snapshotParts(),
                bytesRead = sourceTotalSize,
                bytesWritten = BinaryUtils.CISO_HEADER_SIZE.toLong() + usedBlocks.toLong() * blockSize,
                allocatedBlocks = usedBlocks,
                totalBlocks = totalBlocks
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Expands a CISO container back to a 1:1 raw ISO image.
     */
    suspend fun convertCisoToIso(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long = Long.MAX_VALUE,
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "iso",
            namingStyle = SplitNamingStyle.DOT_INDEX,
            maxPartBytes = maxSplitBytes
        )
        try {
            SplitRandomAccessReader(context, sourceParts).use { reader ->
                val header = ByteArray(BinaryUtils.CISO_HEADER_SIZE)
                reader.readFully(0L, header)
                if (BinaryUtils.readI32BE(header, 0) != BinaryUtils.CISO_MAGIC_BE) {
                    throw IOException("Invalid CISO header magic")
                }
                val blockSize = BinaryUtils.readU32LE(header, 4).toInt()
                val discHdr = ByteArray(256)
                reader.readFully(BinaryUtils.CISO_HEADER_SIZE.toLong(), discHdr)
                val parsed = DiscHeaderParser.parseNintendoDiscHeader(discHdr, 0)

                var highestUsed = 0
                for (i in 0 until BinaryUtils.CISO_MAX_BLOCKS) {
                    if (header[8 + i].toInt() == 1) highestUsed = i
                }
                val targetIsoSize = when (parsed.system) {
                    ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
                    ConsoleSystem.WII -> if (highestUsed.toLong() * blockSize > BinaryUtils.WII_SL_SIZE) {
                        BinaryUtils.WII_DL_SIZE
                    } else {
                        BinaryUtils.WII_SL_SIZE
                    }
                    ConsoleSystem.UNKNOWN -> (highestUsed + 1).toLong() * blockSize
                }

                val totalBlocks = ((targetIsoSize + blockSize - 1L) / blockSize).toInt()
                    .coerceAtMost(BinaryUtils.CISO_MAX_BLOCKS)
                val reporter = ThrottledProgressReporter(targetIsoSize, progressListener)

                val copyBuf = ByteArray(minOf(524_288, blockSize))
                val zeroBuf = ByteArray(copyBuf.size)
                var physicalOffset = BinaryUtils.CISO_HEADER_SIZE.toLong()
                var writtenTotal = 0L
                var usedCount = 0

                for (i in 0 until totalBlocks) {
                    currentCoroutineContext().ensureActive()
                    val remaining = targetIsoSize - writtenTotal
                    if (remaining <= 0L) break
                    val writeLen = minOf(blockSize.toLong(), remaining).toInt()

                    if (header[8 + i].toInt() == 1) {
                        usedCount++
                        var inner = 0
                        while (inner < writeLen) {
                            val chunk = minOf(copyBuf.size, writeLen - inner)
                            reader.readFully(physicalOffset + inner, copyBuf, 0, chunk)
                            writer.write(copyBuf, 0, chunk)
                            inner += chunk
                            writtenTotal += chunk.toLong()
                        }
                        physicalOffset += blockSize.toLong()
                    } else {
                        var inner = 0
                        while (inner < writeLen) {
                            val chunk = minOf(zeroBuf.size, writeLen - inner)
                            writer.write(zeroBuf, 0, chunk)
                            inner += chunk
                            writtenTotal += chunk.toLong()
                        }
                    }
                    reporter.update(writtenTotal, writer.currentFileName)
                }

                writer.close()
                reporter.update(targetIsoSize, writer.currentFileName, force = true)
                return ConversionResult(
                    outputParts = writer.snapshotParts(),
                    bytesRead = reader.totalLength,
                    bytesWritten = writtenTotal,
                    allocatedBlocks = usedCount,
                    totalBlocks = totalBlocks
                )
            }
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    /**
     * Direct CISO -> WBFS streaming conversion without writing an intermediate ISO file.
     */
    suspend fun convertCisoToWbfs(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val alignedSplitBytes = alignWbfsSplitBytes(maxSplitBytes)
        cleanupStaleWbfsSplitParts(context, targetDir, baseFileName)
        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "wbfs",
            namingStyle = SplitNamingStyle.WBFS,
            maxPartBytes = alignedSplitBytes
        )
        try {
            SplitRandomAccessReader(context, sourceParts).use { reader ->
                val cisoHeader = ByteArray(BinaryUtils.CISO_HEADER_SIZE)
                reader.readFully(0L, cisoHeader)
                if (BinaryUtils.readI32BE(cisoHeader, 0) != BinaryUtils.CISO_MAGIC_BE) {
                    throw IOException("Invalid CISO header magic")
                }
                val cisoBlockSize = BinaryUtils.readU32LE(cisoHeader, 4).toInt()
                val discHeader = ByteArray(256)
                reader.readFully(BinaryUtils.CISO_HEADER_SIZE.toLong(), discHeader)
                val parsed = DiscHeaderParser.parseNintendoDiscHeader(discHeader, 0)
                if (parsed.system == ConsoleSystem.GAMECUBE) {
                    throw IOException("GameCube CISO cannot be converted to Wii-only WBFS")
                }

                var highestUsed = 0
                for (i in 0 until BinaryUtils.CISO_MAX_BLOCKS) {
                    if (cisoHeader[8 + i].toInt() == 1) highestUsed = i
                }
                val isDl = highestUsed.toLong() * cisoBlockSize > BinaryUtils.WII_SL_SIZE
                val virtualDiscSize = if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
                val wbfsSecShift = if (isDl) 22 else 21
                val wbfsSecSize = 1 shl wbfsSecShift
                val hdSecShift = 9
                val hdSecSize = 1 shl hdSecShift

                if (cisoBlockSize != wbfsSecSize && cisoBlockSize != 2_097_152) {
                    throw IOException("Unsupported CISO block size ($cisoBlockSize B) for direct WBFS transcoding; convert to ISO first.")
                }

                val totalLogicalBlocks = ((virtualDiscSize + wbfsSecSize - 1L) / wbfsSecSize).toInt()
                val wlbaTable = IntArray(totalLogicalBlocks)
                val blockZero = ByteArray(wbfsSecSize)
                writer.write(blockZero, 0, wbfsSecSize)

                val reporter = ThrottledProgressReporter(virtualDiscSize, progressListener)
                val sectorBuf = ByteArray(wbfsSecSize)
                var nextPhysWbfsBlock = 1

                // Precompute physical offset for each CISO logical block
                val cisoPhysOffsets = LongArray(BinaryUtils.CISO_MAX_BLOCKS) { -1L }
                var physCursor = BinaryUtils.CISO_HEADER_SIZE.toLong()
                for (i in 0 until BinaryUtils.CISO_MAX_BLOCKS) {
                    if (cisoHeader[8 + i].toInt() == 1) {
                        cisoPhysOffsets[i] = physCursor
                        physCursor += cisoBlockSize.toLong()
                    }
                }

                val subBlocksPerWbfs = wbfsSecSize / cisoBlockSize
                for (wbfsIdx in 0 until totalLogicalBlocks) {
                    currentCoroutineContext().ensureActive()
                    var anyPresent = false
                    for (sub in 0 until subBlocksPerWbfs) {
                        val cisoIdx = wbfsIdx * subBlocksPerWbfs + sub
                        val off = if (cisoIdx < cisoPhysOffsets.size) cisoPhysOffsets[cisoIdx] else -1L
                        val destOff = sub * cisoBlockSize
                        if (off >= 0L && off + cisoBlockSize <= reader.totalLength) {
                            reader.readFully(off, sectorBuf, destOff, cisoBlockSize)
                            anyPresent = true
                        } else {
                            sectorBuf.fill(0, destOff, destOff + cisoBlockSize)
                        }
                    }

                    if (anyPresent && (wbfsIdx == 0 || !BinaryUtils.isBufferAllZero(sectorBuf, wbfsSecSize))) {
                        if (nextPhysWbfsBlock > 0xFFFF) {
                            throw IOException("WBFS physical block index exceeded 16-bit wlba_table capacity")
                        }
                        wlbaTable[wbfsIdx] = nextPhysWbfsBlock
                        nextPhysWbfsBlock++
                        writer.write(sectorBuf, 0, wbfsSecSize)
                    }
                    reporter.update(minOf((wbfsIdx + 1L) * wbfsSecSize, virtualDiscSize), writer.currentFileName)
                }

                writer.close()
                val totalWbfsBytes = nextPhysWbfsBlock.toLong() * wbfsSecSize.toLong()
                if (writer.totalBytesWritten != totalWbfsBytes) {
                    throw IOException(
                        "WBFS output size mismatch: expected=$totalWbfsBytes B, written=${writer.totalBytesWritten} B"
                    )
                }
                populateWbfsHeaderBlock(
                    blockZero = blockZero,
                    nHdSec = totalWbfsBytes / hdSecSize.toLong(),
                    hdSecShift = hdSecShift,
                    wbfsSecShift = wbfsSecShift,
                    discHeader = discHeader,
                    wlbaTable = wlbaTable
                )
                val firstDoc = writer.firstPartDocument()
                    ?: throw IOException("No WBFS output created")
                val patchLen = minOf(blockZero.size, maxOf(hdSecSize + 256 + wlbaTable.size * 2, hdSecSize + 0x2600))
                if (!tryPatchWbfsHeaderInPlace(context, firstDoc.uri, blockZero, patchLen)) {
                    throw IOException("Storage provider rejected random-write header patching")
                }

                val writtenParts = writer.snapshotParts()
                val bootCheck = verifyWrittenWbfsBootability(context, writtenParts)
                if (!bootCheck.allChecksPassed) {
                    throw IOException(bootCheck.diagnosticDetail)
                }

                reporter.update(virtualDiscSize, firstDoc.name ?: "$baseFileName.wbfs", force = true)
                return ConversionResult(
                    outputParts = writtenParts,
                    bytesRead = reader.totalLength,
                    bytesWritten = totalWbfsBytes,
                    allocatedBlocks = nextPhysWbfsBlock - 1,
                    totalBlocks = totalLogicalBlocks,
                    bootVerification = bootCheck
                )
            }
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
        }
    }

    internal fun populateWbfsHeaderBlock(
        blockZero: ByteArray,
        nHdSec: Long,
        hdSecShift: Int,
        wbfsSecShift: Int,
        discHeader: ByteArray,
        wlbaTable: IntArray
    ) {
        val hdSecSize = 1 shl hdSecShift
        val wbfsSecSize = 1 shl wbfsSecShift
        val totalPhysBlocks = ((nHdSec * hdSecSize.toLong()) / wbfsSecSize.toLong()).toInt()
        blockZero.fill(0)

        // wbfs_head_t (12 bytes + disc_table)
        // All multi-byte fields are strictly Big-Endian per libwbfs/wit specification:
        //   0x00..0x03: "WBFS" magic
        //   0x04..0x07: n_hd_sec (total 512 B sectors across full virtual WBFS including all split parts)
        //   0x08:       hd_sec_sz_s (9 => 512 B)
        //   0x09:       wbfs_sec_sz_s (21 => 2 MiB SL, 22 => 4 MiB DL)
        //   0x0A..0x0B: padding (0x00, 0x00)
        //   0x0C:       disc_table[0] = 1 (slot 0 occupied)
        BinaryUtils.writeU32BE(blockZero, 0, BinaryUtils.WBFS_MAGIC_BE.toLong())
        BinaryUtils.writeU32BE(blockZero, 4, nHdSec)
        blockZero[8] = hdSecShift.toByte()
        blockZero[9] = wbfsSecShift.toByte()
        blockZero[10] = 0
        blockZero[11] = 0
        blockZero[12] = 1 // Slot 0 occupied

        // wbfs_disc_info_t at offset hdSecSize (0x200):
        //   0x200..0x2FF: 256-byte Wii disc header copy
        //   0x300..:      Big-Endian u16 wlba_table[totalLogicalBlocks]
        System.arraycopy(discHeader, 0, blockZero, hdSecSize, minOf(256, discHeader.size))
        val wlbaStart = hdSecSize + 0x100
        for (i in wlbaTable.indices) {
            val mapped = wlbaTable[i]
            if (mapped < 0 || mapped > 0xFFFF || (totalPhysBlocks > 0 && mapped >= totalPhysBlocks)) {
                throw IOException(
                    "Invalid WBFS wlba_table[$i]=$mapped (totalPhysicalBlocks=$totalPhysBlocks)"
                )
            }
            val pos = wlbaStart + i * 2
            if (pos + 1 < blockZero.size) {
                BinaryUtils.writeU16BE(blockZero, pos, mapped)
            }
        }
        // Note: libwbfs freeblks bitmap at the tail of blockZero uses 0 = block used, 1 = block free.
        // Because single-game .wbfs files are trimmed to exact totalPhysBlocks, every block in
        // [0, totalPhysBlocks) is used (all bits 0), which blockZero.fill(0) guarantees.
    }

    internal fun tryPatchWbfsHeaderInPlace(
        context: Context,
        uri: Uri,
        headerBytes: ByteArray,
        patchLength: Int
    ): Boolean {
        return try {
            var allWritten = false
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                java.io.FileOutputStream(pfd.fileDescriptor).channel.use { channel ->
                    val len = minOf(patchLength, headerBytes.size)
                    val bb = ByteBuffer.wrap(headerBytes, 0, len)
                    var pos = 0L
                    var zeroRetries = 0
                    while (bb.hasRemaining()) {
                        val written = channel.write(bb, pos)
                        if (written < 0) return false
                        if (written == 0) {
                            zeroRetries++
                            if (zeroRetries > 16) return false
                            continue
                        }
                        zeroRetries = 0
                        pos += written.toLong()
                    }
                    channel.force(true)
                    allWritten = (pos == len.toLong())
                }
            } ?: return false
            allWritten
        } catch (_: Exception) {
            false
        }
    }

    internal fun isProtectedEssentialBlock(
        blockIdx: Int,
        blockStart: Long,
        blockEnd: Long,
        keptPartitions: List<WiiPartitionSpan>
    ): Boolean {
        // Logical block 0 always contains disc header (0x00), partition table (0x40000), region info (0x4E000)
        if (blockIdx == 0 || blockStart < 0x50000L) return true
        // Never allow scrubbing any block overlapping a kept partition's unencrypted header
        // (Ticket, TMD, Cert chain, H3 hash table)
        return keptPartitions.any { part ->
            blockStart < part.headerEndOffset && blockEnd > part.partOffset
        }
    }

    internal fun canSafelyScrubBlockForUpdate(
        blockStart: Long,
        blockEnd: Long,
        layout: WiiPartitionLayout,
        scrubbableUpdateOffsets: Set<Long>
    ): Boolean {
        if (blockStart < 0x50000L) return false
        val insideUpdate = layout.updatePartitions.any { u ->
            u.partOffset in scrubbableUpdateOffsets &&
                blockStart >= u.partOffset &&
                blockEnd <= u.endOffset
        }
        if (!insideUpdate) return false
        // Never scrub any block that even partially overlaps a kept partition (Data / Channel / etc.)
        return layout.keptPartitions.none { k ->
            blockStart < k.endOffset && blockEnd > k.partOffset
        }
    }

    /**
     * Removes scrubbed update-partition entries from the Wii partition table at `0x40000` inside
     * logical block 0 so the disc's partition table remains 100% consistent with remaining blocks.
     */
    internal fun sanitizeWiiPartitionTableInBlockZero(
        blockZeroDiscData: ByteArray,
        removedPartitionOffsets: Set<Long>
    ): Boolean {
        if (removedPartitionOffsets.isEmpty() || blockZeroDiscData.size < 0x50000) return false
        var modified = false
        for (g in 0 until 4) {
            val groupEntryPos = 0x40000 + g * 8
            val count = BinaryUtils.readU32BE(blockZeroDiscData, groupEntryPos).toInt().coerceIn(0, 32)
            val tableOff = (BinaryUtils.readU32BE(blockZeroDiscData, groupEntryPos + 4) shl 2)
            if (count == 0 || tableOff < 0x40020L || tableOff + count.toLong() * 8L > blockZeroDiscData.size.toLong()) {
                continue
            }
            val base = tableOff.toInt()
            val keptEntries = ArrayList<Pair<Long, Long>>(count)
            for (p in 0 until count) {
                val rawPartOff = BinaryUtils.readU32BE(blockZeroDiscData, base + p * 8)
                val rawPartType = BinaryUtils.readU32BE(blockZeroDiscData, base + p * 8 + 4)
                val byteOff = rawPartOff shl 2
                if (byteOff !in removedPartitionOffsets) {
                    keptEntries.add(rawPartOff to rawPartType)
                }
            }
            if (keptEntries.size != count) {
                modified = true
                BinaryUtils.writeU32BE(blockZeroDiscData, groupEntryPos, keptEntries.size.toLong())
                if (keptEntries.isEmpty()) {
                    BinaryUtils.writeU32BE(blockZeroDiscData, groupEntryPos + 4, 0L)
                }
                for (i in keptEntries.indices) {
                    BinaryUtils.writeU32BE(blockZeroDiscData, base + i * 8, keptEntries[i].first)
                    BinaryUtils.writeU32BE(blockZeroDiscData, base + i * 8 + 4, keptEntries[i].second)
                }
                for (i in keptEntries.size until count) {
                    BinaryUtils.writeU32BE(blockZeroDiscData, base + i * 8, 0L)
                    BinaryUtils.writeU32BE(blockZeroDiscData, base + i * 8 + 4, 0L)
                }
            }
        }
        return modified
    }

    private fun readWiiPartitionLayout(
        context: Context,
        sourceParts: List<DiscPart>
    ): WiiPartitionLayout {
        val updates = mutableListOf<WiiPartitionSpan>()
        val kept = mutableListOf<WiiPartitionSpan>()
        runCatching {
            SplitRandomAccessReader(context, sourceParts).use { reader ->
                if (reader.totalLength < 0x50000L) return@use
                val groupTable = ByteArray(32)
                reader.readFully(0x40000L, groupTable)
                for (g in 0 until 4) {
                    val count = BinaryUtils.readU32BE(groupTable, g * 8).toInt().coerceIn(0, 32)
                    val tableOff = BinaryUtils.readU32BE(groupTable, g * 8 + 4) shl 2
                    if (count == 0 || tableOff <= 0L || tableOff + count * 8L > reader.totalLength) continue
                    val entries = ByteArray(count * 8)
                    reader.readFully(tableOff, entries)
                    for (p in 0 until count) {
                        val partOff = BinaryUtils.readU32BE(entries, p * 8) shl 2
                        val partType = BinaryUtils.readU32BE(entries, p * 8 + 4).toInt()
                        if (partOff <= 0L || partOff + 0x2C0L > reader.totalLength) continue
                        val partHdr = ByteArray(0x2C0)
                        reader.readFully(partOff, partHdr)
                        val parsedDataOff = BinaryUtils.readU32BE(partHdr, 0x2B8) shl 2
                        val dataOffset = if (parsedDataOff in 0x2C0L..0x200000L) parsedDataOff else 0x20000L
                        val dataSize = BinaryUtils.readU32BE(partHdr, 0x2BC) shl 2
                        if (dataSize > 0L) {
                            val clampedSize = minOf(dataSize, (reader.totalLength - partOff - dataOffset).coerceAtLeast(0L))
                            val span = WiiPartitionSpan(
                                partOffset = partOff,
                                dataOffset = dataOffset,
                                dataSize = clampedSize,
                                partType = partType
                            )
                            if (partType == 1) updates.add(span) else kept.add(span)
                        }
                    }
                }
            }
        }
        return WiiPartitionLayout(updatePartitions = updates, keptPartitions = kept)
    }

    private fun cleanupStaleWbfsSplitParts(
        context: Context,
        targetDir: DocumentFile,
        baseFileName: String
    ) {
        val staleNames = (1..9).map { "$baseFileName.wbf$it" }.toSet()
        SafTreeHelper.deleteMatchingFilesCaseInsensitive(context, targetDir, staleNames)
    }

    /**
     * Reopens written WBFS output part(s) from storage and performs a full Wii-bootability self-check:
     * WBFS magic/header, `wlba_table[0] >= 1` & bounds, Wii disc magic at `+0x18`, partition table
     * at `0x40000`, region header at `0x4E000`, Data Partition Ticket Title Key decryption,
     * Cluster `#0` (`boot.bin`) AES-128-CBC + H0/H1/H2 + `H3[0]`, **`main.dol`** cluster(s) AES +
     * H0/H1/H2 + `H3[dolSubgroup]` + PowerPC DOL header validation, and **`fst.bin`** cluster AES +
     * H0/H1/H2 + `H3[fstSubgroup]`.
     */
    fun verifyWrittenWbfsBootability(
        context: Context,
        writtenParts: List<SplitOutputWriter.WrittenPart>,
        rvzH3CheckedSubgroups: Int = 0,
        rvzH3Mismatches: Int = 0,
        rvzH3FirstMismatchDetail: String? = null,
        rvzUpdateH3Mismatches: Int = 0,
        rvzUpdateH3Detail: String? = null
    ): WbfsBootVerification {
        if (writtenParts.isEmpty()) {
            return WbfsBootVerification(
                wbfsMagicOk = false,
                headerFieldsOk = false,
                wlbaZeroValid = false,
                wlbaTableBoundsOk = false,
                discMagicInBlockZeroOk = false,
                partitionTableOk = false,
                dataPartitionOffset = null,
                firstClusterCryptoOk = false,
                firstClusterH3Ok = false,
                rvzH3CheckedSubgroups = rvzH3CheckedSubgroups,
                rvzH3Mismatches = rvzH3Mismatches,
                rvzH3FirstMismatchDetail = rvzH3FirstMismatchDetail,
                rvzUpdateH3Mismatches = rvzUpdateH3Mismatches,
                rvzUpdateH3Detail = rvzUpdateH3Detail,
                diagnosticDetail = "WBFS-Check FEHLER: Keine Ausgabedateien vorhanden"
            )
        }
        val discParts = writtenParts.mapIndexed { idx, part ->
            DiscPart(
                uriString = part.file.uri.toString(),
                fileName = part.fileName,
                sizeBytes = part.bytesWritten,
                partIndex = idx
            )
        }
        return try {
            SplitRandomAccessReader(context, discParts).use { reader ->
                verifyWbfsBootability(
                    totalLength = reader.totalLength,
                    rvzH3CheckedSubgroups = rvzH3CheckedSubgroups,
                    rvzH3Mismatches = rvzH3Mismatches,
                    rvzH3FirstMismatchDetail = rvzH3FirstMismatchDetail,
                    rvzUpdateH3Mismatches = rvzUpdateH3Mismatches,
                    rvzUpdateH3Detail = rvzUpdateH3Detail
                ) { offset, dest, destOff, len ->
                    reader.readFully(offset, dest, destOff, len)
                }
            }
        } catch (t: Throwable) {
            WbfsBootVerification(
                wbfsMagicOk = false,
                headerFieldsOk = false,
                wlbaZeroValid = false,
                wlbaTableBoundsOk = false,
                discMagicInBlockZeroOk = false,
                partitionTableOk = false,
                dataPartitionOffset = null,
                firstClusterCryptoOk = false,
                firstClusterH3Ok = false,
                rvzH3CheckedSubgroups = rvzH3CheckedSubgroups,
                rvzH3Mismatches = rvzH3Mismatches,
                rvzH3FirstMismatchDetail = rvzH3FirstMismatchDetail,
                rvzUpdateH3Mismatches = rvzUpdateH3Mismatches,
                rvzUpdateH3Detail = rvzUpdateH3Detail,
                diagnosticDetail = "WBFS-Check Ausnahme: ${t.message ?: t::class.java.simpleName}"
            )
        }
    }

    /**
     * Pure-JVM WBFS bootability self-check operating over any random-access reader callback.
     * Verifies WBFS header, `wlba_table`, `0x00..0x50000`, Data partition Ticket/H3, Cluster #0
     * (`boot.bin`), `main.dol` cluster(s) + PowerPC DOL header + H3, and `fst.bin` cluster + H3.
     */
    internal fun verifyWbfsBootability(
        totalLength: Long,
        rvzH3CheckedSubgroups: Int = 0,
        rvzH3Mismatches: Int = 0,
        rvzH3FirstMismatchDetail: String? = null,
        rvzUpdateH3Mismatches: Int = 0,
        rvzUpdateH3Detail: String? = null,
        readAt: (offset: Long, dest: ByteArray, destOffset: Int, length: Int) -> Unit
    ): WbfsBootVerification {
        fun fail(
            wbfsMagicOk: Boolean = false,
            headerFieldsOk: Boolean = false,
            wlbaZeroValid: Boolean = false,
            wlbaTableBoundsOk: Boolean = false,
            discMagicOk: Boolean = false,
            partTableOk: Boolean = false,
            regionOk: Boolean = false,
            dataPartOff: Long? = null,
            firstClusterOk: Boolean = false,
            firstH3Ok: Boolean = false,
            msg: String
        ) = WbfsBootVerification(
            wbfsMagicOk = wbfsMagicOk,
            headerFieldsOk = headerFieldsOk,
            wlbaZeroValid = wlbaZeroValid,
            wlbaTableBoundsOk = wlbaTableBoundsOk,
            discMagicInBlockZeroOk = discMagicOk,
            partitionTableOk = partTableOk,
            regionHeaderPresent = regionOk,
            dataPartitionOffset = dataPartOff,
            firstClusterCryptoOk = firstClusterOk,
            firstClusterH3Ok = firstH3Ok,
            rvzH3CheckedSubgroups = rvzH3CheckedSubgroups,
            rvzH3Mismatches = rvzH3Mismatches,
            rvzH3FirstMismatchDetail = rvzH3FirstMismatchDetail,
            rvzUpdateH3Mismatches = rvzUpdateH3Mismatches,
            rvzUpdateH3Detail = rvzUpdateH3Detail,
            diagnosticDetail = msg
        )

        if (totalLength < 0x1000L) {
            return fail(msg = "WBFS-Check FEHLER: Datei zu klein ($totalLength B)")
        }

        val head512 = ByteArray(512)
        readAt(0L, head512, 0, 512)
        val wbfsMagicOk = BinaryUtils.readI32BE(head512, 0) == BinaryUtils.WBFS_MAGIC_BE
        if (!wbfsMagicOk) {
            return fail(msg = "WBFS-Check FEHLER: Ungültige WBFS-Magic an 0x000")
        }

        val nHdSec = BinaryUtils.readU32BE(head512, 4)
        val hdSecShift = head512[8].toInt() and 0xFF
        val wbfsSecShift = head512[9].toInt() and 0xFF
        val wbfsVersion = head512[10].toInt() and 0xFF
        val slot0Flag = head512[12].toInt() and 0xFF
        val hdSecSize = if (hdSecShift in 9..16) (1 shl hdSecShift) else 0
        val wbfsSecSize = if (wbfsSecShift in 20..24) (1 shl wbfsSecShift) else 0
        val headerFieldsOk = hdSecShift == 9 &&
            wbfsSecShift in 21..23 &&
            wbfsVersion == 0 &&
            slot0Flag == 1 &&
            totalLength % wbfsSecSize.toLong() == 0L &&
            nHdSec == totalLength / hdSecSize.toLong()

        if (hdSecSize == 0 || wbfsSecSize == 0 || totalLength < wbfsSecSize.toLong() * 2L) {
            return fail(
                wbfsMagicOk = true,
                headerFieldsOk = false,
                msg = "WBFS-Check FEHLER: Ungültige Sektorgrößen (hd=$hdSecShift, wbfs=$wbfsSecShift, len=$totalLength)"
            )
        }

        val totalPhysBlocks = (totalLength / wbfsSecSize.toLong()).toInt()
        val maxLogicalBlocks = ((BinaryUtils.WII_DL_SIZE + wbfsSecSize.toLong() - 1L) / wbfsSecSize.toLong()).toInt()
        val discInfoBytes = ByteArray(256 + maxLogicalBlocks * 2)
        val availInfoBytes = minOf(discInfoBytes.size.toLong(), totalLength - hdSecSize.toLong()).toInt()
        readAt(hdSecSize.toLong(), discInfoBytes, 0, availInfoBytes)

        val wlbaCount = ((availInfoBytes - 256).coerceAtLeast(0)) / 2
        val wlba = IntArray(wlbaCount)
        var wlbaTableBoundsOk = true
        val seenPhys = HashSet<Int>()
        for (i in 0 until wlbaCount) {
            val mapped = BinaryUtils.readU16BE(discInfoBytes, 256 + i * 2)
            wlba[i] = mapped
            if (mapped != 0) {
                if (mapped < 1 || mapped >= totalPhysBlocks || !seenPhys.add(mapped)) {
                    wlbaTableBoundsOk = false
                }
            }
        }
        val wlbaZeroValid = wlba.isNotEmpty() && wlba[0] >= 1 && wlba[0] < totalPhysBlocks
        if (!wlbaZeroValid) {
            return fail(
                wbfsMagicOk = true,
                headerFieldsOk = headerFieldsOk,
                wlbaZeroValid = false,
                wlbaTableBoundsOk = wlbaTableBoundsOk,
                msg = "WBFS-Check FEHLER: wlba_table[0]=${wlba.firstOrNull()} (muss >= 1 sein)"
            )
        }

        fun readVirtualDisc(discOffset: Long, dest: ByteArray, length: Int) {
            var pos = discOffset
            var dst = 0
            var rem = length
            while (rem > 0) {
                val blockIdx = (pos / wbfsSecSize.toLong()).toInt()
                val inBlockOff = (pos % wbfsSecSize.toLong()).toInt()
                val step = minOf(rem, wbfsSecSize - inBlockOff)
                val physBlock = if (blockIdx in wlba.indices) wlba[blockIdx] else 0
                if (physBlock in 1 until totalPhysBlocks) {
                    val fileOff = physBlock.toLong() * wbfsSecSize.toLong() + inBlockOff.toLong()
                    readAt(fileOff, dest, dst, step)
                } else {
                    dest.fill(0, dst, dst + step)
                }
                pos += step.toLong()
                dst += step
                rem -= step
            }
        }

        // Verify disc header in logical block 0
        val discHead = ByteArray(256)
        readVirtualDisc(0L, discHead, 256)
        val discMagicOk = BinaryUtils.readI32BE(discHead, 0x18) == BinaryUtils.WII_MAGIC

        // Parse partition table at 0x40000..0x4FFFF and inspect region header at 0x4E000 / 0x4FFFC
        val partRegion = ByteArray(0x10000)
        readVirtualDisc(0x40000L, partRegion, partRegion.size)
        val regionCode = BinaryUtils.readU32BE(partRegion, 0xE000)
        val regionEndMagic = BinaryUtils.readI32BE(partRegion, 0xFFFC)
        val regionHeaderPresent = (regionEndMagic == 0xC3F81A8E.toInt()) || (regionCode in 0L..4L && !BinaryUtils.isBufferAllZero(partRegion.copyOfRange(0xE000, 0xE020)))

        var dataPartOff: Long? = null
        var fallbackPartOff: Long? = null
        var totalPartitions = 0
        for (g in 0 until 4) {
            val count = BinaryUtils.readU32BE(partRegion, g * 8).toInt().coerceIn(0, 32)
            val tableOff = BinaryUtils.readU32BE(partRegion, g * 8 + 4) shl 2
            val rel = tableOff - 0x40000L
            if (count == 0 || rel < 0L || rel + count.toLong() * 8L > partRegion.size.toLong()) continue
            val base = rel.toInt()
            for (p in 0 until count) {
                val pOff = BinaryUtils.readU32BE(partRegion, base + p * 8) shl 2
                val pType = BinaryUtils.readU32BE(partRegion, base + p * 8 + 4).toInt()
                if (pOff >= 0x50000L) {
                    totalPartitions++
                    if (fallbackPartOff == null) fallbackPartOff = pOff
                    if (pType == 0 && dataPartOff == null) dataPartOff = pOff
                }
            }
        }
        val targetPartOff = dataPartOff ?: fallbackPartOff
        val partitionTableOk = totalPartitions > 0 && targetPartOff != null

        if (targetPartOff == null || totalPartitions == 0) {
            return fail(
                wbfsMagicOk = true,
                headerFieldsOk = headerFieldsOk,
                wlbaZeroValid = true,
                wlbaTableBoundsOk = wlbaTableBoundsOk,
                discMagicOk = discMagicOk,
                partTableOk = false,
                regionOk = regionHeaderPresent,
                msg = "WBFS-Check FEHLER: Keine gültige Wii-Partitionstabelle an 0x40000 gefunden " +
                    "(wlba[0]=${wlba[0]}, Magic=${if (discMagicOk) "OK" else "FEHLER"})"
            )
        }

        val sha1 = MessageDigest.getInstance("SHA-1")

        fun verifyClusterAndH3(
            clusterIndex: Long,
            dataStartAbsOff: Long,
            h3StartAbsOff: Long,
            titleKey: ByteArray,
            outDecPayload: ByteArray
        ): Pair<Boolean, Boolean> {
            val subgroupIdx = (clusterIndex / WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong()).toInt()
            val indexInSubgroup = (clusterIndex % WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong()).toInt()
            val encCluster = ByteArray(WiiClusterCrypto.CLUSTER_SIZE)
            readVirtualDisc(
                dataStartAbsOff + clusterIndex * WiiClusterCrypto.CLUSTER_SIZE.toLong(),
                encCluster,
                encCluster.size
            )
            val decHeader = ByteArray(WiiClusterCrypto.HASH_BLOCK_SIZE)
            val cryptoOk = WiiClusterCrypto.decryptAndVerifyCluster(
                encryptedCluster = encCluster,
                clusterOffset = 0,
                clusterIndexInSubgroup = indexInSubgroup,
                partKey = titleKey,
                outDecryptedHeader = decHeader,
                outDecryptedPayload = outDecPayload
            )
            if (!cryptoOk) return false to false

            val expectedH3 = ByteArray(20)
            readVirtualDisc(h3StartAbsOff + subgroupIdx.toLong() * 20L, expectedH3, 20)
            sha1.reset()
            sha1.update(decHeader, WiiClusterCrypto.H2_OFFSET, WiiClusterCrypto.H2_REGION_SIZE)
            val actualH3 = sha1.digest()
            return true to actualH3.contentEquals(expectedH3)
        }

        // Read Data Partition header (Ticket + h3Off + dataOff + dataSize) and verify:
        // 1) Cluster #0 (`boot.bin`) AES-128-CBC + H0/H1/H2 + H3[0]
        // 2) Apploader (`0x2440`, plus Cluster #1 if Apploader extends past `0x7C00`) AES + H0/H1/H2 + H3
        // 3) `main.dol` cluster(s) (from boot.bin +0x420 << 2) AES + H0/H1/H2 + H3 + PowerPC DOL header
        // 4) `fst.bin` cluster (from boot.bin +0x424 << 2) AES + H0/H1/H2 + H3
        var firstClusterCryptoOk = false
        var firstClusterH3Ok = false
        var apploaderCryptoOk = true
        var apploaderH3Ok = true
        var apploaderExtraClusterChecked = false
        var mainDolOffset: Long? = null
        var mainDolClusterIdx: Long? = null
        var mainDolCryptoOk = true
        var mainDolH3Ok = true
        var mainDolHeaderValid = true
        var fstOffset: Long? = null
        var fstClusterIdx: Long? = null
        var fstCryptoOk = true
        var fstH3Ok = true
        val notes = ArrayList<String>()

        try {
            val partHdr = ByteArray(0x2C0)
            readVirtualDisc(targetPartOff, partHdr, partHdr.size)
            val titleKey = WiiClusterCrypto.decryptTitleKeyFromTicket(partHdr, 0)
            val rawH3Off = BinaryUtils.readU32BE(partHdr, 0x2B4) shl 2
            val h3Off = if (rawH3Off in 0x2C0L..0x200000L) rawH3Off else 0x8000L
            val rawDataOff = BinaryUtils.readU32BE(partHdr, 0x2B8) shl 2
            val dataOff = if (rawDataOff in 0x2C0L..0x200000L) rawDataOff else 0x20000L
            val dataStartAbs = targetPartOff + dataOff
            val h3StartAbs = targetPartOff + h3Off

            val cluster0Payload = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE)
            val (c0Crypto, c0H3) = verifyClusterAndH3(0L, dataStartAbs, h3StartAbs, titleKey, cluster0Payload)
            firstClusterCryptoOk = c0Crypto
            firstClusterH3Ok = c0H3
            if (!c0Crypto) {
                notes.add("Cluster#0 AES/H0/H1/H2 FEHLER")
            } else if (!c0H3) {
                notes.add("H2/H3 Mismatch in Cluster 0")
            }

            if (c0Crypto) {
                // Apploader header at 0x2440 inside Cluster #0: +0x14 = size, +0x18 = trailer size
                val apploaderSize = BinaryUtils.readU32BE(cluster0Payload, 0x2454)
                val apploaderTrailer = BinaryUtils.readU32BE(cluster0Payload, 0x2458)
                val apploaderTotalEnd = 0x2440L + 0x20L + apploaderSize + apploaderTrailer
                if (apploaderSize in 1L..0x200000L && apploaderTotalEnd > WiiClusterCrypto.PAYLOAD_SIZE.toLong()) {
                    apploaderExtraClusterChecked = true
                    val apploaderPayload1 = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE)
                    val (appCrypto1, appH3_1) = verifyClusterAndH3(1L, dataStartAbs, h3StartAbs, titleKey, apploaderPayload1)
                    apploaderCryptoOk = appCrypto1
                    apploaderH3Ok = appH3_1
                    if (!appCrypto1) {
                        notes.add("Apploader Cluster#1 AES/H0/H1/H2 FEHLER")
                    } else if (!appH3_1) {
                        notes.add("H2/H3 Mismatch in Cluster 1 (Apploader)")
                    }
                }

                val parsedDolOff = BinaryUtils.readU32BE(cluster0Payload, 0x420) shl 2
                val parsedFstOff = BinaryUtils.readU32BE(cluster0Payload, 0x424) shl 2

                if (parsedDolOff >= 0x440L) {
                    mainDolOffset = parsedDolOff
                    val dolCluster = parsedDolOff / WiiClusterCrypto.PAYLOAD_SIZE.toLong()
                    val dolInCluster = (parsedDolOff % WiiClusterCrypto.PAYLOAD_SIZE.toLong()).toInt()
                    mainDolClusterIdx = dolCluster

                    val dolPayload0 = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE)
                    val (dolCrypto0, dolH3_0) = verifyClusterAndH3(
                        dolCluster,
                        dataStartAbs,
                        h3StartAbs,
                        titleKey,
                        dolPayload0
                    )
                    var dolCryptoAll = dolCrypto0
                    var dolH3All = dolH3_0

                    val dolHeader = ByteArray(0x100)
                    val firstSlice = minOf(0x100, WiiClusterCrypto.PAYLOAD_SIZE - dolInCluster)
                    if (dolCrypto0) {
                        System.arraycopy(dolPayload0, dolInCluster, dolHeader, 0, firstSlice)
                        if (firstSlice < 0x100) {
                            val dolPayload1 = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE)
                            val (dolCrypto1, dolH3_1) = verifyClusterAndH3(
                                dolCluster + 1L,
                                dataStartAbs,
                                h3StartAbs,
                                titleKey,
                                dolPayload1
                            )
                            dolCryptoAll = dolCryptoAll && dolCrypto1
                            dolH3All = dolH3All && dolH3_1
                            if (dolCrypto1) {
                                System.arraycopy(dolPayload1, 0, dolHeader, firstSlice, 0x100 - firstSlice)
                            }
                        }
                    }

                    mainDolCryptoOk = dolCryptoAll
                    mainDolH3Ok = dolH3All
                    if (!dolCryptoAll) {
                        mainDolHeaderValid = false
                        notes.add("main.dol Cluster#$dolCluster AES/H0/H1/H2 FEHLER")
                    } else {
                        if (!dolH3All) {
                            notes.add("H2/H3 Mismatch in Cluster $dolCluster (main.dol)")
                        }
                        // Validate PowerPC DOL header: at least one valid section + MEM1 entry point
                        val entryPoint = BinaryUtils.readU32BE(dolHeader, 0xE0)
                        var hasValidSection = false
                        for (sec in 0 until 18) {
                            val secOff = BinaryUtils.readU32BE(dolHeader, sec * 4)
                            val secAddr = BinaryUtils.readU32BE(dolHeader, 0x48 + sec * 4)
                            val secSize = BinaryUtils.readU32BE(dolHeader, 0x90 + sec * 4)
                            if (secSize > 0L && secOff >= 0x100L && secAddr in 0x8000_0000L..0x817F_FFFFL) {
                                hasValidSection = true
                                break
                            }
                        }
                        mainDolHeaderValid = hasValidSection && entryPoint in 0x8000_0000L..0x817F_FFFFL
                        if (!mainDolHeaderValid) {
                            notes.add("main.dol Header unplausibel (entry=0x${entryPoint.toString(16)})")
                        }
                    }
                }

                if (parsedFstOff >= 0x440L) {
                    fstOffset = parsedFstOff
                    val fCluster = parsedFstOff / WiiClusterCrypto.PAYLOAD_SIZE.toLong()
                    fstClusterIdx = fCluster
                    val fstPayload = ByteArray(WiiClusterCrypto.PAYLOAD_SIZE)
                    val (fCrypto, fH3) = verifyClusterAndH3(fCluster, dataStartAbs, h3StartAbs, titleKey, fstPayload)
                    fstCryptoOk = fCrypto
                    fstH3Ok = fH3
                    if (!fCrypto) {
                        notes.add("FST Cluster#$fCluster AES/H0/H1/H2 FEHLER")
                    } else if (!fH3) {
                        notes.add("H2/H3 Mismatch in Cluster $fCluster (FST)")
                    }
                }
            }
        } catch (t: Throwable) {
            notes.add(t.message ?: t::class.java.simpleName)
        }

        val rvzH3Summary = buildString {
            if (rvzH3CheckedSubgroups > 0) {
                val mismatchNote = if (rvzH3Mismatches > 0) {
                    val where = rvzH3FirstMismatchDetail?.let { " @ $it" }.orEmpty()
                    " ($rvzH3Mismatches Abweichungen$where!)"
                } else {
                    ""
                }
                append(", RVZ-H3=${rvzH3CheckedSubgroups - rvzH3Mismatches}/$rvzH3CheckedSubgroups Subgroups OK$mismatchNote")
            }
            if (rvzUpdateH3Mismatches > 0) {
                val detailNote = rvzUpdateH3Detail?.let { " @ $it" }.orEmpty()
                append(", UpdatePart-H3=$rvzUpdateH3Mismatches Hinweis(e)$detailNote")
            }
        }
        val appSummary = if (apploaderExtraClusterChecked) {
            ", Apploader(Cl#1: AES/H0-2=${if (apploaderCryptoOk) "OK" else "ERR"}, H3=${if (apploaderH3Ok) "OK" else "ERR"})"
        } else {
            ""
        }
        val dolSummary = if (mainDolOffset != null && mainDolClusterIdx != null) {
            ", main.dol@0x${mainDolOffset.toString(16)} (Cl#$mainDolClusterIdx: " +
                "AES/H0-2=${if (mainDolCryptoOk) "OK" else "ERR"}, " +
                "H3=${if (mainDolH3Ok) "OK" else "ERR"}, " +
                "DOL=${if (mainDolHeaderValid) "OK" else "ERR"})"
        } else {
            ""
        }
        val fstSummary = if (fstOffset != null && fstClusterIdx != null) {
            ", FST@0x${fstOffset.toString(16)} (Cl#$fstClusterIdx: " +
                "AES/H0-2=${if (fstCryptoOk) "OK" else "ERR"}, " +
                "H3=${if (fstH3Ok) "OK" else "ERR"})"
        } else {
            ""
        }
        val allOk = wbfsMagicOk &&
            headerFieldsOk &&
            wlbaZeroValid &&
            wlbaTableBoundsOk &&
            discMagicOk &&
            partitionTableOk &&
            firstClusterCryptoOk &&
            firstClusterH3Ok &&
            apploaderCryptoOk &&
            apploaderH3Ok &&
            mainDolCryptoOk &&
            mainDolH3Ok &&
            mainDolHeaderValid &&
            fstCryptoOk &&
            fstH3Ok &&
            rvzH3Mismatches == 0
        val statusPrefix = if (allOk) "WBFS-Check OK" else "WBFS-Check FEHLER"
        val secMiB = wbfsSecSize / (1024 * 1024)
        val detail = "$statusPrefix: Magic=WBFS (${secMiB}MiB), Header=${if (headerFieldsOk) "OK" else "ERR"}, " +
            "wlba[0]=${wlba[0]} (${if (wlbaTableBoundsOk) "Bounds OK" else "Bounds ERR"}), " +
            "DiscMagic=${if (discMagicOk) "OK" else "ERR"}, " +
            "Region@0x4E000=${if (regionHeaderPresent) "OK" else "n/a"}, " +
            "PartTable@0x40000 OK (DataPart@0x${targetPartOff.toString(16)}), " +
            "Cl#0 AES+H0/H1/H2=${if (firstClusterCryptoOk) "OK" else "ERR"}, " +
            "H3[0]=${if (firstClusterH3Ok) "OK" else "ERR"}$appSummary$dolSummary$fstSummary$rvzH3Summary" +
            if (notes.isNotEmpty()) " [${notes.joinToString("; ")}]" else ""

        return WbfsBootVerification(
            wbfsMagicOk = wbfsMagicOk,
            headerFieldsOk = headerFieldsOk,
            wlbaZeroValid = wlbaZeroValid,
            wlbaTableBoundsOk = wlbaTableBoundsOk,
            discMagicInBlockZeroOk = discMagicOk,
            partitionTableOk = partitionTableOk,
            regionHeaderPresent = regionHeaderPresent,
            dataPartitionOffset = targetPartOff,
            firstClusterCryptoOk = firstClusterCryptoOk,
            firstClusterH3Ok = firstClusterH3Ok,
            apploaderCryptoOk = apploaderCryptoOk,
            apploaderH3Ok = apploaderH3Ok,
            mainDolOffset = mainDolOffset,
            mainDolCryptoOk = mainDolCryptoOk,
            mainDolH3Ok = mainDolH3Ok,
            mainDolHeaderValid = mainDolHeaderValid,
            fstOffset = fstOffset,
            fstCryptoOk = fstCryptoOk,
            fstH3Ok = fstH3Ok,
            rvzH3CheckedSubgroups = rvzH3CheckedSubgroups,
            rvzH3Mismatches = rvzH3Mismatches,
            rvzH3FirstMismatchDetail = rvzH3FirstMismatchDetail,
            rvzUpdateH3Mismatches = rvzUpdateH3Mismatches,
            rvzUpdateH3Detail = rvzUpdateH3Detail,
            diagnosticDetail = detail
        )
    }

    private fun readExact(input: java.io.InputStream, dest: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val n = input.read(dest, offset, length - offset)
            if (n < 0) throw IOException("Unexpected EOF while reading disc header")
            if (n == 0) continue
            offset += n
        }
    }
}
