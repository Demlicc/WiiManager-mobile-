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

enum class PartialSubgroupHashMode {
    /** Pad missing trailing clusters (count..63) with 0x00 payloads and compute H0/H1/H2 across all 64 clusters. */
    ZERO_PADDED_64_CLUSTERS,
    /** Leave missing H1 slots zero and leave H2[g] zero for empty 8-cluster groups (g * 8 >= count). */
    ZERO_MISSING_H1_AND_H2,
    /** Leave missing H1 slots zero and hash all 8 H1 tables (including all-zero ones) into H2. */
    ZERO_MISSING_H1_ONLY
}

/**
 * Reconstructs Wii 64-cluster H2 subgroups (H0 over 0x400 payload blocks, H1 over 0x26C = 620 B
 * H0 hashes excluding the 20-byte zero pad, H2 over 0xA0 B H1 tables), applies `wia_except_list_t`
 * overrides, and encrypts each 0x8000-byte cluster with AES-128-CBC.
 */
object WiiClusterCrypto {
    const val CLUSTER_SIZE = 0x8000       // 32,768 bytes
    const val HASH_BLOCK_SIZE = 0x0400    // 1,024 bytes (0x000..0x3FF)
    const val PAYLOAD_SIZE = 0x7C00       // 31,744 bytes (31 * 0x400)
    const val DATA_BLOCK_SIZE = 0x0400    // 1,024 bytes
    const val H0_BLOCKS = 31
    const val H0_HASH_SIZE = 0x026C       // 620 bytes (0x000..0x26B: 31*20 H0 hashes; 0x26C..0x27F is 20 B zero pad, EXCLUDED from H1!)
    const val H1_OFFSET = 0x0280
    const val H1_REGION_SIZE = 0x00A0     // 160 bytes (8 * 20; 0x320..0x33F is 32-byte zero pad)
    const val H2_OFFSET = 0x0340
    const val H2_REGION_SIZE = 0x00A0     // 160 bytes (8 * 20; 0x3E0..0x3FF is 32-byte zero pad)
    const val PAYLOAD_IV_OFFSET = 0x03D0  // 16 bytes inside encrypted hash header
    const val SUBGROUP_CLUSTERS = 64

    // Retail Wii Common Key (index 0) and Korean Common Key (index 1)
    private val WII_COMMON_KEY = byteArrayOf(
        0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
        0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
        0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
        0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
    )
    private val WII_KOREAN_KEY = byteArrayOf(
        0x63.toByte(), 0xB8.toByte(), 0x2B.toByte(), 0xB4.toByte(),
        0xF4.toByte(), 0x61.toByte(), 0x4E.toByte(), 0x2E.toByte(),
        0x13.toByte(), 0xF2.toByte(), 0xFE.toByte(), 0xFB.toByte(),
        0xBA.toByte(), 0x4C.toByte(), 0x9B.toByte(), 0x7E.toByte()
    )

    const val TICKET_ENC_KEY_OFFSET = 0x1BF
    const val TICKET_TITLE_ID_OFFSET = 0x1DC
    const val TICKET_COMMON_KEY_INDEX_OFFSET = 0x1F1
    const val TICKET_MIN_SIZE = 0x2A4

    /**
     * H1 hash of a single all-zero 0x7C00 payload cluster:
     * SHA-1 over 31 copies of SHA-1(1024 zero bytes) = 0x26C bytes.
     */
    private val ZERO_CLUSTER_H1: ByteArray by lazy {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val zeroBlockHash = sha1.digest(ByteArray(DATA_BLOCK_SIZE))
        val h0Block = ByteArray(H0_HASH_SIZE)
        for (b in 0 until H0_BLOCKS) {
            System.arraycopy(zeroBlockHash, 0, h0Block, b * 20, 20)
        }
        sha1.reset()
        sha1.digest(h0Block)
    }

    /**
     * Decrypts the 16-byte Wii partition Title Key from an unencrypted partition Ticket using
     * AES-128-CBC with the Wii Common Key (or Korean Common Key when `ticket[0x1F1] == 1`)
     * and IV = 8-byte Title ID (`0x1DC..0x1E3`) padded with 8 zero bytes.
     */
    fun decryptTitleKeyFromTicket(ticketBytes: ByteArray, ticketOffset: Int = 0): ByteArray {
        if (ticketOffset < 0 || ticketOffset + TICKET_COMMON_KEY_INDEX_OFFSET + 1 > ticketBytes.size) {
            throw IOException("Wii partition ticket truncated (need >= 0x1F2 bytes at offset $ticketOffset)")
        }
        val commonKeyIndex = ticketBytes[ticketOffset + TICKET_COMMON_KEY_INDEX_OFFSET].toInt() and 0xFF
        val commonKey = if (commonKeyIndex == 1) WII_KOREAN_KEY else WII_COMMON_KEY
        val iv = ByteArray(16)
        System.arraycopy(ticketBytes, ticketOffset + TICKET_TITLE_ID_OFFSET, iv, 0, 8)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(commonKey, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(ticketBytes, ticketOffset + TICKET_ENC_KEY_OFFSET, 16)
    }

    /**
     * Reusable per-worker scratch state holding MessageDigest, AES Cipher, and H1/H2 scratch tables
     * so multi-threaded RVZ->WBFS/ISO conversion avoids millions of per-cluster allocations.
     */
    class SubgroupCryptoScratch {
        val sha1: MessageDigest = MessageDigest.getInstance("SHA-1")
        val cipher: Cipher = Cipher.getInstance("AES/CBC/NoPadding")
        val zeroIv: IvParameterSpec = IvParameterSpec(ByteArray(16))
        val h1Tables: Array<ByteArray> = Array(8) { ByteArray(H1_REGION_SIZE) }
        val h2Table: ByteArray = ByteArray(H2_REGION_SIZE)
    }

    /**
     * Builds full H0/H1/H2 hash blocks for up to 64 clusters in a Wii subgroup, applies all
     * `exceptions`, and encrypts every cluster in place inside `outClusters` (`clusterCount * 0x8000`):
     * - H0: 31 * SHA-1 over 0x400 payload at 0x000..0x26B, padding 0x26C..0x27F = 0x00.
     * - H1: 8 * SHA-1 over 0x26C bytes (0x000..0x26B, excluding the 20-byte zero pad) of the
     *       8 clusters per sub-cluster at 0x280..0x31F, padding 0x320..0x33F = 0x00.
     * - H2: 8 * SHA-1 over 0xA0 bytes (0x280..0x31F) of the 8 sub-clusters at 0x340..0x3DF,
     *       padding 0x3E0..0x3FF = 0x00.
     * - Exceptions (`wia_except_list_t`) applied to exact hash offsets before AES-128-CBC encryption.
     * - AES-128-CBC with `partKey`: hash block 0x000..0x3FF with null IV, payload 0x400..0x7FFF with
     *   IV = encrypted bytes 0x3D0..0x3DF.
     */
    fun buildAndEncryptSubgroup(
        decryptedPayloads: ByteArray,
        clusterCount: Int,
        partKey: ByteArray,
        exceptions: List<WiaHashException>,
        outClusters: ByteArray,
        outH2Table: ByteArray? = null,
        partialMode: PartialSubgroupHashMode = PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS,
        scratch: SubgroupCryptoScratch? = null
    ) {
        val count = clusterCount.coerceIn(0, SUBGROUP_CLUSTERS)
        if (count == 0) return

        val sha1 = scratch?.sha1 ?: MessageDigest.getInstance("SHA-1")

        // 1. Zero entire 0x400 hash header (guarantees 0x26C..0x27F, 0x320..0x33F, 0x3E0..0x3FF are 0x00),
        //    copy decrypted payloads, and compute H0 (31 * 20 bytes at 0x000..0x26B).
        for (c in 0 until count) {
            val clusterBase = c * CLUSTER_SIZE
            val payloadSrc = c * PAYLOAD_SIZE
            Arrays.fill(outClusters, clusterBase, clusterBase + HASH_BLOCK_SIZE, 0.toByte())
            System.arraycopy(decryptedPayloads, payloadSrc, outClusters, clusterBase + HASH_BLOCK_SIZE, PAYLOAD_SIZE)

            for (b in 0 until H0_BLOCKS) {
                sha1.reset()
                sha1.update(outClusters, clusterBase + HASH_BLOCK_SIZE + b * DATA_BLOCK_SIZE, DATA_BLOCK_SIZE)
                sha1.digest(outClusters, clusterBase + b * 20, 20)
            }
        }

        // 2. Compute H1 (8 sub-clusters of 8 clusters): SHA-1 over 0x26C bytes (0x000..0x26B, excluding 0x26C..0x27F pad).
        //    For incomplete final subgroups (count < 64), ZERO_PADDED_64_CLUSTERS hashes missing clusters as 0x00 payloads.
        val h1Tables = scratch?.h1Tables ?: Array(8) { ByteArray(H1_REGION_SIZE) }
        for (g in 0 until 8) {
            val table = h1Tables[g]
            if (scratch != null) Arrays.fill(table, 0.toByte())
            for (j in 0 until 8) {
                val c = g * 8 + j
                if (c < count) {
                    sha1.reset()
                    sha1.update(outClusters, c * CLUSTER_SIZE, H0_HASH_SIZE)
                    sha1.digest(table, j * 20, 20)
                } else if (partialMode == PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS) {
                    System.arraycopy(ZERO_CLUSTER_H1, 0, table, j * 20, 20)
                }
            }
            for (j in 0 until 8) {
                val c = g * 8 + j
                if (c < count) {
                    System.arraycopy(table, 0, outClusters, c * CLUSTER_SIZE + H1_OFFSET, H1_REGION_SIZE)
                }
            }
        }

        // 3. Compute H2 (1 table of 8 hashes shared by all clusters in subgroup): SHA-1 over each 0xA0-byte H1 table
        val h2Table = scratch?.h2Table ?: ByteArray(H2_REGION_SIZE)
        if (scratch != null) Arrays.fill(h2Table, 0.toByte())
        for (g in 0 until 8) {
            if (partialMode == PartialSubgroupHashMode.ZERO_MISSING_H1_AND_H2 && g * 8 >= count) {
                continue
            }
            sha1.reset()
            sha1.update(h1Tables[g], 0, H1_REGION_SIZE)
            sha1.digest(h2Table, g * 20, 20)
        }
        for (c in 0 until count) {
            System.arraycopy(h2Table, 0, outClusters, c * CLUSTER_SIZE + H2_OFFSET, H2_REGION_SIZE)
        }

        // 4. Apply `wia_except_list_t` hash exceptions (offset is within 64 * 0x400 hash area) before encryption
        for (exc in exceptions) {
            if (exc.offset < 0) continue
            val clusterIdx = exc.offset / HASH_BLOCK_SIZE
            val inHeaderOff = exc.offset % HASH_BLOCK_SIZE
            if (clusterIdx in 0 until count && inHeaderOff + 20 <= HASH_BLOCK_SIZE) {
                System.arraycopy(exc.hash20, 0, outClusters, clusterIdx * CLUSTER_SIZE + inHeaderOff, 20)
            }
        }

        // Capture final pre-encryption H2 table (after hash exceptions) for H3 SHA-1 verification
        if (outH2Table != null && outH2Table.size >= H2_REGION_SIZE) {
            System.arraycopy(outClusters, H2_OFFSET, outH2Table, 0, H2_REGION_SIZE)
        }

        // 5. AES-128-CBC encrypt every cluster:
        //    - Hash header (0x000..0x3FF): Null IV (16 zero bytes)
        //    - Payload (0x400..0x7FFF): IV = encrypted hash header bytes 0x3D0..0x3DF
        val keySpec = SecretKeySpec(partKey, "AES")
        val cipher = scratch?.cipher ?: Cipher.getInstance("AES/CBC/NoPadding")
        val zeroIv = scratch?.zeroIv ?: IvParameterSpec(ByteArray(16))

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

    /**
     * Decrypts a single 0x8000-byte encrypted Wii cluster and verifies its H0, H1 (for `clusterIndexInSubgroup`),
     * H2, and mandatory zero-padding regions (0x26C..0x27F, 0x320..0x33F, 0x3E0..0x3FF).
     */
    fun decryptAndVerifyCluster(
        encryptedCluster: ByteArray,
        clusterOffset: Int,
        clusterIndexInSubgroup: Int,
        partKey: ByteArray,
        outDecryptedHeader: ByteArray = ByteArray(HASH_BLOCK_SIZE),
        outDecryptedPayload: ByteArray = ByteArray(PAYLOAD_SIZE)
    ): Boolean {
        if (clusterOffset < 0 || clusterOffset + CLUSTER_SIZE > encryptedCluster.size) return false
        val keySpec = SecretKeySpec(partKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(ByteArray(16)))
        cipher.doFinal(encryptedCluster, clusterOffset, HASH_BLOCK_SIZE, outDecryptedHeader, 0)

        val payloadIv = IvParameterSpec(encryptedCluster, clusterOffset + PAYLOAD_IV_OFFSET, 16)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, payloadIv)
        cipher.doFinal(encryptedCluster, clusterOffset + HASH_BLOCK_SIZE, PAYLOAD_SIZE, outDecryptedPayload, 0)

        // Verify mandatory zero padding regions
        for (i in 0x26C until 0x280) if (outDecryptedHeader[i] != 0.toByte()) return false
        for (i in 0x320 until 0x340) if (outDecryptedHeader[i] != 0.toByte()) return false
        for (i in 0x3E0 until 0x400) if (outDecryptedHeader[i] != 0.toByte()) return false

        val sha1 = MessageDigest.getInstance("SHA-1")
        // Verify all 31 H0 hashes
        for (b in 0 until H0_BLOCKS) {
            sha1.reset()
            sha1.update(outDecryptedPayload, b * DATA_BLOCK_SIZE, DATA_BLOCK_SIZE)
            val expected = sha1.digest()
            for (k in 0 until 20) {
                if (outDecryptedHeader[b * 20 + k] != expected[k]) return false
            }
        }
        // Verify H1[clusterIndexInSubgroup % 8] == SHA-1(0x000..0x26B) (exact 620 B, excluding 0x26C..0x27F pad)
        sha1.reset()
        sha1.update(outDecryptedHeader, 0, H0_HASH_SIZE)
        val expectedH1 = sha1.digest()
        val h1Slot = (clusterIndexInSubgroup and 7) * 20
        for (k in 0 until 20) {
            if (outDecryptedHeader[H1_OFFSET + h1Slot + k] != expectedH1[k]) return false
        }
        // Verify H2[clusterIndexInSubgroup / 8] == SHA-1(0x280..0x31F)
        sha1.reset()
        sha1.update(outDecryptedHeader, H1_OFFSET, H1_REGION_SIZE)
        val expectedH2 = sha1.digest()
        val h2Slot = ((clusterIndexInSubgroup ushr 3) and 7) * 20
        for (k in 0 until 20) {
            if (outDecryptedHeader[H2_OFFSET + h2Slot + k] != expectedH2[k]) return false
        }
        return true
    }
}
