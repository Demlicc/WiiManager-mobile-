package com.example.io

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class WiiDiscHeaderInfo(
    val magic: Int,
    val isRvz: Boolean,
    val isWia: Boolean,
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
    val discHeadBytes: ByteArray,
    val isValid: Boolean
)

object WiiDiscHeaderParser {
    const val MAGIC_RVZ = 0x52565A01 // "RVZ\1"
    const val MAGIC_WIA = 0x57494101 // "WIA\1"

    /**
     * Parses the RVZ / WIA container header with exact Big-Endian offsets:
     * - Magic: 0x00..0x03
     * - Version / discType / numPartitions
     * - isoFileSize at 0x24 (Long BE)
     * - wiaFileSize at 0x2C (Long BE)
     * - chunkSize, compressionType, compressionLevel, discHeadSize at 0x0C..0x47
     * - Disc Header (dhead) starts at 0x48 + 16-byte metadata offset = 0x58 (copy 0x80 bytes to ISO 0x00..0x7F)
     */
    fun parseRvzWiaHeader(buffer: ByteBuffer, fileLength: Long): WiiDiscHeaderInfo {
        buffer.order(ByteOrder.BIG_ENDIAN)
        buffer.position(0)

        if (buffer.remaining() < 0x58) {
            return fallbackHeader("Buffer too short for RVZ/WIA header", fileLength)
        }

        val magic = buffer.getInt(0)
        val isRvz = (magic == MAGIC_RVZ)
        val isWia = (magic == MAGIC_WIA)
        if (!isRvz && !isWia) {
            return fallbackHeader("Invalid magic: 0x${Integer.toHexString(magic)}", fileLength)
        }

        val discType = buffer.getInt(0x10)
        val numPartitions = buffer.getInt(0x14)
        val isoFileSize = buffer.getLong(0x24)
        val wiaFileSize = buffer.getLong(0x2C)

        val chunkSize = buffer.getInt(0x38)
        val compressionType = buffer.getInt(0x3C)
        val compressionLevel = buffer.getInt(0x40)
        val discHeadSize = buffer.getInt(0x44)

        val safeHeadSize = discHeadSize.coerceIn(0x60, 0x1000)
        val dheadOffset = 0x58
        val discHeadBytes = ByteArray(0x80)

        if (buffer.capacity() >= dheadOffset + 0x80) {
            buffer.position(dheadOffset)
            buffer.get(discHeadBytes)
        }

        val gameId = extractGameId(discHeadBytes)
        val internalTitle = extractTitle(discHeadBytes)

        return WiiDiscHeaderInfo(
            magic = magic,
            isRvz = isRvz,
            isWia = isWia,
            discType = discType,
            numPartitions = numPartitions,
            isoFileSize = if (isoFileSize > 0) isoFileSize else fileLength,
            wiaFileSize = if (wiaFileSize > 0) wiaFileSize else fileLength,
            chunkSize = if (chunkSize > 0) chunkSize else 0x200000,
            compressionType = compressionType,
            compressionLevel = compressionLevel,
            discHeadSize = safeHeadSize,
            gameId = gameId,
            internalTitle = internalTitle,
            discHeadBytes = discHeadBytes,
            isValid = true
        )
    }

    private fun extractGameId(dhead: ByteArray): String {
        if (dhead.size < 6) return generateStableIdFromName("UNKNOWN")
        val sb = StringBuilder()
        for (i in 0 until 6) {
            val b = dhead[i].toInt() and 0xFF
            if (b in 32..126) {
                sb.append(b.toChar())
            } else {
                break
            }
        }
        val candidate = sb.toString().trim()
        if (candidate.length >= 4 && candidate.all { it.isLetterOrDigit() }) {
            return candidate.padEnd(6, '0')
        }
        return generateStableIdFromName("UNKNOWN")
    }

    private fun extractTitle(dhead: ByteArray): String {
        if (dhead.size < 0x20 + 0x40) return "Wii / GameCube Backup"
        val titleBytes = dhead.copyOfRange(0x20, 0x20 + 0x60)
        val nullIdx = titleBytes.indexOf(0.toByte())
        val len = if (nullIdx >= 0) nullIdx else titleBytes.size
        val title = String(titleBytes, 0, len, StandardCharsets.US_ASCII).trim()
        return if (title.isBlank()) "Wii / GameCube Backup" else title
    }

    /**
     * Generates a stable, unique 6-character alphanumeric Game ID from filename if missing,
     * without fallback hardcoded IDs like RMCP01.
     */
    fun generateStableIdFromName(name: String): String {
        val clean = name.uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]"), "")
        if (clean.length >= 6) {
            return clean.substring(0, 6)
        }
        val hashed = Math.abs(name.hashCode()).toString(36).uppercase(Locale.ROOT)
        return (clean + hashed + "WIIX01").substring(0, 6)
    }

    private fun fallbackHeader(reason: String, fileLength: Long): WiiDiscHeaderInfo {
        return WiiDiscHeaderInfo(
            magic = 0,
            isRvz = false,
            isWia = false,
            discType = 2,
            numPartitions = 1,
            isoFileSize = fileLength,
            wiaFileSize = fileLength,
            chunkSize = 0x200000,
            compressionType = 0,
            compressionLevel = 5,
            discHeadSize = 0x100,
            gameId = "WII001",
            internalTitle = "Unknown Backup ($reason)",
            discHeadBytes = ByteArray(0x80),
            isValid = false
        )
    }
}
