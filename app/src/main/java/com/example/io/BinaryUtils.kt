package com.example.io

import java.util.Locale

object BinaryUtils {
    // Nintendo Optical Disc Magic Words (Big Endian)
    const val WII_MAGIC: Int = 0x5D1C9EA3
    const val GC_MAGIC: Int = 0xC2339F3D.toInt()

    // Container Format Magic Words
    const val WBFS_MAGIC_BE: Int = 0x57424653 // "WBFS"
    const val CISO_MAGIC_BE: Int = 0x4349534F // "CISO"
    const val RVZ_MAGIC_BE: Int = 0x52565A01  // "RVZ\x01"
    const val WIA_MAGIC_BE: Int = 0x57494101  // "WIA\x01"
    const val GCZ_MAGIC_LE: Int = 0xB10BC001.toInt()
    const val NKIT_MAGIC_BE: Int = 0x4E4B4954 // "NKIT"

    // Standard Wii & GameCube Disc Geometry
    const val WII_SECTOR_SIZE: Long = 32_768L // 32 KiB
    const val WII_SL_SECTORS: Long = 143_432L
    const val WII_DL_SECTORS: Long = 259_740L
    const val WII_SL_SIZE: Long = WII_SL_SECTORS * WII_SECTOR_SIZE // 4,699,979,776 bytes
    const val WII_DL_SIZE: Long = WII_DL_SECTORS * WII_SECTOR_SIZE // 8,511,160,320 bytes
    const val GC_DISC_SIZE: Long = 44_555L * WII_SECTOR_SIZE       // 1,459,978,240 bytes

    const val CISO_HEADER_SIZE: Int = 0x8000 // 32 KiB
    const val CISO_MAX_BLOCKS: Int = 32_760  // 0x8000 - 8

    fun readU16BE(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or
            (buf[offset + 1].toInt() and 0xFF)
    }

    fun readU32BE(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
            (buf[offset + 3].toLong() and 0xFFL)
    }

    fun readI32BE(buf: ByteArray, offset: Int): Int = readU32BE(buf, offset).toInt()

    fun readU64BE(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL) shl 56) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 48) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 40) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 32) or
            ((buf[offset + 4].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 5].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 6].toLong() and 0xFFL) shl 8) or
            (buf[offset + 7].toLong() and 0xFFL)
    }

    fun readU32LE(buf: ByteArray, offset: Int): Long {
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    fun readI32LE(buf: ByteArray, offset: Int): Int = readU32LE(buf, offset).toInt()

    fun readU64LE(buf: ByteArray, offset: Int): Long {
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 4].toLong() and 0xFFL) shl 32) or
            ((buf[offset + 5].toLong() and 0xFFL) shl 40) or
            ((buf[offset + 6].toLong() and 0xFFL) shl 48) or
            ((buf[offset + 7].toLong() and 0xFFL) shl 56)
    }

    fun writeU16BE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    fun writeU32BE(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 24) and 0xFFL).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        buf[offset + 3] = (value and 0xFFL).toByte()
    }

    fun writeU32LE(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = (value and 0xFFL).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    fun readNullTerminatedAscii(buf: ByteArray, offset: Int, maxLen: Int): String {
        val end = (offset until minOf(buf.size, offset + maxLen))
            .firstOrNull { buf[it] == 0.toByte() }
            ?: minOf(buf.size, offset + maxLen)
        if (end <= offset) return ""
        return String(buf, offset, end - offset, Charsets.UTF_8)
            .replace(Regex("[\\x00-\\x1F]"), "")
            .trim()
    }

    fun isBufferAllZero(buf: ByteArray, length: Int = buf.size): Boolean {
        var i = 0
        while (i < length) {
            if (buf[i] != 0.toByte()) return false
            i++
        }
        return true
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kib = bytes / 1024.0
        if (kib < 1024.0) return String.format(Locale.US, "%.1f KiB", kib)
        val mib = kib / 1024.0
        if (mib < 1024.0) return String.format(Locale.US, "%.1f MiB", mib)
        val gib = mib / 1024.0
        return String.format(Locale.US, "%.2f GiB", gib)
    }

    fun formatSpeed(bytesPerSec: Double): String {
        if (bytesPerSec <= 0.0) return "—"
        val mbps = bytesPerSec / (1024.0 * 1024.0)
        return if (mbps >= 1.0) {
            String.format(Locale.US, "%.1f MiB/s", mbps)
        } else {
            String.format(Locale.US, "%.0f KiB/s", bytesPerSec / 1024.0)
        }
    }

    fun formatEta(seconds: Long?): String {
        if (seconds == null || seconds < 0L) return "—"
        val mins = seconds / 60L
        val secs = seconds % 60L
        val hours = mins / 60L
        return when {
            hours > 0L -> String.format(Locale.US, "%dh %02dm", hours, mins % 60L)
            mins > 0L -> String.format(Locale.US, "%dm %02ds", mins, secs)
            else -> String.format(Locale.US, "%ds", secs)
        }
    }
}
