package com.example.io

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Arrays
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.LZMA2InputStream
import org.tukaani.xz.LZMAInputStream

interface SeekableByteSource {
    val size: Long
    fun readFully(position: Long, dest: ByteArray, offset: Int = 0, length: Int = dest.size)
}

class FileChannelByteSource(private val channel: FileChannel) : SeekableByteSource {
    override val size: Long = channel.size()

    override fun readFully(position: Long, dest: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        if (position < 0L || position + length.toLong() > size) {
            throw IOException(
                "Unexpected EOF reading RVZ/WIA source at offset 0x${position.toString(16)} " +
                    "(requested $length B, file size $size B)"
            )
        }
        val bb = ByteBuffer.wrap(dest, offset, length)
        var cursor = position
        while (bb.hasRemaining()) {
            val read = channel.read(bb, cursor)
            if (read < 0) {
                throw IOException("Short read from RVZ/WIA file at offset 0x${cursor.toString(16)}")
            }
            if (read == 0) continue
            cursor += read.toLong()
        }
    }
}

class ByteArrayByteSource(private val data: ByteArray) : SeekableByteSource {
    override val size: Long = data.size.toLong()

    override fun readFully(position: Long, dest: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        if (position < 0L || position + length.toLong() > size) {
            throw IOException("Unexpected EOF in memory source at 0x${position.toString(16)} (len=$length, size=$size)")
        }
        System.arraycopy(data, position.toInt(), dest, offset, length)
    }
}

data class RvzConversionResult(
    val outputParts: List<SplitOutputWriter.WrittenPart>,
    val totalInputBytes: Long,
    val totalOutputBytes: Long,
    val expectedIsoFileSize: Long,
    val gameId: String,
    val internalTitle: String
)

object RvzWiaDecoder {
    const val COMPRESSION_NONE = 0
    const val COMPRESSION_PURGE = 1
    const val COMPRESSION_BZIP2 = 2
    const val COMPRESSION_LZMA = 3
    const val COMPRESSION_LZMA2 = 4
    const val COMPRESSION_ZSTD = 5

    private data class PartDataDesc(
        val firstSector: Long,
        val nSectors: Long,
        val groupIndex: Int,
        val nGroups: Int
    )

    private data class PartitionEntry(
        val partKey: ByteArray,
        val pd0: PartDataDesc,
        val pd1: PartDataDesc
    )

    private data class RawDataEntry(
        val rawDataOff: Long,
        val rawDataSize: Long,
        val groupIndex: Int,
        val nGroups: Int
    )

    private data class GroupEntry(
        val dataOff: Long,
        val storedSize: Int,
        val isCompressed: Boolean,
        val rvzPackedSize: Int
    )

    private data class ParsedArchive(
        val header: WiiDiscHeaderInfo,
        val partitions: List<PartitionEntry>,
        val rawDataEntries: List<RawDataEntry>,
        val groups: List<GroupEntry>
    )

    private sealed interface DiscRegion {
        val startOffset: Long
        val endOffset: Long

        data class Raw(
            override val startOffset: Long,
            override val endOffset: Long,
            val entry: RawDataEntry
        ) : DiscRegion

        data class Partition(
            override val startOffset: Long,
            override val endOffset: Long,
            val partBaseFirstSector: Long,
            val partEndSector: Long,
            val entry: PartitionEntry
        ) : DiscRegion
    }

    private data class DecodedPartitionGroup(
        val payloads: ByteArray,
        val sectorCount: Int,
        val exceptionLists: List<List<WiaHashException>>
    )

    internal data class WbfsStreamSummary(
        val header: WiiDiscHeaderInfo,
        val discHeader: ByteArray,
        val wlbaTable: IntArray,
        val hdSecShift: Int,
        val wbfsSecShift: Int,
        val nextPhysicalBlock: Int,
        val totalLogicalBlocks: Int,
        val streamedIsoBytes: Long
    )

    suspend fun convertRvzToIso(
        context: Context,
        sourceUri: Uri,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        fallbackFileName: String = "",
        progressListener: TransferProgressListener? = null
    ): RvzConversionResult {
        val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r")
            ?: throw IOException("Cannot open RVZ/WIA source URI (permission denied or unreadable): $sourceUri")

        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val source = FileChannelByteSource(fis.channel)
                val archive = readAndVerifyArchive(source, fallbackFileName)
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
                    val reporter = ThrottledProgressReporter(archive.header.isoFileSize, progressListener)
                    val written = streamDiscAsIso(source, archive) { _, bytes, length ->
                        writer.write(bytes, 0, length)
                        reporter.update(writer.totalBytesWritten, writer.currentFileName)
                    }
                    writer.close()
                    reporter.update(writer.totalBytesWritten, writer.currentFileName, force = true)

                    if (written != archive.header.isoFileSize || writer.totalBytesWritten != archive.header.isoFileSize) {
                        throw IOException(
                            "ISO size verification failed: header isoFileSize=${archive.header.isoFileSize} B, " +
                                "writtenBytes=${writer.totalBytesWritten} B"
                        )
                    }

                    return RvzConversionResult(
                        outputParts = writer.snapshotParts(),
                        totalInputBytes = source.size,
                        totalOutputBytes = writer.totalBytesWritten,
                        expectedIsoFileSize = archive.header.isoFileSize,
                        gameId = archive.header.gameId,
                        internalTitle = archive.header.internalTitle
                    )
                } catch (t: Throwable) {
                    writer.cleanupAllCreatedFiles()
                    throw t
                }
            }
        }
    }

    /**
     * Streams a verified Wii RVZ/WIA archive directly into authentic WBFS format
     * (single or 4 GB FAT32-split `.wbfs` / `.wbf1`) without creating a temporary ISO file.
     * Verifies exact streamed ISO length, non-empty allocated blocks, total WBFS output size,
     * and flushes + syncs all output streams before patching the WBFS header.
     */
    suspend fun convertRvzToWbfs(
        context: Context,
        sourceUri: Uri,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        scrubUpdatePartitions: Boolean = false,
        fallbackFileName: String = "",
        progressListener: TransferProgressListener? = null
    ): ConversionResult {
        val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r")
            ?: throw IOException("Cannot open RVZ/WIA source URI (permission denied or unreadable): $sourceUri")

        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val source = FileChannelByteSource(fis.channel)
                val archive = readAndVerifyArchive(source, fallbackFileName)
                if (archive.header.discType == 1 || (archive.header.gcMagicValid && !archive.header.wiiMagicValid)) {
                    throw IOException("GameCube discs should remain in ISO/CISO format for Nintendont; WBFS is Wii-only.")
                }

                val isDualLayer = archive.header.isoFileSize > BinaryUtils.WII_SL_SIZE
                val wbfsSecShift = if (isDualLayer) {
                    maxOf(requestedSectorShift, 22)
                } else {
                    requestedSectorShift.coerceIn(21, 23)
                }
                val wbfsSecSize = 1 shl wbfsSecShift
                val blockZero = ByteArray(wbfsSecSize)
                val alignedSplitBytes = WbfsCodec.alignWbfsSplitBytes(maxSplitBytes)

                val writer = SplitOutputWriter(
                    context = context,
                    targetDir = targetDir,
                    baseName = baseFileName,
                    extension = "wbfs",
                    namingStyle = SplitNamingStyle.WBFS,
                    maxPartBytes = alignedSplitBytes
                )

                val reporter = ThrottledProgressReporter(archive.header.isoFileSize, progressListener)

                try {
                    // Write placeholder WBFS block 0 (patched via random-write FD after all blocks finish)
                    writer.write(blockZero, 0, wbfsSecSize)

                    val summary = streamArchiveToWbfsBlocks(
                        source = source,
                        archive = archive,
                        requestedSectorShift = requestedSectorShift,
                        scrubEmptyBlocks = scrubEmptyBlocks,
                        scrubUpdatePartitions = scrubUpdatePartitions
                    ) { _, _, blockData, blockLen, streamedDiscBytes ->
                        writer.write(blockData, 0, blockLen)
                        reporter.update(
                            minOf(streamedDiscBytes, archive.header.isoFileSize),
                            writer.currentFileName
                        )
                    }

                    writer.close()

                    val totalWbfsBytes = summary.nextPhysicalBlock.toLong() * (1L shl summary.wbfsSecShift)
                    val allocatedBlocks = summary.nextPhysicalBlock - 1
                    if (allocatedBlocks <= 0) {
                        throw IOException("WBFS conversion produced 0 allocated disc blocks")
                    }
                    if (writer.totalBytesWritten != totalWbfsBytes) {
                        throw IOException(
                            "WBFS output size mismatch: expected=$totalWbfsBytes B, written=${writer.totalBytesWritten} B"
                        )
                    }

                    val hdSecSize = 1 shl summary.hdSecShift
                    val nHdSec = totalWbfsBytes / hdSecSize.toLong()
                    WbfsCodec.populateWbfsHeaderBlock(
                        blockZero = blockZero,
                        nHdSec = nHdSec,
                        hdSecShift = summary.hdSecShift,
                        wbfsSecShift = summary.wbfsSecShift,
                        discHeader = summary.discHeader,
                        wlbaTable = summary.wlbaTable
                    )

                    val firstDoc = writer.firstPartDocument()
                        ?: throw IOException("No WBFS output file was created")
                    val patchLen = hdSecSize + 256 + summary.wlbaTable.size * 2
                    val patched = WbfsCodec.tryPatchWbfsHeaderInPlace(context, firstDoc.uri, blockZero, patchLen)
                    if (!patched) {
                        throw IOException("Storage provider rejected random-write header patching on ${firstDoc.name}")
                    }

                    reporter.update(archive.header.isoFileSize, firstDoc.name ?: "$baseFileName.wbfs", force = true)
                    return ConversionResult(
                        outputParts = writer.snapshotParts(),
                        bytesRead = source.size,
                        bytesWritten = totalWbfsBytes,
                        allocatedBlocks = allocatedBlocks,
                        totalBlocks = summary.totalLogicalBlocks
                    )
                } catch (t: Throwable) {
                    writer.cleanupAllCreatedFiles()
                    throw t
                }
            }
        }
    }

    /**
     * Streams a verified RVZ/WIA archive sequentially from byte offset 0 to exact `isoFileSize`
     * into `onChunk(discOffset, bytes, length)`.
     */
    suspend fun streamArchiveToConsumer(
        source: SeekableByteSource,
        fallbackFileName: String = "",
        onChunk: (discOffset: Long, bytes: ByteArray, length: Int) -> Unit
    ): Pair<WiiDiscHeaderInfo, Long> {
        val archive = readAndVerifyArchive(source, fallbackFileName)
        val written = streamDiscAsIso(source, archive, onChunk)
        return archive.header to written
    }

    internal suspend fun streamArchiveToWbfsConsumer(
        source: SeekableByteSource,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        scrubUpdatePartitions: Boolean = false,
        fallbackFileName: String = "",
        onBlockReady: (blockIdx: Int, physBlock: Int, data: ByteArray, length: Int, streamedDiscBytes: Long) -> Unit
    ): WbfsStreamSummary {
        val archive = readAndVerifyArchive(source, fallbackFileName)
        return streamArchiveToWbfsBlocks(
            source = source,
            archive = archive,
            requestedSectorShift = requestedSectorShift,
            scrubEmptyBlocks = scrubEmptyBlocks,
            scrubUpdatePartitions = scrubUpdatePartitions,
            onBlockReady = onBlockReady
        )
    }

    private suspend fun streamArchiveToWbfsBlocks(
        source: SeekableByteSource,
        archive: ParsedArchive,
        requestedSectorShift: Int,
        scrubEmptyBlocks: Boolean,
        scrubUpdatePartitions: Boolean,
        onBlockReady: (blockIdx: Int, physBlock: Int, data: ByteArray, length: Int, streamedDiscBytes: Long) -> Unit
    ): WbfsStreamSummary {
        val isoFileSize = archive.header.isoFileSize
        val isDualLayer = isoFileSize > BinaryUtils.WII_SL_SIZE
        val virtualDiscSize = if (isDualLayer) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
        val wbfsSecShift = if (isDualLayer) {
            maxOf(requestedSectorShift, 22)
        } else {
            requestedSectorShift.coerceIn(21, 23)
        }
        val wbfsSecSize = 1 shl wbfsSecShift
        val hdSecShift = 9
        val totalLogicalBlocks = ((virtualDiscSize + wbfsSecSize.toLong() - 1L) / wbfsSecSize.toLong()).toInt()
        val wlbaTable = IntArray(totalLogicalBlocks)
        val discHeader = ByteArray(256)
        val sectorBuffer = ByteArray(wbfsSecSize)

        val partInfoRegion = ByteArray(0x10000)
        var partitionLayout = WbfsCodec.WiiPartitionLayout(emptyList(), emptyList())
        var scrubbableUpdateOffsets = emptySet<Long>()
        var parsedPartitionTable = false

        var sectorFill = 0
        var currentBlockIdx = 0
        var nextPhysicalBlock = 1

        fun emitCompletedBlock(streamedBytesSoFar: Long) {
            if (currentBlockIdx >= totalLogicalBlocks) return
            val blockStartOff = currentBlockIdx.toLong() * wbfsSecSize.toLong()
            val blockEndOff = blockStartOff + wbfsSecSize.toLong()

            // When scrubbing update partitions, remove their entries from the 0x40000 partition table
            // inside logical block 0 BEFORE writing block 0 so the table stays 100% consistent.
            if (currentBlockIdx == 0 && scrubUpdatePartitions && scrubbableUpdateOffsets.isNotEmpty()) {
                WbfsCodec.sanitizeWiiPartitionTableInBlockZero(sectorBuffer, scrubbableUpdateOffsets)
            }

            val protectedBlock = WbfsCodec.isProtectedEssentialBlock(
                blockIdx = currentBlockIdx,
                blockStart = blockStartOff,
                blockEnd = blockEndOff,
                keptPartitions = partitionLayout.keptPartitions
            )
            val inUpdateRegion = scrubUpdatePartitions &&
                scrubbableUpdateOffsets.isNotEmpty() &&
                WbfsCodec.canSafelyScrubBlockForUpdate(
                    blockStart = blockStartOff,
                    blockEnd = blockEndOff,
                    layout = partitionLayout,
                    scrubbableUpdateOffsets = scrubbableUpdateOffsets
                )
            val skipBlock = !protectedBlock && (
                inUpdateRegion ||
                    (scrubEmptyBlocks && BinaryUtils.isBufferAllZero(sectorBuffer, wbfsSecSize))
                )

            if (!skipBlock) {
                if (nextPhysicalBlock > 0xFFFF) {
                    throw IOException("WBFS physical block index exceeded 16-bit wlba_table capacity")
                }
                wlbaTable[currentBlockIdx] = nextPhysicalBlock
                onBlockReady(currentBlockIdx, nextPhysicalBlock, sectorBuffer, wbfsSecSize, streamedBytesSoFar)
                nextPhysicalBlock++
            }
            currentBlockIdx++
            sectorFill = 0
        }

        val writtenIsoBytes = streamDiscAsIso(source, archive) { discOffset, bytes, length ->
            // Capture 256-byte disc header at disc offset 0x00..0xFF
            if (discOffset < 256L) {
                val destOff = discOffset.toInt()
                val copyLen = minOf(256 - destOff, length)
                if (copyLen > 0) {
                    System.arraycopy(bytes, 0, discHeader, destOff, copyLen)
                }
            }

            // Always capture Wii partition table region (0x40000..0x4FFFF) so we know both kept
            // partition headers (Ticket/TMD/Cert/H3 protection) and safe update-partition spans.
            if (!parsedPartitionTable) {
                val regionStart = 0x40000L
                val regionEnd = 0x50000L
                val chunkEnd = discOffset + length.toLong()
                val overlapStart = maxOf(discOffset, regionStart)
                val overlapEnd = minOf(chunkEnd, regionEnd)
                if (overlapEnd > overlapStart) {
                    val srcPos = (overlapStart - discOffset).toInt()
                    val dstPos = (overlapStart - regionStart).toInt()
                    val copyLen = (overlapEnd - overlapStart).toInt()
                    System.arraycopy(bytes, srcPos, partInfoRegion, dstPos, copyLen)
                }
                if (chunkEnd >= regionEnd) {
                    partitionLayout = extractWiiPartitionLayout(partInfoRegion, archive)
                    scrubbableUpdateOffsets = if (scrubUpdatePartitions) {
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
                    parsedPartitionTable = true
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

        if (writtenIsoBytes != isoFileSize) {
            throw IOException(
                "RVZ/WIA stream truncated during WBFS conversion: expected=$isoFileSize B, streamed=$writtenIsoBytes B"
            )
        }

        // Flush final partial logical block (e.g., Wii SL ends mid-2 MiB block)
        if (sectorFill > 0 && currentBlockIdx < totalLogicalBlocks) {
            sectorBuffer.fill(0, sectorFill, wbfsSecSize)
            emitCompletedBlock(writtenIsoBytes)
        }

        return WbfsStreamSummary(
            header = archive.header,
            discHeader = discHeader,
            wlbaTable = wlbaTable,
            hdSecShift = hdSecShift,
            wbfsSecShift = wbfsSecShift,
            nextPhysicalBlock = nextPhysicalBlock,
            totalLogicalBlocks = totalLogicalBlocks,
            streamedIsoBytes = writtenIsoBytes
        )
    }

    private fun extractWiiPartitionLayout(
        partInfoRegion: ByteArray,
        archive: ParsedArchive
    ): WbfsCodec.WiiPartitionLayout {
        val updates = mutableListOf<WbfsCodec.WiiPartitionSpan>()
        val kept = mutableListOf<WbfsCodec.WiiPartitionSpan>()
        val partitionBounds = archive.partitions.mapNotNull { part ->
            val starts = listOfNotNull(
                part.pd0.takeIf { it.nSectors > 0L }?.let { it.firstSector * WiiClusterCrypto.CLUSTER_SIZE.toLong() },
                part.pd1.takeIf { it.nSectors > 0L }?.let { it.firstSector * WiiClusterCrypto.CLUSTER_SIZE.toLong() }
            )
            val ends = listOfNotNull(
                part.pd0.takeIf { it.nSectors > 0L }?.let { (it.firstSector + it.nSectors) * WiiClusterCrypto.CLUSTER_SIZE.toLong() },
                part.pd1.takeIf { it.nSectors > 0L }?.let { (it.firstSector + it.nSectors) * WiiClusterCrypto.CLUSTER_SIZE.toLong() }
            )
            if (starts.isEmpty() || ends.isEmpty()) null else starts.min()..ends.max()
        }

        for (g in 0 until 4) {
            val count = BinaryUtils.readU32BE(partInfoRegion, g * 8).toInt().coerceIn(0, 32)
            val tableOff = BinaryUtils.readU32BE(partInfoRegion, g * 8 + 4) shl 2
            val relTableOff = tableOff - 0x40000L
            if (count == 0 || relTableOff < 0L || relTableOff + count * 8L > partInfoRegion.size.toLong()) continue
            val base = relTableOff.toInt()
            for (p in 0 until count) {
                val partOff = BinaryUtils.readU32BE(partInfoRegion, base + p * 8) shl 2
                val partType = BinaryUtils.readU32BE(partInfoRegion, base + p * 8 + 4).toInt()
                if (partOff <= 0L) continue
                val matched = partitionBounds.firstOrNull { bound ->
                    bound.first >= partOff && bound.first <= partOff + 0x200000L
                }
                val dataOffset = if (matched != null) {
                    (matched.first - partOff).coerceAtLeast(0x20000L)
                } else {
                    0x20000L
                }
                val dataSize = if (matched != null) {
                    (matched.last - matched.first).coerceAtLeast(0L)
                } else {
                    0L
                }
                val span = WbfsCodec.WiiPartitionSpan(
                    partOffset = partOff,
                    dataOffset = dataOffset,
                    dataSize = dataSize,
                    partType = partType
                )
                if (partType == 1) updates.add(span) else kept.add(span)
            }
        }
        return WbfsCodec.WiiPartitionLayout(updatePartitions = updates, keptPartitions = kept)
    }

    private fun readAndVerifyArchive(source: SeekableByteSource, fallbackFileName: String): ParsedArchive {
        if (source.size < WiiDiscHeaderParser.FILE_HEAD_SIZE + 0x90) {
            throw IOException("RVZ/WIA file too small (${source.size} B)")
        }
        val initialSize = minOf(source.size, 0x400L).toInt()
        val headBytes = ByteArray(initialSize)
        source.readFully(0L, headBytes, 0, initialSize)

        val header = WiiDiscHeaderParser.parseRvzWiaHeader(headBytes, source.size, fallbackFileName)
        if (!header.isValid) {
            throw IOException(header.diagnosticError ?: "Invalid RVZ/WIA header structure")
        }
        if (header.discHeadSize < WiiDiscHeaderParser.MIN_DISC_HEAD_SIZE) {
            throw IOException("RVZ/WIA disc_head_size (${header.discHeadSize}) too small for table offsets")
        }

        // 1. Read uncompressed wia_part_t array
        val partitions = ArrayList<PartitionEntry>(header.nPart)
        if (header.nPart > 0) {
            val partTableBytes = ByteArray(header.nPart * header.partTSize)
            source.readFully(header.partOff, partTableBytes, 0, partTableBytes.size)
            for (i in 0 until header.nPart) {
                val base = i * header.partTSize
                val key = partTableBytes.copyOfRange(base, base + 16)
                val pd0 = PartDataDesc(
                    firstSector = BinaryUtils.readU32BE(partTableBytes, base + 16),
                    nSectors = BinaryUtils.readU32BE(partTableBytes, base + 20),
                    groupIndex = BinaryUtils.readU32BE(partTableBytes, base + 24).toInt(),
                    nGroups = BinaryUtils.readU32BE(partTableBytes, base + 28).toInt()
                )
                val pd1 = PartDataDesc(
                    firstSector = BinaryUtils.readU32BE(partTableBytes, base + 32),
                    nSectors = BinaryUtils.readU32BE(partTableBytes, base + 36),
                    groupIndex = BinaryUtils.readU32BE(partTableBytes, base + 40).toInt(),
                    nGroups = BinaryUtils.readU32BE(partTableBytes, base + 44).toInt()
                )
                partitions.add(PartitionEntry(key, pd0, pd1))
            }
        }

        // 2. Read & decompress wia_raw_data_t array (24 bytes per entry)
        val rawDataEntries = ArrayList<RawDataEntry>(header.nRawData)
        if (header.nRawData > 0) {
            val expectedRawBytes = header.nRawData * 24
            val compressedRaw = ByteArray(header.rawDataSize)
            source.readFully(header.rawDataOff, compressedRaw, 0, header.rawDataSize)
            val rawTable = decompressTable(header, compressedRaw, expectedRawBytes, "wia_raw_data_t")
            for (i in 0 until header.nRawData) {
                val base = i * 24
                val rawOff = BinaryUtils.readU64BE(rawTable, base)
                val rawSize = BinaryUtils.readU64BE(rawTable, base + 8)
                // Dolphin WiaAndRvz.md spec: the first wia_raw_data_t entry has raw_data_off = 0x80
                // and raw_data_size = 0x4FF80 (or isoSize - 0x80 on GC), while its groups actually
                // span from 0x00000 for 0x50000 bytes. Align raw_data_off down to 0x8000 and add
                // the alignment delta to raw_data_size.
                val alignedOff = rawOff and (WiiClusterCrypto.CLUSTER_SIZE.toLong() - 1L).inv()
                val alignedSize = rawSize + (rawOff - alignedOff)
                rawDataEntries.add(
                    RawDataEntry(
                        rawDataOff = alignedOff,
                        rawDataSize = alignedSize,
                        groupIndex = BinaryUtils.readU32BE(rawTable, base + 16).toInt(),
                        nGroups = BinaryUtils.readU32BE(rawTable, base + 20).toInt()
                    )
                )
            }
        }

        // 3. Read & decompress wia_group_t (8 B) / rvz_group_t (12 B) array
        val groupEntrySize = if (header.isRvz) 12 else 8
        val groups = ArrayList<GroupEntry>(header.nGroups)
        if (header.nGroups > 0) {
            val expectedGroupBytes = header.nGroups * groupEntrySize
            val compressedGroups = ByteArray(header.groupSize)
            source.readFully(header.groupOff, compressedGroups, 0, header.groupSize)
            val groupTable = decompressTable(header, compressedGroups, expectedGroupBytes, "group_table")
            for (i in 0 until header.nGroups) {
                val base = i * groupEntrySize
                val dataOff = BinaryUtils.readU32BE(groupTable, base) shl 2
                val rawSizeField = BinaryUtils.readU32BE(groupTable, base + 4)
                val entry = if (header.isRvz) {
                    val isCompressed = (rawSizeField and 0x80000000L) != 0L
                    val storedSize = (rawSizeField and 0x7FFFFFFFL).toInt()
                    val rvzPackedSize = BinaryUtils.readU32BE(groupTable, base + 8).toInt()
                    GroupEntry(dataOff, storedSize, isCompressed, rvzPackedSize)
                } else {
                    val isCompressed = header.compressionType != COMPRESSION_NONE
                    val storedSize = rawSizeField.toInt()
                    GroupEntry(dataOff, storedSize, isCompressed, 0)
                }
                if (entry.storedSize > 0 && entry.dataOff + entry.storedSize.toLong() > source.size) {
                    throw IOException(
                        "Group #$i points past EOF (offset=0x${entry.dataOff.toString(16)}, " +
                            "size=${entry.storedSize}, fileSize=${source.size})"
                    )
                }
                groups.add(entry)
            }
        }

        return ParsedArchive(header, partitions, rawDataEntries, groups)
    }

    private suspend fun streamDiscAsIso(
        source: SeekableByteSource,
        archive: ParsedArchive,
        onChunk: (discOffset: Long, bytes: ByteArray, length: Int) -> Unit
    ): Long {
        val header = archive.header
        val totalIsoSize = header.isoFileSize
        val regions = ArrayList<DiscRegion>()

        for (raw in archive.rawDataEntries) {
            if (raw.rawDataSize > 0L) {
                regions.add(DiscRegion.Raw(raw.rawDataOff, raw.rawDataOff + raw.rawDataSize, raw))
            }
        }
        for (part in archive.partitions) {
            val starts = listOfNotNull(
                part.pd0.takeIf { it.nSectors > 0L }?.firstSector,
                part.pd1.takeIf { it.nSectors > 0L }?.firstSector
            )
            val ends = listOfNotNull(
                part.pd0.takeIf { it.nSectors > 0L }?.let { it.firstSector + it.nSectors },
                part.pd1.takeIf { it.nSectors > 0L }?.let { it.firstSector + it.nSectors }
            )
            if (starts.isNotEmpty() && ends.isNotEmpty()) {
                val baseSector = starts.min()
                val endSector = ends.max()
                regions.add(
                    DiscRegion.Partition(
                        startOffset = baseSector * WiiClusterCrypto.CLUSTER_SIZE.toLong(),
                        endOffset = endSector * WiiClusterCrypto.CLUSTER_SIZE.toLong(),
                        partBaseFirstSector = baseSector,
                        partEndSector = endSector,
                        entry = part
                    )
                )
            }
        }
        regions.sortBy { it.startOffset }

        // Optional Ticket-derived Title Key fallback if any wia_part_t carries an all-zero part_key
        val needsTicketKeyFallback = archive.partitions.any { BinaryUtils.isBufferAllZero(it.partKey, 16) }
        val partTableBuf = if (needsTicketKeyFallback) ByteArray(0x10000) else null
        var partTableParsed = false
        val pendingPartHeaders = HashMap<Long, ByteArray>() // partOff -> 0x2C0 header buffer
        val ticketKeyByDataStart = HashMap<Long, ByteArray>()

        fun captureChunkForTicketFallback(chunkOffset: Long, chunkBytes: ByteArray, chunkLen: Int) {
            if (!needsTicketKeyFallback || partTableBuf == null) return
            val chunkEnd = chunkOffset + chunkLen.toLong()
            if (!partTableParsed) {
                val overlapStart = maxOf(chunkOffset, 0x40000L)
                val overlapEnd = minOf(chunkEnd, 0x50000L)
                if (overlapEnd > overlapStart) {
                    System.arraycopy(
                        chunkBytes,
                        (overlapStart - chunkOffset).toInt(),
                        partTableBuf,
                        (overlapStart - 0x40000L).toInt(),
                        (overlapEnd - overlapStart).toInt()
                    )
                }
                if (chunkEnd >= 0x50000L) {
                    partTableParsed = true
                    for (g in 0 until 4) {
                        val count = BinaryUtils.readU32BE(partTableBuf, g * 8).toInt().coerceIn(0, 32)
                        val tableOff = BinaryUtils.readU32BE(partTableBuf, g * 8 + 4) shl 2
                        val rel = tableOff - 0x40000L
                        if (count == 0 || rel < 0L || rel + count * 8L > partTableBuf.size.toLong()) continue
                        val base = rel.toInt()
                        for (p in 0 until count) {
                            val partOff = BinaryUtils.readU32BE(partTableBuf, base + p * 8) shl 2
                            if (partOff >= 0x50000L) {
                                pendingPartHeaders[partOff] = ByteArray(0x2C0)
                            }
                        }
                    }
                }
            }
            if (pendingPartHeaders.isNotEmpty()) {
                val completedOffsets = ArrayList<Long>()
                for ((partOff, hdrBuf) in pendingPartHeaders) {
                    val hdrEnd = partOff + hdrBuf.size.toLong()
                    val overlapStart = maxOf(chunkOffset, partOff)
                    val overlapEnd = minOf(chunkEnd, hdrEnd)
                    if (overlapEnd > overlapStart) {
                        System.arraycopy(
                            chunkBytes,
                            (overlapStart - chunkOffset).toInt(),
                            hdrBuf,
                            (overlapStart - partOff).toInt(),
                            (overlapEnd - overlapStart).toInt()
                        )
                    }
                    if (chunkEnd >= hdrEnd) {
                        completedOffsets.add(partOff)
                        runCatching {
                            val rawDataOff = BinaryUtils.readU32BE(hdrBuf, 0x2B8) shl 2
                            val dataOff = if (rawDataOff in 0x2C0L..0x200000L) rawDataOff else 0x20000L
                            val decryptedKey = WiiClusterCrypto.decryptTitleKeyFromTicket(hdrBuf, 0)
                            ticketKeyByDataStart[partOff + dataOff] = decryptedKey
                        }
                    }
                }
                for (done in completedOffsets) {
                    pendingPartHeaders.remove(done)
                }
            }
        }

        val wrappedOnChunk: (Long, ByteArray, Int) -> Unit = { off, bytes, len ->
            if (needsTicketKeyFallback) {
                captureChunkForTicketFallback(off, bytes, len)
            }
            onChunk(off, bytes, len)
        }

        val zeroBuf = ByteArray(262_144)
        var discPos = 0L

        fun emitZeroGap(targetOffset: Long) {
            val cappedTarget = minOf(targetOffset, totalIsoSize)
            while (discPos < cappedTarget) {
                val step = minOf(zeroBuf.size.toLong(), cappedTarget - discPos).toInt()
                wrappedOnChunk(discPos, zeroBuf, step)
                discPos += step.toLong()
            }
        }

        // Ensure first 0x80 bytes always carry dhead[0x80] if first region begins at >= 0x80
        val firstRegionStart = regions.firstOrNull()?.startOffset ?: totalIsoSize
        if (firstRegionStart >= WiiDiscHeaderParser.DHEAD_LENGTH.toLong()) {
            val headLen = minOf(WiiDiscHeaderParser.DHEAD_LENGTH.toLong(), totalIsoSize).toInt()
            wrappedOnChunk(0L, header.discHeadBytes, headLen)
            discPos = headLen.toLong()
        }

        for (region in regions) {
            currentCoroutineContext().ensureActive()
            if (discPos >= totalIsoSize) break
            if (region.startOffset > discPos) {
                emitZeroGap(region.startOffset)
            }
            if (region.endOffset <= discPos) continue

            when (region) {
                is DiscRegion.Raw -> {
                    discPos = streamRawRegion(source, archive, region, discPos, totalIsoSize, wrappedOnChunk)
                }
                is DiscRegion.Partition -> {
                    val effectiveKey = if (BinaryUtils.isBufferAllZero(region.entry.partKey, 16)) {
                        ticketKeyByDataStart[region.startOffset] ?: region.entry.partKey
                    } else {
                        region.entry.partKey
                    }
                    discPos = streamPartitionRegion(
                        source = source,
                        archive = archive,
                        region = region,
                        effectivePartKey = effectiveKey,
                        startDiscPos = discPos,
                        totalIsoSize = totalIsoSize,
                        onChunk = wrappedOnChunk
                    )
                }
            }
        }

        if (discPos < totalIsoSize) {
            emitZeroGap(totalIsoSize)
        }
        return discPos
    }

    private suspend fun streamRawRegion(
        source: SeekableByteSource,
        archive: ParsedArchive,
        region: DiscRegion.Raw,
        startDiscPos: Long,
        totalIsoSize: Long,
        onChunk: (Long, ByteArray, Int) -> Unit
    ): Long {
        val header = archive.header
        val entry = region.entry
        val chunkSize = header.chunkSize
        var discPos = startDiscPos

        for (g in 0 until entry.nGroups) {
            currentCoroutineContext().ensureActive()
            if (discPos >= totalIsoSize) break

            val groupStart = entry.rawDataOff + g.toLong() * chunkSize.toLong()
            val groupLen = minOf(chunkSize.toLong(), entry.rawDataOff + entry.rawDataSize - groupStart).toInt()
            if (groupLen <= 0) break

            val groupEnd = groupStart + groupLen.toLong()
            if (groupEnd <= discPos) continue

            val groupIdx = entry.groupIndex + g
            if (groupIdx !in archive.groups.indices) {
                throw IOException("Raw data group index $groupIdx out of bounds (nGroups=${archive.groups.size})")
            }

            val rawBytes = getRawGroupBytes(
                source = source,
                header = header,
                group = archive.groups[groupIdx],
                expectedLen = groupLen,
                discByteOffset = groupStart
            )

            // Overlay dhead[0x80] if this raw chunk covers disc offset 0x00..0x7F
            if (groupStart < WiiDiscHeaderParser.DHEAD_LENGTH.toLong()) {
                val dheadStart = groupStart.toInt()
                val copyLen = minOf(WiiDiscHeaderParser.DHEAD_LENGTH - dheadStart, groupLen)
                if (copyLen > 0) {
                    System.arraycopy(header.discHeadBytes, dheadStart, rawBytes, 0, copyLen)
                }
            }

            val skipLong = (discPos - groupStart).coerceAtLeast(0L)
            val remainingInGroup = (groupLen.toLong() - skipLong).coerceAtLeast(0L)
            val remainingInDisc = (totalIsoSize - discPos).coerceAtLeast(0L)
            val writable = minOf(remainingInGroup, remainingInDisc).toInt()
            val skip = skipLong.toInt()
            if (writable > 0) {
                if (skip == 0) {
                    onChunk(discPos, rawBytes, writable)
                } else {
                    val slice = rawBytes.copyOfRange(skip, skip + writable)
                    onChunk(discPos, slice, writable)
                }
                discPos += writable.toLong()
            }
        }
        return discPos
    }

    private suspend fun streamPartitionRegion(
        source: SeekableByteSource,
        archive: ParsedArchive,
        region: DiscRegion.Partition,
        effectivePartKey: ByteArray,
        startDiscPos: Long,
        totalIsoSize: Long,
        onChunk: (Long, ByteArray, Int) -> Unit
    ): Long {
        val header = archive.header
        val pd0 = region.entry.pd0
        val pd1 = region.entry.pd1
        val pd0Start = pd0.firstSector
        val pd0End = pd0.firstSector + pd0.nSectors
        val pd1Start = pd1.firstSector
        val pd1End = pd1.firstSector + pd1.nSectors
        val partBaseFirstSector = region.partBaseFirstSector
        val totalPartSectors = region.partEndSector - partBaseFirstSector
        val sectorsPerGroup = maxOf(1, header.chunkSize / WiiClusterCrypto.CLUSTER_SIZE)
        var discPos = startDiscPos

        val subgroupPayloads = ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.PAYLOAD_SIZE)
        val encryptedSubgroup = ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE)
        var cachedGroupIdx = -1
        var cachedGroup: DecodedPartitionGroup? = null

        var sectorFromPartBase = 0L
        while (sectorFromPartBase < totalPartSectors && discPos < totalIsoSize) {
            currentCoroutineContext().ensureActive()
            val subCount = minOf(
                WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong(),
                totalPartSectors - sectorFromPartBase
            ).toInt()
            val subgroupStartAbsSector = partBaseFirstSector + sectorFromPartBase
            val subgroupExceptions = ArrayList<WiaHashException>()
            Arrays.fill(subgroupPayloads, 0, subCount * WiiClusterCrypto.PAYLOAD_SIZE, 0.toByte())

            var anySectorCovered = false
            var subIdx = 0
            while (subIdx < subCount) {
                val absSector = subgroupStartAbsSector + subIdx.toLong()
                val activePd = when {
                    pd0.nSectors > 0L && absSector in pd0Start until pd0End -> pd0
                    pd1.nSectors > 0L && absSector in pd1Start until pd1End -> pd1
                    else -> null
                }

                if (activePd == null) {
                    // Unmapped gap sector between pd0 and pd1
                    subIdx++
                    continue
                }

                anySectorCovered = true
                val absSectorInPd = absSector - activePd.firstSector
                val relGroupIdx = (absSectorInPd / sectorsPerGroup.toLong()).toInt()
                val sectorInGroup = (absSectorInPd % sectorsPerGroup.toLong()).toInt()
                val groupIdx = activePd.groupIndex + relGroupIdx
                if (groupIdx !in archive.groups.indices) {
                    throw IOException(
                        "Partition group index $groupIdx out of bounds (nGroups=${archive.groups.size})"
                    )
                }

                val groupStartInPd = relGroupIdx.toLong() * sectorsPerGroup.toLong()
                val sectorsInThisGroup = minOf(sectorsPerGroup.toLong(), activePd.nSectors - groupStartInPd).toInt()
                val groupAbsStartSector = activePd.firstSector + groupStartInPd
                val partitionDataByteOffset =
                    (groupAbsStartSector - partBaseFirstSector) * WiiClusterCrypto.PAYLOAD_SIZE.toLong()

                val existingCached = cachedGroup
                val decoded = if (cachedGroupIdx == groupIdx && existingCached != null) {
                    existingCached
                } else {
                    val fresh = decodePartitionGroup(
                        source = source,
                        header = header,
                        group = archive.groups[groupIdx],
                        sectorsInGroup = sectorsInThisGroup,
                        partitionDataByteOffset = partitionDataByteOffset
                    )
                    cachedGroupIdx = groupIdx
                    cachedGroup = fresh
                    fresh
                }

                val remainingInPd = (activePd.nSectors - absSectorInPd).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val takeSectors = minOf(subCount - subIdx, decoded.sectorCount - sectorInGroup, remainingInPd)
                if (takeSectors <= 0) {
                    throw IOException("Partition group #$groupIdx yielded 0 sectors at sector $absSector")
                }

                System.arraycopy(
                    decoded.payloads,
                    sectorInGroup * WiiClusterCrypto.PAYLOAD_SIZE,
                    subgroupPayloads,
                    subIdx * WiiClusterCrypto.PAYLOAD_SIZE,
                    takeSectors * WiiClusterCrypto.PAYLOAD_SIZE
                )

                // Map wia_except_list_t entries cleanly for both small RVZ chunks (< 64 clusters)
                // and full/multi-subgroup chunks (>= 64 clusters) without double-offsetting.
                if (decoded.exceptionLists.isNotEmpty()) {
                    val exceptListIdx = if (decoded.exceptionLists.size == 1) {
                        0
                    } else {
                        (sectorInGroup / WiiClusterCrypto.SUBGROUP_CLUSTERS)
                            .coerceIn(0, decoded.exceptionLists.lastIndex)
                    }
                    val baseClusterInList = if (sectorsPerGroup < WiiClusterCrypto.SUBGROUP_CLUSTERS) {
                        sectorInGroup
                    } else {
                        sectorInGroup % WiiClusterCrypto.SUBGROUP_CLUSTERS
                    }
                    val sliceEndClusterInList = baseClusterInList + takeSectors
                    for (exc in decoded.exceptionLists[exceptListIdx]) {
                        val excClusterInList = exc.offset / WiiClusterCrypto.HASH_BLOCK_SIZE
                        val inHeaderOff = exc.offset % WiiClusterCrypto.HASH_BLOCK_SIZE
                        if (excClusterInList in baseClusterInList until sliceEndClusterInList) {
                            val targetSubCluster = subIdx + (excClusterInList - baseClusterInList)
                            subgroupExceptions.add(
                                WiaHashException(
                                    offset = targetSubCluster * WiiClusterCrypto.HASH_BLOCK_SIZE + inHeaderOff,
                                    hash20 = exc.hash20
                                )
                            )
                        }
                    }
                }

                subIdx += takeSectors
            }

            val subgroupBytesLong = subCount.toLong() * WiiClusterCrypto.CLUSTER_SIZE.toLong()
            if (!anySectorCovered) {
                // Entire 64-cluster subgroup sits in an unmapped gap between pd0 and pd1
                Arrays.fill(encryptedSubgroup, 0, subgroupBytesLong.toInt(), 0.toByte())
            } else {
                // Every covered Wii partition subgroup (including data_size == 0 zero-payload groups!)
                // MUST receive full H0/H1/H2 hash-tree reconstruction + AES-128-CBC encryption.
                WiiClusterCrypto.buildAndEncryptSubgroup(
                    decryptedPayloads = subgroupPayloads,
                    clusterCount = subCount,
                    partKey = effectivePartKey,
                    exceptions = subgroupExceptions,
                    outClusters = encryptedSubgroup
                )
            }

            val subgroupStartDiscOff = subgroupStartAbsSector * WiiClusterCrypto.CLUSTER_SIZE.toLong()
            val skipLong = (discPos - subgroupStartDiscOff).coerceAtLeast(0L)
            val remainingInSubgroup = (subgroupBytesLong - skipLong).coerceAtLeast(0L)
            val remainingInDisc = (totalIsoSize - discPos).coerceAtLeast(0L)
            val writable = minOf(remainingInSubgroup, remainingInDisc).toInt()
            val skip = skipLong.toInt()
            if (writable > 0) {
                if (skip == 0) {
                    onChunk(discPos, encryptedSubgroup, writable)
                } else {
                    val slice = encryptedSubgroup.copyOfRange(skip, skip + writable)
                    onChunk(discPos, slice, writable)
                }
                discPos += writable.toLong()
            }

            sectorFromPartBase += subCount.toLong()
        }

        return discPos
    }

    private fun getRawGroupBytes(
        source: SeekableByteSource,
        header: WiiDiscHeaderInfo,
        group: GroupEntry,
        expectedLen: Int,
        discByteOffset: Long
    ): ByteArray {
        if (group.storedSize == 0) {
            return ByteArray(expectedLen)
        }
        val stored = ByteArray(group.storedSize)
        source.readFully(group.dataOff, stored, 0, group.storedSize)

        val decompressed = if (group.isCompressed) {
            val targetDecompLen = if (header.isRvz && group.rvzPackedSize > 0) group.rvzPackedSize else expectedLen
            decompressBlock(header, stored, targetDecompLen)
        } else {
            stored
        }

        return if (header.isRvz && group.rvzPackedSize > 0) {
            if (decompressed.size < group.rvzPackedSize) {
                throw IOException(
                    "RVZ raw group truncated before unpack: got ${decompressed.size} B, expected rvzPackedSize=${group.rvzPackedSize} B"
                )
            }
            rvzUnpack(
                packed = decompressed,
                startOffset = 0,
                endOffset = decompressed.size,
                targetLen = expectedLen,
                dataOffset = discByteOffset,
                prngAlignment = WiiClusterCrypto.CLUSTER_SIZE
            )
        } else {
            if (decompressed.size < expectedLen) {
                throw IOException("Raw group underflow: got ${decompressed.size} B, expected $expectedLen B")
            }
            if (decompressed.size == expectedLen) decompressed else decompressed.copyOf(expectedLen)
        }
    }

    private fun decodePartitionGroup(
        source: SeekableByteSource,
        header: WiiDiscHeaderInfo,
        group: GroupEntry,
        sectorsInGroup: Int,
        partitionDataByteOffset: Long
    ): DecodedPartitionGroup {
        val expectedPayloadBytes = sectorsInGroup * WiiClusterCrypto.PAYLOAD_SIZE
        // Dolphin WiaAndRvz.md spec: data_size == 0 in a Wii partition group means EVERY byte of the
        // decompressed & unpacked (decrypted) 0x7C00 payload is 0x00 and there are 0 hash exceptions.
        // These clusters MUST still be hashed (H0/H1/H2) and AES-128-CBC encrypted!
        if (group.storedSize == 0) {
            return DecodedPartitionGroup(
                payloads = ByteArray(expectedPayloadBytes),
                sectorCount = sectorsInGroup,
                exceptionLists = emptyList()
            )
        }

        val stored = ByteArray(group.storedSize)
        source.readFully(group.dataOff, stored, 0, group.storedSize)

        // Dolphin WiaAndRvz.md spec: chunk_size / 0x200000 exception lists per group (even on
        // the trailing group of a partition), or 1 when chunk_size < 0x200000 (RVZ small chunks).
        val numExceptLists = maxOf(
            1,
            header.chunkSize / (WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE)
        )

        // For PURGE compression, exception lists sit uncompressed ahead of PURGE segments
        if (group.isCompressed && header.compressionType == COMPRESSION_PURGE) {
            val (lists, afterExcept) = parseExceptionLists(stored, numExceptLists)
            val dataStart = (afterExcept + 3) and 3.inv()
            if (dataStart !in 0..stored.size) {
                throw IOException("PURGE partition exception list out of bounds (dataStart=$dataStart, size=${stored.size})")
            }
            val purgeData = stored.copyOfRange(dataStart, stored.size)
            val payloads = decompressPurge(purgeData, expectedPayloadBytes)
            return DecodedPartitionGroup(payloads, sectorsInGroup, lists)
        }

        val fullUnpacked = if (group.isCompressed) {
            decompressBlock(header, stored, expectedSize = null)
        } else {
            stored
        }

        val (lists, afterExcept) = parseExceptionLists(fullUnpacked, numExceptLists)
        val alignedAfterExcept = (afterExcept + 3) and 3.inv()
        // Per Dolphin WIABlob.cpp & WiaAndRvz.md:
        // In RVZ, bit 31 of rvz_group_t.data_size selects whether THIS group uses header.compressionType
        // (bit 31 = 1) or falls back to COMPRESSION_NONE (bit 31 = 0, e.g. incompressible PRNG seeds).
        // 4-byte alignment padding after wia_except_list_t is written whenever the group's EFFECTIVE
        // compression method is NONE or PURGE.
        val effectiveMethod = if (!header.isRvz || group.isCompressed) {
            header.compressionType
        } else {
            COMPRESSION_NONE
        }
        val expectsAlignmentPadding =
            effectiveMethod == COMPRESSION_NONE || effectiveMethod == COMPRESSION_PURGE

        val dataStart = when {
            header.isRvz && group.rvzPackedSize > 0 -> {
                when {
                    expectsAlignmentPadding && fullUnpacked.size - alignedAfterExcept == group.rvzPackedSize -> alignedAfterExcept
                    !expectsAlignmentPadding && fullUnpacked.size - afterExcept == group.rvzPackedSize -> afterExcept
                    fullUnpacked.size - alignedAfterExcept == group.rvzPackedSize -> alignedAfterExcept
                    fullUnpacked.size - afterExcept == group.rvzPackedSize -> afterExcept
                    expectsAlignmentPadding -> alignedAfterExcept
                    else -> afterExcept
                }
            }
            fullUnpacked.size - afterExcept == expectedPayloadBytes -> afterExcept
            fullUnpacked.size - alignedAfterExcept == expectedPayloadBytes -> alignedAfterExcept
            expectsAlignmentPadding -> alignedAfterExcept
            else -> afterExcept
        }

        if (dataStart !in 0..fullUnpacked.size) {
            throw IOException(
                "Invalid partition dataStart=$dataStart after parsing $numExceptLists exception list(s) " +
                    "(buffer size=${fullUnpacked.size})"
            )
        }

        val payloads = if (header.isRvz && group.rvzPackedSize > 0) {
            val endLimit = fullUnpacked.size
            if (dataStart > endLimit) {
                throw IOException(
                    "RVZ partition group truncated: buffer=${fullUnpacked.size} B, " +
                        "dataStart=$dataStart, rvzPackedSize=${group.rvzPackedSize}"
                )
            }
            // Per Dolphin WiaAndRvz.md: PRNG junk in both raw data and decrypted Wii partitions
            // resets on 32 KiB (0x8000) boundaries relative to the start of the raw data / partition.
            rvzUnpack(
                packed = fullUnpacked,
                startOffset = dataStart,
                endOffset = endLimit,
                targetLen = expectedPayloadBytes,
                dataOffset = partitionDataByteOffset,
                prngAlignment = WiiClusterCrypto.CLUSTER_SIZE
            )
        } else {
            val avail = fullUnpacked.size - dataStart
            if (avail < expectedPayloadBytes) {
                throw IOException(
                    "Partition group payload truncated: available=$avail B, expected=$expectedPayloadBytes B " +
                        "(dataStart=$dataStart, sectors=$sectorsInGroup)"
                )
            }
            fullUnpacked.copyOfRange(dataStart, dataStart + expectedPayloadBytes)
        }

        return DecodedPartitionGroup(payloads, sectorsInGroup, lists)
    }

    internal fun parseExceptionLists(
        data: ByteArray,
        numLists: Int
    ): Pair<List<List<WiaHashException>>, Int> {
        var cursor = 0
        val result = ArrayList<List<WiaHashException>>(numLists)
        for (listIdx in 0 until numLists) {
            if (cursor + 2 > data.size) {
                throw IOException("Truncated wia_except_list_t #$listIdx header at offset $cursor (size=${data.size})")
            }
            val nExceptions = BinaryUtils.readU16BE(data, cursor)
            cursor += 2
            val neededBytes = nExceptions * 22
            if (cursor + neededBytes > data.size) {
                throw IOException(
                    "Truncated wia_except_list_t #$listIdx ($nExceptions entries need $neededBytes B at $cursor, size=${data.size})"
                )
            }
            val list = ArrayList<WiaHashException>(nExceptions)
            for (e in 0 until nExceptions) {
                val off = BinaryUtils.readU16BE(data, cursor)
                val hash = data.copyOfRange(cursor + 2, cursor + 22)
                list.add(WiaHashException(off, hash))
                cursor += 22
            }
            result.add(list)
        }
        return result to cursor
    }

    internal fun rvzUnpack(
        packed: ByteArray,
        startOffset: Int,
        endOffset: Int,
        targetLen: Int,
        dataOffset: Long,
        prngAlignment: Int
    ): ByteArray {
        val output = ByteArray(targetLen)
        val lfg = WiiLfgGenerator()
        var inPos = startOffset
        var outPos = 0
        var currentDataOffset = dataOffset

        while (outPos < targetLen) {
            if (inPos + 4 > endOffset) {
                throw IOException(
                    "RVZ packed stream ended prematurely at inPos=$inPos/$endOffset (unpacked $outPos/$targetLen B)"
                )
            }
            val sizeField = BinaryUtils.readU32BE(packed, inPos)
            inPos += 4
            val isPrng = (sizeField and 0x80000000L) != 0L
            val segSize = (sizeField and 0x7FFFFFFFL).toInt()
            if (segSize <= 0 || outPos + segSize > targetLen) {
                throw IOException(
                    "Invalid RVZ packed segment size=$segSize at inPos=$inPos (outPos=$outPos, targetLen=$targetLen)"
                )
            }

            if (isPrng) {
                if (inPos + WiiLfgGenerator.SEED_BYTES > endOffset) {
                    throw IOException(
                        "RVZ packed PRNG seed truncated at inPos=$inPos/$endOffset (need ${WiiLfgGenerator.SEED_BYTES} B)"
                    )
                }
                lfg.initializeFromSeedBytes(packed, inPos)
                inPos += WiiLfgGenerator.SEED_BYTES
                val alignOff = (currentDataOffset % prngAlignment.toLong()).toInt()
                lfg.forwardBytes(alignOff)
                lfg.fillBytes(output, outPos, segSize)
            } else {
                if (inPos + segSize > endOffset) {
                    throw IOException(
                        "RVZ packed literal segment truncated at inPos=$inPos/$endOffset (need $segSize B)"
                    )
                }
                System.arraycopy(packed, inPos, output, outPos, segSize)
                inPos += segSize
            }
            outPos += segSize
            currentDataOffset += segSize.toLong()
        }
        return output
    }

    private fun decompressTable(
        header: WiiDiscHeaderInfo,
        stored: ByteArray,
        expectedBytes: Int,
        tableName: String
    ): ByteArray {
        val out = if (header.compressionType == COMPRESSION_NONE || header.compressionType == COMPRESSION_PURGE) {
            stored
        } else {
            decompressBlock(header, stored, expectedBytes)
        }
        if (out.size < expectedBytes) {
            throw IOException("Decompressed $tableName too short (${out.size} B < expected $expectedBytes B)")
        }
        return out
    }

    internal fun decompressBlock(
        header: WiiDiscHeaderInfo,
        compressed: ByteArray,
        expectedSize: Int?
    ): ByteArray {
        return when (header.compressionType) {
            COMPRESSION_NONE -> compressed
            COMPRESSION_PURGE -> decompressPurge(compressed, expectedSize ?: compressed.size)
            COMPRESSION_BZIP2 -> {
                ByteArrayInputStream(compressed).use { bis ->
                    BZip2CompressorInputStream(bis).use { readAllBytes(it, expectedSize) }
                }
            }
            COMPRESSION_LZMA -> {
                if (header.comprDataLen < 5) {
                    throw IOException("Missing 5-byte LZMA properties in wia_disc_t.compr_data")
                }
                val propsByte = header.comprData[0]
                val dictSize = BinaryUtils.readI32LE(header.comprData, 1)
                ByteArrayInputStream(compressed).use { bis ->
                    LZMAInputStream(bis, expectedSize?.toLong() ?: -1L, propsByte, dictSize).use {
                        readAllBytes(it, expectedSize)
                    }
                }
            }
            COMPRESSION_LZMA2 -> {
                if (header.comprDataLen < 1) {
                    throw IOException("Missing LZMA2 dictionary byte in wia_disc_t.compr_data")
                }
                val dictProp = header.comprData[0].toInt() and 0xFF
                val dictSize = decodeLzma2DictSize(dictProp)
                ByteArrayInputStream(compressed).use { bis ->
                    LZMA2InputStream(bis, dictSize).use { readAllBytes(it, expectedSize) }
                }
            }
            COMPRESSION_ZSTD -> {
                val frameContentSize = try {
                    val fcs = Zstd.getFrameContentSize(compressed)
                    if (fcs > 0L && fcs <= 64L * 1024L * 1024L) fcs.toInt() else null
                } catch (_: Throwable) {
                    null
                }
                val directSize = frameContentSize ?: expectedSize
                if (directSize != null && directSize > 0) {
                    try {
                        val out = ByteArray(directSize)
                        val rc = Zstd.decompressByteArray(out, 0, directSize, compressed, 0, compressed.size)
                        if (!Zstd.isError(rc) && rc.toInt() == directSize) {
                            return out
                        }
                    } catch (_: Throwable) {
                        // Fall through to streaming ZstdInputStream
                    }
                }
                ByteArrayInputStream(compressed).use { bis ->
                    ZstdInputStream(bis).use { readAllBytes(it, directSize) }
                }
            }
            else -> throw IOException("Unsupported RVZ/WIA compression algorithm #${header.compressionType}")
        }
    }

    internal fun decompressPurge(compressed: ByteArray, expectedSize: Int): ByteArray {
        val out = ByteArray(expectedSize)
        var pos = 0
        while (pos + 8 <= compressed.size) {
            val offset = BinaryUtils.readU32BE(compressed, pos).toInt()
            val length = BinaryUtils.readU32BE(compressed, pos + 4).toInt()
            pos += 8
            if (length < 0 || pos + length > compressed.size || offset < 0 || offset + length > expectedSize) {
                throw IOException(
                    "Invalid PURGE segment (off=$offset, len=$length, inPos=$pos/${compressed.size}, outLen=$expectedSize)"
                )
            }
            System.arraycopy(compressed, pos, out, offset, length)
            pos += length
        }
        return out
    }

    private fun decodeLzma2DictSize(prop: Int): Int {
        if (prop > 40) throw IOException("Invalid LZMA2 dictionary property byte: $prop")
        if (prop == 40) return 256 * 1024 * 1024
        return ((2 or (prop and 1)) shl (prop / 2 + 11)).coerceIn(4096, 256 * 1024 * 1024)
    }

    private fun readAllBytes(input: InputStream, expectedSize: Int?): ByteArray {
        val baos = ByteArrayOutputStream(expectedSize?.coerceIn(4096, 4 * 1024 * 1024) ?: 65_536)
        val tmp = ByteArray(32_768)
        while (true) {
            val n = input.read(tmp)
            if (n < 0) break
            if (n == 0) continue
            baos.write(tmp, 0, n)
        }
        return baos.toByteArray()
    }
}
