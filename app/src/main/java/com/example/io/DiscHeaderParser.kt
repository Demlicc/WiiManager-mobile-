package com.example.io

import android.content.Context
import android.net.Uri
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.DiscRegion
import com.example.model.GameBackup
import com.example.model.VerificationState
import java.io.FileInputStream
import java.util.zip.Inflater

object DiscHeaderParser {

    data class ParsedMetadata(
        val format: DiscFormat,
        val system: ConsoleSystem,
        val gameId: String,
        val internalTitle: String,
        val makerCode: String,
        val discNumber: Int,
        val discVersion: Int,
        val region: DiscRegion,
        val virtualDiscSizeBytes: Long,
        val isDualLayer: Boolean,
        val wbfsSectorSizeBytes: Int = 0,
        val wbfsAllocatedBlocks: Int = 0,
        val wbfsTotalBlocks: Int = 0,
        val partitionCount: Int = 0,
        val compressionLabel: String? = null,
        val headerValid: Boolean = false,
        val issues: List<String> = emptyList()
    )

    fun parseBackupGroup(
        context: Context,
        parts: List<DiscPart>,
        rootMountUri: Uri,
        relativeFolder: String,
        parentFolderUri: Uri,
        lastModifiedMillis: Long
    ): GameBackup {
        val primary = parts.first()
        val totalSize = parts.sumOf { it.sizeBytes }
        val meta = parseFromUri(context, Uri.parse(primary.uriString), primary.fileName, totalSize)

        val fallbackTitle = primary.fileName
            .substringBeforeLast('.')
            .replace(Regex("\\[[A-Z0-9]{6}]"), "")
            .trim()
            .ifBlank { primary.fileName }

        val displayTitle = meta.internalTitle.ifBlank { fallbackTitle }
        val issues = meta.issues.toMutableList()

        // Verify split part index continuity (e.g., .wbfs, .wbf1, .wbf2)
        for (i in parts.indices) {
            if (parts[i].partIndex != i) {
                issues.add("Missing split part at index $i")
                break
            }
        }

        val state = when {
            issues.any { it.contains("corrupt", ignoreCase = true) || it.contains("Missing split", ignoreCase = true) } ->
                VerificationState.WARNING
            meta.headerValid -> VerificationState.HEADER_OK
            else -> VerificationState.WARNING
        }

        val uniqueId = "${rootMountUri}|${primary.uriString}"

        val resolvedGameId = meta.gameId.ifBlank {
            WiiDiscHeaderParser.generateStableIdFromName(primary.fileName)
        }

        return GameBackup(
            id = uniqueId,
            gameId = resolvedGameId,
            internalTitle = meta.internalTitle,
            displayTitle = displayTitle,
            makerCode = meta.makerCode,
            region = meta.region,
            system = meta.system,
            discNumber = meta.discNumber,
            discVersion = meta.discVersion,
            format = meta.format,
            totalSizeBytes = totalSize,
            virtualDiscSizeBytes = meta.virtualDiscSizeBytes,
            isDualLayer = meta.isDualLayer,
            parts = parts,
            primaryUriString = primary.uriString,
            parentFolderUriString = parentFolderUri.toString(),
            rootMountUriString = rootMountUri.toString(),
            relativeFolderLabel = relativeFolder.ifEmpty { "/" },
            wbfsSectorSizeBytes = meta.wbfsSectorSizeBytes,
            wbfsAllocatedBlocks = meta.wbfsAllocatedBlocks,
            wbfsTotalBlocks = meta.wbfsTotalBlocks,
            partitionCount = meta.partitionCount,
            compressionLabel = meta.compressionLabel,
            verificationState = state,
            lastModifiedMillis = lastModifiedMillis,
            issues = issues
        )
    }

    fun parseFromUri(
        context: Context,
        uri: Uri,
        fileName: String,
        totalSizeBytes: Long
    ): ParsedMetadata {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val issues = mutableListOf<String>()

        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val head = ByteArray(1024)
                    val read = readUpTo(fis, head, head.size)
                    if (read < 64) {
                        return ParsedMetadata(
                            format = DiscFormat.fromExtension(ext),
                            system = ConsoleSystem.UNKNOWN,
                            gameId = "",
                            internalTitle = "",
                            makerCode = "",
                            discNumber = 0,
                            discVersion = 0,
                            region = DiscRegion.UNKNOWN,
                            virtualDiscSizeBytes = totalSizeBytes,
                            isDualLayer = false,
                            issues = listOf("File too small ($read bytes) for valid disc header")
                        )
                    }

                    val magicBE = BinaryUtils.readI32BE(head, 0)
                    val magicLE = BinaryUtils.readI32LE(head, 0)

                    when {
                        magicBE == BinaryUtils.WBFS_MAGIC_BE -> {
                            parseWbfs(fis.channel, head, totalSizeBytes, issues)
                        }
                        magicBE == BinaryUtils.CISO_MAGIC_BE -> {
                            parseCiso(fis.channel, head, totalSizeBytes, issues)
                        }
                        magicBE == BinaryUtils.RVZ_MAGIC_BE || magicBE == BinaryUtils.WIA_MAGIC_BE -> {
                            val fmt = if (magicBE == BinaryUtils.RVZ_MAGIC_BE) DiscFormat.RVZ else DiscFormat.WIA
                            parseWiaOrRvz(fmt, head, fileName, totalSizeBytes, issues)
                        }
                        magicLE == BinaryUtils.GCZ_MAGIC_LE -> {
                            parseGcz(fis.channel, head, totalSizeBytes, issues)
                        }
                        else -> {
                            parseRawIsoOrNkit(fis.channel, head, ext, totalSizeBytes, issues)
                        }
                    }
                }
            } ?: ParsedMetadata(
                format = DiscFormat.fromExtension(ext),
                system = ConsoleSystem.UNKNOWN,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                issues = listOf("Failed to open SAF descriptor")
            )
        } catch (e: Exception) {
            ParsedMetadata(
                format = DiscFormat.fromExtension(ext),
                system = ConsoleSystem.UNKNOWN,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = totalSizeBytes,
                isDualLayer = false,
                issues = listOf("Header parse error: ${e.message ?: "I/O failure"}")
            )
        }
    }

    private fun parseRawIsoOrNkit(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        ext: String,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val discInfo = parseNintendoDiscHeader(head, 0)
        val nkitTag = if (head.size >= 0x204) BinaryUtils.readI32BE(head, 0x200) else 0
        val isNkit = nkitTag == BinaryUtils.NKIT_MAGIC_BE
        val format = if (isNkit) DiscFormat.NKIT else if (ext == "iso") DiscFormat.ISO else DiscFormat.fromExtension(ext)

        var partitionCount = 0
        if (discInfo.system == ConsoleSystem.WII) {
            runCatching {
                val pBuf = ByteArray(32)
                if (readChannelAt(channel, 0x40000L, pBuf) == 32) {
                    for (group in 0 until 4) {
                        partitionCount += BinaryUtils.readU32BE(pBuf, group * 8).toInt().coerceIn(0, 64)
                    }
                }
            }
        }

        val isDl = discInfo.system == ConsoleSystem.WII && totalSizeBytes > BinaryUtils.WII_SL_SIZE
        val expectedVirtual = when (discInfo.system) {
            ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            ConsoleSystem.WII -> if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
            ConsoleSystem.UNKNOWN -> totalSizeBytes
        }

        if (!discInfo.validMagic) {
            val foundWii = if (head.size >= 0x1C) String.format("%08X", BinaryUtils.readI32BE(head, 0x18)) else "EOF"
            val foundGc = if (head.size >= 0x20) String.format("%08X", BinaryUtils.readI32BE(head, 0x1C)) else "EOF"
            issues.add("Unrecognized Wii/GameCube disc magic bytes (0x18=0x$foundWii, 0x1C=0x$foundGc)")
        }

        return ParsedMetadata(
            format = format,
            system = discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = expectedVirtual,
            isDualLayer = isDl,
            partitionCount = partitionCount,
            compressionLabel = if (isNkit) "NKit Scrubbed" else null,
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseWbfs(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val nHdSec = BinaryUtils.readU32BE(head, 4)
        val hdSecShift = head[8].toInt() and 0xFF
        val wbfsSecShift = head[9].toInt() and 0xFF

        if (hdSecShift !in 8..16 || wbfsSecShift !in 16..26) {
            issues.add("Invalid WBFS sector shifts (hd=$hdSecShift, wbfs=$wbfsSecShift)")
            return ParsedMetadata(
                format = DiscFormat.WBFS,
                system = ConsoleSystem.WII,
                gameId = "",
                internalTitle = "",
                makerCode = "",
                discNumber = 0,
                discVersion = 0,
                region = DiscRegion.UNKNOWN,
                virtualDiscSizeBytes = BinaryUtils.WII_SL_SIZE,
                isDualLayer = false,
                issues = issues
            )
        }

        val hdSecSize = 1 shl hdSecShift
        val wbfsSecSize = 1 shl wbfsSecShift

        // wbfs_disc_info_t begins at offset = hdSecSize
        val discInfoBuf = ByteArray(256)
        val got = readChannelAt(channel, hdSecSize.toLong(), discInfoBuf)
        if (got < 96) {
            issues.add("Truncated WBFS disc header")
        }
        val discInfo = parseNintendoDiscHeader(discInfoBuf, 0)

        // Read wlba_table to determine allocated blocks and SL vs DL geometry
        val slBlocks = ((BinaryUtils.WII_SL_SIZE + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val dlBlocks = ((BinaryUtils.WII_DL_SIZE + wbfsSecSize - 1) / wbfsSecSize).toInt()
        val wlbaBytes = ByteArray(dlBlocks * 2)
        val wlbaRead = readChannelAt(channel, hdSecSize.toLong() + 0x100L, wlbaBytes)

        var allocatedSl = 0
        var allocatedBeyondSl = 0
        var maxWlba = 0
        val countAvailable = wlbaRead / 2
        for (i in 0 until minOf(countAvailable, dlBlocks)) {
            val blockIdx = BinaryUtils.readU16BE(wlbaBytes, i * 2)
            if (blockIdx != 0) {
                if (blockIdx > maxWlba) maxWlba = blockIdx
                if (i < slBlocks) allocatedSl++ else allocatedBeyondSl++
            }
        }

        val isDl = allocatedBeyondSl > 0
        val totalBlocks = if (isDl) dlBlocks else slBlocks
        val allocatedBlocks = allocatedSl + allocatedBeyondSl
        val virtualSize = if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE

        val maxPossibleWbfsBlock = totalSizeBytes / wbfsSecSize.toLong()
        if (maxWlba > maxPossibleWbfsBlock + 1) {
            issues.add("WBFS WLBA block #$maxWlba exceeds container size ($maxPossibleWbfsBlock blocks)")
        }
        if (nHdSec * hdSecSize.toLong() > totalSizeBytes + hdSecSize) {
            issues.add("WBFS header sector count exceeds available file bytes")
        }

        return ParsedMetadata(
            format = DiscFormat.WBFS,
            system = if (discInfo.system == ConsoleSystem.UNKNOWN) ConsoleSystem.WII else discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            wbfsSectorSizeBytes = wbfsSecSize,
            wbfsAllocatedBlocks = allocatedBlocks,
            wbfsTotalBlocks = totalBlocks,
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseCiso(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val blockSize = BinaryUtils.readU32LE(head, 4).toInt().coerceAtLeast(1)
        val cisoHeader = ByteArray(BinaryUtils.CISO_HEADER_SIZE)
        val readHdr = readChannelAt(channel, 0L, cisoHeader)
        var usedBlocks = 0
        var highestIndex = 0
        if (readHdr >= BinaryUtils.CISO_HEADER_SIZE) {
            for (i in 0 until BinaryUtils.CISO_MAX_BLOCKS) {
                if (cisoHeader[8 + i].toInt() == 1) {
                    usedBlocks++
                    highestIndex = i
                }
            }
        }

        val discHdr = ByteArray(256)
        readChannelAt(channel, BinaryUtils.CISO_HEADER_SIZE.toLong(), discHdr)
        val discInfo = parseNintendoDiscHeader(discHdr, 0)
        val isDl = discInfo.system == ConsoleSystem.WII && (highestIndex.toLong() * blockSize) > BinaryUtils.WII_SL_SIZE
        val virtualSize = when (discInfo.system) {
            ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            ConsoleSystem.WII -> if (isDl) BinaryUtils.WII_DL_SIZE else BinaryUtils.WII_SL_SIZE
            ConsoleSystem.UNKNOWN -> highestIndex.toLong() * blockSize
        }

        val expectedMinSize = BinaryUtils.CISO_HEADER_SIZE.toLong() + usedBlocks.toLong() * blockSize
        if (totalSizeBytes < expectedMinSize) {
            issues.add("Truncated CISO: expected >= ${BinaryUtils.formatByteSize(expectedMinSize)}")
        }

        return ParsedMetadata(
            format = DiscFormat.CISO,
            system = discInfo.system,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            wbfsSectorSizeBytes = blockSize,
            wbfsAllocatedBlocks = usedBlocks,
            wbfsTotalBlocks = if (blockSize > 0) ((virtualSize + blockSize - 1) / blockSize).toInt() else 0,
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    private fun parseWiaOrRvz(
        format: DiscFormat,
        head: ByteArray,
        fileName: String,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        val parsed = WiiDiscHeaderParser.parseRvzWiaHeader(head, totalSizeBytes, fileName)
        if (!parsed.isValid) {
            issues.add(parsed.diagnosticError ?: "Invalid RVZ/WIA container header")
        } else if (parsed.diagnosticError != null) {
            issues.add(parsed.diagnosticError)
        }

        val discInfo = if (parsed.discHeadBytes.size >= 0x60) {
            parseNintendoDiscHeader(parsed.discHeadBytes, 0)
        } else {
            DiscHeaderSlice(ConsoleSystem.UNKNOWN, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        }

        val sys = when (parsed.discType) {
            1 -> ConsoleSystem.GAMECUBE
            2 -> ConsoleSystem.WII
            else -> discInfo.system
        }
        val virtualSize = when {
            parsed.isoFileSize > 0L -> parsed.isoFileSize
            sys == ConsoleSystem.GAMECUBE -> BinaryUtils.GC_DISC_SIZE
            sys == ConsoleSystem.WII -> BinaryUtils.WII_SL_SIZE
            else -> totalSizeBytes
        }
        val isDl = sys == ConsoleSystem.WII && virtualSize > BinaryUtils.WII_SL_SIZE
        val gameId = discInfo.gameId.ifBlank { parsed.gameId }
        val makerCode = discInfo.makerCode.ifBlank { if (gameId.length >= 6) gameId.substring(4, 6) else "" }

        return ParsedMetadata(
            format = format,
            system = sys,
            gameId = gameId,
            internalTitle = discInfo.title.ifBlank { parsed.internalTitle },
            makerCode = makerCode,
            discNumber = parsed.discNumber,
            discVersion = parsed.discVersion,
            region = DiscRegion.fromGameId(gameId),
            virtualDiscSizeBytes = virtualSize,
            isDualLayer = isDl,
            partitionCount = parsed.nPart,
            compressionLabel = "${format.name} (${parsed.compressionName})",
            headerValid = parsed.isValid && (discInfo.validMagic || parsed.wiiMagicValid || parsed.gcMagicValid),
            issues = issues
        )
    }

    private fun parseGcz(
        channel: java.nio.channels.FileChannel,
        head: ByteArray,
        totalSizeBytes: Long,
        issues: MutableList<String>
    ): ParsedMetadata {
        // gcz_header_t (32 bytes LE): magic(4), sub_type(4), comp_data_size(8), data_size(8), block_size(4), num_blocks(4)
        val subType = BinaryUtils.readI32LE(head, 4)
        val dataSize = BinaryUtils.readU64LE(head, 16)
        val blockSize = BinaryUtils.readU32LE(head, 24).toInt()
        val numBlocks = BinaryUtils.readU32LE(head, 28).toInt()

        val sys = when (subType) {
            0 -> ConsoleSystem.GAMECUBE
            1 -> ConsoleSystem.WII
            else -> ConsoleSystem.UNKNOWN
        }

        // Inflate block 0 (zlib) if uncompressed bit (bit 63) is clear, to read real GameID + Title
        var discInfo = DiscHeaderSlice(sys, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        runCatching {
            val offsetsTablePos = 32L
            val hashesTablePos = offsetsTablePos + numBlocks.toLong() * 8L
            val dataStartPos = hashesTablePos + numBlocks.toLong() * 4L

            val offBuf = ByteArray(16)
            if (readChannelAt(channel, offsetsTablePos, offBuf) >= 8) {
                val raw0 = BinaryUtils.readU64LE(offBuf, 0)
                val raw1 = if (numBlocks > 1) BinaryUtils.readU64LE(offBuf, 8) else (totalSizeBytes - dataStartPos)
                val isRaw = (raw0 ushr 63) == 1L
                val off0 = raw0 and 0x7FFFFFFFFFFFFFFFL
                val off1 = raw1 and 0x7FFFFFFFFFFFFFFFL
                val compLen = (off1 - off0).toInt().coerceIn(64, 262_144)
                val compBuf = ByteArray(compLen)
                if (readChannelAt(channel, dataStartPos + off0, compBuf) > 64) {
                    if (isRaw) {
                        discInfo = parseNintendoDiscHeader(compBuf, 0)
                    } else {
                        val outBuf = ByteArray(minOf(blockSize.coerceAtLeast(1024), 32_768))
                        val inflater = Inflater()
                        try {
                            inflater.setInput(compBuf)
                            val inflated = inflater.inflate(outBuf)
                            if (inflated >= 0x60) {
                                discInfo = parseNintendoDiscHeader(outBuf, 0)
                            }
                        } finally {
                            inflater.end()
                        }
                    }
                }
            }
        }

        return ParsedMetadata(
            format = DiscFormat.GCZ,
            system = if (discInfo.system != ConsoleSystem.UNKNOWN) discInfo.system else sys,
            gameId = discInfo.gameId,
            internalTitle = discInfo.title,
            makerCode = discInfo.makerCode,
            discNumber = discInfo.discNumber,
            discVersion = discInfo.discVersion,
            region = discInfo.region,
            virtualDiscSizeBytes = if (dataSize > 0L) dataSize else totalSizeBytes,
            isDualLayer = dataSize > BinaryUtils.WII_SL_SIZE,
            compressionLabel = "GCZ Deflate (${blockSize / 1024} KiB blocks)",
            headerValid = discInfo.validMagic,
            issues = issues
        )
    }

    data class DiscHeaderSlice(
        val system: ConsoleSystem,
        val gameId: String,
        val makerCode: String,
        val title: String,
        val discNumber: Int,
        val discVersion: Int,
        val region: DiscRegion,
        val validMagic: Boolean
    )

    fun parseNintendoDiscHeader(buf: ByteArray, baseOffset: Int): DiscHeaderSlice {
        if (buf.size < baseOffset + 0x60) {
            return DiscHeaderSlice(ConsoleSystem.UNKNOWN, "", "", "", 0, 0, DiscRegion.UNKNOWN, false)
        }
        val rawGameId = BinaryUtils.readNullTerminatedAscii(buf, baseOffset, 6)
            .filter { it.isLetterOrDigit() }
        val makerCode = if (rawGameId.length >= 6) rawGameId.substring(4, 6) else ""
        val discNumber = buf[baseOffset + 6].toInt() and 0xFF
        val discVersion = buf[baseOffset + 7].toInt() and 0xFF
        val wiiMagic = BinaryUtils.readI32BE(buf, baseOffset + 0x18)
        val gcMagic = BinaryUtils.readI32BE(buf, baseOffset + 0x1C)
        val title = BinaryUtils.readNullTerminatedAscii(buf, baseOffset + 0x20, 64)

        val system = when {
            wiiMagic == BinaryUtils.WII_MAGIC -> ConsoleSystem.WII
            gcMagic == BinaryUtils.GC_MAGIC -> ConsoleSystem.GAMECUBE
            else -> ConsoleSystem.UNKNOWN
        }
        val validMagic = system != ConsoleSystem.UNKNOWN
        return DiscHeaderSlice(
            system = system,
            gameId = rawGameId,
            makerCode = makerCode,
            title = title,
            discNumber = discNumber,
            discVersion = discVersion,
            region = DiscRegion.fromGameId(rawGameId),
            validMagic = validMagic
        )
    }

    private fun readUpTo(fis: FileInputStream, dest: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = fis.read(dest, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readChannelAt(channel: java.nio.channels.FileChannel, pos: Long, dest: ByteArray): Int {
        val bb = java.nio.ByteBuffer.wrap(dest)
        var cursor = pos
        while (bb.hasRemaining()) {
            val n = channel.read(bb, cursor)
            if (n <= 0) break
            cursor += n.toLong()
        }
        return bb.position()
    }
}
