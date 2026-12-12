package com.example.io

import java.security.MessageDigest
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wii Lagged Fibonacci Generator (LFG), sector hash tree builder, and AES-128 sector encryptor
 * for RVZ/WIA bit-exact reconstruction of raw Wii optical disc sectors.
 */
class LaggedFibonacciGenerator {
    private val state = IntArray(521)
    private var index = 0

    init {
        initDefault()
    }

    /**
     * Seeds the generator and executes the mandatory 4 warmup rounds (4 * 521 = 2084 iterations).
     */
    fun seed(seedWords: IntArray) {
        val count = minOf(seedWords.size, 521)
        System.arraycopy(seedWords, 0, state, 0, count)
        if (count < 521) {
            Arrays.fill(state, count, 521, 0)
        }
        index = 0
        warmup()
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

    /**
     * Recurrence relation: X[n] = (X[n - 32] + X[n - 521]) mod 2^32
     */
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

object WiiSectorCrypto {
    // Official Wii Retail Common Key
    val COMMON_KEY_RETAIL = byteArrayOf(
        0xEB.toByte(), 0xDB.toByte(), 0xCD.toByte(), 0xB0.toByte(),
        0x56.toByte(), 0x1B.toByte(), 0x3B.toByte(), 0x2D.toByte(),
        0x6B.toByte(), 0x60.toByte(), 0xD4.toByte(), 0x86.toByte(),
        0x97.toByte(), 0x9D.toByte(), 0x24.toByte(), 0xE8.toByte()
    )

    // Korean Common Key
    val COMMON_KEY_KOR = byteArrayOf(
        0x63.toByte(), 0xB8.toByte(), 0x2B.toByte(), 0xB4.toByte(),
        0xF4.toByte(), 0x61.toByte(), 0x4E.toByte(), 0x2E.toByte(),
        0x13.toByte(), 0xF2.toByte(), 0xFE.toByte(), 0xFB.toByte(),
        0xB4.toByte(), 0x07.toByte(), 0x99.toByte(), 0xD6.toByte()
    )

    const val SECTOR_TOTAL_SIZE = 0x8000 // 32,768 bytes
    const val SECTOR_HEADER_SIZE = 0x0400 // 1,024 bytes (hashes)
    const val SECTOR_DATA_SIZE = 0x7C00   // 31,744 bytes (31 data blocks * 1024)
    const val DATA_BLOCK_SIZE = 0x0400   // 1,024 bytes
    const val NUM_DATA_BLOCKS = 31

    /**
     * Builds the 1024-byte hash header (H0, H1, H2) from 31 data blocks of 1024 bytes each.
     */
    fun buildHashHeader(
        payload: ByteArray,
        payloadOffset: Int,
        outHeader: ByteArray,
        headerOffset: Int
    ) {
        val md = MessageDigest.getInstance("SHA-1")
        Arrays.fill(outHeader, headerOffset, headerOffset + SECTOR_HEADER_SIZE, 0.toByte())

        // 1. H0: 31 SHA-1 hashes of 1024-byte blocks (31 * 20 bytes = 620 bytes -> 0x000..0x26B)
        for (i in 0 until NUM_DATA_BLOCKS) {
            md.update(payload, payloadOffset + (i * DATA_BLOCK_SIZE), DATA_BLOCK_SIZE)
            val digest = md.digest()
            System.arraycopy(digest, 0, outHeader, headerOffset + (i * 20), 20)
        }

        // 2. H1: 8 SHA-1 hashes of H0 groups (8 * 20 bytes = 160 bytes -> 0x280..0x31F)
        val h1Offset = headerOffset + 0x280
        for (i in 0 until 8) {
            val chunkLen = if (i == 7) (31 - 7 * 4) * 20 else 4 * 20
            if (chunkLen > 0) {
                md.update(outHeader, headerOffset + (i * 4 * 20), chunkLen)
                val digest = md.digest()
                System.arraycopy(digest, 0, outHeader, h1Offset + (i * 20), 20)
            }
        }

        // 3. H2: 8 SHA-1 hashes of H1 groups (8 * 20 bytes = 160 bytes -> 0x340..0x3DF)
        val h2Offset = headerOffset + 0x340
        for (i in 0 until 8) {
            md.update(outHeader, h1Offset + (i * 20), 20)
            val digest = md.digest()
            System.arraycopy(digest, 0, outHeader, h2Offset + (i * 20), 20)
        }
    }

    /**
     * Encrypts the reconstructed sector using AES-128-CBC:
     * - Header (0x000..0x3FF): IV is 16 zero bytes.
     * - Payload (0x400..0x7FFF): IV is header bytes 0x3D0..0x3DF of the encrypted header.
     */
    fun encryptSectorInPlace(
        sectorBuffer: ByteArray,
        offset: Int,
        partitionKey: ByteArray
    ) {
        val keySpec = SecretKeySpec(partitionKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")

        // Encrypt 1024-byte header with null IV
        val nullIv = IvParameterSpec(ByteArray(16))
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, nullIv)
        cipher.doFinal(sectorBuffer, offset, SECTOR_HEADER_SIZE, sectorBuffer, offset)

        // Encrypt 31,744-byte payload using bytes 0x3D0..0x3DF of encrypted header
        val payloadIv = IvParameterSpec(sectorBuffer, offset + 0x3D0, 16)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, payloadIv)
        cipher.doFinal(sectorBuffer, offset + SECTOR_HEADER_SIZE, SECTOR_DATA_SIZE, sectorBuffer, offset + SECTOR_HEADER_SIZE)
    }
}
