package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.model.ConsoleSystem
import com.example.model.DiscPart
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ConversionResult(
    val outputParts: List<SplitOutputWriter.WrittenPart>,
    val bytesRead: Long,
    val bytesWritten: Long,
    val allocatedBlocks: Int,
    val totalBlocks: Int
)

object WbfsCodec {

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
     * Converts a raw Wii ISO (or CISO via CisoVirtualStream) to authentic WBFS format
     * (single or FAT32-split .wbfs/.wbf1/.wbf2...) using fixed streaming buffers (no OOM).
     */
    suspend fun convertIsoToWbfs(
        context: Context,
        sourceParts: List<DiscPart>,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        scrubUpdatePartitions: Boolean = false,
        ioBufferSizeBytes: Int = 524_288,
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val sourceTotalSize = sourceParts.sumOf { it.sizeBytes }
        val discHeader = ByteArray(256)
        SplitInputStream(context, sourceParts).use { raw ->
            readExact(raw, discHeader, 256)
        }
        val parsedDisc = DiscHeaderParser.parseNintendoDiscHeader(discHeader, 0)
        if (parsedDisc.system == ConsoleSystem.GAMECUBE) {
            throw IOException("GameCube discs should remain in ISO/CISO format for Nintendont; WBFS is Wii-only.")
        }

        val isDualLayer = sourceTotalSize > BinaryUtils.WII_SL_SIZE
        val virtualDiscSize = if (isDualLayer) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE

        // Dual-layer uses >= 4 MiB WBFS sector shift (22) so block count fits cleanly and compactly
        val wbfsSecShift = if (isDualLayer) maxOf(requestedSectorShift, 22) else requestedSectorShift.coerceIn(21, 23)
        val wbfsSecSize = 1 shl wbfsSecShift
        val hdSecShift = 9 // 512 bytes
        val hdSecSize = 1 shl hdSecShift
        val alignedSplitBytes = alignWbfsSplitBytes(maxSplitBytes)

        val totalLogicalBlocks = ((virtualDiscSize + wbfsSecSize - 1L) / wbfsSecSize).toInt()
        val partitionLayout = readWiiPartitionLayout(context, sourceParts)
        val scrubbableUpdateOffsets = if (scrubUpdatePartitions) {
            partitionLayout.updatePartitions
                .filter { u ->
                    u.partOffset >= 0x50000L &&
                        partitionLayout.keptPartitions.none { k -> u.partOffset < k.endOffset && u.endOffset > k.partOffset }
                }
                .map { it.partOffset }
                .toSet()
        } else {
            emptySet()
        }

        // Reserve WBFS block 0 for wbfs_head_t (512 B) + wbfs_disc_info_t (256 B header + wlba_table)
        val wlbaTable = IntArray(totalLogicalBlocks)
        val blockZero = ByteArray(wbfsSecSize)
        System.arraycopy(discHeader, 0, blockZero, hdSecSize, 256)

        val writer = SplitOutputWriter(
            context = context,
            targetDir = targetDir,
            baseName = baseFileName,
            extension = "wbfs",
            namingStyle = SplitNamingStyle.WBFS,
            maxPartBytes = alignedSplitBytes
        )

        val reporter = ThrottledProgressReporter(virtualDiscSize, progressListener)
        val sectorBuffer = ByteArray(wbfsSecSize)
        var nextPhysicalBlock = 1
        var logicalOffset = 0L

        try {
            // Write placeholder block 0 first (will be patched via "rw" FD at end)
            writer.write(blockZero, 0, wbfsSecSize)

            SplitInputStream(context, sourceParts).use { input ->
                val chunkBufSize = ioBufferSizeBytes.coerceIn(65_536, wbfsSecSize)
                for (blockIdx in 0 until totalLogicalBlocks) {
                    currentCoroutineContext().ensureActive()
                    val toRead = minOf(wbfsSecSize.toLong(), maxOf(0L, sourceTotalSize - logicalOffset)).toInt()
                    var bytesInSector = 0
                    if (toRead > 0) {
                        while (bytesInSector < toRead) {
                            val step = minOf(chunkBufSize, toRead - bytesInSector)
                            val n = input.read(sectorBuffer, bytesInSector, step)
                            if (n < 0) break
                            if (n == 0) continue
                            bytesInSector += n
                        }
                    }
                    if (bytesInSector < wbfsSecSize) {
                        sectorBuffer.fill(0, bytesInSector, wbfsSecSize)
                    }

                    // If update partitions are scrubbed, remove their entries from the 0x40000 partition table
                    // inside logical block 0 so IOS never sees dangling partition table references.
                    if (blockIdx == 0 && scrubbableUpdateOffsets.isNotEmpty()) {
                        sanitizeWiiPartitionTableInBlockZero(sectorBuffer, scrubbableUpdateOffsets)
                    }

                    val blockStart = logicalOffset
                    val blockEnd = logicalOffset + wbfsSecSize.toLong()
                    val protectedBlock = isProtectedEssentialBlock(blockIdx, blockStart, blockEnd, partitionLayout.keptPartitions)
                    val inUpdateRegion = scrubbableUpdateOffsets.isNotEmpty() &&
                        canSafelyScrubBlockForUpdate(blockStart, blockEnd, partitionLayout, scrubbableUpdateOffsets)
                    val skipBlock = !protectedBlock && (
                        inUpdateRegion ||
                            (scrubEmptyBlocks && BinaryUtils.isBufferAllZero(sectorBuffer, wbfsSecSize))
                        )

                    if (!skipBlock) {
                        if (nextPhysicalBlock > 0xFFFF) {
                            throw IOException("WBFS physical block index exceeded 16-bit wlba_table capacity")
                        }
                        wlbaTable[blockIdx] = nextPhysicalBlock
                        nextPhysicalBlock++
                        writer.write(sectorBuffer, 0, wbfsSecSize)
                    }

                    logicalOffset += wbfsSecSize.toLong()
                    reporter.update(minOf(logicalOffset, virtualDiscSize), writer.currentFileName)
                }
            }

            writer.close()

            // Build final authentic wbfs_head_t + wbfs_disc_info_t in blockZero
            val totalWbfsBytes = nextPhysicalBlock.toLong() * wbfsSecSize.toLong()
            val allocatedBlocks = nextPhysicalBlock - 1
            if (allocatedBlocks <= 0) {
                throw IOException("WBFS conversion produced 0 allocated disc blocks")
            }
            if (writer.totalBytesWritten != totalWbfsBytes) {
                throw IOException(
                    "WBFS output size mismatch: expected=$totalWbfsBytes B, written=${writer.totalBytesWritten} B"
                )
            }
            val nHdSec = totalWbfsBytes / hdSecSize.toLong()
            populateWbfsHeaderBlock(
                blockZero = blockZero,
                nHdSec = nHdSec,
                hdSecShift = hdSecShift,
                wbfsSecShift = wbfsSecShift,
                discHeader = discHeader,
                wlbaTable = wlbaTable
            )

            val firstDoc = writer.firstPartDocument()
                ?: throw IOException("No WBFS output file was created")

            val patched = tryPatchWbfsHeaderInPlace(context, firstDoc.uri, blockZero, hdSecSize + 256 + wlbaTable.size * 2)
            if (!patched) {
                throw IOException("Storage provider rejected random-write header patching on ${firstDoc.name}")
            }

            reporter.update(virtualDiscSize, firstDoc.name ?: "$baseFileName.wbfs", force = true)
            return ConversionResult(
                outputParts = writer.snapshotParts(),
                bytesRead = sourceTotalSize,
                bytesWritten = totalWbfsBytes,
                allocatedBlocks = allocatedBlocks,
                totalBlocks = totalLogicalBlocks
            )
        } catch (t: Throwable) {
            writer.cleanupAllCreatedFiles()
            throw t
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
        ioBufferSizeBytes: Int = 524_288,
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

                val copyBuf = ByteArray(minOf(ioBufferSizeBytes.coerceIn(65_536, 1_048_576), wbfsSecSize))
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
                if (!tryPatchWbfsHeaderInPlace(context, firstDoc.uri, blockZero, hdSecSize + 256 + wlbaTable.size * 2)) {
                    throw IOException("Storage provider rejected random-write header patching")
                }

                reporter.update(virtualDiscSize, firstDoc.name ?: "$baseFileName.wbfs", force = true)
                return ConversionResult(
                    outputParts = writer.snapshotParts(),
                    bytesRead = reader.totalLength,
                    bytesWritten = totalWbfsBytes,
                    allocatedBlocks = nextPhysWbfsBlock - 1,
                    totalBlocks = totalLogicalBlocks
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
