package com.example.io

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

data class WiiDiscHeaderInfo(
    val magic: Int,
    val isRvz: Boolean,
    val isWia: Boolean,
    val version: Int,
    val versionCompatible: Int,
    val discHeadSize: Int,
    val discHash: ByteArray,
    val isoFileSize: Long,
    val wiaFileSize: Long,
    val fileHeadHash: ByteArray,
    val discType: Int,
    val compressionType: Int,
    val compressionLevel: Int,
    val chunkSize: Int,
    val discHeadBytes: ByteArray,
    val nPart: Int,
    val partTSize: Int,
    val partOff: Long,
    val partHash: ByteArray,
    val nRawData: Int,
    val rawDataOff: Long,
    val rawDataSize: Int,
    val nGroups: Int,
    val groupOff: Long,
    val groupSize: Int,
    val comprDataLen: Int,
    val comprData: ByteArray,
    val gameId: String,
    val internalTitle: String,
    val discNumber: Int,
    val discVersion: Int,
    val wiiMagicValid: Boolean,
    val gcMagicValid: Boolean,
    val isValid: Boolean,
    val diagnosticError: String? = null
) {
    val compressionName: String
        get() = when (compressionType) {
            0 -> "Uncompressed"
            1 -> "Purge"
            2 -> "Bzip2"
            3 -> "LZMA"
            4 -> "LZMA2"
            5 -> "Zstandard"
            else -> "Codec #$compressionType"
        }
}

object WiiDiscHeaderParser {
    const val MAGIC_RVZ = 0x52565A01 // "RVZ\1"
    const val MAGIC_WIA = 0x57494101 // "WIA\1"
    const val FILE_HEAD_SIZE = 0x48
    const val MIN_DISC_HEAD_SIZE = 0xDC
    const val DHEAD_OFFSET = 0x58
    const val DHEAD_LENGTH = 0x80

    private val ALPHANUMERIC_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    /**
     * Parses `wia_file_head_t` (0x00..0x47) and `wia_disc_t` (0x48..0x48+discHeadSize)
     * according to the official Dolphin/Wiimm WIA & RVZ Big-Endian specification:
     * - 0x00: magic (RVZ\1 / WIA\1)
     * - 0x0C: discHeadSize (u32 BE)
     * - 0x10: discHash (20 bytes)
     * - 0x24: isoFileSize (u64 BE)
     * - 0x2C: wiaFileSize (u64 BE)
     * - 0x34: fileHeadHash (20 bytes)
     * - 0x48: discType (1=GC, 2=Wii), 0x4C: compression, 0x50: comprLevel, 0x54: chunkSize
     * - 0x58: dhead[0x80] (first 128 bytes of target ISO: GameID at +0x00..+0x05,
     *         Wii magic 5D 1C 9E A3 at +0x18, GC magic C2 33 9F 3D at +0x1C, Title at +0x20)
     */
    fun parseRvzWiaHeader(
        bytes: ByteArray,
        fileLength: Long,
        fallbackFileName: String = ""
    ): WiiDiscHeaderInfo {
        if (bytes.size < FILE_HEAD_SIZE + 0x90) {
            return invalidHeader(
                reason = "Archive header truncated (${bytes.size} bytes available, expected >= ${FILE_HEAD_SIZE + 0x90})",
                fileLength = fileLength,
                fallbackFileName = fallbackFileName
            )
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.getInt(0x00)
        val isRvz = magic == MAGIC_RVZ
        val isWia = magic == MAGIC_WIA
        if (!isRvz && !isWia) {
            return invalidHeader(
                reason = "Invalid RVZ/WIA magic 0x${String.format(Locale.US, "%08X", magic)} at offset 0x00",
                fileLength = fileLength,
                fallbackFileName = fallbackFileName
            )
        }

        val version = buf.getInt(0x04)
        val versionCompatible = buf.getInt(0x08)
        val discHeadSize = buf.getInt(0x0C)
        val discHash = bytes.copyOfRange(0x10, 0x24)
        val isoFileSize = buf.getLong(0x24)
        val wiaFileSize = buf.getLong(0x2C)
        val fileHeadHash = bytes.copyOfRange(0x34, 0x48)

        if (discHeadSize < 0x90 || discHeadSize > 0x4000) {
            return invalidHeader(
                reason = "Invalid disc_head_size ($discHeadSize) at offset 0x0C",
                fileLength = fileLength,
                fallbackFileName = fallbackFileName
            )
        }

        if (isoFileSize <= 0L) {
            return invalidHeader(
                reason = "Invalid iso_file_size ($isoFileSize) at offset 0x24",
                fileLength = fileLength,
                fallbackFileName = fallbackFileName
            )
        }

        val discType = buf.getInt(0x48)
        val compressionType = buf.getInt(0x4C)
        val compressionLevel = buf.getInt(0x50)
        val chunkSize = buf.getInt(0x54)
        val dhead = bytes.copyOfRange(DHEAD_OFFSET, DHEAD_OFFSET + DHEAD_LENGTH)

        val hasFullDiscStruct = bytes.size >= FILE_HEAD_SIZE + MIN_DISC_HEAD_SIZE && discHeadSize >= MIN_DISC_HEAD_SIZE
        val nPart = if (hasFullDiscStruct) buf.getInt(0xD8) else 0
        val partTSize = if (hasFullDiscStruct) buf.getInt(0xDC) else 0x30
        val partOff = if (hasFullDiscStruct) buf.getLong(0xE0) else 0L
        val partHash = if (hasFullDiscStruct) bytes.copyOfRange(0xE8, 0xFC) else ByteArray(20)
        val nRawData = if (hasFullDiscStruct) buf.getInt(0xFC) else 0
        val rawDataOff = if (hasFullDiscStruct) buf.getLong(0x100) else 0L
        val rawDataSize = if (hasFullDiscStruct) buf.getInt(0x108) else 0
        val nGroups = if (hasFullDiscStruct) buf.getInt(0x10C) else 0
        val groupOff = if (hasFullDiscStruct) buf.getLong(0x110) else 0L
        val groupSize = if (hasFullDiscStruct) buf.getInt(0x118) else 0
        val comprDataLen = if (hasFullDiscStruct) (bytes[0x11C].toInt() and 0xFF).coerceAtMost(7) else 0
        val comprData = if (hasFullDiscStruct) bytes.copyOfRange(0x11D, 0x124) else ByteArray(7)

        val wiiMagic = BinaryUtils.readI32BE(dhead, 0x18)
        val gcMagic = BinaryUtils.readI32BE(dhead, 0x1C)
        val wiiMagicValid = wiiMagic == BinaryUtils.WII_MAGIC
        val gcMagicValid = gcMagic == BinaryUtils.GC_MAGIC
        val discNumber = dhead[0x06].toInt() and 0xFF
        val discVersion = dhead[0x07].toInt() and 0xFF
        val gameId = extractGameId(dhead, fallbackFileName)
        val internalTitle = extractTitle(dhead, fallbackFileName)

        return WiiDiscHeaderInfo(
            magic = magic,
            isRvz = isRvz,
            isWia = isWia,
            version = version,
            versionCompatible = versionCompatible,
            discHeadSize = discHeadSize,
            discHash = discHash,
            isoFileSize = isoFileSize,
            wiaFileSize = if (wiaFileSize > 0L) wiaFileSize else fileLength,
            fileHeadHash = fileHeadHash,
            discType = discType,
            compressionType = compressionType,
            compressionLevel = compressionLevel,
            chunkSize = if (chunkSize > 0) chunkSize else 0x20000,
            discHeadBytes = dhead,
            nPart = nPart,
            partTSize = partTSize.coerceAtLeast(0x30),
            partOff = partOff,
            partHash = partHash,
            nRawData = nRawData,
            rawDataOff = rawDataOff,
            rawDataSize = rawDataSize,
            nGroups = nGroups,
            groupOff = groupOff,
            groupSize = groupSize,
            comprDataLen = comprDataLen,
            comprData = comprData,
            gameId = gameId,
            internalTitle = internalTitle,
            discNumber = discNumber,
            discVersion = discVersion,
            wiiMagicValid = wiiMagicValid,
            gcMagicValid = gcMagicValid,
            isValid = true,
            diagnosticError = if (!wiiMagicValid && !gcMagicValid) {
                "dhead magic mismatch at 0x58+0x18=0x${String.format(Locale.US, "%08X", wiiMagic)}, " +
                    "0x58+0x1C=0x${String.format(Locale.US, "%08X", gcMagic)}"
            } else {
                null
            }
        )
    }

    fun parseRvzWiaHeader(buffer: ByteBuffer, fileLength: Long, fallbackFileName: String = ""): WiiDiscHeaderInfo {
        val dup = buffer.duplicate()
        dup.position(0)
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return parseRvzWiaHeader(arr, fileLength, fallbackFileName)
    }

    private fun extractGameId(dhead: ByteArray, fallbackFileName: String): String {
        if (dhead.size >= 6) {
            val sb = StringBuilder(6)
            for (i in 0 until 6) {
                val c = (dhead[i].toInt() and 0xFF).toChar()
                if (c in 'A'..'Z' || c in '0'..'9') {
                    sb.append(c)
                }
            }
            if (sb.length == 6) return sb.toString()
            if (sb.length >= 4) return sb.toString().padEnd(6, '0')
        }
        return generateStableIdFromName(fallbackFileName)
    }

    private fun extractTitle(dhead: ByteArray, fallbackFileName: String): String {
        if (dhead.size >= 0x80) {
            val titleSlice = dhead.copyOfRange(0x20, 0x80)
            val nullIdx = titleSlice.indexOf(0.toByte())
            val len = if (nullIdx >= 0) nullIdx else titleSlice.size
            val decoded = String(titleSlice, 0, len, StandardCharsets.UTF_8)
                .replace(Regex("[\\x00-\\x1F]"), "")
                .trim()
            if (decoded.isNotBlank()) return decoded
        }
        return fallbackFileName.substringBeforeLast('.').ifBlank { "Nintendo Disc" }
    }

    /**
     * Deterministically generates an exact 6-character uppercase alphanumeric ID from any name.
     * Never returns a hardcoded real game ID such as "RMCP01".
     */
    fun generateStableIdFromName(name: String): String {
        val normalized = name.trim().ifBlank { "DISC_IMAGE" }
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(normalized.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(6)
        for (i in 0 until 6) {
            val idx = (digest[i].toInt() and 0xFF) % ALPHANUMERIC_CHARS.length
            sb.append(ALPHANUMERIC_CHARS[idx])
        }
        return sb.toString()
    }

    private fun invalidHeader(
        reason: String,
        fileLength: Long,
        fallbackFileName: String
    ): WiiDiscHeaderInfo {
        return WiiDiscHeaderInfo(
            magic = 0,
            isRvz = false,
            isWia = false,
            version = 0,
            versionCompatible = 0,
            discHeadSize = 0,
            discHash = ByteArray(20),
            isoFileSize = 0L,
            wiaFileSize = fileLength,
            fileHeadHash = ByteArray(20),
            discType = 0,
            compressionType = 0,
            compressionLevel = 0,
            chunkSize = 0x20000,
            discHeadBytes = ByteArray(DHEAD_LENGTH),
            nPart = 0,
            partTSize = 0x30,
            partOff = 0L,
            partHash = ByteArray(20),
            nRawData = 0,
            rawDataOff = 0L,
            rawDataSize = 0,
            nGroups = 0,
            groupOff = 0L,
            groupSize = 0,
            comprDataLen = 0,
            comprData = ByteArray(7),
            gameId = generateStableIdFromName(fallbackFileName),
            internalTitle = fallbackFileName.substringBeforeLast('.').ifBlank { "Invalid Archive" },
            discNumber = 0,
            discVersion = 0,
            wiiMagicValid = false,
            gcMagicValid = false,
            isValid = false,
            diagnosticError = reason
        )
    }
}
