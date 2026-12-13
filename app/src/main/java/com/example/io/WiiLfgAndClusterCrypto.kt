package com.example.io

import java.io.IOException
import java.security.MessageDigest
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Bit-exact Dolphin / Nintendo SDK Lagged Fibonacci Generator (K = 521, J = 32, 17-word seed,
 * 4 warmup rounds) used by RVZ packing to losslessly reconstruct GameCube/Wii disc junk padding.
 */
class WiiLfgGenerator {
    companion object {
        const val LFG_K = 521
        const val LFG_J = 32
        const val SEED_WORDS = 17
        const val SEED_BYTES = SEED_WORDS * 4 // 68 bytes
        const val BUFFER_BYTES = LFG_K * 4    // 2084 bytes
    }

    private val buffer = IntArray(LFG_K)
    private var positionBytes = 0

    fun initializeFromSeedBytes(seedBytes: ByteArray, offset: Int = 0) {
        if (offset + SEED_BYTES > seedBytes.size) {
            throw IOException("RVZ PRNG seed truncated (need $SEED_BYTES bytes at offset $offset)")
        }
        for (i in 0 until SEED_WORDS) {
            buffer[i] = BinaryUtils.readI32BE(seedBytes, offset + i * 4)
        }
        for (i in SEED_WORDS until LFG_K) {
            buffer[i] = (buffer[i - 17] shl 23) xor (buffer[i - 16] ushr 9) xor buffer[i - 1]
        }
        // Nintendo SDK 18-bit shift quirk in LFG initialization
        for (i in 0 until LFG_K) {
            val x = buffer[i]
            buffer[i] = (x and 0xFF00FFFF.toInt()) or ((x ushr 2) and 0x00FF0000)
        }
        repeat(4) { forwardBlock() }
        positionBytes = 0
    }

    private fun forwardBlock() {
        for (i in 0 until LFG_J) {
            buffer[i] = buffer[i] xor buffer[i + LFG_K - LFG_J]
        }
        for (i in LFG_J until LFG_K) {
            buffer[i] = buffer[i] xor buffer[i - LFG_J]
        }
    }

    fun forwardBytes(count: Int) {
        if (count <= 0) return
        positionBytes += count
        while (positionBytes >= BUFFER_BYTES) {
            forwardBlock()
            positionBytes -= BUFFER_BYTES
        }
    }

    fun fillBytes(out: ByteArray, outOffset: Int, length: Int) {
        var dst = outOffset
        var remaining = length
        while (remaining > 0) {
            if (positionBytes >= BUFFER_BYTES) {
                forwardBlock()
                positionBytes = 0
            }
            val wordIdx = positionBytes ushr 2
            val byteInWord = positionBytes and 3
            val word = buffer[wordIdx]
            if (byteInWord == 0 && remaining >= 4) {
                out[dst] = (word ushr 24).toByte()
                out[dst + 1] = (word ushr 16).toByte()
                out[dst + 2] = (word ushr 8).toByte()
                out[dst + 3] = word.toByte()
                dst += 4
                remaining -= 4
                positionBytes += 4
            } else {
                val shift = (3 - byteInWord) * 8
                out[dst++] = (word ushr shift).toByte()
                remaining--
                positionBytes++
            }
        }
    }
}

data class WiaHashException(
    val offset: Int,
    val hash20: ByteArray
)

/**
 * Reconstructs Wii 64-cluster H2 subgroups (H0, H1 over full 0x280 bytes, H2 over 0xA0 bytes),
 * applies `wia_except_list_t` overrides, and encrypts each 0x8000-byte cluster with AES-128-CBC.
 */
object WiiClusterCrypto {
    const val CLUSTER_SIZE = 0x8000       // 32,768 bytes
    const val HASH_BLOCK_SIZE = 0x0400    // 1,024 bytes (0x000..0x3FF)
    const val PAYLOAD_SIZE = 0x7C00       // 31,744 bytes (31 * 0x400)
    const val DATA_BLOCK_SIZE = 0x0400    // 1,024 bytes
    const val H0_BLOCKS = 31
    const val H0_REGION_SIZE = 0x0280     // 640 bytes (0x000..0x27F: 31*20 + 20 zero pad)
    const val H1_OFFSET = 0x0280
    const val H1_REGION_SIZE = 0x00A0     // 160 bytes (8 * 20)
    const val H2_OFFSET = 0x0340
    const val H2_REGION_SIZE = 0x00A0     // 160 bytes (8 * 20)
    const val PAYLOAD_IV_OFFSET = 0x03D0  // 16 bytes inside encrypted hash header
    const val SUBGROUP_CLUSTERS = 64

    /**
     * Builds full H0/H1/H2 hash blocks for up to 64 clusters in a Wii subgroup, applies all
     * `exceptions`, and encrypts every cluster in place inside `outClusters` (`clusterCount * 0x8000`).
     */
    fun buildAndEncryptSubgroup(
        decryptedPayloads: ByteArray,
        clusterCount: Int,
        partKey: ByteArray,
        exceptions: List<WiaHashException>,
        outClusters: ByteArray
    ) {
        val count = clusterCount.coerceIn(0, SUBGROUP_CLUSTERS)
        if (count == 0) return

        val sha1 = MessageDigest.getInstance("SHA-1")

        // 1. Populate decrypted payloads & compute H0 (0x000..0x26B, zero-padded to 0x280)
        for (c in 0 until count) {
            val clusterBase = c * CLUSTER_SIZE
            val payloadSrc = c * PAYLOAD_SIZE
            Arrays.fill(outClusters, clusterBase, clusterBase + HASH_BLOCK_SIZE, 0.toByte())
            System.arraycopy(decryptedPayloads, payloadSrc, outClusters, clusterBase + HASH_BLOCK_SIZE, PAYLOAD_SIZE)

            for (b in 0 until H0_BLOCKS) {
                sha1.reset()
                sha1.update(outClusters, clusterBase + HASH_BLOCK_SIZE + b * DATA_BLOCK_SIZE, DATA_BLOCK_SIZE)
                val h0 = sha1.digest()
                System.arraycopy(h0, 0, outClusters, clusterBase + b * 20, 20)
            }
        }

        // 2. Compute H1 (8 groups of 8 clusters): SHA-1 over full 0x280 bytes (0x000..0x27F) of each cluster's H0
        val h1Tables = Array(8) { ByteArray(H1_REGION_SIZE) }
        for (g in 0 until 8) {
            val table = h1Tables[g]
            for (j in 0 until 8) {
                val c = g * 8 + j
                if (c < count) {
                    sha1.reset()
                    sha1.update(outClusters, c * CLUSTER_SIZE, H0_REGION_SIZE)
                    val h1 = sha1.digest()
                    System.arraycopy(h1, 0, table, j * 20, 20)
                }
            }
            for (j in 0 until 8) {
                val c = g * 8 + j
                if (c < count) {
                    System.arraycopy(table, 0, outClusters, c * CLUSTER_SIZE + H1_OFFSET, H1_REGION_SIZE)
                }
            }
        }

        // 3. Compute H2 (1 table of 8 hashes shared by all 64 clusters): SHA-1 over each 0xA0-byte H1 table
        val h2Table = ByteArray(H2_REGION_SIZE)
        for (g in 0 until 8) {
            sha1.reset()
            sha1.update(h1Tables[g], 0, H1_REGION_SIZE)
            val h2 = sha1.digest()
            System.arraycopy(h2, 0, h2Table, g * 20, 20)
        }
        for (c in 0 until count) {
            System.arraycopy(h2Table, 0, outClusters, c * CLUSTER_SIZE + H2_OFFSET, H2_REGION_SIZE)
        }

        // 4. Apply `wia_except_list_t` hash exceptions (offset is within 64 * 0x400 hash area)
        for (exc in exceptions) {
            val clusterIdx = exc.offset / HASH_BLOCK_SIZE
            val inHeaderOff = exc.offset % HASH_BLOCK_SIZE
            if (clusterIdx in 0 until count && inHeaderOff + 20 <= HASH_BLOCK_SIZE) {
                System.arraycopy(exc.hash20, 0, outClusters, clusterIdx * CLUSTER_SIZE + inHeaderOff, 20)
            }
        }

        // 5. AES-128-CBC encrypt every cluster:
        //    - Hash header (0x000..0x3FF): Null IV (16 zero bytes)
        //    - Payload (0x400..0x7FFF): IV = encrypted hash header bytes 0x3D0..0x3DF
        val keySpec = SecretKeySpec(partKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val zeroIv = IvParameterSpec(ByteArray(16))

        for (c in 0 until count) {
            val clusterBase = c * CLUSTER_SIZE
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, zeroIv)
            cipher.doFinal(outClusters, clusterBase, HASH_BLOCK_SIZE, outClusters, clusterBase)

            val payloadIv = IvParameterSpec(outClusters, clusterBase + PAYLOAD_IV_OFFSET, 16)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, payloadIv)
            cipher.doFinal(
                outClusters,
                clusterBase + HASH_BLOCK_SIZE,
                PAYLOAD_SIZE,
                outClusters,
                clusterBase + HASH_BLOCK_SIZE
            )
        }
    }
}
