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
import java.security.MessageDigest
import java.util.Arrays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val exceptionLists: List<List<WiaHashException>>,
        val dataStart: Int = 0,
        val rvzPackedSize: Int = 0,
        val isCompressed: Boolean = false
    )

    internal data class H3VerificationStats(
        var checkedSubgroups: Int = 0,
        var matchedSubgroups: Int = 0,
        var mismatchedSubgroups: Int = 0,
        var scrubbedZeroH3Skipped: Int = 0,
        var firstMismatchDetail: String? = null,
        var updateMismatchedSubgroups: Int = 0,
        var firstUpdateMismatchDetail: String? = null
    )

    internal data class WbfsStreamSummary(
        val header: WiiDiscHeaderInfo,
        val discHeader: ByteArray,
        val wlbaTable: IntArray,
        val hdSecShift: Int,
        val wbfsSecShift: Int,
        val nextPhysicalBlock: Int,
        val totalLogicalBlocks: Int,
        val streamedIsoBytes: Long,
        val h3CheckedSubgroups: Int = 0,
        val h3Mismatches: Int = 0,
        val updateH3Mismatches: Int = 0,
        val firstUpdateMismatchDetail: String? = null
    )

    private data class PooledIsoChunk(
        val data: ByteArray,
        val length: Int
    )

    suspend fun convertRvzToIso(
        context: Context,
        sourceUri: Uri,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        fallbackFileName: String = "",
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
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
                val effectiveBuf = ioBufferSizeBytes.coerceIn(DEFAULT_STREAM_BUFFER_BYTES, MAX_STREAM_BUFFER_BYTES)

                val writer = SplitOutputWriter(
                    context = context,
                    targetDir = targetDir,
                    baseName = baseFileName,
                    extension = "iso",
                    namingStyle = namingStyle,
                    maxPartBytes = maxSplitBytes,
                    bufferSizeBytes = effectiveBuf
                )

                try {
                    val reporter = ThrottledProgressReporter(archive.header.isoFileSize, progressListener)
                    val h3Stats = H3VerificationStats()
                    val chunkSize = WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE // 2 MiB
                    val pipelineCapacity = 5
                    val bufferPool = Channel<ByteArray>(capacity = pipelineCapacity + 2)
                    repeat(pipelineCapacity + 1) {
                        bufferPool.trySend(ByteArray(chunkSize))
                    }
                    val writeChannel = Channel<PooledIsoChunk>(capacity = pipelineCapacity)

                    val written = coroutineScope {
                        val writerJob = launch(Dispatchers.IO) {
                            for (chunk in writeChannel) {
                                try {
                                    writer.write(chunk.data, 0, chunk.length)
                                    reporter.update(writer.totalBytesWritten, writer.currentFileName)
                                } finally {
                                    bufferPool.trySend(chunk.data)
                                }
                            }
                        }

                        var activeBuf = bufferPool.receive()
                        var activeFill = 0
                        try {
                            val totalStreamed = withContext(Dispatchers.Default) {
                                streamDiscAsIso(
                                    source = source,
                                    archive = archive,
                                    h3Stats = h3Stats,
                                    strictH3Check = true
                                ) { _, bytes, length ->
                                    var srcOff = 0
                                    while (srcOff < length) {
                                        val take = minOf(chunkSize - activeFill, length - srcOff)
                                        System.arraycopy(bytes, srcOff, activeBuf, activeFill, take)
                                        activeFill += take
                                        srcOff += take
                                        if (activeFill == chunkSize) {
                                            writeChannel.send(PooledIsoChunk(activeBuf, chunkSize))
                                            activeBuf = bufferPool.receive()
                                            activeFill = 0
                                        }
                                    }
                                }
                            }
                            if (activeFill > 0) {
                                writeChannel.send(PooledIsoChunk(activeBuf, activeFill))
                                activeFill = 0
                            } else {
                                bufferPool.trySend(activeBuf)
                            }
                            writeChannel.close()
                            writerJob.join()
                            totalStreamed
                        } catch (t: Throwable) {
                            writeChannel.close(t)
                            writerJob.cancel()
                            throw t
                        } finally {
                            bufferPool.close()
                        }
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
     * Unified RVZ/WIA -> 1:1 Disc Stream -> WBFS pipeline.
     *
     * Derives every 2 MiB (SL) / 4 MiB (DL) WBFS block strictly from the full 1:1 RVZ-to-ISO
     * decoder stream (`streamDiscAsIso`) via `WbfsCodec.convertDiscStreamToWbfs` so `raw_data`,
     * unencrypted partition headers (Ticket, TMD, Certs, H3 hash table), `pd[0]`, and `pd[1]`
     * (H0/H1/H2 + AES-128-CBC encrypted `0x8000` sectors) land at their exact real disc offsets.
     */
    suspend fun convertRvzToWbfs(
        context: Context,
        sourceUri: Uri,
        targetDir: DocumentFile,
        baseFileName: String,
        maxSplitBytes: Long,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        @Suppress("UNUSED_PARAMETER") scrubUpdatePartitions: Boolean = false,
        fallbackFileName: String = "",
        ioBufferSizeBytes: Int = DEFAULT_STREAM_BUFFER_BYTES,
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

                val h3Stats = H3VerificationStats()
                return WbfsCodec.convertDiscStreamToWbfs(
                    context = context,
                    expectedDiscSize = archive.header.isoFileSize,
                    sourceBytesRead = source.size,
                    targetDir = targetDir,
                    baseFileName = baseFileName,
                    maxSplitBytes = maxSplitBytes,
                    requestedSectorShift = requestedSectorShift,
                    scrubEmptyBlocks = scrubEmptyBlocks,
                    ioBufferSizeBytes = ioBufferSizeBytes,
                    progressListener = progressListener,
                    h3StatsProvider = {
                        WbfsCodec.RvzH3StatsSnapshot(
                            checkedSubgroups = h3Stats.checkedSubgroups,
                            mismatches = h3Stats.mismatchedSubgroups,
                            firstMismatchDetail = h3Stats.firstMismatchDetail,
                            updateMismatches = h3Stats.updateMismatchedSubgroups,
                            firstUpdateMismatchDetail = h3Stats.firstUpdateMismatchDetail
                        )
                    }
                ) { emitChunk ->
                    streamDiscAsIso(
                        source = source,
                        archive = archive,
                        h3Stats = h3Stats,
                        strictH3Check = true,
                        onChunk = emitChunk
                    )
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
        strictH3Check: Boolean = true,
        onChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit
    ): Pair<WiiDiscHeaderInfo, Long> {
        val archive = readAndVerifyArchive(source, fallbackFileName)
        val h3Stats = H3VerificationStats()
        val written = streamDiscAsIso(
            source = source,
            archive = archive,
            h3Stats = h3Stats,
            strictH3Check = strictH3Check,
            onChunk = onChunk
        )
        return archive.header to written
    }

    /**
     * Pure-JVM entry point for the unified RVZ -> 1:1 Disc Stream -> WBFS block pipeline
     * (delegates directly to `WbfsCodec.streamDiscToWbfsBlocks` fed by `streamDiscAsIso`).
     */
    internal suspend fun streamArchiveToWbfsConsumer(
        source: SeekableByteSource,
        requestedSectorShift: Int = 21,
        scrubEmptyBlocks: Boolean = true,
        @Suppress("UNUSED_PARAMETER") scrubUpdatePartitions: Boolean = false,
        fallbackFileName: String = "",
        onBlockReady: suspend (blockIdx: Int, physBlock: Int, data: ByteArray, length: Int, streamedDiscBytes: Long) -> Unit
    ): WbfsStreamSummary {
        val archive = readAndVerifyArchive(source, fallbackFileName)
        val h3Stats = H3VerificationStats()
        val blockSummary = WbfsCodec.streamDiscToWbfsBlocks(
            expectedDiscSize = archive.header.isoFileSize,
            requestedSectorShift = requestedSectorShift,
            scrubEmptyBlocks = scrubEmptyBlocks,
            streamDisc = { emitChunk ->
                streamDiscAsIso(
                    source = source,
                    archive = archive,
                    h3Stats = h3Stats,
                    strictH3Check = true,
                    onChunk = emitChunk
                )
            },
            onBlockReady = onBlockReady
        )
        return WbfsStreamSummary(
            header = archive.header,
            discHeader = blockSummary.discHeader,
            wlbaTable = blockSummary.wlbaTable,
            hdSecShift = blockSummary.hdSecShift,
            wbfsSecShift = blockSummary.wbfsSecShift,
            nextPhysicalBlock = blockSummary.nextPhysicalBlock,
            totalLogicalBlocks = blockSummary.totalLogicalBlocks,
            streamedIsoBytes = blockSummary.streamedDiscBytes,
            h3CheckedSubgroups = h3Stats.checkedSubgroups,
            h3Mismatches = h3Stats.mismatchedSubgroups,
            updateH3Mismatches = h3Stats.updateMismatchedSubgroups,
            firstUpdateMismatchDetail = h3Stats.firstUpdateMismatchDetail
        )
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
                // Dolphin WiaAndRvz.md spec: ONLY the first wia_raw_data_t entry (raw_data_off = 0x80,
                // raw_data_size = 0x4FF80 or isoSize - 0x80) has the legacy WIA 0x80 offset quirk
                // while its groups span from 0x00000. Do not shift arbitrary non-0x80 raw offsets.
                val alignedOff = if (rawOff in 1L until WiiClusterCrypto.CLUSTER_SIZE.toLong()) 0L else rawOff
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

    private data class PendingPartitionCapture(
        val partOff: Long,
        val partType: Int = 0,
        val headerBuf: ByteArray = ByteArray(0x2C0),
        var headerComplete: Boolean = false,
        var dataStartOff: Long = 0L,
        var dataEndOff: Long = 0L,
        var h3StartOff: Long = 0L,
        var ticketKey: ByteArray? = null,
        var h3Table: ByteArray? = null
    )

    private data class CapturedPartitionMeta(
        val partOff: Long,
        val partType: Int,
        val dataStartOff: Long,
        val dataEndOff: Long,
        val ticketKey: ByteArray?,
        val h3Table: ByteArray?
    )

    private suspend fun streamDiscAsIso(
        source: SeekableByteSource,
        archive: ParsedArchive,
        h3Stats: H3VerificationStats? = null,
        strictH3Check: Boolean = true,
        onChunk: suspend (discOffset: Long, bytes: ByteArray, length: Int) -> Unit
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

        // Always capture the Wii partition table (0x40000..0x4FFFF) and each partition's unencrypted
        // header (Ticket Title Key, data_off, H3 hash table 0x18000 B) as raw_data streams past,
        // enabling anchored LFG-PRNG offsets, Ticket key fallback, and live SHA-1(H2)==H3 verification.
        val isWiiDisc = archive.partitions.isNotEmpty()
        val partTableBuf = if (isWiiDisc) ByteArray(0x10000) else null
        var partTableParsed = false
        val pendingCaptures = HashMap<Long, PendingPartitionCapture>()
        val capturedPartitions = ArrayList<CapturedPartitionMeta>()

        fun captureWiiPartitionMetadata(chunkOffset: Long, chunkBytes: ByteArray, chunkLen: Int) {
            if (!isWiiDisc || partTableBuf == null) return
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
                        if (count == 0 || rel < 0L || rel + count.toLong() * 8L > partTableBuf.size.toLong()) continue
                        val base = rel.toInt()
                        for (p in 0 until count) {
                            val partOff = BinaryUtils.readU32BE(partTableBuf, base + p * 8) shl 2
                            val partType = BinaryUtils.readU32BE(partTableBuf, base + p * 8 + 4).toInt()
                            if (partOff >= 0x50000L) {
                                pendingCaptures[partOff] = PendingPartitionCapture(partOff = partOff, partType = partType)
                            }
                        }
                    }
                }
            }
            if (pendingCaptures.isNotEmpty()) {
                val finishedOffsets = ArrayList<Long>()
                for ((partOff, cap) in pendingCaptures) {
                    if (!cap.headerComplete) {
                        val hdrEnd = partOff + cap.headerBuf.size.toLong()
                        val overlapStart = maxOf(chunkOffset, partOff)
                        val overlapEnd = minOf(chunkEnd, hdrEnd)
                        if (overlapEnd > overlapStart) {
                            System.arraycopy(
                                chunkBytes,
                                (overlapStart - chunkOffset).toInt(),
                                cap.headerBuf,
                                (overlapStart - partOff).toInt(),
                                (overlapEnd - overlapStart).toInt()
                            )
                        }
                        if (chunkEnd >= hdrEnd) {
                            cap.headerComplete = true
                            val rawH3Off = BinaryUtils.readU32BE(cap.headerBuf, 0x2B4) shl 2
                            val h3Off = if (rawH3Off in 0x2C0L..0x200000L) rawH3Off else 0x8000L
                            val rawDataOff = BinaryUtils.readU32BE(cap.headerBuf, 0x2B8) shl 2
                            val dataOff = if (rawDataOff in 0x2C0L..0x200000L) rawDataOff else 0x20000L
                            val dataSize = BinaryUtils.readU32BE(cap.headerBuf, 0x2BC) shl 2
                            cap.dataStartOff = partOff + dataOff
                            cap.dataEndOff = cap.dataStartOff + dataSize
                            cap.h3StartOff = partOff + h3Off
                            cap.ticketKey = runCatching {
                                WiiClusterCrypto.decryptTitleKeyFromTicket(cap.headerBuf, 0)
                            }.getOrNull()
                            if (h3Stats != null) {
                                cap.h3Table = ByteArray(0x18000)
                            }
                        }
                    }
                    if (cap.headerComplete) {
                        val h3Buf = cap.h3Table
                        if (h3Buf != null) {
                            val h3End = cap.h3StartOff + h3Buf.size.toLong()
                            val overlapStart = maxOf(chunkOffset, cap.h3StartOff)
                            val overlapEnd = minOf(chunkEnd, h3End)
                            if (overlapEnd > overlapStart) {
                                System.arraycopy(
                                    chunkBytes,
                                    (overlapStart - chunkOffset).toInt(),
                                    h3Buf,
                                    (overlapStart - cap.h3StartOff).toInt(),
                                    (overlapEnd - overlapStart).toInt()
                                )
                            }
                            if (chunkEnd >= h3End || chunkEnd >= cap.dataStartOff) {
                                finishedOffsets.add(partOff)
                                capturedPartitions.add(
                                    CapturedPartitionMeta(
                                        partOff = partOff,
                                        partType = cap.partType,
                                        dataStartOff = cap.dataStartOff,
                                        dataEndOff = cap.dataEndOff,
                                        ticketKey = cap.ticketKey,
                                        h3Table = h3Buf
                                    )
                                )
                            }
                        } else {
                            finishedOffsets.add(partOff)
                            capturedPartitions.add(
                                CapturedPartitionMeta(
                                    partOff = partOff,
                                    partType = cap.partType,
                                    dataStartOff = cap.dataStartOff,
                                    dataEndOff = cap.dataEndOff,
                                    ticketKey = cap.ticketKey,
                                    h3Table = null
                                )
                            )
                        }
                    }
                }
                for (done in finishedOffsets) {
                    pendingCaptures.remove(done)
                }
            }
        }

        val wrappedOnChunk: suspend (Long, ByteArray, Int) -> Unit = { off, bytes, len ->
            if (isWiiDisc) {
                captureWiiPartitionMetadata(off, bytes, len)
            }
            onChunk(off, bytes, len)
        }

        val zeroBuf = ByteArray(262_144)
        var discPos = 0L

        suspend fun emitZeroGap(targetOffset: Long) {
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
                    val matchedMeta = capturedPartitions.firstOrNull { meta ->
                        region.startOffset == meta.dataStartOff ||
                            (meta.dataEndOff > meta.dataStartOff &&
                                region.startOffset >= meta.dataStartOff &&
                                region.startOffset < meta.dataEndOff)
                    }
                    val effectiveKey = if (BinaryUtils.isBufferAllZero(region.entry.partKey, 16)) {
                        matchedMeta?.ticketKey ?: region.entry.partKey
                    } else {
                        region.entry.partKey
                    }
                    discPos = streamPartitionRegion(
                        source = source,
                        archive = archive,
                        region = region,
                        effectivePartKey = effectiveKey,
                        capturedMeta = matchedMeta,
                        h3Stats = h3Stats,
                        strictH3Check = strictH3Check,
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
        onChunk: suspend (Long, ByteArray, Int) -> Unit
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

    private class SubgroupWorkerSlot(needsH3: Boolean) {
        val payloads = ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.PAYLOAD_SIZE)
        val encrypted = ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE)
        val exceptions = ArrayList<WiaHashException>(32)
        val cryptoScratch = WiiClusterCrypto.SubgroupCryptoScratch()
        val h2Buf: ByteArray? = if (needsH3) ByteArray(WiiClusterCrypto.H2_REGION_SIZE) else null
        val sha1ForH3: MessageDigest? = if (needsH3) MessageDigest.getInstance("SHA-1") else null
        var cachedGroupIdx: Int = -1
        var cachedGroupPrngAlignment: Int = -1
        var cachedGroup: DecodedPartitionGroup? = null

        fun clearCache() {
            cachedGroupIdx = -1
            cachedGroupPrngAlignment = -1
            cachedGroup = null
        }
    }

    private suspend fun streamPartitionRegion(
        source: SeekableByteSource,
        archive: ParsedArchive,
        region: DiscRegion.Partition,
        effectivePartKey: ByteArray,
        capturedMeta: CapturedPartitionMeta?,
        h3Stats: H3VerificationStats?,
        strictH3Check: Boolean,
        startDiscPos: Long,
        totalIsoSize: Long,
        onChunk: suspend (Long, ByteArray, Int) -> Unit
    ): Long {
        val header = archive.header
        val pd0 = region.entry.pd0
        val pd1 = region.entry.pd1
        val pd0Start = pd0.firstSector
        val pd0End = pd0.firstSector + pd0.nSectors
        val pd1Start = pd1.firstSector
        val pd1End = pd1.firstSector + pd1.nSectors

        // Anchor the 64-cluster subgroup grid AND LFG-PRNG decrypted byte offset strictly to the
        // partition's real data start sector (`(part_off + data_off) / 0x8000`) when captured from
        // the partition header, falling back to `region.partBaseFirstSector` otherwise.
        val partDataStartSector = capturedMeta
            ?.takeIf { it.dataStartOff > 0L && it.dataStartOff % WiiClusterCrypto.CLUSTER_SIZE.toLong() == 0L }
            ?.let { it.dataStartOff / WiiClusterCrypto.CLUSTER_SIZE.toLong() }
            ?.takeIf { it <= region.partBaseFirstSector }
            ?: region.partBaseFirstSector
        val firstAlignedSubgroupSector = partDataStartSector +
            ((region.partBaseFirstSector - partDataStartSector) / WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong()) *
            WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong()
        val totalAlignedSectors = region.partEndSector - firstAlignedSubgroupSector
        val sectorsPerGroup = maxOf(1, header.chunkSize / WiiClusterCrypto.CLUSTER_SIZE)
        var discPos = startDiscPos

        val h3Table = capturedMeta?.h3Table
        val needsH3 = h3Stats != null && h3Table != null
        var activePartitionPrngAlignment = WiiClusterCrypto.CLUSTER_SIZE
        var packedGroupsPassed = 0

        // Parallelize across 2-4 reusable worker slots on Dispatchers.Default when subgroups map to
        // independent groups (e.g. standard 128 KiB RVZ chunks = 4 sectors/group <= 64 sectors/subgroup).
        // When a single compressed group spans multiple subgroups (> 2 MiB chunk_size), process sequentially
        // with slot-level group caching so large groups are never decompressed more than once.
        val canParallelizeSubgroups =
            sectorsPerGroup <= WiiClusterCrypto.SUBGROUP_CLUSTERS &&
                totalAlignedSectors >= WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong() * 2L
        val workerCount = if (canParallelizeSubgroups) {
            Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        } else {
            1
        }
        val workerSlots = Array(workerCount) { SubgroupWorkerSlot(needsH3) }

        data class SubgroupAssemblyInfo(
            val anySectorCovered: Boolean,
            val anyGroupNonEmpty: Boolean,
            val firstGroupDataStart: Int,
            val firstGroupRvzPacked: Int,
            val firstGroupCompressed: Boolean,
            val rawExceptionCount: Int,
            val packedGroupCount: Int,
            val groupTrace: List<String>
        )

        data class PreparedSubgroup(
            val slotIdx: Int,
            val subgroupStartAbsSector: Long,
            val subCount: Int,
            val assembly: SubgroupAssemblyInfo,
            val actualH3: ByteArray?,
            val h3EntryNonZero: Boolean,
            val h3EntryOff: Int,
            val subgroupIdx: Int,
            val h3Matched: Boolean
        )

        fun assembleSubgroupInto(
            slot: SubgroupWorkerSlot,
            subgroupStartAbsSector: Long,
            subCount: Int,
            outPayloads: ByteArray,
            outExceptions: MutableList<WiaHashException>,
            prngAlignment: Int,
            usePdRelativePrngOffset: Boolean,
            allowSlotCache: Boolean
        ): SubgroupAssemblyInfo {
            outExceptions.clear()
            // Always zero the entire 64-sector payload buffer so incomplete final subgroups (< 64 sectors)
            // never retain stale bytes from the preceding subgroup.
            Arrays.fill(outPayloads, 0, outPayloads.size, 0.toByte())

            var anySectorCovered = false
            var anyGroupNonEmpty = false
            var firstGroupCaptured = false
            var firstGroupDataStart = 0
            var firstGroupRvzPacked = 0
            var firstGroupCompressed = false
            var rawExceptionCount = 0
            var packedGroupCount = 0
            val groupTrace = ArrayList<String>(16)

            var subIdx = 0
            while (subIdx < subCount) {
                val absSector = subgroupStartAbsSector + subIdx.toLong()
                val activePd = when {
                    pd0.nSectors > 0L && absSector in pd0Start until pd0End -> pd0
                    pd1.nSectors > 0L && absSector in pd1Start until pd1End -> pd1
                    else -> null
                }

                if (activePd == null) {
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
                val groupEntry = archive.groups[groupIdx]
                if (groupEntry.storedSize > 0) {
                    anyGroupNonEmpty = true
                }
                if (header.isRvz && groupEntry.rvzPackedSize > 0) {
                    packedGroupCount++
                }

                val groupStartInPd = relGroupIdx.toLong() * sectorsPerGroup.toLong()
                val sectorsInThisGroup = minOf(sectorsPerGroup.toLong(), activePd.nSectors - groupStartInPd).toInt()
                val groupAbsStartSector = activePd.firstSector + groupStartInPd
                val prngAnchorSector = if (usePdRelativePrngOffset) activePd.firstSector else partDataStartSector
                val partitionDataByteOffset =
                    (groupAbsStartSector - prngAnchorSector) * WiiClusterCrypto.PAYLOAD_SIZE.toLong()

                val existingCached = slot.cachedGroup
                val decoded = if (
                    allowSlotCache &&
                    !usePdRelativePrngOffset &&
                    slot.cachedGroupIdx == groupIdx &&
                    slot.cachedGroupPrngAlignment == prngAlignment &&
                    existingCached != null
                ) {
                    existingCached
                } else {
                    val fresh = decodePartitionGroup(
                        source = source,
                        header = header,
                        group = groupEntry,
                        sectorsInGroup = sectorsInThisGroup,
                        partitionDataByteOffset = partitionDataByteOffset,
                        prngAlignment = prngAlignment
                    )
                    if (allowSlotCache && !usePdRelativePrngOffset) {
                        slot.cachedGroupIdx = groupIdx
                        slot.cachedGroupPrngAlignment = prngAlignment
                        slot.cachedGroup = fresh
                    }
                    fresh
                }
                val groupRawExc = decoded.exceptionLists.sumOf { it.size }
                rawExceptionCount += groupRawExc
                if (!firstGroupCaptured) {
                    firstGroupCaptured = true
                    firstGroupDataStart = decoded.dataStart
                    firstGroupRvzPacked = decoded.rvzPackedSize
                    firstGroupCompressed = decoded.isCompressed
                }
                if (groupTrace.size < 16) {
                    val pdTag = if (activePd === pd0) "pd0" else "pd1"
                    val modeTag = if (groupEntry.storedSize == 0) {
                        "zero"
                    } else if (decoded.isCompressed) {
                        "${header.compressionType}c"
                    } else {
                        "0u"
                    }
                    groupTrace.add(
                        "$pdTag#$relGroupIdx:$modeTag(s=$sectorsInThisGroup,p=${decoded.rvzPackedSize},e=$groupRawExc,d=${decoded.dataStart})"
                    )
                }

                val remainingInPd = (activePd.nSectors - absSectorInPd).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val takeSectors = minOf(subCount - subIdx, decoded.sectorCount - sectorInGroup, remainingInPd)
                if (takeSectors <= 0) {
                    throw IOException("Partition group #$groupIdx yielded 0 sectors at sector $absSector")
                }

                System.arraycopy(
                    decoded.payloads,
                    sectorInGroup * WiiClusterCrypto.PAYLOAD_SIZE,
                    outPayloads,
                    subIdx * WiiClusterCrypto.PAYLOAD_SIZE,
                    takeSectors * WiiClusterCrypto.PAYLOAD_SIZE
                )

                // Map wia_except_list_t entries cleanly for both small RVZ chunks (< 64 clusters)
                // and full/multi-subgroup chunks (>= 64 clusters) without double-offsetting or drops.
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
                        val targetSubCluster = when {
                            excClusterInList in baseClusterInList until sliceEndClusterInList -> {
                                subIdx + (excClusterInList - baseClusterInList)
                            }
                            sectorsPerGroup < WiiClusterCrypto.SUBGROUP_CLUSTERS &&
                                excClusterInList >= sectorsPerGroup &&
                                excClusterInList in subIdx until (subIdx + takeSectors) -> {
                                excClusterInList
                            }
                            else -> -1
                        }
                        if (targetSubCluster in 0 until subCount) {
                            outExceptions.add(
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

            return SubgroupAssemblyInfo(
                anySectorCovered = anySectorCovered,
                anyGroupNonEmpty = anyGroupNonEmpty,
                firstGroupDataStart = firstGroupDataStart,
                firstGroupRvzPacked = firstGroupRvzPacked,
                firstGroupCompressed = firstGroupCompressed,
                rawExceptionCount = rawExceptionCount,
                packedGroupCount = packedGroupCount,
                groupTrace = groupTrace
            )
        }

        fun prepareSubgroupInSlot(
            slotIdx: Int,
            subgroupStartAbsSector: Long,
            subCount: Int,
            prngAlignmentSnapshot: Int,
            allowSlotCache: Boolean
        ): PreparedSubgroup {
            val slot = workerSlots[slotIdx]
            val assembly = assembleSubgroupInto(
                slot = slot,
                subgroupStartAbsSector = subgroupStartAbsSector,
                subCount = subCount,
                outPayloads = slot.payloads,
                outExceptions = slot.exceptions,
                prngAlignment = prngAlignmentSnapshot,
                usePdRelativePrngOffset = false,
                allowSlotCache = allowSlotCache
            )

            val subgroupBytesLen = subCount * WiiClusterCrypto.CLUSTER_SIZE
            var actualH3: ByteArray? = null
            var h3EntryNonZero = false
            var h3EntryOff = -1
            var subgroupIdx = -1
            var h3Matched = true

            if (!assembly.anySectorCovered) {
                Arrays.fill(slot.encrypted, 0, subgroupBytesLen, 0.toByte())
            } else {
                // Every covered Wii partition subgroup (including data_size == 0 zero-payload groups!)
                // MUST receive full H0/H1/H2 hash-tree reconstruction + AES-128-CBC encryption.
                WiiClusterCrypto.buildAndEncryptSubgroup(
                    decryptedPayloads = slot.payloads,
                    clusterCount = subCount,
                    partKey = effectivePartKey,
                    exceptions = slot.exceptions,
                    outClusters = slot.encrypted,
                    outH2Table = slot.h2Buf,
                    scratch = slot.cryptoScratch
                )

                val h2Buf = slot.h2Buf
                val sha1H3 = slot.sha1ForH3
                if (needsH3 && h3Table != null && h2Buf != null && sha1H3 != null) {
                    subgroupIdx = ((subgroupStartAbsSector - partDataStartSector) /
                        WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong()).toInt()
                    h3EntryOff = subgroupIdx * 20
                    if (subgroupIdx >= 0 && h3EntryOff + 20 <= h3Table.size) {
                        for (k in 0 until 20) {
                            if (h3Table[h3EntryOff + k] != 0.toByte()) {
                                h3EntryNonZero = true
                                break
                            }
                        }
                        if (h3EntryNonZero) {
                            sha1H3.reset()
                            val digest = sha1H3.digest(h2Buf)
                            actualH3 = digest
                            for (k in 0 until 20) {
                                if (digest[k] != h3Table[h3EntryOff + k]) {
                                    h3Matched = false
                                    break
                                }
                            }
                        }
                    }
                }
            }

            return PreparedSubgroup(
                slotIdx = slotIdx,
                subgroupStartAbsSector = subgroupStartAbsSector,
                subCount = subCount,
                assembly = assembly,
                actualH3 = actualH3,
                h3EntryNonZero = h3EntryNonZero,
                h3EntryOff = h3EntryOff,
                subgroupIdx = subgroupIdx,
                h3Matched = h3Matched
            )
        }

        // Reusable fallback buffers allocated lazily ONLY if a subgroup ever triggers H3 fallback probing
        var fallbackPayloads: ByteArray? = null
        var fallbackEncrypted: ByteArray? = null
        var fallbackExceptions: ArrayList<WiaHashException>? = null
        var fallbackH2: ByteArray? = null

        suspend fun verifyAndEmitPrepared(prepared: PreparedSubgroup): Boolean {
            val slot = workerSlots[prepared.slotIdx]
            val subCount = prepared.subCount
            val subgroupStartAbsSector = prepared.subgroupStartAbsSector
            val assembly = prepared.assembly
            var alignmentChanged = false

            if (assembly.anySectorCovered && needsH3 && h3Stats != null && h3Table != null && prepared.h3EntryNonZero) {
                val h3EntryOff = prepared.h3EntryOff
                val subgroupIdx = prepared.subgroupIdx
                var actualH3 = prepared.actualH3!!
                var matches = prepared.h3Matched

                if (!matches && (assembly.packedGroupCount > 0 || subCount < WiiClusterCrypto.SUBGROUP_CLUSTERS)) {
                    // Probe exact spec variants against the 160-bit H3 ground truth:
                    // - PRNG alignment (0x7C00 payload sector vs 0x8000 disc sector)
                    // - pd-relative PRNG offset when pd0/pd1 transition isn't 32-cluster aligned
                    // - Partial final subgroup (< 64 clusters) H1/H2 padding convention
                    val prngAlignCandidates = if (assembly.packedGroupCount > 0) {
                        val altAlign = if (activePartitionPrngAlignment == WiiClusterCrypto.PAYLOAD_SIZE) {
                            WiiClusterCrypto.CLUSTER_SIZE
                        } else {
                            WiiClusterCrypto.PAYLOAD_SIZE
                        }
                        listOf(activePartitionPrngAlignment, altAlign)
                    } else {
                        listOf(activePartitionPrngAlignment)
                    }
                    val pdRelCandidates = if (
                        assembly.packedGroupCount > 0 &&
                        pd1.nSectors > 0L &&
                        pd1.firstSector != partDataStartSector &&
                        subgroupStartAbsSector < pd1End &&
                        subgroupStartAbsSector + subCount.toLong() > pd1Start
                    ) {
                        listOf(false, true)
                    } else {
                        listOf(false)
                    }
                    val partialModeCandidates = if (subCount < WiiClusterCrypto.SUBGROUP_CLUSTERS) {
                        listOf(
                            PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS,
                            PartialSubgroupHashMode.ZERO_MISSING_H1_AND_H2,
                            PartialSubgroupHashMode.ZERO_MISSING_H1_ONLY
                        )
                    } else {
                        listOf(PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS)
                    }

                    val fbPayloads = fallbackPayloads
                        ?: ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.PAYLOAD_SIZE)
                            .also { fallbackPayloads = it }
                    val fbEncrypted = fallbackEncrypted
                        ?: ByteArray(WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE)
                            .also { fallbackEncrypted = it }
                    val fbExceptions = fallbackExceptions
                        ?: ArrayList<WiaHashException>(32).also { fallbackExceptions = it }
                    val fbH2 = fallbackH2
                        ?: ByteArray(WiiClusterCrypto.H2_REGION_SIZE).also { fallbackH2 = it }
                    val sha1ForH3 = slot.sha1ForH3!!

                    probeLoop@ for (candAlign in prngAlignCandidates) {
                        for (candPdRel in pdRelCandidates) {
                            if (candPdRel && candAlign == WiiClusterCrypto.PAYLOAD_SIZE) continue
                            val assembled = runCatching {
                                if (candAlign == activePartitionPrngAlignment && !candPdRel) {
                                    System.arraycopy(slot.payloads, 0, fbPayloads, 0, fbPayloads.size)
                                    fbExceptions.clear()
                                    fbExceptions.addAll(slot.exceptions)
                                } else {
                                    assembleSubgroupInto(
                                        slot = slot,
                                        subgroupStartAbsSector = subgroupStartAbsSector,
                                        subCount = subCount,
                                        outPayloads = fbPayloads,
                                        outExceptions = fbExceptions,
                                        prngAlignment = candAlign,
                                        usePdRelativePrngOffset = candPdRel,
                                        allowSlotCache = false
                                    )
                                }
                                true
                            }.getOrDefault(false)
                            if (!assembled) continue

                            for (candPartialMode in partialModeCandidates) {
                                if (
                                    candAlign == activePartitionPrngAlignment &&
                                    !candPdRel &&
                                    candPartialMode == PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS
                                ) {
                                    continue
                                }
                                val matchedCandidate = runCatching {
                                    WiiClusterCrypto.buildAndEncryptSubgroup(
                                        decryptedPayloads = fbPayloads,
                                        clusterCount = subCount,
                                        partKey = effectivePartKey,
                                        exceptions = fbExceptions,
                                        outClusters = fbEncrypted,
                                        outH2Table = fbH2,
                                        partialMode = candPartialMode,
                                        scratch = slot.cryptoScratch
                                    )
                                    sha1ForH3.reset()
                                    val fallbackActualH3 = sha1ForH3.digest(fbH2)
                                    var ok = true
                                    for (k in 0 until 20) {
                                        if (fallbackActualH3[k] != h3Table[h3EntryOff + k]) {
                                            ok = false
                                            break
                                        }
                                    }
                                    if (ok) fallbackActualH3 else null
                                }.getOrNull()

                                if (matchedCandidate != null) {
                                    System.arraycopy(fbPayloads, 0, slot.payloads, 0, fbPayloads.size)
                                    System.arraycopy(fbEncrypted, 0, slot.encrypted, 0, fbEncrypted.size)
                                    slot.h2Buf?.let { System.arraycopy(fbH2, 0, it, 0, fbH2.size) }
                                    if (candAlign != activePartitionPrngAlignment) {
                                        activePartitionPrngAlignment = candAlign
                                        alignmentChanged = true
                                    }
                                    workerSlots.forEach { it.clearCache() }
                                    actualH3 = matchedCandidate
                                    matches = true
                                    break@probeLoop
                                }
                            }
                        }
                    }
                }

                if (matches) {
                    h3Stats.checkedSubgroups++
                    h3Stats.matchedSubgroups++
                    packedGroupsPassed += assembly.packedGroupCount
                } else if (!assembly.anyGroupNonEmpty && subgroupIdx > 0) {
                    // Scrubbed-origin RVZ: unused all-zero padding subgroup after Cluster 0
                    h3Stats.scrubbedZeroH3Skipped++
                } else {
                    val firstClusterIdx = subgroupIdx * WiiClusterCrypto.SUBGROUP_CLUSTERS
                    val actualHex = actualH3.take(6).joinToString("") { "%02X".format(it) }
                    val expectedHex = h3Table.copyOfRange(h3EntryOff, h3EntryOff + 6)
                        .joinToString("") { "%02X".format(it) }
                    val first8Hex = (0 until minOf(8, slot.payloads.size))
                        .joinToString("") { "%02X".format(slot.payloads[it]) }
                    val rawExcSuffix = if (assembly.rawExceptionCount != slot.exceptions.size) {
                        " (rawExc=${assembly.rawExceptionCount})"
                    } else {
                        ""
                    }
                    val detail = "H2/H3 Mismatch in Cluster $firstClusterIdx " +
                        "(Subgroup #$subgroupIdx, Part@0x${capturedMeta.partOff.toString(16)} type=${capturedMeta.partType}: " +
                        "SHA1(H2)=$actualHex.. != H3=$expectedHex.. | " +
                        "compType=${header.compressionType}${if (assembly.firstGroupCompressed) "c" else "u"}, " +
                        "nExc=${slot.exceptions.size}$rawExcSuffix, " +
                        "dataStart=${assembly.firstGroupDataStart}, " +
                        "rvzPacked=${assembly.firstGroupRvzPacked}, c0=$first8Hex, " +
                        "sectorsInCluster=$subCount, packedGroupsPassed=$packedGroupsPassed | " +
                        "pd0=${pd0Start}+${pd0.nSectors}, pd1=${pd1Start}+${pd1.nSectors}, " +
                        "groups=[${assembly.groupTrace.joinToString(",")}])"

                    if (capturedMeta.partType == 1) {
                        // Update Partition (partType=1) is never booted on Wii / USB Loader GX;
                        // record warning and continue so Data Partition (partType=0) still verifies & converts.
                        h3Stats.updateMismatchedSubgroups++
                        if (h3Stats.firstUpdateMismatchDetail == null) {
                            h3Stats.firstUpdateMismatchDetail = detail
                        }
                    } else {
                        h3Stats.checkedSubgroups++
                        h3Stats.mismatchedSubgroups++
                        if (h3Stats.firstMismatchDetail == null) {
                            h3Stats.firstMismatchDetail = detail
                        }
                        if (strictH3Check) {
                            throw IOException(detail)
                        }
                    }
                }
            }

            val subgroupBytesLong = subCount.toLong() * WiiClusterCrypto.CLUSTER_SIZE.toLong()
            val subgroupStartDiscOff = subgroupStartAbsSector * WiiClusterCrypto.CLUSTER_SIZE.toLong()
            val skipLong = (discPos - subgroupStartDiscOff).coerceAtLeast(0L)
            val remainingInSubgroup = (subgroupBytesLong - skipLong).coerceAtLeast(0L)
            val remainingInDisc = (totalIsoSize - discPos).coerceAtLeast(0L)
            val writable = minOf(remainingInSubgroup, remainingInDisc).toInt()
            val skip = skipLong.toInt()
            if (writable > 0) {
                if (skip == 0) {
                    onChunk(discPos, slot.encrypted, writable)
                } else {
                    val slice = slot.encrypted.copyOfRange(skip, skip + writable)
                    onChunk(discPos, slice, writable)
                }
                discPos += writable.toLong()
            }
            return alignmentChanged
        }

        var sectorOffsetFromAligned = 0L
        while (sectorOffsetFromAligned < totalAlignedSectors && discPos < totalIsoSize) {
            currentCoroutineContext().ensureActive()

            if (workerCount == 1) {
                val subCount = minOf(
                    WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong(),
                    totalAlignedSectors - sectorOffsetFromAligned
                ).toInt()
                val subgroupStartAbsSector = firstAlignedSubgroupSector + sectorOffsetFromAligned
                val prepared = prepareSubgroupInSlot(
                    slotIdx = 0,
                    subgroupStartAbsSector = subgroupStartAbsSector,
                    subCount = subCount,
                    prngAlignmentSnapshot = activePartitionPrngAlignment,
                    allowSlotCache = true
                )
                verifyAndEmitPrepared(prepared)
                sectorOffsetFromAligned += subCount.toLong()
            } else {
                // Build a wave of up to workerCount (2-4) independent 64-cluster subgroups
                val waveDescriptors = ArrayList<Pair<Long, Int>>(workerCount)
                var cursorOffset = sectorOffsetFromAligned
                while (waveDescriptors.size < workerCount && cursorOffset < totalAlignedSectors) {
                    val subCount = minOf(
                        WiiClusterCrypto.SUBGROUP_CLUSTERS.toLong(),
                        totalAlignedSectors - cursorOffset
                    ).toInt()
                    val startSector = firstAlignedSubgroupSector + cursorOffset
                    if (startSector * WiiClusterCrypto.CLUSTER_SIZE.toLong() >= totalIsoSize) break
                    waveDescriptors.add(startSector to subCount)
                    cursorOffset += subCount.toLong()
                }
                if (waveDescriptors.isEmpty()) break

                val prngSnapshot = activePartitionPrngAlignment
                val preparedWave = coroutineScope {
                    waveDescriptors.mapIndexed { slotIdx, (startSec, subCount) ->
                        async(Dispatchers.Default) {
                            prepareSubgroupInSlot(
                                slotIdx = slotIdx,
                                subgroupStartAbsSector = startSec,
                                subCount = subCount,
                                prngAlignmentSnapshot = prngSnapshot,
                                allowSlotCache = false
                            )
                        }
                    }.awaitAll()
                }

                // Verify and emit strictly in sequential subgroup order (0, 1, ..., waveCount - 1)
                var alignmentFlipped = false
                for (idx in preparedWave.indices) {
                    if (discPos >= totalIsoSize) break
                    val item = if (!alignmentFlipped) {
                        preparedWave[idx]
                    } else {
                        val (startSec, subCount) = waveDescriptors[idx]
                        prepareSubgroupInSlot(
                            slotIdx = idx,
                            subgroupStartAbsSector = startSec,
                            subCount = subCount,
                            prngAlignmentSnapshot = activePartitionPrngAlignment,
                            allowSlotCache = false
                        )
                    }
                    if (verifyAndEmitPrepared(item)) {
                        alignmentFlipped = true
                    }
                    sectorOffsetFromAligned += item.subCount.toLong()
                }
            }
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
        partitionDataByteOffset: Long,
        prngAlignment: Int = WiiClusterCrypto.CLUSTER_SIZE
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

        // Dolphin WiaAndRvz.md spec: 1 exception list when chunk_size <= 0x200000 (e.g. 128 KiB),
        // otherwise chunk_size / 0x200000 exception lists per group.
        val subgroupDiscBytes = WiiClusterCrypto.SUBGROUP_CLUSTERS * WiiClusterCrypto.CLUSTER_SIZE
        val numExceptLists = if (header.chunkSize <= subgroupDiscBytes) {
            1
        } else {
            header.chunkSize / subgroupDiscBytes
        }

        // For PURGE compression (method 1), exception lists sit uncompressed ahead of PURGE segments
        // and ARE 4-byte aligned before the PURGE stream.
        if (group.isCompressed && header.compressionType == COMPRESSION_PURGE) {
            val (lists, afterExcept) = parseExceptionLists(stored, numExceptLists)
            val dataStart = (afterExcept + 3) and 3.inv()
            if (dataStart !in 0..stored.size) {
                throw IOException("PURGE partition exception list out of bounds (dataStart=$dataStart, size=${stored.size})")
            }
            val purgeData = stored.copyOfRange(dataStart, stored.size)
            val payloads = decompressPurge(purgeData, expectedPayloadBytes)
            return DecodedPartitionGroup(
                payloads = payloads,
                sectorCount = sectorsInGroup,
                exceptionLists = lists,
                dataStart = dataStart,
                rvzPackedSize = group.rvzPackedSize,
                isCompressed = group.isCompressed
            )
        }

        val fullUnpacked = if (group.isCompressed) {
            decompressBlock(header, stored, expectedSize = null)
        } else {
            stored
        }

        val (lists, afterExcept) = parseExceptionLists(fullUnpacked, numExceptLists)
        val alignedAfterExcept = (afterExcept + 3) and 3.inv()
        // Per Dolphin WiaAndRvz.md spec:
        // - Methods 0 (NONE) and 1 (PURGE) pad wia_except_list_t to a 4-byte boundary.
        //   (In RVZ, bit 31 = 0 means THIS group fell back to method 0 = NONE.)
        // - Methods 2 (Bzip2), 3 (LZMA), 4 (LZMA2), and 5 (Zstandard) NEVER add 4-byte padding;
        //   payload / RVZ-packed stream begins immediately after the last byte of wia_except_list_t.
        val effectiveMethod = if (!header.isRvz || group.isCompressed) {
            header.compressionType
        } else {
            COMPRESSION_NONE
        }
        val expectsAlignmentPadding =
            effectiveMethod == COMPRESSION_NONE || effectiveMethod == COMPRESSION_PURGE
        val dataStart = if (expectsAlignmentPadding) alignedAfterExcept else afterExcept

        if (dataStart !in 0..fullUnpacked.size) {
            throw IOException(
                "Invalid partition dataStart=$dataStart after parsing $numExceptLists exception list(s) " +
                    "(buffer size=${fullUnpacked.size}, effectiveMethod=$effectiveMethod)"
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
            // RVZ unpacking runs strictly after wia_except_list_t using the partition's
            // decrypted data byte offset aligned to 0x7C00 payload sectors (or 0x8000 fallback).
            rvzUnpack(
                packed = fullUnpacked,
                startOffset = dataStart,
                endOffset = endLimit,
                targetLen = expectedPayloadBytes,
                dataOffset = partitionDataByteOffset,
                prngAlignment = prngAlignment
            )
        } else {
            val avail = fullUnpacked.size - dataStart
            if (avail < expectedPayloadBytes) {
                throw IOException(
                    "Partition group payload truncated: available=$avail B, expected=$expectedPayloadBytes B " +
                        "(dataStart=$dataStart, sectors=$sectorsInGroup, effectiveMethod=$effectiveMethod)"
                )
            }
            fullUnpacked.copyOfRange(dataStart, dataStart + expectedPayloadBytes)
        }

        return DecodedPartitionGroup(
            payloads = payloads,
            sectorCount = sectorsInGroup,
            exceptionLists = lists,
            dataStart = dataStart,
            rvzPackedSize = group.rvzPackedSize,
            isCompressed = group.isCompressed
        )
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
        if (outPos != targetLen) {
            throw IOException("RVZ unpacked byte count mismatch: got $outPos B, expected $targetLen B")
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
                    ZstdInputStream(bis).apply { setContinuous(true) }.use { readAllBytes(it, directSize) }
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
