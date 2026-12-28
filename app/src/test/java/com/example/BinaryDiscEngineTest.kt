package com.example

import com.example.io.BinaryUtils
import com.example.io.CoverArtManager
import com.example.io.CoverArtType
import com.example.io.DiscHeaderParser
import com.example.io.HomebrewClient
import com.example.io.SafTreeHelper
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscRegion
import com.example.model.DiscPart
import com.example.model.GameBackup
import com.example.model.Mq1Naming
import com.example.model.SplitPreset
import com.example.model.StorageSourceType
import com.example.model.WadTitleCategory
import com.example.model.WadType
import com.example.tools.CheatCodeManager
import com.example.tools.SelectionTransferToolkit
import com.example.tools.WadProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryDiscEngineTest {

    @Test
    fun parseWiiDiscHeader_extractsGameIdTitleRegionAndMagic() {
        val header = ByteArray(0x100)
        "RMCE01".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        header[6] = 0
        header[7] = 1
        BinaryUtils.writeU32BE(header, 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario Kart Wii".toByteArray(Charsets.UTF_8).copyInto(header, 0x20)

        val parsed = DiscHeaderParser.parseNintendoDiscHeader(header, 0)
        assertTrue(parsed.validMagic)
        assertEquals(ConsoleSystem.WII, parsed.system)
        assertEquals("RMCE01", parsed.gameId)
        assertEquals("01", parsed.makerCode)
        assertEquals(DiscRegion.USA, parsed.region)
        assertEquals("Mario Kart Wii", parsed.title)
        assertEquals(0, parsed.discNumber)
        assertEquals(1, parsed.discVersion)
    }

    @Test
    fun parseGameCubeHeader_extractsMagicAndPalRegion() {
        val header = ByteArray(0x100)
        "GALP01".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        BinaryUtils.writeU32BE(header, 0x1C, BinaryUtils.GC_MAGIC.toLong())
        "Super Smash Bros Melee".toByteArray(Charsets.UTF_8).copyInto(header, 0x20)

        val parsed = DiscHeaderParser.parseNintendoDiscHeader(header, 0)
        assertTrue(parsed.validMagic)
        assertEquals(ConsoleSystem.GAMECUBE, parsed.system)
        assertEquals("GALP01", parsed.gameId)
        assertEquals(DiscRegion.PAL, parsed.region)
        assertEquals("Super Smash Bros Melee", parsed.title)
    }

    @Test
    fun binaryEndianHelpers_roundTripAccurately() {
        val buf = ByteArray(16)
        BinaryUtils.writeU16BE(buf, 0, 0xBEEF)
        BinaryUtils.writeU32BE(buf, 2, BinaryUtils.WBFS_MAGIC_BE.toLong())
        BinaryUtils.writeU32LE(buf, 6, 0x0020_0000L)

        assertEquals(0xBEEF, BinaryUtils.readU16BE(buf, 0))
        assertEquals(BinaryUtils.WBFS_MAGIC_BE, BinaryUtils.readI32BE(buf, 2))
        assertEquals(0x0020_0000L, BinaryUtils.readU32LE(buf, 6))
        assertFalse(BinaryUtils.isBufferAllZero(buf, 16))
        assertTrue(BinaryUtils.isBufferAllZero(ByteArray(64), 64))
    }

    @Test
    fun mq1NamingAndFat32SplitLimit_matchStandardSpec() {
        assertEquals(
            "The Legend of Zelda [RMCE01]",
            Mq1Naming.formatGameFolderName("The Legend of Zelda: ?", "RMCE01")
        )
        assertEquals(
            "RMCE01",
            Mq1Naming.formatGameFileBaseName("RMCE01", "Mario Kart Wii")
        )
        assertEquals(4_294_934_528L, SplitPreset.FAT32_4GB.maxBytes)
        assertEquals(0L, SplitPreset.FAT32_4GB.maxBytes % BinaryUtils.WII_SECTOR_SIZE)
    }

    @Test
    fun homebrewArchivePathNormalization_stripsRedundantPrefixes() {
        assertEquals(
            "boot.dol",
            HomebrewClient.normalizeHomebrewArchivePath("apps/usbloader_gx/boot.dol", "usbloader_gx")
        )
        assertEquals(
            "meta.xml",
            HomebrewClient.normalizeHomebrewArchivePath("meta.xml", "usbloader_gx")
        )
        assertNull(HomebrewClient.normalizeHomebrewArchivePath("apps/usbloader_gx/", "usbloader_gx"))
        assertEquals(
            listOf(
                "https://hbb1.oscwii.org/api/v3/contents/usbloader_gx/archive",
                "https://hbb1.oscwii.org/api/contents/usbloader_gx/usbloader_gx.zip"
            ),
            HomebrewClient.buildMirrorCandidateUrls(
                "https://hbb1.oscwii.org/api/v3/contents/usbloader_gx/archive",
                "usbloader_gx"
            )
        )
    }

    @Test
    fun safSourceClassifier_distinguishesInternalVsUsbAndSdCard() {
        assertEquals(
            StorageSourceType.INTERNAL,
            SafTreeHelper.classifySourceType("com.android.externalstorage.documents", "primary:Download/Wii")
        )
        assertEquals(
            StorageSourceType.INTERNAL,
            SafTreeHelper.classifySourceType("com.android.providers.downloads.documents", "msf:42")
        )
        assertEquals(
            StorageSourceType.USB_SD,
            SafTreeHelper.classifySourceType("com.android.externalstorage.documents", "1A2B-3C4D:wbfs")
        )
        assertEquals(
            StorageSourceType.USB_SD,
            SafTreeHelper.classifySourceType("com.android.externalstorage.documents", "USB_DRIVE:games")
        )
    }

    @Test
    fun coverArtUrlBuilder_resolvesRegionAndValidatesGameId() {
        assertTrue(CoverArtManager.isValidGameId("RMCE01"))
        assertTrue(CoverArtManager.isValidGameId("GALE01"))
        assertFalse(CoverArtManager.isValidGameId("AB"))
        assertFalse(CoverArtManager.isValidGameId("RMC-01"))

        assertEquals(
            listOf("US", "EN"),
            CoverArtManager.resolveRegionCandidates("RMCE01", DiscRegion.USA)
        )
        assertEquals(
            listOf("DE", "EN", "US"),
            CoverArtManager.resolveRegionCandidates("RMCD01", DiscRegion.PAL_DE)
        )
        assertEquals(
            listOf("JA", "EN", "US"),
            CoverArtManager.resolveRegionCandidates("RMCJ01", DiscRegion.JAPAN)
        )

        val urls = CoverArtManager.buildCandidateUrls("rmce01", DiscRegion.USA, CoverArtType.COVER_3D)
        assertEquals(
            listOf(
                "https://art.gametdb.com/wii/cover3D/US/RMCE01.png",
                "https://art.gametdb.com/wii/cover3D/EN/RMCE01.png"
            ),
            urls
        )
        assertTrue(CoverArtManager.buildCandidateUrls("INVALID!", DiscRegion.PAL, CoverArtType.DISC).isEmpty())
    }

    @Test
    fun wadParser_extractsHeaderTmdTitleIdAndContents() {
        val header = ByteArray(64)
        BinaryUtils.writeU32BE(header, 0x00, 0x20L)
        BinaryUtils.writeU32BE(header, 0x04, WadType.INSTALLABLE.magicValue.toLong())
        BinaryUtils.writeU32BE(header, 0x08, 0x0A00L) // cert
        BinaryUtils.writeU32BE(header, 0x10, 0x02A4L) // ticket
        BinaryUtils.writeU32BE(header, 0x14, 0x0208L) // tmd (0x1E4 + 36)
        BinaryUtils.writeU32BE(header, 0x18, 0x0040L) // data

        val tmd = ByteArray(0x208)
        BinaryUtils.writeU32BE(tmd, 0x188, 58L) // IOS58
        BinaryUtils.writeU32BE(tmd, 0x18C, 0x00010001L) // Downloadable channel
        "UNEO".toByteArray(Charsets.US_ASCII).copyInto(tmd, 0x190)
        BinaryUtils.writeU16BE(tmd, 0x1DC, 5) // version 5
        BinaryUtils.writeU16BE(tmd, 0x1DE, 1) // 1 content
        BinaryUtils.writeU32BE(tmd, 0x1E4, 0x00000001L) // contentId
        BinaryUtils.writeU32BE(tmd, 0x1EC + 4, 0x00000040L) // low 32 bits of 64-bit size = 64 bytes

        val minSize = 64L + WadProcessor.align64(0x0A00L) + WadProcessor.align64(0x02A4L) +
            WadProcessor.align64(0x0208L) + WadProcessor.align64(0x0040L)
        val info = WadProcessor.parseWadMetadata(header, tmd, minSize, "content://wad", "USBLoaderGX_UNEO.wad")

        assertTrue(info.isValid)
        assertEquals(WadType.INSTALLABLE, info.wadType)
        assertEquals("00010001554E454F", info.titleIdHex)
        assertEquals("UNEO", info.shortTitleCode)
        assertEquals(WadTitleCategory.DOWNLOADABLE_CHANNEL, info.category)
        assertEquals(58, info.requiredIosNumber)
        assertEquals(5, info.titleVersion)
        assertEquals(1, info.contents.size)
        assertEquals("00000001", info.contents.first().contentIdHex)
        assertEquals(64L, info.contents.first().sizeBytes)
    }

    @Test
    fun cheatCodeManager_parsesGeckoTxtAndCompilesValidGctBinary() {
        val txt = """
            RMCE01
            Mario Kart Wii

            Unlock Everything
            0442D0C8 38000001
            0442D0CC 98030000
            * Sets save flags

            Disabled Code
            04000000 FFFFFFFF
        """.trimIndent()

        val parsed = CheatCodeManager.parseGeckoTxt(txt, "RMCE01", "Mario Kart Wii")
        assertEquals("RMCE01", parsed.gameId)
        assertEquals(2, parsed.entries.size)
        assertEquals(2, parsed.entries[0].codeLines.size)

        val enabledEntries = listOf(parsed.entries[0].copy(enabled = true), parsed.entries[1])
        val gct = CheatCodeManager.compileToGctBytes(enabledEntries)

        // Header(8) + 2 code words(16) + Footer(8) = 32 bytes
        assertEquals(32, gct.size)
        assertArrayEquals(
            byteArrayOf(0x00, 0xD0.toByte(), 0xC0.toByte(), 0xDE.toByte(), 0x00, 0xD0.toByte(), 0xC0.toByte(), 0xDE.toByte()),
            gct.copyOfRange(0, 8)
        )
        assertArrayEquals(
            byteArrayOf(0xF0.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
            gct.copyOfRange(24, 32)
        )

        val decompiled = CheatCodeManager.decompileGctBytes(gct)
        assertEquals(1, decompiled.size)
        assertEquals(listOf("0442D0C8 38000001", "0442D0CC 98030000"), decompiled.first().codeLines)
    }

    @Test
    fun cheatCodeManager_validatesHexLinesAndRespectsMasterToggle() {
        val raw = """
            0442d0c8 38000001
            0442D0CC   98030000
            0442D0CC98030000
            INVALID LINE
            04000000 1234
            
        """.trimIndent()
        val (valid, invalid) = CheatCodeManager.validateHexInput(raw)
        assertEquals(listOf("0442D0C8 38000001", "0442D0CC 98030000"), valid)
        assertEquals(3, invalid.size)

        val set = com.example.model.GameCheatSet(
            gameId = "RMCE01",
            gameTitle = "Mario Kart Wii",
            entries = listOf(
                com.example.model.CheatEntry(
                    id = "c1",
                    name = "Test",
                    codeLines = valid,
                    enabled = true
                )
            ),
            masterEnabled = true
        )
        assertTrue(set.hasActiveCheats)
        assertFalse(set.copy(masterEnabled = false).hasActiveCheats)
        assertFalse(set.copy(entries = listOf(set.entries.first().copy(enabled = false))).hasActiveCheats)
    }

    @Test
    fun selectionToolkit_buildsPreviewPathAndDetectsDuplicates() {
        val sample = GameBackup(
            id = "1",
            gameId = "RMCE01",
            internalTitle = "Mario Kart Wii",
            displayTitle = "Mario Kart Wii",
            makerCode = "01",
            region = DiscRegion.USA,
            system = ConsoleSystem.WII,
            discNumber = 0,
            discVersion = 0,
            format = DiscFormat.ISO,
            totalSizeBytes = 4_699_979_776L,
            virtualDiscSizeBytes = 4_699_979_776L,
            isDualLayer = false,
            parts = emptyList(),
            primaryUriString = "content://a",
            parentFolderUriString = "content://p",
            rootMountUriString = "content://r",
            relativeFolderLabel = "/"
        )
        assertEquals(
            "USB/wbfs/Mario Kart Wii [RMCE01]/RMCE01.wbfs",
            SelectionTransferToolkit.buildMq1TargetPathPreview(sample, "USB", true)
        )
        assertEquals(
            "USB/wbfs/MKW Custom/MKW.wbfs",
            SelectionTransferToolkit.buildMq1TargetPathPreview(sample, "USB", true, "MKW Custom", "MKW")
        )
        val dups = SelectionTransferToolkit.findDuplicateGameIds(listOf(sample, sample.copy(id = "2")))
        assertEquals(1, dups.size)
    }

    @Test
    fun discFormat_rvzAndWiaSupportPureKotlinConversion() {
        assertTrue(DiscFormat.RVZ.supportsPureKotlinConversion)
        assertFalse(DiscFormat.RVZ.requiresNativeBridgeForTranscode)
        assertTrue(DiscFormat.WIA.supportsPureKotlinConversion)
        assertFalse(DiscFormat.WIA.requiresNativeBridgeForTranscode)
    }

    @Test
    fun wiiDiscHeaderParser_parsesSpecOffsetsAndStableId() {
        val buf = ByteArray(0x140)
        BinaryUtils.writeU32BE(buf, 0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ.toLong())
        BinaryUtils.writeU32BE(buf, 0x04, 0x01000000L)
        BinaryUtils.writeU32BE(buf, 0x08, 0x01000000L)
        BinaryUtils.writeU32BE(buf, 0x0C, 0xDCL) // disc_head_size
        // isoFileSize at 0x24 (4,699,979,776 B = Wii SL)
        java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.BIG_ENDIAN)
            .putLong(0x24, BinaryUtils.WII_SL_SIZE)
        BinaryUtils.writeU32BE(buf, 0x48, 2L) // Wii
        BinaryUtils.writeU32BE(buf, 0x4C, 5L) // Zstandard
        BinaryUtils.writeU32BE(buf, 0x54, 0x20000L) // 128 KiB chunk
        // dhead at 0x58
        "RWSPA4".toByteArray(Charsets.US_ASCII).copyInto(buf, 0x58)
        BinaryUtils.writeU32BE(buf, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario & Sonic at the Olympic Games".toByteArray(Charsets.UTF_8).copyInto(buf, 0x58 + 0x20)

        val info = com.example.io.WiiDiscHeaderParser.parseRvzWiaHeader(buf, buf.size.toLong(), "olympic.rvz")
        assertTrue(info.isValid)
        assertTrue(info.isRvz)
        assertTrue(info.wiiMagicValid)
        assertEquals(0xDC, info.discHeadSize)
        assertEquals(BinaryUtils.WII_SL_SIZE, info.isoFileSize)
        assertEquals("RWSPA4", info.gameId)
        assertEquals("Mario & Sonic at the Olympic Games", info.internalTitle)

        val stableA = com.example.io.WiiDiscHeaderParser.generateStableIdFromName("custom_backup_a.iso")
        val stableB = com.example.io.WiiDiscHeaderParser.generateStableIdFromName("custom_backup_b.iso")
        assertEquals(6, stableA.length)
        assertTrue(stableA.all { it in 'A'..'Z' || it in '0'..'9' })
        assertFalse(stableA == "RMCP01")
        assertFalse(stableA == stableB)
    }

    @Test
    fun wiiLfgAndRvzUnpack_reconstructsPrngAndLiteralSegments() {
        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 7 + 3).toByte() }
        val lfg = com.example.io.WiiLfgGenerator()
        lfg.initializeFromSeedBytes(seed)
        val expectedPrng = ByteArray(128)
        lfg.fillBytes(expectedPrng, 0, 128)

        val literal = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())
        val packed = ByteArray(4 + literal.size + 4 + seed.size)
        BinaryUtils.writeU32BE(packed, 0, literal.size.toLong())
        literal.copyInto(packed, 4)
        BinaryUtils.writeU32BE(packed, 4 + literal.size, 0x80000000L or 128L)
        seed.copyInto(packed, 4 + literal.size + 4)

        val unpacked = com.example.io.RvzWiaDecoder.rvzUnpack(
            packed = packed,
            startOffset = 0,
            endOffset = packed.size,
            targetLen = literal.size + 128,
            dataOffset = 0L,
            prngAlignment = 0x8000
        )
        assertArrayEquals(literal, unpacked.copyOfRange(0, literal.size))
        // Note: PRNG segment starts at dataOffset = 8, so verify with forwardBytes(8)
        val lfgAligned = com.example.io.WiiLfgGenerator()
        lfgAligned.initializeFromSeedBytes(seed)
        lfgAligned.forwardBytes(literal.size)
        val expectedAlignedPrng = ByteArray(128)
        lfgAligned.fillBytes(expectedAlignedPrng, 0, 128)
        assertArrayEquals(expectedAlignedPrng, unpacked.copyOfRange(literal.size, literal.size + 128))
    }

    @Test
    fun wiiClusterCrypto_hashesExact0x26CH0ForH1AndEncryptsRoundTrip() {
        val payload = ByteArray(com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) { (it * 13).toByte() }
        val partKey = ByteArray(16) { (it + 1).toByte() }
        val outCluster = ByteArray(com.example.io.WiiClusterCrypto.CLUSTER_SIZE)

        val customHash = ByteArray(20) { 0x5A }
        val exceptions = listOf(com.example.io.WiaHashException(offset = 0x3C0, hash20 = customHash))

        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = payload,
            clusterCount = 1,
            partKey = partKey,
            exceptions = exceptions,
            outClusters = outCluster
        )

        // Decrypt header with null IV and verify H1[0] == SHA-1(H0[0x000..0x26B]) (exact 620 B, NOT 640 B!)
        val keySpec = javax.crypto.spec.SecretKeySpec(partKey, "AES")
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, keySpec, javax.crypto.spec.IvParameterSpec(ByteArray(16)))
        val decryptedHeader = cipher.doFinal(outCluster, 0, com.example.io.WiiClusterCrypto.HASH_BLOCK_SIZE)

        val sha1 = java.security.MessageDigest.getInstance("SHA-1")
        val expectedH1_0 = sha1.digest(decryptedHeader.copyOfRange(0, 0x26C))
        val wrongPaddedH1_0 = sha1.digest(decryptedHeader.copyOfRange(0, 0x280))
        val actualH1_0 = decryptedHeader.copyOfRange(0x280, 0x280 + 20)
        assertArrayEquals(expectedH1_0, actualH1_0)
        assertFalse(
            "H1 MUST NOT include the 20-byte zero padding at 0x26C..0x27F",
            actualH1_0.contentEquals(wrongPaddedH1_0)
        )
        assertArrayEquals(customHash, decryptedHeader.copyOfRange(0x3C0, 0x3C0 + 20))

        // Decrypt payload using encrypted header bytes 0x3D0..0x3DF as IV and verify bit-exact match
        val payloadIv = javax.crypto.spec.IvParameterSpec(outCluster, 0x3D0, 16)
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, keySpec, payloadIv)
        val decryptedPayload = cipher.doFinal(outCluster, 0x400, com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        assertArrayEquals(payload, decryptedPayload)
    }

    @Test
    fun rvzWiaDecoder_streamsFullIsoSizeWithValidHeaderAndPartition() = kotlinx.coroutines.test.runTest {
        // Build a valid 4 MiB (0x400000) synthetic uncompressed RVZ archive with:
        // - dhead[0x80] (GameID RWSPA4 + Wii magic)
        // - 1 raw data region covering 0x80..0x40000
        // - 1 Wii partition (pd0 = 1 sector at sector 8 = 0x40000)
        // - Trailing gap up to 4 MiB (0x400000) -> proves decoder writes full isoFileSize, NOT 2 MiB!
        val isoFileSize = 4L * 1024L * 1024L // 4 MiB
        val chunkSize = 0x20000 // 128 KiB
        val partKey = ByteArray(16) { (it + 0x20).toByte() }

        val rawGroup0 = ByteArray(chunkSize) { 0x33 }
        val partPayload0 = ByteArray(com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) { 0x44 }
        // Group 1 (uncompressed partition group): 2-byte n_exceptions=0 + 2-byte 4-byte align pad + 0x7C00 payload
        val partGroup1 = ByteArray(4 + partPayload0.size)
        partPayload0.copyInto(partGroup1, 4)

        val baos = java.io.ByteArrayOutputStream()
        val fileHeadAndDisc = ByteArray(0x48 + 0xDC)
        baos.write(fileHeadAndDisc) // placeholder, patched below

        fun align4() {
            while (baos.size() % 4 != 0) baos.write(0)
        }

        // Write group 0 data (raw)
        align4()
        val g0Off = baos.size().toLong()
        baos.write(rawGroup0)

        // Write group 1 data (partition pd0)
        align4()
        val g1Off = baos.size().toLong()
        baos.write(partGroup1)

        // Write wia_part_t (48 bytes)
        align4()
        val partOff = baos.size().toLong()
        val partTable = ByteArray(0x30)
        partKey.copyInto(partTable, 0)
        BinaryUtils.writeU32BE(partTable, 16, 8L) // pd0.first_sector = 8 (0x40000)
        BinaryUtils.writeU32BE(partTable, 20, 1L) // pd0.n_sectors = 1
        BinaryUtils.writeU32BE(partTable, 24, 1L) // pd0.group_index = 1
        BinaryUtils.writeU32BE(partTable, 28, 1L) // pd0.n_groups = 1
        baos.write(partTable)

        // Write wia_raw_data_t (24 bytes)
        align4()
        val rawDataOff = baos.size().toLong()
        val rawTable = ByteArray(24)
        java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            putLong(0, 0x80L)
            putLong(8, (chunkSize - 0x80).toLong())
            putInt(16, 0) // group_index = 0
            putInt(20, 1) // n_groups = 1
        }
        baos.write(rawTable)

        // Write rvz_group_t (2 entries * 12 bytes = 24 bytes)
        align4()
        val groupOff = baos.size().toLong()
        val groupTable = ByteArray(24)
        BinaryUtils.writeU32BE(groupTable, 0, g0Off ushr 2)
        BinaryUtils.writeU32BE(groupTable, 4, rawGroup0.size.toLong()) // MSB 0 = uncompressed
        BinaryUtils.writeU32BE(groupTable, 8, 0L) // rvz_packed_size = 0
        BinaryUtils.writeU32BE(groupTable, 12, g1Off ushr 2)
        BinaryUtils.writeU32BE(groupTable, 16, partGroup1.size.toLong())
        BinaryUtils.writeU32BE(groupTable, 20, 0L)
        baos.write(groupTable)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2) // Wii
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RWSPA4".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario & Sonic Olympic".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 1) // n_part
        hdr.putInt(0xDC, 0x30) // part_t_size
        hdr.putLong(0xE0, partOff)
        hdr.putInt(0xFC, 1) // n_raw_data
        hdr.putLong(0x100, rawDataOff)
        hdr.putInt(0x108, rawTable.size)
        hdr.putInt(0x10C, 2) // n_groups
        hdr.putLong(0x110, groupOff)
        hdr.putInt(0x118, groupTable.size)

        val outIso = java.io.ByteArrayOutputStream(isoFileSize.toInt())
        val (parsedHeader, written) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "mario_sonic.rvz"
        ) { _, bytes, length ->
            outIso.write(bytes, 0, length)
        }

        val isoBytes = outIso.toByteArray()
        assertEquals(isoFileSize, written)
        assertEquals(isoFileSize.toInt(), isoBytes.size)
        assertEquals("RWSPA4", parsedHeader.gameId)

        // Verify resulting ISO passes DiscHeaderParser with valid Wii magic at 0x18 and GameID at 0x00..0x05!
        val parsedIso = DiscHeaderParser.parseNintendoDiscHeader(isoBytes, 0)
        assertTrue(parsedIso.validMagic)
        assertEquals(ConsoleSystem.WII, parsedIso.system)
        assertEquals("RWSPA4", parsedIso.gameId)
        assertEquals("Mario & Sonic Olympic", parsedIso.title)
        assertEquals(0x33.toByte(), isoBytes[0x80])
    }

    @Test
    fun rvzWiaDecoder_zstdAndRvzPacked_firstRawRegion0x80To0x50000_exact64KiBThirdGroup() = kotlinx.coroutines.test.runTest {
        // Reproduces Dolphin RVZ with chunk_size = 128 KiB (0x20000) and first wia_raw_data_t
        // having raw_data_off = 0x80, raw_data_size = 0x4FF80 (actual span = 0x50000 across 3 groups:
        // Group 0 = 128 KiB, Group 1 = 128 KiB, Group 2 = 64 KiB = 65536 B).
        val isoFileSize = 0x50000L
        val chunkSize = 0x20000 // 128 KiB
        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 5 + 3).toByte() }

        fun makePackedPrngAndTail(totalBytes: Int, tailLiteralBytes: Int): ByteArray {
            val prngLen = totalBytes - tailLiteralBytes
            val packed = ByteArray(4 + seed.size + 4 + tailLiteralBytes)
            BinaryUtils.writeU32BE(packed, 0, 0x80000000L or prngLen.toLong())
            seed.copyInto(packed, 4)
            BinaryUtils.writeU32BE(packed, 4 + seed.size, tailLiteralBytes.toLong())
            for (i in 0 until tailLiteralBytes) {
                packed[4 + seed.size + 4 + i] = ((i xor 0x5A) and 0xFF).toByte()
            }
            return packed
        }

        val g0Packed = makePackedPrngAndTail(chunkSize, 1024)
        val g1Packed = makePackedPrngAndTail(chunkSize, 1024)
        // Group 2 has 64512 B PRNG + 1024 B literal = 65536 B (exact match for 0x40000..0x50000!)
        val g2Packed = makePackedPrngAndTail(65536, 1024)

        val g0Zstd = com.github.luben.zstd.Zstd.compress(g0Packed)
        val g1Zstd = com.github.luben.zstd.Zstd.compress(g1Packed)
        val g2Zstd = com.github.luben.zstd.Zstd.compress(g2Packed)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        align4(); val g0Off = baos.size().toLong(); baos.write(g0Zstd)
        align4(); val g1Off = baos.size().toLong(); baos.write(g1Zstd)
        align4(); val g2Off = baos.size().toLong(); baos.write(g2Zstd)

        // wia_raw_data_t (compressed with Zstd)
        val rawTableUncomp = ByteArray(24)
        java.nio.ByteBuffer.wrap(rawTableUncomp).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            putLong(0, 0x80L)
            putLong(8, 0x4FF80L)
            putInt(16, 0)
            putInt(20, 3)
        }
        val rawTableZstd = com.github.luben.zstd.Zstd.compress(rawTableUncomp)
        align4(); val rawOff = baos.size().toLong(); baos.write(rawTableZstd)

        // rvz_group_t (3 entries * 12 bytes = 36 bytes, compressed with Zstd)
        val groupTableUncomp = ByteArray(36)
        fun putGroup(idx: Int, off: Long, compSize: Int, packedSize: Int) {
            val base = idx * 12
            BinaryUtils.writeU32BE(groupTableUncomp, base, off ushr 2)
            BinaryUtils.writeU32BE(groupTableUncomp, base + 4, 0x80000000L or compSize.toLong())
            BinaryUtils.writeU32BE(groupTableUncomp, base + 8, packedSize.toLong())
        }
        putGroup(0, g0Off, g0Zstd.size, g0Packed.size)
        putGroup(1, g1Off, g1Zstd.size, g1Packed.size)
        putGroup(2, g2Off, g2Zstd.size, g2Packed.size)
        val groupTableZstd = com.github.luben.zstd.Zstd.compress(groupTableUncomp)
        align4(); val groupOff = baos.size().toLong(); baos.write(groupTableZstd)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2) // Wii
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_ZSTD)
        hdr.putInt(0x50, 5)
        hdr.putInt(0x54, chunkSize)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "MARIO & SONIC AT THE OLYMPIC GAMES".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 0) // n_part
        hdr.putInt(0xDC, 0x30)
        hdr.putLong(0xE0, 0L)
        hdr.putInt(0xFC, 1) // n_raw_data
        hdr.putLong(0x100, rawOff)
        hdr.putInt(0x108, rawTableZstd.size)
        hdr.putInt(0x10C, 3) // n_groups
        hdr.putLong(0x110, groupOff)
        hdr.putInt(0x118, groupTableZstd.size)

        val outIso = java.io.ByteArrayOutputStream(isoFileSize.toInt())
        val (parsedHeader, written) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "RWSP8P.rvz"
        ) { _, bytes, length ->
            outIso.write(bytes, 0, length)
        }

        val isoBytes = outIso.toByteArray()
        assertEquals(isoFileSize, written)
        assertEquals(isoFileSize.toInt(), isoBytes.size)
        assertEquals("RWSP8P", parsedHeader.gameId)
        val parsedIso = DiscHeaderParser.parseNintendoDiscHeader(isoBytes, 0)
        assertTrue(parsedIso.validMagic)
        assertEquals("RWSP8P", parsedIso.gameId)
        // Verify tail literal bytes of Group 2 landed at exact offset 0x4FC00..0x4FFFF
        assertEquals((0 xor 0x5A).toByte(), isoBytes[0x4FC00])
        assertEquals((1023 xor 0x5A).toByte(), isoBytes[0x4FFFF])
    }

    @Test
    fun rvzWiaDecoder_partitionMixedCompressedAndUncompressedFallbackRvzPackedGroups() = kotlinx.coroutines.test.runTest {
        // Reproduces exact Mario & Sonic RVZ partition failure:
        // Header compression = ZSTD, chunkSize = 128 KiB (4 Wii sectors = 4 * 0x7C00 = 126976 B).
        // Group 0 (pd0): incompressible PRNG seeds -> RVZ stores with bit 31 = 0 (effective NONE),
        //   so wia_except_list_t (2 B: 00 00) IS followed by 2 B alignment padding (00 00),
        //   then 5 PRNG segments (5 * 72 B = 360 B) -> total stored size = 364 B!
        // Group 1 (pd0): Zstd-compressed (bit 31 = 1) -> wia_except_list_t (2 B: 00 00) is NOT padded,
        //   immediately followed by RVZ-packed segments!
        val chunkSize = 0x20000 // 128 KiB = 4 sectors
        val sectorsPerGroup = 4
        val groupPayloadBytes = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE // 126,976 B
        val totalSectors = 8L // 2 groups of 4 sectors starting at sector 8 (0x40000)
        val isoFileSize = (8L + totalSectors) * com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val partKey = ByteArray(16) { (it + 0x11).toByte() }
        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 7 + 1).toByte() }

        // Group 0: 2 B n_exceptions=0 + 2 B alignment pad + 5 PRNG segments totaling 126,976 B = 364 B
        val segSizes = intArrayOf(31744, 31744, 31744, 15872, 15872) // sum = 126,976
        val g0Stored = ByteArray(4 + segSizes.size * (4 + seed.size)) // 4 + 360 = 364 B!
        assertEquals(364, g0Stored.size)
        var pos = 4 // 0..1 = 0x0000 (n_exceptions=0), 2..3 = 0x0000 (4-byte alignment padding)
        for (sz in segSizes) {
            BinaryUtils.writeU32BE(g0Stored, pos, 0x80000000L or sz.toLong())
            pos += 4
            seed.copyInto(g0Stored, pos)
            pos += seed.size
        }

        // Group 1: Zstd-compressed, NO 4-byte padding after 2 B n_exceptions=0
        val g1Uncomp = ByteArray(2 + 4 + seed.size) // 2 + 72 = 74 B
        BinaryUtils.writeU32BE(g1Uncomp, 2, 0x80000000L or groupPayloadBytes.toLong())
        seed.copyInto(g1Uncomp, 6)
        val g1Zstd = com.github.luben.zstd.Zstd.compress(g1Uncomp)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        align4(); val g0Off = baos.size().toLong(); baos.write(g0Stored)
        align4(); val g1Off = baos.size().toLong(); baos.write(g1Zstd)

        align4(); val partOff = baos.size().toLong()
        val partTable = ByteArray(0x30)
        partKey.copyInto(partTable, 0)
        BinaryUtils.writeU32BE(partTable, 16, 8L) // pd0.first_sector = 8 (0x40000)
        BinaryUtils.writeU32BE(partTable, 20, totalSectors)
        BinaryUtils.writeU32BE(partTable, 24, 0L) // group_index = 0
        BinaryUtils.writeU32BE(partTable, 28, 2L) // n_groups = 2
        baos.write(partTable)

        val groupTableUncomp = ByteArray(24)
        // Group 0: uncompressed fallback (MSB 0), storedSize = 364, rvzPackedSize = 364
        BinaryUtils.writeU32BE(groupTableUncomp, 0, g0Off ushr 2)
        BinaryUtils.writeU32BE(groupTableUncomp, 4, g0Stored.size.toLong())
        BinaryUtils.writeU32BE(groupTableUncomp, 8, g0Stored.size.toLong())
        // Group 1: Zstd-compressed (MSB 1), rvzPackedSize = g1Uncomp.size
        BinaryUtils.writeU32BE(groupTableUncomp, 12, g1Off ushr 2)
        BinaryUtils.writeU32BE(groupTableUncomp, 16, 0x80000000L or g1Zstd.size.toLong())
        BinaryUtils.writeU32BE(groupTableUncomp, 20, g1Uncomp.size.toLong())
        val groupTableZstd = com.github.luben.zstd.Zstd.compress(groupTableUncomp)
        align4(); val groupOff = baos.size().toLong(); baos.write(groupTableZstd)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2) // Wii
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_ZSTD)
        hdr.putInt(0x50, 5)
        hdr.putInt(0x54, chunkSize)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "MARIO & SONIC".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 1) // n_part
        hdr.putInt(0xDC, 0x30)
        hdr.putLong(0xE0, partOff)
        hdr.putInt(0xFC, 0) // n_raw_data
        hdr.putLong(0x100, 0L)
        hdr.putInt(0x108, 0)
        hdr.putInt(0x10C, 2) // n_groups
        hdr.putLong(0x110, groupOff)
        hdr.putInt(0x118, groupTableZstd.size)

        val outIso = java.io.ByteArrayOutputStream(isoFileSize.toInt())
        val (_, written) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "RWSP8P.rvz"
        ) { _, bytes, length ->
            outIso.write(bytes, 0, length)
        }

        assertEquals(isoFileSize, written)
        assertEquals(isoFileSize.toInt(), outIso.size())
    }

    @Test
    fun rvzWiaDecoder_64BitWiiSlFull438GbIsoAndDirectWbfsStream_noIntOverflowTruncation() = kotlinx.coroutines.test.runTest {
        // Regression test for the exact ~100–386 MB truncation bug:
        // On a 4.38 GiB Wii SL disc (4,699,979,776 B = 0x1_1824_0000), once discPos > 0x1824_0000 (~386 MiB),
        // (totalIsoSize - discPos) sits in [0x8000_0000..0xFFFF_FFFF], which overflowed to a NEGATIVE Int!
        val isoFileSize = BinaryUtils.WII_SL_SIZE // 4,699,979,776 L (~4.38 GiB)
        val chunkSize = 0x20000 // 128 KiB = 4 Wii clusters
        val partKey = ByteArray(16) { (it + 0x31).toByte() }
        val payloadBytes = ByteArray(4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) { ((it * 17 + 5) and 0xFF).toByte() }
        val partGroupData = ByteArray(4 + payloadBytes.size) // 2 B n_exc=0 + 2 B align pad + 4*0x7C00 payload
        payloadBytes.copyInto(partGroupData, 4)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        align4(); val partGroupOff = baos.size().toLong(); baos.write(partGroupData)

        // 3 partition regions spanning before and well past the 386 MiB Int-overflow boundary + 2 GiB boundary:
        // Part 0: 0x0500_0000 (80 MiB), 8 sectors (group 0 = real data, group 1 = zeroed data_size==0)
        // Part 1: 0x2000_0000 (512 MiB, inside [0x8000_0000..0xFFFF_FFFF] remaining!), 4 sectors (group 2)
        // Part 2: 0xA000_0000 (2.5 GiB), 4 sectors (group 3)
        align4(); val partOff = baos.size().toLong()
        val partTable = ByteArray(3 * 0x30)
        fun writePart(idx: Int, firstSector: Long, nSectors: Long, groupIndex: Int, nGroups: Int) {
            val base = idx * 0x30
            partKey.copyInto(partTable, base)
            BinaryUtils.writeU32BE(partTable, base + 16, firstSector)
            BinaryUtils.writeU32BE(partTable, base + 20, nSectors)
            BinaryUtils.writeU32BE(partTable, base + 24, groupIndex.toLong())
            BinaryUtils.writeU32BE(partTable, base + 28, nGroups.toLong())
        }
        writePart(0, 0x0500_0000L / 0x8000L, 8L, 0, 2)
        writePart(1, 0x2000_0000L / 0x8000L, 4L, 2, 1)
        writePart(2, 0xA000_0000L / 0x8000L, 4L, 3, 1)
        baos.write(partTable)

        // rvz_group_t: 4 groups (groups 0, 2, 3 share partGroupOff; group 1 has data_size == 0!)
        val groupTable = ByteArray(4 * 12)
        fun writeGroup(idx: Int, off: Long, size: Int) {
            val base = idx * 12
            BinaryUtils.writeU32BE(groupTable, base, off ushr 2)
            BinaryUtils.writeU32BE(groupTable, base + 4, size.toLong())
            BinaryUtils.writeU32BE(groupTable, base + 8, 0L)
        }
        writeGroup(0, partGroupOff, partGroupData.size)
        writeGroup(1, 0L, 0) // empty/zeroed group must emit zeroes cleanly without aborting
        writeGroup(2, partGroupOff, partGroupData.size)
        writeGroup(3, partGroupOff, partGroupData.size)
        align4(); val groupOff = baos.size().toLong(); baos.write(groupTable)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2) // Wii
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RMCE01".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario Kart Wii".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 3) // n_part
        hdr.putInt(0xDC, 0x30)
        hdr.putLong(0xE0, partOff)
        hdr.putInt(0xFC, 0) // n_raw_data
        hdr.putLong(0x100, 0L)
        hdr.putInt(0x108, 0)
        hdr.putInt(0x10C, 4) // n_groups
        hdr.putLong(0x110, groupOff)
        hdr.putInt(0x118, groupTable.size)

        // 1. Verify full 4.38 GiB ISO streaming writes EVERY byte up to exact isoFileSize,
        //    encrypts data_size==0 partition groups with valid H0/H1/H2 + AES-128-CBC (NOT raw zeroes!),
        //    and emits non-zero partition data past 512 MiB & 2.5 GiB.
        var totalStreamed = 0L
        var sawNonZeroAt80M = false
        val zeroGroupClusterSample = ByteArray(com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
        var capturedZeroGroupCluster = false
        var sawNonZeroAt512M = false
        var sawNonZeroAt2560M = false
        val (_, writtenIso) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "RMCE01.rvz"
        ) { discOffset, bytes, length ->
            assertEquals(totalStreamed, discOffset)
            totalStreamed += length.toLong()
            val end = discOffset + length.toLong()
            if (discOffset <= 0x0500_0000L && end > 0x0500_0000L) {
                if (!BinaryUtils.isBufferAllZero(bytes, minOf(length, chunkSize))) sawNonZeroAt80M = true
            }
            // Group 1 (data_size == 0) starts at cluster index 4 of Part 0 = 0x0502_0000
            if (!capturedZeroGroupCluster && discOffset <= 0x0502_0000L && end >= 0x0502_8000L) {
                val off = (0x0502_0000L - discOffset).toInt()
                System.arraycopy(bytes, off, zeroGroupClusterSample, 0, com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
                capturedZeroGroupCluster = true
            }
            if (discOffset <= 0x2000_0000L && end > 0x2000_0000L) {
                if (!BinaryUtils.isBufferAllZero(bytes, length)) sawNonZeroAt512M = true
            }
            if (discOffset <= 0xA000_0000L && end > 0xA000_0000L) {
                if (!BinaryUtils.isBufferAllZero(bytes, length)) sawNonZeroAt2560M = true
            }
        }
        assertEquals(isoFileSize, writtenIso)
        assertEquals(isoFileSize, totalStreamed)
        assertTrue("Expected non-zero partition data at 80 MiB", sawNonZeroAt80M)
        assertTrue("Expected to capture cluster 4 of Part 0 (data_size==0)", capturedZeroGroupCluster)
        assertFalse(
            "data_size==0 Wii partition cluster MUST be AES-128-CBC encrypted, NOT raw 0x00 bytes!",
            BinaryUtils.isBufferAllZero(zeroGroupClusterSample, zeroGroupClusterSample.size)
        )
        val decryptedZeroPayload = ByteArray(com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        assertTrue(
            "data_size==0 Wii partition cluster MUST pass full H0/H1/H2 + AES verification",
            com.example.io.WiiClusterCrypto.decryptAndVerifyCluster(
                encryptedCluster = zeroGroupClusterSample,
                clusterOffset = 0,
                clusterIndexInSubgroup = 4,
                partKey = partKey,
                outDecryptedPayload = decryptedZeroPayload
            )
        )
        assertTrue(
            "Decrypted payload of data_size==0 Wii partition cluster must be all 0x00",
            BinaryUtils.isBufferAllZero(decryptedZeroPayload, decryptedZeroPayload.size)
        )
        assertTrue("Expected non-zero partition data at 512 MiB (past 386 MiB Int-overflow boundary!)", sawNonZeroAt512M)
        assertTrue("Expected non-zero partition data at 2.5 GiB (past 2 GiB boundary!)", sawNonZeroAt2560M)

        // 2. Verify direct streaming RVZ -> WBFS allocates exactly the 4 non-empty 2 MiB blocks and preserves valid disc header
        val emittedLogicalBlocks = mutableListOf<Int>()
        val wbfsSummary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            requestedSectorShift = 21, // 2 MiB
            scrubEmptyBlocks = true,
            scrubUpdatePartitions = false,
            fallbackFileName = "RMCE01.rvz"
        ) { blockIdx, _, _, length, _ ->
            assertEquals(1 shl 21, length)
            emittedLogicalBlocks.add(blockIdx)
        }
        assertEquals(isoFileSize, wbfsSummary.streamedIsoBytes)
        assertEquals(
            listOf(
                0,
                (0x0500_0000L / (1L shl 21)).toInt(),
                (0x2000_0000L / (1L shl 21)).toInt(),
                (0xA000_0000L / (1L shl 21)).toInt()
            ),
            emittedLogicalBlocks
        )
        assertEquals(5, wbfsSummary.nextPhysicalBlock) // block 0 header + 4 allocated data blocks
        val parsedWbfsDiscHead = DiscHeaderParser.parseNintendoDiscHeader(wbfsSummary.discHeader, 0)
        assertTrue(parsedWbfsDiscHead.validMagic)
        assertEquals("RMCE01", parsedWbfsDiscHead.gameId)
    }

    @Test
    fun rvzWiaDecoder_unifiedPd0Pd1SubgroupAnd0x8000PrngAlignment_matchesContiguousHashTree() = kotlinx.coroutines.test.runTest {
        // Partition starts at sector 16 (0x80000) with 64 clusters split mid-subgroup:
        // pd0 = 20 clusters (5 groups of 4), pd1 = 44 clusters (11 groups of 4).
        // Group 5 (first group of pd1, cluster index 20) uses RVZ PRNG packing so we verify BOTH:
        //   1) PRNG alignment uses 0x8000 from partition start (NOT 0x7C00, and NOT reset at pd1!)
        //   2) H1/H2 hash tree stitches pd0 + pd1 seamlessly across the 20/21 cluster boundary!
        val chunkSize = 0x20000 // 128 KiB = 4 clusters
        val sectorsPerGroup = 4
        val baseSector = 16L
        val pd0Sectors = 20L
        val pd1Sectors = 44L
        val totalClusters = 64
        val isoFileSize = (baseSector + totalClusters) * com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val partKey = ByteArray(16) { (it * 3 + 7).toByte() }
        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 11 + 5).toByte() }

        // Build reference decrypted payloads for all 64 clusters
        val expectedAllPayloads = ByteArray(totalClusters * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        for (c in 0 until totalClusters) {
            val base = c * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
            if (c in 20 until 24) {
                // Group 5 (start of pd1) will be RVZ PRNG-packed starting at decrypted offset 20 * 0x7C00
                if (c == 20) {
                    val lfg = com.example.io.WiiLfgGenerator()
                    lfg.initializeFromSeedBytes(seed)
                    val decOff = 20L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE.toLong()
                    lfg.forwardBytes((decOff % 0x8000L).toInt())
                    lfg.fillBytes(expectedAllPayloads, base, 4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
                }
            } else if (c in 24 until 28) {
                // Group 6 will have data_size == 0 (all-zero decrypted payload)
                // already zeroed
            } else {
                for (i in 0 until com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) {
                    expectedAllPayloads[base + i] = ((c * 31 + i) and 0xFF).toByte()
                }
            }
        }

        // Reference encrypted 64-cluster subgroup
        val expectedEncrypted = ByteArray(totalClusters * com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = expectedAllPayloads,
            clusterCount = totalClusters,
            partKey = partKey,
            exceptions = emptyList(),
            outClusters = expectedEncrypted
        )

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        val totalGroups = 16 // 64 / 4
        val groupTable = ByteArray(totalGroups * 12)
        for (g in 0 until totalGroups) {
            align4()
            val gOff = baos.size().toLong()
            val gBase = g * 12
            when (g) {
                5 -> {
                    // Group 5 (first group of pd1): RVZ PRNG packed, uncompressed fallback (bit 31 = 0)
                    val packedLen = 4 + seed.size
                    val stored = ByteArray(4 + packedLen) // 2 B n_exc=0 + 2 B align pad + PRNG segment
                    BinaryUtils.writeU32BE(stored, 4, 0x80000000L or (4L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE))
                    seed.copyInto(stored, 8)
                    baos.write(stored)
                    BinaryUtils.writeU32BE(groupTable, gBase, gOff ushr 2)
                    BinaryUtils.writeU32BE(groupTable, gBase + 4, stored.size.toLong())
                    BinaryUtils.writeU32BE(groupTable, gBase + 8, packedLen.toLong())
                }
                6 -> {
                    // Group 6: data_size == 0 -> all-zero decrypted payload, MUST still hash & encrypt!
                    BinaryUtils.writeU32BE(groupTable, gBase, 0L)
                    BinaryUtils.writeU32BE(groupTable, gBase + 4, 0L)
                    BinaryUtils.writeU32BE(groupTable, gBase + 8, 0L)
                }
                else -> {
                    val payloadLen = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
                    val stored = ByteArray(4 + payloadLen)
                    System.arraycopy(expectedAllPayloads, g * payloadLen, stored, 4, payloadLen)
                    baos.write(stored)
                    BinaryUtils.writeU32BE(groupTable, gBase, gOff ushr 2)
                    BinaryUtils.writeU32BE(groupTable, gBase + 4, stored.size.toLong())
                    BinaryUtils.writeU32BE(groupTable, gBase + 8, 0L)
                }
            }
        }

        align4(); val partOff = baos.size().toLong()
        val partTable = ByteArray(0x30)
        partKey.copyInto(partTable, 0)
        // pd0: sectors [16..35], groups [0..4]
        BinaryUtils.writeU32BE(partTable, 16, baseSector)
        BinaryUtils.writeU32BE(partTable, 20, pd0Sectors)
        BinaryUtils.writeU32BE(partTable, 24, 0L)
        BinaryUtils.writeU32BE(partTable, 28, 5L)
        // pd1: sectors [36..79], groups [5..15]
        BinaryUtils.writeU32BE(partTable, 32, baseSector + pd0Sectors)
        BinaryUtils.writeU32BE(partTable, 36, pd1Sectors)
        BinaryUtils.writeU32BE(partTable, 40, 5L)
        BinaryUtils.writeU32BE(partTable, 44, 11L)
        baos.write(partTable)

        align4(); val groupOff = baos.size().toLong(); baos.write(groupTable)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2)
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RMCP01".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario Kart Wii".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 1)
        hdr.putInt(0xDC, 0x30)
        hdr.putLong(0xE0, partOff)
        hdr.putInt(0xFC, 0)
        hdr.putLong(0x100, 0L)
        hdr.putInt(0x108, 0)
        hdr.putInt(0x10C, totalGroups)
        hdr.putLong(0x110, groupOff)
        hdr.putInt(0x118, groupTable.size)

        val outIso = java.io.ByteArrayOutputStream(isoFileSize.toInt())
        val (_, written) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "RMCP01.rvz"
        ) { _, bytes, length ->
            outIso.write(bytes, 0, length)
        }
        assertEquals(isoFileSize, written)
        val isoBytes = outIso.toByteArray()
        val partStartByte = (baseSector * com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()).toInt()
        val actualEncrypted = isoBytes.copyOfRange(partStartByte, partStartByte + expectedEncrypted.size)
        assertArrayEquals(
            "Unified pd0+pd1 encrypted 64-cluster subgroup must be bit-exact with contiguous Wii subgroup!",
            expectedEncrypted,
            actualEncrypted
        )
        // Verify every single cluster passes full IOS H0/H1/H2 + AES verification
        for (c in 0 until totalClusters) {
            assertTrue(
                "Cluster $c failed H0/H1/H2 + AES verification",
                com.example.io.WiiClusterCrypto.decryptAndVerifyCluster(
                    encryptedCluster = actualEncrypted,
                    clusterOffset = c * com.example.io.WiiClusterCrypto.CLUSTER_SIZE,
                    clusterIndexInSubgroup = c,
                    partKey = partKey
                )
            )
        }
    }

    @Test
    fun wiiClusterCrypto_decryptTitleKeyFromTicket_recoversRetailAndKoreanKeys() {
        val expectedKey = ByteArray(16) { (0xA0 + it).toByte() }
        val titleId = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'M'.code.toByte(), 'C'.code.toByte(), 'E'.code.toByte())
        val retailCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val iv = ByteArray(16).also { System.arraycopy(titleId, 0, it, 0, 8) }
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(retailCommonKey, "AES"),
            javax.crypto.spec.IvParameterSpec(iv)
        )
        val encryptedTitleKey = cipher.doFinal(expectedKey)

        val ticket = ByteArray(com.example.io.WiiClusterCrypto.TICKET_MIN_SIZE)
        encryptedTitleKey.copyInto(ticket, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId.copyInto(ticket, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        ticket[com.example.io.WiiClusterCrypto.TICKET_COMMON_KEY_INDEX_OFFSET] = 0

        val recovered = com.example.io.WiiClusterCrypto.decryptTitleKeyFromTicket(ticket, 0)
        assertArrayEquals(expectedKey, recovered)
    }

    @Test
    fun wbfsCodec_headerWlbaSplitAlignmentAndPartitionTableSanitization_strictSpecCompliance() {
        // 1. FAT32 split alignment must clamp 0xFFFF_FFFF to 0xFFFF_8000 (4 GiB - 32 KiB)
        assertEquals(0xFFFF_8000L, com.example.io.WbfsCodec.alignWbfsSplitBytes(SplitPreset.FAT32_EXACT.maxBytes))
        assertEquals(0xFFFF_8000L, com.example.io.WbfsCodec.alignWbfsSplitBytes(SplitPreset.FAT32_4GB.maxBytes))
        assertEquals(Long.MAX_VALUE, com.example.io.WbfsCodec.alignWbfsSplitBytes(SplitPreset.NONE.maxBytes))
        assertEquals(0L, com.example.io.WbfsCodec.alignWbfsSplitBytes(1_000_000_123L) % BinaryUtils.WII_SECTOR_SIZE)

        // 2. WBFS header + wbfs_disc_info_t + BE u16 wlba_table verification
        val wbfsSecShift = 21 // 2 MiB
        val wbfsSecSize = 1 shl wbfsSecShift
        val blockZero = ByteArray(wbfsSecSize)
        val discHeader = ByteArray(256)
        "RMCE01".toByteArray(Charsets.US_ASCII).copyInto(discHeader, 0)
        BinaryUtils.writeU32BE(discHeader, 0x18, BinaryUtils.WII_MAGIC.toLong())

        val wlba = IntArray(2242)
        wlba[0] = 1
        wlba[40] = 2
        wlba[2241] = 3
        val totalWbfsBytes = 4L * wbfsSecSize.toLong()
        val nHdSec = totalWbfsBytes / 512L

        com.example.io.WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = nHdSec,
            hdSecShift = 9,
            wbfsSecShift = wbfsSecShift,
            discHeader = discHeader,
            wlbaTable = wlba
        )

        assertEquals(BinaryUtils.WBFS_MAGIC_BE, BinaryUtils.readI32BE(blockZero, 0))
        assertEquals(nHdSec, BinaryUtils.readU32BE(blockZero, 4))
        assertEquals(9, blockZero[8].toInt() and 0xFF)
        assertEquals(21, blockZero[9].toInt() and 0xFF)
        assertEquals(1, blockZero[12].toInt() and 0xFF)
        assertEquals("RMCE01", String(blockZero, 0x200, 6, Charsets.US_ASCII))
        assertEquals(1, BinaryUtils.readU16BE(blockZero, 0x300 + 0 * 2))
        assertEquals(0, BinaryUtils.readU16BE(blockZero, 0x300 + 1 * 2))
        assertEquals(2, BinaryUtils.readU16BE(blockZero, 0x300 + 40 * 2))
        assertEquals(3, BinaryUtils.readU16BE(blockZero, 0x300 + 2241 * 2))

        // 3. Wii partition table sanitization at 0x40000 removes Update (type=1) while keeping Data (type=0)
        val discBlock0 = ByteArray(0x60000)
        // Group 0: 2 partitions at table 0x40020 -> Update at 0x50000 (type=1), Data at 0x0F800000 (type=0)
        BinaryUtils.writeU32BE(discBlock0, 0x40000, 2L)
        BinaryUtils.writeU32BE(discBlock0, 0x40004, 0x40020L ushr 2)
        BinaryUtils.writeU32BE(discBlock0, 0x40020, 0x50000L ushr 2)
        BinaryUtils.writeU32BE(discBlock0, 0x40024, 1L) // Update
        BinaryUtils.writeU32BE(discBlock0, 0x40028, 0x0F800000L ushr 2)
        BinaryUtils.writeU32BE(discBlock0, 0x4002C, 0L) // Data

        val modified = com.example.io.WbfsCodec.sanitizeWiiPartitionTableInBlockZero(
            blockZeroDiscData = discBlock0,
            removedPartitionOffsets = setOf(0x50000L)
        )
        assertTrue(modified)
        assertEquals(1L, BinaryUtils.readU32BE(discBlock0, 0x40000)) // count decremented to 1
        assertEquals(0x0F800000L, BinaryUtils.readU32BE(discBlock0, 0x40020) shl 2) // Data promoted to slot 0
        assertEquals(0L, BinaryUtils.readU32BE(discBlock0, 0x40024)) // Data type = 0
        assertEquals(0L, BinaryUtils.readU32BE(discBlock0, 0x40028)) // tail slot cleared
        assertEquals(0L, BinaryUtils.readU32BE(discBlock0, 0x4002C))
    }

    @Test
    fun rvzToWbfsUnifiedPipeline_producesBootableWbfsPassingFullH0H1H2H3SelfCheck() = kotlinx.coroutines.test.runTest {
        // End-to-end synthetic Wii RVZ disc:
        // - Raw 0: 0x00000..0x50000 (disc header + partition table @0x40000 with Update @0x50000 & Data @0x200000)
        // - Raw 1: 0x200000..0x220000 (Data partition unencrypted header: Retail-encrypted Ticket + H3 table @0x208000)
        // - Partition 0: 64 clusters at 0x220000..0x420000 (pd0=16 clusters, pd1=48 clusters;
        //   includes an RVZ PRNG-packed group AND a data_size==0 zero-payload group!)
        val chunkSize = 0x20000 // 128 KiB = 4 clusters per group
        val sectorsPerGroup = 4
        val isoFileSize = 0x600000L // 6 MiB compact Wii disc (3 logical 2 MiB blocks)
        val dataPartOff = 0x200000L
        val dataPartDataOff = 0x20000L
        val dataPartDataStart = dataPartOff + dataPartDataOff // 0x220000
        val dataPartBaseSector = dataPartDataStart / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val totalClusters = 64

        val titleKey = ByteArray(16) { (0x41 + it).toByte() }
        val titleId = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'W'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte())
        val retailCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val encTicketKey = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding").run {
            val iv = ByteArray(16).also { System.arraycopy(titleId, 0, it, 0, 8) }
            init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(retailCommonKey, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            doFinal(titleKey)
        }

        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 9 + 13).toByte() }
        val expectedPayloads = ByteArray(totalClusters * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        for (c in 0 until totalClusters) {
            val base = c * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
            when {
                c in 16 until 20 -> {
                    if (c == 16) {
                        val lfg = com.example.io.WiiLfgGenerator()
                        lfg.initializeFromSeedBytes(seed)
                        val decOff = 16L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE.toLong()
                        lfg.forwardBytes((decOff % 0x8000L).toInt())
                        lfg.fillBytes(expectedPayloads, base, 4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
                    }
                }
                c in 20 until 24 -> {
                    // data_size == 0 group: stays all 0x00 decrypted payload
                }
                else -> {
                    for (i in 0 until com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) {
                        expectedPayloads[base + i] = ((c * 29 + i * 3 + 7) and 0xFF).toByte()
                    }
                }
            }
        }
        // Place boot.bin pointers in Cluster #0:
        // - main.dol at Cluster #61 (0x220000 + 61*0x8000 = 0x408000 -> crosses 2 MiB WBFS boundary into block #2!)
        // - fst.bin at Cluster #62 (0x410000 -> also inside WBFS block #2!)
        val mainDolDecOff = 61L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE.toLong() + 0x100L
        val fstDecOff = 62L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE.toLong()
        BinaryUtils.writeU32BE(expectedPayloads, 0x420, mainDolDecOff ushr 2)
        BinaryUtils.writeU32BE(expectedPayloads, 0x424, fstDecOff ushr 2)
        BinaryUtils.writeU32BE(expectedPayloads, 0x428, 0x200L ushr 2)

        // Write a valid PowerPC DOL header at mainDolDecOff (inside Cluster #61)
        val dolBase = mainDolDecOff.toInt()
        java.util.Arrays.fill(expectedPayloads, dolBase, dolBase + 0x100, 0.toByte())
        BinaryUtils.writeU32BE(expectedPayloads, dolBase + 0x00, 0x100L)         // text0 file offset
        BinaryUtils.writeU32BE(expectedPayloads, dolBase + 0x48, 0x8000_3100L)   // text0 load addr (MEM1)
        BinaryUtils.writeU32BE(expectedPayloads, dolBase + 0x90, 0x4000L)        // text0 size
        BinaryUtils.writeU32BE(expectedPayloads, dolBase + 0xE0, 0x8000_3100L)   // entry point (MEM1)

        val refEncrypted = ByteArray(totalClusters * com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
        val refH2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = expectedPayloads,
            clusterCount = totalClusters,
            partKey = titleKey,
            exceptions = emptyList(),
            outClusters = refEncrypted,
            outH2Table = refH2
        )
        val expectedH3_0 = java.security.MessageDigest.getInstance("SHA-1").digest(refH2)

        // Raw 0 (0x00000..0x50000 = 3 groups: 128K + 128K + 64K)
        val raw0All = ByteArray(0x50000)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
        BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
        "MARIO & SONIC OLYMPIC".toByteArray(Charsets.UTF_8).copyInto(raw0All, 0x20)
        // Partition table at 0x40000: Group 0 has 2 entries -> Update @0x50000 (type=1), Data @0x200000 (type=0)
        BinaryUtils.writeU32BE(raw0All, 0x40000, 2L)
        BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L ushr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40020, 0x50000L ushr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40024, 1L)
        BinaryUtils.writeU32BE(raw0All, 0x40028, dataPartOff ushr 2)
        BinaryUtils.writeU32BE(raw0All, 0x4002C, 0L)
        // Region header at 0x4E000 (PAL = 2) and Wii unencrypted region magic at 0x4FFFC
        BinaryUtils.writeU32BE(raw0All, 0x4E000, 2L)
        BinaryUtils.writeU32BE(raw0All, 0x4FFFC, 0xC3F81A8EL)

        // Raw 1 (0x200000..0x220000 = 1 group of 128 KiB): Data partition header + H3 table
        val raw1PartHeader = ByteArray(0x20000)
        encTicketKey.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        raw1PartHeader[com.example.io.WiiClusterCrypto.TICKET_COMMON_KEY_INDEX_OFFSET] = 0
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2B4, 0x8000L ushr 2) // h3_off = 0x8000
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2B8, dataPartDataOff ushr 2) // data_off = 0x20000
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2BC, (totalClusters.toLong() * 0x8000L) ushr 2) // data_size
        expectedH3_0.copyInto(raw1PartHeader, 0x8000) // H3[0]

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        val totalGroups = 3 + 1 + 16 // 3 raw0 + 1 raw1 + 16 partition groups = 20
        val groupTable = ByteArray(totalGroups * 12)
        fun putGroup(idx: Int, off: Long, storedSize: Int, packedSize: Int = 0) {
            val b = idx * 12
            BinaryUtils.writeU32BE(groupTable, b, off ushr 2)
            BinaryUtils.writeU32BE(groupTable, b + 4, storedSize.toLong())
            BinaryUtils.writeU32BE(groupTable, b + 8, packedSize.toLong())
        }

        // Write Raw 0 groups (0..2)
        align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x10000); putGroup(2, off, 0x10000)

        // Write Raw 1 group (3): Data partition unencrypted header + H3 table
        align4(); off = baos.size().toLong(); baos.write(raw1PartHeader); putGroup(3, off, raw1PartHeader.size)

        // Write 16 partition groups (indices 4..19)
        for (g in 0 until 16) {
            val gIdx = 4 + g
            when (g) {
                4 -> {
                    // First group of pd1 (clusters 16..19): RVZ PRNG packed!
                    val packedLen = 4 + seed.size
                    val stored = ByteArray(4 + packedLen)
                    BinaryUtils.writeU32BE(stored, 4, 0x80000000L or (4L * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE))
                    seed.copyInto(stored, 8)
                    align4(); off = baos.size().toLong(); baos.write(stored)
                    putGroup(gIdx, off, stored.size, packedLen)
                }
                5 -> {
                    // data_size == 0 group (clusters 20..23)
                    putGroup(gIdx, 0L, 0, 0)
                }
                else -> {
                    val payloadLen = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
                    val stored = ByteArray(4 + payloadLen)
                    System.arraycopy(expectedPayloads, g * payloadLen, stored, 4, payloadLen)
                    align4(); off = baos.size().toLong(); baos.write(stored)
                    putGroup(gIdx, off, stored.size, 0)
                }
            }
        }

        align4(); val partOffPos = baos.size().toLong()
        val partTable = ByteArray(0x30)
        titleKey.copyInto(partTable, 0)
        // pd0: 16 clusters (groups 4..7), pd1: 48 clusters (groups 8..19)
        BinaryUtils.writeU32BE(partTable, 16, dataPartBaseSector)
        BinaryUtils.writeU32BE(partTable, 20, 16L)
        BinaryUtils.writeU32BE(partTable, 24, 4L)
        BinaryUtils.writeU32BE(partTable, 28, 4L)
        BinaryUtils.writeU32BE(partTable, 32, dataPartBaseSector + 16L)
        BinaryUtils.writeU32BE(partTable, 36, 48L)
        BinaryUtils.writeU32BE(partTable, 40, 8L)
        BinaryUtils.writeU32BE(partTable, 44, 12L)
        baos.write(partTable)

        align4(); val rawTablePos = baos.size().toLong()
        val rawTable = ByteArray(48)
        java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            // Entry 0: 0x80..0x50000
            putLong(0, 0x80L)
            putLong(8, 0x4FF80L)
            putInt(16, 0)
            putInt(20, 3)
            // Entry 1: Data partition header + H3 at 0x200000..0x220000
            putLong(24, dataPartOff)
            putLong(32, 0x20000L)
            putInt(40, 3)
            putInt(44, 1)
        }
        baos.write(rawTable)

        align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTable)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2)
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        "MARIO & SONIC OLYMPIC".toByteArray(Charsets.UTF_8).copyInto(archiveBytes, 0x58 + 0x20)
        hdr.putInt(0xD8, 1)
        hdr.putInt(0xDC, 0x30)
        hdr.putLong(0xE0, partOffPos)
        hdr.putInt(0xFC, 2)
        hdr.putLong(0x100, rawTablePos)
        hdr.putInt(0x108, rawTable.size)
        hdr.putInt(0x10C, totalGroups)
        hdr.putLong(0x110, groupTablePos)
        hdr.putInt(0x118, groupTable.size)

        // Stream through unified RVZ -> 1:1 Disc Stream -> WBFS pipeline into an in-memory WBFS file
        val wbfsSecSize = 1 shl 21 // 2 MiB
        val wbfsBaos = java.io.ByteArrayOutputStream()
        wbfsBaos.write(ByteArray(wbfsSecSize)) // placeholder physical block 0

        val summary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            requestedSectorShift = 21,
            scrubEmptyBlocks = true,
            scrubUpdatePartitions = true, // must NOT aggressively mutate 0x40000 or drop non-zero blocks!
            fallbackFileName = "RWSP8P.rvz"
        ) { _, physBlock, data, length, _ ->
            assertTrue("Physical block index must start at >= 1", physBlock >= 1)
            assertEquals(wbfsSecSize, length)
            wbfsBaos.write(data, 0, length)
        }

        // Verify live RVZ H3 check passed 100% and 0x20000-offset clusters split accurately across WBFS blocks 1 & 2
        assertEquals(1, summary.h3CheckedSubgroups)
        assertEquals(0, summary.h3Mismatches)
        assertEquals(1, summary.wlbaTable[0])
        assertEquals(2, summary.wlbaTable[1]) // 0x200000..0x3FFFFF (Data header + H3 + first 60 clusters)
        assertEquals(3, summary.wlbaTable[2]) // 0x400000..0x5FFFFF (remaining 4 clusters of subgroup 0: #60..#63 incl. main.dol & FST!)

        // Patch physical block 0 with authentic WBFS header + wlba_table
        val wbfsBytes = wbfsBaos.toByteArray()
        val totalWbfsBytes = summary.nextPhysicalBlock.toLong() * wbfsSecSize.toLong()
        assertEquals(totalWbfsBytes, wbfsBytes.size.toLong())
        val blockZero = ByteArray(wbfsSecSize)
        com.example.io.WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = totalWbfsBytes / 512L,
            hdSecShift = 9,
            wbfsSecShift = 21,
            discHeader = summary.discHeader,
            wlbaTable = summary.wlbaTable
        )
        System.arraycopy(blockZero, 0, wbfsBytes, 0, wbfsSecSize)

        // Run full post-write WBFS bootability self-check directly on the generated .wbfs bytes!
        val check = com.example.io.WbfsCodec.verifyWbfsBootability(
            totalLength = wbfsBytes.size.toLong(),
            rvzH3CheckedSubgroups = summary.h3CheckedSubgroups,
            rvzH3Mismatches = summary.h3Mismatches
        ) { offset, dest, destOff, len ->
            System.arraycopy(wbfsBytes, offset.toInt(), dest, destOff, len)
        }

        assertTrue("Expected full WBFS bootability self-check to pass: ${check.diagnosticDetail}", check.allChecksPassed)
        assertTrue(check.wbfsMagicOk)
        assertTrue(check.headerFieldsOk)
        assertTrue(check.wlbaZeroValid)
        assertTrue(check.wlbaTableBoundsOk)
        assertTrue(check.discMagicInBlockZeroOk)
        assertTrue(check.partitionTableOk)
        assertTrue(check.regionHeaderPresent)
        assertEquals(dataPartOff, check.dataPartitionOffset)
        assertTrue(check.firstClusterCryptoOk)
        assertTrue(check.firstClusterH3Ok)
        assertEquals(mainDolDecOff, check.mainDolOffset)
        assertTrue("main.dol across 2 MiB WBFS boundary must pass AES+H0/H1/H2", check.mainDolCryptoOk)
        assertTrue("main.dol across 2 MiB WBFS boundary must match H3", check.mainDolH3Ok)
        assertTrue("main.dol PowerPC DOL header must be valid", check.mainDolHeaderValid)
        assertEquals(fstDecOff, check.fstOffset)
        assertTrue("FST cluster must pass AES+H0/H1/H2", check.fstCryptoOk)
        assertTrue("FST cluster must match H3", check.fstH3Ok)
    }

    @Test
    fun wbfsCodec_dualLayerAutoSelects4MiBSectorShift22() = kotlinx.coroutines.test.runTest {
        val dlDiscSize = BinaryUtils.WII_DL_SIZE // 8,511,160,320 B (> 4.7 GB)
        val emitted = mutableListOf<Pair<Int, Int>>()
        val headerBlock = ByteArray(256).apply {
            "RSBE01".toByteArray(Charsets.US_ASCII).copyInto(this, 0)
            BinaryUtils.writeU32BE(this, 0x18, BinaryUtils.WII_MAGIC.toLong())
        }
        val summary = com.example.io.WbfsCodec.streamDiscToWbfsBlocks(
            expectedDiscSize = dlDiscSize,
            requestedSectorShift = 21, // User left 2 MiB selected; DL MUST auto-upgrade to 4 MiB (22)
            scrubEmptyBlocks = true,
            streamDisc = { emitChunk ->
                // Emit 256 B header at 0x0 and sparse zero stream up to full WII_DL_SIZE
                emitChunk(0L, headerBlock, headerBlock.size)
                var pos = headerBlock.size.toLong()
                val zeroBuf = ByteArray(1 shl 22) // 4 MiB zero chunk
                while (pos < dlDiscSize) {
                    val step = minOf(zeroBuf.size.toLong(), dlDiscSize - pos).toInt()
                    emitChunk(pos, zeroBuf, step)
                    pos += step.toLong()
                }
                pos
            },
            onBlockReady = { blockIdx, physBlock, _, length, _ ->
                assertEquals(1 shl 22, length)
                emitted.add(blockIdx to physBlock)
            }
        )

        assertEquals(22, summary.wbfsSecShift)
        assertEquals(listOf(0 to 1), emitted)
        assertEquals(2, summary.nextPhysicalBlock)
        val blockZero = ByteArray(1 shl 22)
        val totalWbfsBytes = summary.nextPhysicalBlock.toLong() * (1L shl 22)
        com.example.io.WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = totalWbfsBytes / 512L,
            hdSecShift = 9,
            wbfsSecShift = summary.wbfsSecShift,
            discHeader = summary.discHeader,
            wlbaTable = summary.wlbaTable
        )
        assertEquals(BinaryUtils.WBFS_MAGIC_BE, BinaryUtils.readI32BE(blockZero, 0))
        assertEquals(22, blockZero[9].toInt() and 0xFF)
        assertEquals(1, BinaryUtils.readU16BE(blockZero, 0x300))
    }

    @Test
    fun rvzToWbfs_128KiBChunkExceptionAppliesRelativeToChunkAndFailsFastOnH2H3Mismatch() = kotlinx.coroutines.test.runTest {
        val isoFileSize = 6L * 1024L * 1024L
        val chunkSize = 0x20000 // 128 KiB = 4 clusters per RVZ chunk
        val sectorsPerGroup = 4
        val dataPartOff = 0x200000L
        val dataPartDataOff = 0x220000L
        val dataPartBaseSector = dataPartDataOff / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val subgroupClusters = 64

        val titleKey = ByteArray(16) { (0x71 + it).toByte() }
        val titleId8 = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'M'.code.toByte(), 'C'.code.toByte(), 'P'.code.toByte())
        val wiiCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val iv = ByteArray(16).also { System.arraycopy(titleId8, 0, it, 0, 8) }
        val encCipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        encCipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(wiiCommonKey, "AES"),
            javax.crypto.spec.IvParameterSpec(iv)
        )
        val encTitleKey = encCipher.doFinal(titleKey)

        // Build 64 decrypted payloads with Apploader spanning into Cluster #1
        val payloads = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        for (c in 0 until subgroupClusters) {
            val base = c * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
            for (k in 0 until 64) payloads[base + k] = ((c + 3) * 19 + k).toByte()
        }
        // Apploader header at 0x2440 in Cluster #0: size=0x6000, trailer=0x400 -> extends into Cluster #1 (> 0x7C00)
        BinaryUtils.writeU32BE(payloads, 0x2454, 0x6000L)
        BinaryUtils.writeU32BE(payloads, 0x2458, 0x400L)

        // Chunk #3 covers clusters 12..15. Place a wia_except_list_t exception at chunk-relative offset
        // 1 * 0x400 + 0x000 (which maps to Cluster #13's H0[0]!).
        val customHash20 = ByteArray(20) { (0xA0 + it).toByte() }
        val expectedSubgroupOut = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
        val expectedH2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = payloads,
            clusterCount = subgroupClusters,
            partKey = titleKey,
            exceptions = listOf(
                com.example.io.WiaHashException(
                    offset = 13 * com.example.io.WiiClusterCrypto.HASH_BLOCK_SIZE,
                    hash20 = customHash20
                )
            ),
            outClusters = expectedSubgroupOut,
            outH2Table = expectedH2
        )
        val expectedH3_0 = java.security.MessageDigest.getInstance("SHA-1").digest(expectedH2)

        fun buildArchive(corruptH3: Boolean): ByteArray {
            val raw0All = ByteArray(0x50000)
            "RMCP01".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
            BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
            BinaryUtils.writeU32BE(raw0All, 0x40000, 1L)
            BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L shr 2)
            BinaryUtils.writeU32BE(raw0All, 0x40020, dataPartOff shr 2)
            BinaryUtils.writeU32BE(raw0All, 0x40024, 0L)
            BinaryUtils.writeU32BE(raw0All, 0x4FFFC, 0xC3F81A8EL)

            val raw1PartHeader = ByteArray(0x20000)
            encTitleKey.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
            titleId8.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
            BinaryUtils.writeU32BE(raw1PartHeader, 0x2B4, 0x8000L shr 2)
            BinaryUtils.writeU32BE(raw1PartHeader, 0x2B8, 0x20000L shr 2)
            BinaryUtils.writeU32BE(raw1PartHeader, 0x2BC, (subgroupClusters.toLong() * 0x8000L) shr 2)
            val h3Entry = expectedH3_0.copyOf()
            if (corruptH3) h3Entry[0] = (h3Entry[0].toInt() xor 0xFF).toByte()
            h3Entry.copyInto(raw1PartHeader, 0x8000)

            val baos = java.io.ByteArrayOutputStream()
            baos.write(ByteArray(0x48 + 0xDC))
            fun align4() {
                while (baos.size() % 4 != 0) baos.write(0)
            }
            val totalGroups = 4 + 16
            val groupTable = ByteArray(totalGroups * 12)
            fun putGroup(idx: Int, off: Long, storedSize: Int) {
                val base = idx * 12
                BinaryUtils.writeU32BE(groupTable, base, off shr 2)
                BinaryUtils.writeU32BE(groupTable, base + 4, storedSize.toLong())
                BinaryUtils.writeU32BE(groupTable, base + 8, 0L)
            }

            align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
            align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
            align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x10000); putGroup(2, off, 0x10000)
            align4(); off = baos.size().toLong(); baos.write(raw1PartHeader); putGroup(3, off, raw1PartHeader.size)

            val payloadLen = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
            for (g in 0 until 16) {
                val gIdx = 4 + g
                if (g == 3) {
                    // 1 exception entry: n_exceptions (2B) + offset (2B) + hash (20B) = 24B (already 4-byte aligned!)
                    val stored = ByteArray(24 + payloadLen)
                    BinaryUtils.writeU16BE(stored, 0, 1)
                    // Chunk-relative offset: cluster 1 within chunk #3 (which is cluster 13 in subgroup 0) at 0x000
                    BinaryUtils.writeU16BE(stored, 2, com.example.io.WiiClusterCrypto.HASH_BLOCK_SIZE)
                    customHash20.copyInto(stored, 4)
                    System.arraycopy(payloads, g * payloadLen, stored, 24, payloadLen)
                    align4(); off = baos.size().toLong(); baos.write(stored); putGroup(gIdx, off, stored.size)
                } else {
                    val stored = ByteArray(4 + payloadLen)
                    System.arraycopy(payloads, g * payloadLen, stored, 4, payloadLen)
                    align4(); off = baos.size().toLong(); baos.write(stored); putGroup(gIdx, off, stored.size)
                }
            }

            align4(); val partOffPos = baos.size().toLong()
            val partTable = ByteArray(0x30)
            titleKey.copyInto(partTable, 0)
            BinaryUtils.writeU32BE(partTable, 16, dataPartBaseSector)
            BinaryUtils.writeU32BE(partTable, 20, 64L)
            BinaryUtils.writeU32BE(partTable, 24, 4L)
            BinaryUtils.writeU32BE(partTable, 28, 16L)
            baos.write(partTable)

            align4(); val rawTablePos = baos.size().toLong()
            val rawTable = ByteArray(48)
            java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
                putLong(0, 0x80L); putLong(8, 0x4FF80L); putInt(16, 0); putInt(20, 3)
                putLong(24, dataPartOff); putLong(32, 0x20000L); putInt(40, 3); putInt(44, 1)
            }
            baos.write(rawTable)
            align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTable)

            val archiveBytes = baos.toByteArray()
            val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
            hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
            hdr.putInt(0x04, 0x01000000)
            hdr.putInt(0x08, 0x01000000)
            hdr.putInt(0x0C, 0xDC)
            hdr.putLong(0x24, isoFileSize)
            hdr.putLong(0x2C, archiveBytes.size.toLong())
            hdr.putInt(0x48, 2)
            hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
            hdr.putInt(0x50, 0)
            hdr.putInt(0x54, chunkSize)
            "RMCP01".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
            BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
            hdr.putInt(0xD8, 1); hdr.putInt(0xDC, 0x30); hdr.putLong(0xE0, partOffPos)
            hdr.putInt(0xFC, 2); hdr.putLong(0x100, rawTablePos); hdr.putInt(0x108, rawTable.size)
            hdr.putInt(0x10C, totalGroups); hdr.putLong(0x110, groupTablePos); hdr.putInt(0x118, groupTable.size)
            return archiveBytes
        }

        // 1. Valid RVZ with 128 KiB chunk exception: verify exception lands on Cluster #13 and WBFS passes boot + Apploader check
        val validArchive = buildArchive(corruptH3 = false)
        val wbfsSecSize = 1 shl 21
        val wbfsBaos = java.io.ByteArrayOutputStream()
        wbfsBaos.write(ByteArray(wbfsSecSize))
        val summary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(validArchive),
            requestedSectorShift = 21,
            scrubEmptyBlocks = true,
            fallbackFileName = "RMCP01.rvz"
        ) { _, _, data, length, _ ->
            wbfsBaos.write(data, 0, length)
        }
        val wbfsBytes = wbfsBaos.toByteArray()
        assertEquals(0L, wbfsBytes.size.toLong() % wbfsSecSize.toLong())
        val blockZero = ByteArray(wbfsSecSize)
        com.example.io.WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = wbfsBytes.size.toLong() / 512L,
            hdSecShift = 9,
            wbfsSecShift = 21,
            discHeader = summary.discHeader,
            wlbaTable = summary.wlbaTable
        )
        System.arraycopy(blockZero, 0, wbfsBytes, 0, wbfsSecSize)
        assertEquals(wbfsBytes.size.toLong() / 512L, BinaryUtils.readU32BE(wbfsBytes, 4))

        // Decrypt Cluster #13 from physical WBFS block 2 (disc offset 0x220000 + 13 * 0x8000 = 0x288000)
        // and verify chunk-relative exception landed at exact Cluster #13 H0[0]!
        val cl13DiscOff = dataPartDataOff + 13L * com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val cl13BlockIdx = (cl13DiscOff / wbfsSecSize.toLong()).toInt()
        val cl13InBlock = (cl13DiscOff % wbfsSecSize.toLong()).toInt()
        val cl13FileOff = summary.wlbaTable[cl13BlockIdx].toLong() * wbfsSecSize.toLong() + cl13InBlock.toLong()
        val decCipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        decCipher.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(titleKey, "AES"),
            javax.crypto.spec.IvParameterSpec(ByteArray(16))
        )
        val cl13DecHeader = decCipher.doFinal(wbfsBytes, cl13FileOff.toInt(), com.example.io.WiiClusterCrypto.HASH_BLOCK_SIZE)
        assertArrayEquals(customHash20, cl13DecHeader.copyOfRange(0, 20))

        val check = com.example.io.WbfsCodec.verifyWbfsBootability(
            totalLength = wbfsBytes.size.toLong(),
            rvzH3CheckedSubgroups = summary.h3CheckedSubgroups,
            rvzH3Mismatches = summary.h3Mismatches
        ) { offset, dest, destOff, len ->
            System.arraycopy(wbfsBytes, offset.toInt(), dest, destOff, len)
        }
        assertTrue("Expected WBFS boot + Apploader check to pass: ${check.diagnosticDetail}", check.allChecksPassed)
        assertTrue(check.apploaderCryptoOk)
        assertTrue(check.apploaderH3Ok)

        // 2. Corrupted H3[0]: conversion MUST fail fast with clear "H2/H3 Mismatch in Cluster 0" error
        val badArchive = buildArchive(corruptH3 = true)
        var thrown: Throwable? = null
        try {
            com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
                source = com.example.io.ByteArrayByteSource(badArchive),
                requestedSectorShift = 21,
                scrubEmptyBlocks = true,
                fallbackFileName = "RMCP01_bad.rvz"
            ) { _, _, _, _, _ -> }
        } catch (t: Throwable) {
            thrown = t
        }
        org.junit.Assert.assertNotNull("Expected immediate abort on H2/H3 mismatch", thrown)
        val errMsg = thrown?.message.orEmpty()
        assertTrue("Expected 'H2/H3 Mismatch in Cluster 0' error, got: $errMsg", errMsg.contains("H2/H3 Mismatch in Cluster 0"))
        assertTrue("Expected compType diagnostic in error, got: $errMsg", errMsg.contains("compType="))
        assertTrue("Expected nExc diagnostic in error, got: $errMsg", errMsg.contains("nExc="))
        assertTrue("Expected dataStart diagnostic in error, got: $errMsg", errMsg.contains("dataStart="))
        assertTrue("Expected rvzPacked diagnostic in error, got: $errMsg", errMsg.contains("rvzPacked="))
        assertTrue("Expected c0 hex diagnostic in error, got: $errMsg", errMsg.contains("c0="))
        assertTrue("Expected groups trace diagnostic in error, got: $errMsg", errMsg.contains("groups=["))
    }

    @Test
    fun rvzToWbfs_updatePartitionH3MismatchDoesNotBlockBootableDataPartition() = kotlinx.coroutines.test.runTest {
        // Simulates a disc whose Update Partition (@0x50000, partType=1) has mismatched H3 hashes,
        // while the Data Partition (@0x280000, partType=0) is completely intact.
        // Conversion must NOT abort on Update Partition; it must verify Data Partition and pass boot checks.
        val chunkSize = 0x20000 // 128 KiB = 4 clusters
        val sectorsPerGroup = 4
        val isoFileSize = 0x600000L // 6 MiB
        val updPartOff = 0x50000L
        val updDataOff = 0x70000L
        val updBaseSector = updDataOff / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val dataPartOff = 0x280000L
        val dataPartDataOff = 0x2A0000L
        val dataBaseSector = dataPartDataOff / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val subgroupClusters = 64

        val titleKey = ByteArray(16) { (0x55 + it).toByte() }
        val titleId8 = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'W'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte())
        val wiiCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val encTicketKey = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding").run {
            val iv = ByteArray(16).also { System.arraycopy(titleId8, 0, it, 0, 8) }
            init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(wiiCommonKey, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            doFinal(titleKey)
        }

        // Valid Data partition payloads (64 clusters)
        val dataPayloads = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(dataPayloads, 0)
        for (c in 1 until subgroupClusters) {
            dataPayloads[c * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE] = (c * 17 + 3).toByte()
        }
        val dataH2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = dataPayloads,
            clusterCount = subgroupClusters,
            partKey = titleKey,
            exceptions = emptyList(),
            outClusters = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.CLUSTER_SIZE),
            outH2Table = dataH2
        )
        val validDataH3 = java.security.MessageDigest.getInstance("SHA-1").digest(dataH2)

        // Update partition payload (4 clusters = 1 group) starting with "RELSAB\0\0" and deliberately WRONG H3
        val updPayload = ByteArray(4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        "RELSAB".toByteArray(Charsets.US_ASCII).copyInto(updPayload, 0)
        val bogusUpdH3 = ByteArray(20) { 0x3C }

        // Raw 0: 0x00000..0x70000 (0x00000..0x50000 disc+partTable, 0x50000..0x70000 Update header + bogus H3)
        // Groups 0..2 cover 0x00000..0x50000 (128K + 128K + 64K? Keep 4 chunks of 128K = 0x80000? Wait: split at 0x50000!)
        val raw0All = ByteArray(0x70000)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
        BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
        BinaryUtils.writeU32BE(raw0All, 0x40000, 2L)
        BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40020, updPartOff shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40024, 1L) // Update Partition type = 1
        BinaryUtils.writeU32BE(raw0All, 0x40028, dataPartOff shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x4002C, 0L) // Data Partition type = 0
        BinaryUtils.writeU32BE(raw0All, 0x4FFFC, 0xC3F81A8EL)
        // Update partition header @ 0x50000
        encTicketKey.copyInto(raw0All, updPartOff.toInt() + com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId8.copyInto(raw0All, updPartOff.toInt() + com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        BinaryUtils.writeU32BE(raw0All, updPartOff.toInt() + 0x2B4, 0x8000L shr 2)
        BinaryUtils.writeU32BE(raw0All, updPartOff.toInt() + 0x2B8, 0x20000L shr 2)
        BinaryUtils.writeU32BE(raw0All, updPartOff.toInt() + 0x2BC, (4L * 0x8000L) shr 2)
        bogusUpdH3.copyInto(raw0All, (updPartOff + 0x8000L).toInt())

        // Raw 1: Data partition header @ 0x280000..0x2A0000
        val raw1Hdr = ByteArray(0x20000)
        encTicketKey.copyInto(raw1Hdr, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId8.copyInto(raw1Hdr, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2B4, 0x8000L shr 2)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2B8, 0x20000L shr 2)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2BC, (subgroupClusters.toLong() * 0x8000L) shr 2)
        validDataH3.copyInto(raw1Hdr, 0x8000)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        // Groups: 0..2 (raw0 0x00000..0x60000), 3 (raw0 0x60000..0x70000), 4 (raw1 0x280000..0x2A0000), 5 (upd group), 6..21 (data groups)
        val totalGroups = 4 + 1 + 1 + 16
        val groupTable = ByteArray(totalGroups * 12)
        fun putGroup(idx: Int, off: Long, storedSize: Int) {
            val base = idx * 12
            BinaryUtils.writeU32BE(groupTable, base, off shr 2)
            BinaryUtils.writeU32BE(groupTable, base + 4, storedSize.toLong())
            BinaryUtils.writeU32BE(groupTable, base + 8, 0L)
        }

        align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x20000); putGroup(2, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x60000, 0x10000); putGroup(3, off, 0x10000)
        align4(); off = baos.size().toLong(); baos.write(raw1Hdr); putGroup(4, off, raw1Hdr.size)

        val updStored = ByteArray(4 + updPayload.size)
        updPayload.copyInto(updStored, 4)
        align4(); off = baos.size().toLong(); baos.write(updStored); putGroup(5, off, updStored.size)

        val payloadLen = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
        for (g in 0 until 16) {
            val stored = ByteArray(4 + payloadLen)
            System.arraycopy(dataPayloads, g * payloadLen, stored, 4, payloadLen)
            align4(); off = baos.size().toLong(); baos.write(stored); putGroup(6 + g, off, stored.size)
        }

        align4(); val partOffPos = baos.size().toLong()
        val partTable = ByteArray(2 * 0x30)
        // Part 0 = Update
        titleKey.copyInto(partTable, 0)
        BinaryUtils.writeU32BE(partTable, 16, updBaseSector)
        BinaryUtils.writeU32BE(partTable, 20, 4L)
        BinaryUtils.writeU32BE(partTable, 24, 5L)
        BinaryUtils.writeU32BE(partTable, 28, 1L)
        // Part 1 = Data
        titleKey.copyInto(partTable, 0x30)
        BinaryUtils.writeU32BE(partTable, 0x30 + 16, dataBaseSector)
        BinaryUtils.writeU32BE(partTable, 0x30 + 20, 64L)
        BinaryUtils.writeU32BE(partTable, 0x30 + 24, 6L)
        BinaryUtils.writeU32BE(partTable, 0x30 + 28, 16L)
        baos.write(partTable)

        align4(); val rawTablePos = baos.size().toLong()
        val rawTable = ByteArray(48)
        java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            putLong(0, 0x80L); putLong(8, 0x6FF80L); putInt(16, 0); putInt(20, 4)
            putLong(24, dataPartOff); putLong(32, 0x20000L); putInt(40, 4); putInt(44, 1)
        }
        baos.write(rawTable)
        align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTable)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoFileSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2)
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        hdr.putInt(0xD8, 2); hdr.putInt(0xDC, 0x30); hdr.putLong(0xE0, partOffPos)
        hdr.putInt(0xFC, 2); hdr.putLong(0x100, rawTablePos); hdr.putInt(0x108, rawTable.size)
        hdr.putInt(0x10C, totalGroups); hdr.putLong(0x110, groupTablePos); hdr.putInt(0x118, groupTable.size)

        val wbfsSecSize = 1 shl 21
        val wbfsBaos = java.io.ByteArrayOutputStream()
        wbfsBaos.write(ByteArray(wbfsSecSize))
        val summary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            requestedSectorShift = 21,
            scrubEmptyBlocks = true,
            fallbackFileName = "RWSP8P.rvz"
        ) { _, _, data, length, _ ->
            wbfsBaos.write(data, 0, length)
        }

        // Update partition mismatch is recorded as warning, NOT fatal, and Data Partition H3 passed!
        assertEquals(1, summary.updateH3Mismatches)
        assertTrue(summary.firstUpdateMismatchDetail.orEmpty().contains("Part@0x50000 type=1"))
        assertEquals(1, summary.h3CheckedSubgroups)
        assertEquals(0, summary.h3Mismatches)

        val wbfsBytes = wbfsBaos.toByteArray()
        val blockZero = ByteArray(wbfsSecSize)
        com.example.io.WbfsCodec.populateWbfsHeaderBlock(
            blockZero = blockZero,
            nHdSec = wbfsBytes.size.toLong() / 512L,
            hdSecShift = 9,
            wbfsSecShift = 21,
            discHeader = summary.discHeader,
            wlbaTable = summary.wlbaTable
        )
        System.arraycopy(blockZero, 0, wbfsBytes, 0, wbfsSecSize)

        val check = com.example.io.WbfsCodec.verifyWbfsBootability(
            totalLength = wbfsBytes.size.toLong(),
            rvzH3CheckedSubgroups = summary.h3CheckedSubgroups,
            rvzH3Mismatches = summary.h3Mismatches,
            rvzUpdateH3Mismatches = summary.updateH3Mismatches,
            rvzUpdateH3Detail = summary.firstUpdateMismatchDetail
        ) { offset, dest, destOff, len ->
            System.arraycopy(wbfsBytes, offset.toInt(), dest, destOff, len)
        }
        assertTrue("Data Partition must pass full bootability check: ${check.diagnosticDetail}", check.allChecksPassed)
        assertEquals(dataPartOff, check.dataPartitionOffset)
        assertEquals(1, check.rvzUpdateH3Mismatches)
    }

    @Test
    fun rvzWiaDecoder_recoversPdRelativePrngOffsetAndMultiFrameZstd() = kotlinx.coroutines.test.runTest {
        // 1. Multi-frame Zstandard decompression test
        val frame1 = com.github.luben.zstd.Zstd.compress("HelloFrameOne-".repeat(200).toByteArray())
        val frame2 = com.github.luben.zstd.Zstd.compress("WorldFrameTwo!".repeat(200).toByteArray())
        val multiFrame = frame1 + frame2
        val headerBuf = ByteArray(0x100)
        BinaryUtils.writeU32BE(headerBuf, 0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ.toLong())
        BinaryUtils.writeU32BE(headerBuf, 0x04, 0x01000000L)
        BinaryUtils.writeU32BE(headerBuf, 0x08, 0x01000000L)
        BinaryUtils.writeU32BE(headerBuf, 0x0C, 0xDCL)
        java.nio.ByteBuffer.wrap(headerBuf).order(java.nio.ByteOrder.BIG_ENDIAN).putLong(0x24, BinaryUtils.WII_SL_SIZE)
        BinaryUtils.writeU32BE(headerBuf, 0x48, 2L)
        BinaryUtils.writeU32BE(headerBuf, 0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_ZSTD.toLong())
        BinaryUtils.writeU32BE(headerBuf, 0x54, 0x20000L)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(headerBuf, 0x58)
        BinaryUtils.writeU32BE(headerBuf, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        val zstdInfo = com.example.io.WiiDiscHeaderParser.parseRvzWiaHeader(headerBuf, 1024L, "test.rvz")
        val decodedMulti = com.example.io.RvzWiaDecoder.decompressBlock(zstdInfo, multiFrame, expectedSize = null)
        assertEquals("HelloFrameOne-".repeat(200) + "WorldFrameTwo!".repeat(200), String(decodedMulti, Charsets.UTF_8))

        // 2. pd1-relative PRNG dataOffset fallback recovery test (pd0=4 sectors, pd1=60 sectors,
        //    where pd1 group 0 is PRNG-packed starting at offset 0 relative to pd1.firstSector!)
        val chunkSize = 0x20000
        val dataPartOff = 0x200000L
        val dataPartDataOff = 0x220000L
        val baseSector = dataPartDataOff / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
        val subgroupClusters = 64
        val titleKey = ByteArray(16) { (0x21 + it).toByte() }
        val titleId8 = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'W'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte())
        val wiiCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val encKey = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding").run {
            val iv = ByteArray(16).also { System.arraycopy(titleId8, 0, it, 0, 8) }
            init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(wiiCommonKey, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            doFinal(titleKey)
        }
        val seed = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { (it * 3 + 19).toByte() }
        val expectedPayloads = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
        for (i in 0 until 4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) {
            expectedPayloads[i] = ((i * 7 + 1) and 0xFF).toByte()
        }
        // pd1 group 0 (clusters 4..7): packed relative to pd1.firstSector (offset 0 % 0x8000 == 0!)
        val lfgPdRel = com.example.io.WiiLfgGenerator()
        lfgPdRel.initializeFromSeedBytes(seed)
        lfgPdRel.fillBytes(
            expectedPayloads,
            4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE,
            4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
        )

        val refH2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
        com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
            decryptedPayloads = expectedPayloads,
            clusterCount = subgroupClusters,
            partKey = titleKey,
            exceptions = emptyList(),
            outClusters = ByteArray(subgroupClusters * com.example.io.WiiClusterCrypto.CLUSTER_SIZE),
            outH2Table = refH2
        )
        val expectedH3 = java.security.MessageDigest.getInstance("SHA-1").digest(refH2)

        val raw0All = ByteArray(0x50000)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
        BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
        BinaryUtils.writeU32BE(raw0All, 0x40000, 1L)
        BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40020, dataPartOff shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40024, 0L)
        val raw1Hdr = ByteArray(0x20000)
        encKey.copyInto(raw1Hdr, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId8.copyInto(raw1Hdr, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2B4, 0x8000L shr 2)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2B8, 0x20000L shr 2)
        BinaryUtils.writeU32BE(raw1Hdr, 0x2BC, (subgroupClusters.toLong() * 0x8000L) shr 2)
        expectedH3.copyInto(raw1Hdr, 0x8000)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }
        val totalGroups = 4 + 16
        val groupTable = ByteArray(totalGroups * 12)
        fun putGroup(idx: Int, off: Long, storedSize: Int, packedSize: Int = 0) {
            val base = idx * 12
            BinaryUtils.writeU32BE(groupTable, base, off shr 2)
            BinaryUtils.writeU32BE(groupTable, base + 4, storedSize.toLong())
            BinaryUtils.writeU32BE(groupTable, base + 8, packedSize.toLong())
        }
        align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x10000); putGroup(2, off, 0x10000)
        align4(); off = baos.size().toLong(); baos.write(raw1Hdr); putGroup(3, off, raw1Hdr.size)

        val groupPayload = 4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
        for (g in 0 until 16) {
            if (g == 1) {
                val packedLen = 4 + seed.size
                val stored = ByteArray(4 + packedLen)
                BinaryUtils.writeU32BE(stored, 4, 0x80000000L or groupPayload.toLong())
                seed.copyInto(stored, 8)
                align4(); off = baos.size().toLong(); baos.write(stored); putGroup(4 + g, off, stored.size, packedLen)
            } else {
                val stored = ByteArray(4 + groupPayload)
                System.arraycopy(expectedPayloads, g * groupPayload, stored, 4, groupPayload)
                align4(); off = baos.size().toLong(); baos.write(stored); putGroup(4 + g, off, stored.size)
            }
        }

        align4(); val partOffPos = baos.size().toLong()
        val partTable = ByteArray(0x30)
        titleKey.copyInto(partTable, 0)
        BinaryUtils.writeU32BE(partTable, 16, baseSector)
        BinaryUtils.writeU32BE(partTable, 20, 4L)
        BinaryUtils.writeU32BE(partTable, 24, 4L)
        BinaryUtils.writeU32BE(partTable, 28, 1L)
        BinaryUtils.writeU32BE(partTable, 32, baseSector + 4L)
        BinaryUtils.writeU32BE(partTable, 36, 60L)
        BinaryUtils.writeU32BE(partTable, 40, 5L)
        BinaryUtils.writeU32BE(partTable, 44, 15L)
        baos.write(partTable)

        align4(); val rawTablePos = baos.size().toLong()
        val rawTable = ByteArray(48)
        java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            putLong(0, 0x80L); putLong(8, 0x4FF80L); putInt(16, 0); putInt(20, 3)
            putLong(24, dataPartOff); putLong(32, 0x20000L); putInt(40, 3); putInt(44, 1)
        }
        baos.write(rawTable)
        align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTable)

        val isoSize = 0x600000L
        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2)
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
        hdr.putInt(0x50, 0)
        hdr.putInt(0x54, chunkSize)
        "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        hdr.putInt(0xD8, 1); hdr.putInt(0xDC, 0x30); hdr.putLong(0xE0, partOffPos)
        hdr.putInt(0xFC, 2); hdr.putLong(0x100, rawTablePos); hdr.putInt(0x108, rawTable.size)
        hdr.putInt(0x10C, totalGroups); hdr.putLong(0x110, groupTablePos); hdr.putInt(0x118, groupTable.size)

        val summary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            requestedSectorShift = 21,
            scrubEmptyBlocks = true,
            fallbackFileName = "RWSP8P_pdrel.rvz"
        ) { _, _, _, _, _ -> }
        assertEquals(1, summary.h3CheckedSubgroups)
        assertEquals(0, summary.h3Mismatches)
    }

    @Test
    fun safTreeHelper_candidateDocIdsAndBaseSubdirResolution_handleFat32CaseAndVolumeRoots() {
        assertEquals(
            listOf("1A18-0E32:wbfs", "1A18-0E32:WBFS", "1A18-0E32:Wbfs"),
            com.example.io.SafTreeHelper.buildCandidateChildDocumentIds("1A18-0E32:", "wbfs")
        )
        assertEquals(
            listOf(
                "1A18-0E32:WBFS/MARIO & SONIC [RWSP8P]",
                "1A18-0E32:WBFS/mario & sonic [rwsp8p]",
                "1A18-0E32:WBFS/Mario & sonic [rwsp8p]"
            ),
            com.example.io.SafTreeHelper.buildCandidateChildDocumentIds(
                "1A18-0E32:WBFS",
                "MARIO & SONIC [RWSP8P]"
            )
        )

        // Volume root -> needs "wbfs" / "games"
        assertEquals(
            listOf("wbfs"),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir("1A18-0E32:", "1A18-0E32", isGameCube = false)
        )
        assertEquals(
            listOf("games"),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir("1A18-0E32:", "1A18-0E32", isGameCube = true)
        )

        // Already pointing at WBFS / wbfs (via docId or display path) -> no nested wbfs/wbfs
        assertEquals(
            emptyList<String>(),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir("1A18-0E32:WBFS", "1A18-0E32", isGameCube = false)
        )
        assertEquals(
            emptyList<String>(),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir("1A18-0E32:wbfs", "USB", isGameCube = false)
        )
        assertEquals(
            emptyList<String>(),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir(null, "1A18-0E32/WBFS/", isGameCube = false)
        )
        assertEquals(
            emptyList<String>(),
            com.example.io.SafTreeHelper.resolveGameBaseSubdir("1A18-0E32:GAMES", "1A18-0E32", isGameCube = true)
        )

        // FAT32 trailing dot / space sanitization
        assertEquals(
            "MARIO & SONIC [RWSP8P]",
            com.example.io.SafTreeHelper.sanitizeDirectorySegment("  MARIO & SONIC [RWSP8P]..  ")
        )
        assertEquals("", com.example.io.SafTreeHelper.extractLastPathSegmentFromDocId("1A18-0E32:"))
        assertEquals("WBFS", com.example.io.SafTreeHelper.extractLastPathSegmentFromDocId("1A18-0E32:Wii/WBFS/"))
    }

    @Test
    fun rvzToWbfs_incompleteFinal52SectorSubgroupWithRvzPackedTailGroup_passesH2H3AndDiagnostics() =
        kotlinx.coroutines.test.runTest {
            val chunkSize = 0x20000 // 128 KiB = 4 clusters per RVZ group
            val sectorsPerGroup = 4
            val dataPartOff = 0x200000L
            val dataPartDataOff = 0x220000L
            val baseSector = dataPartDataOff / com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()
            val totalSectors = 64 + 52 // Subgroup #0 (64 sectors) + incomplete final Subgroup #1 (52 sectors)
            val isoSize = (baseSector + totalSectors.toLong() + 16L) * com.example.io.WiiClusterCrypto.CLUSTER_SIZE.toLong()

            val titleKey = ByteArray(16) { (0x41 + it).toByte() }
            val titleId8 = byteArrayOf(0x00, 0x01, 0x00, 0x00, 'R'.code.toByte(), 'W'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte())
            val wiiCommonKey = byteArrayOf(
                0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
                0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
                0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
                0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
            )
            val iv = ByteArray(16).also { System.arraycopy(titleId8, 0, it, 0, 8) }
            val encCipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            encCipher.init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(wiiCommonKey, "AES"),
                javax.crypto.spec.IvParameterSpec(iv)
            )
            val encTitleKey = encCipher.doFinal(titleKey)

            // Subgroup #0: 64 non-zero sectors (ensures reused subgroupPayloads has non-zero tail at sectors 52..63!)
            val sub0Payloads = ByteArray(64 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) { idx ->
                ((idx * 37 + 11) and 0xFF).toByte()
            }
            val sub0Out = ByteArray(64 * com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
            val sub0H2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
            com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
                decryptedPayloads = sub0Payloads,
                clusterCount = 64,
                partKey = titleKey,
                exceptions = emptyList(),
                outClusters = sub0Out,
                outH2Table = sub0H2
            )
            val h3_0 = java.security.MessageDigest.getInstance("SHA-1").digest(sub0H2)

            // Subgroup #1: 52 sectors (13 groups of 4 sectors). Group #12 (sectors 48..51) has
            // 114,686 literal bytes + 12,290 bytes of 0x7C00-aligned LFG PRNG junk (exact Mario & Sonic layout!).
            val sub1Payloads = ByteArray(52 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
            for (c in 0 until 52) {
                val base = c * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
                for (k in 0 until 64) sub1Payloads[base + k] = ((c * 29 + k + 5) and 0xFF).toByte()
            }
            val groupPayloadLen = sectorsPerGroup * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE // 126,976 B
            val literalLen = 114_686 // 3 * 0x7C00 + 19,454 B inside sector 3
            val junkLen = groupPayloadLen - literalLen // 12,290 B
            val seedBytes = ByteArray(com.example.io.WiiLfgGenerator.SEED_BYTES) { ((it * 13 + 7) and 0xFF).toByte() }
            val lastGroupOffset = 48 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE
            for (k in 0 until literalLen) {
                sub1Payloads[lastGroupOffset + k] = ((k * 7 + 3) and 0xFF).toByte()
            }
            val expectedLfg = com.example.io.WiiLfgGenerator().apply {
                initializeFromSeedBytes(seedBytes, 0)
                // 0x7C00 payload sector alignment: literalLen % 0x7C00 = 19,454
                forwardBytes(literalLen % com.example.io.WiiClusterCrypto.PAYLOAD_SIZE)
            }
            expectedLfg.fillBytes(sub1Payloads, lastGroupOffset + literalLen, junkLen)

            fun buildArchive(
                partialModeForH3: com.example.io.PartialSubgroupHashMode,
                corruptSub1H3: Boolean = false
            ): ByteArray {
                val sub1Out = ByteArray(52 * com.example.io.WiiClusterCrypto.CLUSTER_SIZE)
                val sub1H2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
                com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
                    decryptedPayloads = sub1Payloads,
                    clusterCount = 52,
                    partKey = titleKey,
                    exceptions = emptyList(),
                    outClusters = sub1Out,
                    outH2Table = sub1H2,
                    partialMode = partialModeForH3
                )
                val h3_1 = java.security.MessageDigest.getInstance("SHA-1").digest(sub1H2)
                if (corruptSub1H3) h3_1[0] = (h3_1[0].toInt() xor 0xFF).toByte()

                val raw0All = ByteArray(0x50000)
                "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
                BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
                BinaryUtils.writeU32BE(raw0All, 0x40000, 1L)
                BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L shr 2)
                BinaryUtils.writeU32BE(raw0All, 0x40020, dataPartOff shr 2)
                BinaryUtils.writeU32BE(raw0All, 0x40024, 0L)
                BinaryUtils.writeU32BE(raw0All, 0x4FFFC, 0xC3F81A8EL)

                val raw1PartHeader = ByteArray(0x20000)
                encTitleKey.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
                titleId8.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
                BinaryUtils.writeU32BE(raw1PartHeader, 0x2B4, 0x8000L shr 2)
                BinaryUtils.writeU32BE(raw1PartHeader, 0x2B8, 0x20000L shr 2)
                BinaryUtils.writeU32BE(raw1PartHeader, 0x2BC, (totalSectors.toLong() * 0x8000L) shr 2)
                h3_0.copyInto(raw1PartHeader, 0x8000)
                h3_1.copyInto(raw1PartHeader, 0x8000 + 20)

                val baos = java.io.ByteArrayOutputStream()
                baos.write(ByteArray(0x48 + 0xDC))
                fun align4() {
                    while (baos.size() % 4 != 0) baos.write(0)
                }
                val totalGroups = 4 + 16 + 13
                val groupTable = ByteArray(totalGroups * 12)
                fun putGroup(idx: Int, off: Long, storedSize: Int, isCompressed: Boolean = false, rvzPacked: Int = 0) {
                    val base = idx * 12
                    BinaryUtils.writeU32BE(groupTable, base, off shr 2)
                    val sizeField = storedSize.toLong() or if (isCompressed) 0x80000000L else 0L
                    BinaryUtils.writeU32BE(groupTable, base + 4, sizeField)
                    BinaryUtils.writeU32BE(groupTable, base + 8, rvzPacked.toLong())
                }

                align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
                align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
                align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x10000); putGroup(2, off, 0x10000)
                align4(); off = baos.size().toLong(); baos.write(raw1PartHeader); putGroup(3, off, raw1PartHeader.size)

                // 16 groups for Subgroup #0 (uncompressed: 4-byte aligned empty exception list + payload)
                for (g in 0 until 16) {
                    val stored = ByteArray(4 + groupPayloadLen)
                    System.arraycopy(sub0Payloads, g * groupPayloadLen, stored, 4, groupPayloadLen)
                    align4(); off = baos.size().toLong(); baos.write(stored); putGroup(4 + g, off, stored.size)
                }
                // 12 normal groups + 1 RVZ-packed final group for Subgroup #1
                for (g in 0 until 12) {
                    val stored = ByteArray(4 + groupPayloadLen)
                    System.arraycopy(sub1Payloads, g * groupPayloadLen, stored, 4, groupPayloadLen)
                    align4(); off = baos.size().toLong(); baos.write(stored); putGroup(20 + g, off, stored.size)
                }
                // Final group #32: 4-byte aligned empty exception list (uncompressed) + RVZ packed stream
                val packedStream = java.io.ByteArrayOutputStream().apply {
                    write(ByteArray(4)) // 0 exceptions + 2B align pad for NONE
                    val hdr4 = ByteArray(4)
                    BinaryUtils.writeU32BE(hdr4, 0, literalLen.toLong())
                    write(hdr4)
                    write(sub1Payloads, lastGroupOffset, literalLen)
                    BinaryUtils.writeU32BE(hdr4, 0, 0x80000000L or junkLen.toLong())
                    write(hdr4)
                    write(seedBytes)
                }.toByteArray()
                align4(); off = baos.size().toLong(); baos.write(packedStream)
                putGroup(32, off, packedStream.size, isCompressed = false, rvzPacked = packedStream.size)

                align4(); val partOffPos = baos.size().toLong()
                val partTable = ByteArray(0x30)
                titleKey.copyInto(partTable, 0)
                BinaryUtils.writeU32BE(partTable, 16, baseSector)
                BinaryUtils.writeU32BE(partTable, 20, 64L)
                BinaryUtils.writeU32BE(partTable, 24, 4L)
                BinaryUtils.writeU32BE(partTable, 28, 16L)
                BinaryUtils.writeU32BE(partTable, 32, baseSector + 64L)
                BinaryUtils.writeU32BE(partTable, 36, 52L)
                BinaryUtils.writeU32BE(partTable, 40, 20L)
                BinaryUtils.writeU32BE(partTable, 44, 13L)
                baos.write(partTable)

                align4(); val rawTablePos = baos.size().toLong()
                val rawTable = ByteArray(48)
                java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
                    putLong(0, 0x80L); putLong(8, 0x4FF80L); putInt(16, 0); putInt(20, 3)
                    putLong(24, dataPartOff); putLong(32, 0x20000L); putInt(40, 3); putInt(44, 1)
                }
                baos.write(rawTable)
                align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTable)

                val archiveBytes = baos.toByteArray()
                val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
                hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
                hdr.putInt(0x04, 0x01000000)
                hdr.putInt(0x08, 0x01000000)
                hdr.putInt(0x0C, 0xDC)
                hdr.putLong(0x24, isoSize)
                hdr.putLong(0x2C, archiveBytes.size.toLong())
                hdr.putInt(0x48, 2)
                hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_NONE)
                hdr.putInt(0x50, 0)
                hdr.putInt(0x54, chunkSize)
                "RWSP8P".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
                BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
                hdr.putInt(0xD8, 1); hdr.putInt(0xDC, 0x30); hdr.putLong(0xE0, partOffPos)
                hdr.putInt(0xFC, 2); hdr.putLong(0x100, rawTablePos); hdr.putInt(0x108, rawTable.size)
                hdr.putInt(0x10C, totalGroups); hdr.putLong(0x110, groupTablePos); hdr.putInt(0x118, groupTable.size)
                return archiveBytes
            }

            // 1. Primary path: ZERO_PADDED_64_CLUSTERS + 0x7C00 LFG alignment -> 2 subgroups verified, 0 mismatches
            val okArchive = buildArchive(com.example.io.PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS)
            val okSummary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
                source = com.example.io.ByteArrayByteSource(okArchive),
                requestedSectorShift = 21,
                scrubEmptyBlocks = true,
                fallbackFileName = "RWSP8P_52tail.rvz"
            ) { _, _, _, _, _ -> }
            assertEquals(2, okSummary.h3CheckedSubgroups)
            assertEquals(0, okSummary.h3Mismatches)

            // 2. Fallback path: ZERO_MISSING_H1_AND_H2 -> also verified via 160-bit H3 ground truth
            val altArchive = buildArchive(com.example.io.PartialSubgroupHashMode.ZERO_MISSING_H1_AND_H2)
            val altSummary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
                source = com.example.io.ByteArrayByteSource(altArchive),
                requestedSectorShift = 21,
                scrubEmptyBlocks = true,
                fallbackFileName = "RWSP8P_52tail_alt.rvz"
            ) { _, _, _, _, _ -> }
            assertEquals(2, altSummary.h3CheckedSubgroups)
            assertEquals(0, altSummary.h3Mismatches)

            // 3. Corrupted H3 fails fast and reports sectorsInCluster=52 and packedGroupsPassed=0
            val badArchive = buildArchive(
                com.example.io.PartialSubgroupHashMode.ZERO_PADDED_64_CLUSTERS,
                corruptSub1H3 = true
            )
            var thrownMsg: String? = null
            try {
                com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
                    source = com.example.io.ByteArrayByteSource(badArchive),
                    requestedSectorShift = 21,
                    scrubEmptyBlocks = true,
                    fallbackFileName = "RWSP8P_52tail_bad.rvz"
                ) { _, _, _, _, _ -> }
            } catch (e: java.io.IOException) {
                thrownMsg = e.message
            }
            org.junit.Assert.assertNotNull("Corrupted H3 must throw IOException", thrownMsg)
            assertTrue("Diagnostic must include sectorsInCluster=52: $thrownMsg", thrownMsg!!.contains("sectorsInCluster=52"))
            assertTrue("Diagnostic must include packedGroupsPassed=0: $thrownMsg", thrownMsg.contains("packedGroupsPassed=0"))
        }

    @Test
    fun rvzWiaDecoder_parallelMultiSubgroupWave_preservesBitExactSequentialOrderAndH3() = kotlinx.coroutines.test.runTest {
        // 4 full subgroups = 256 Wii sectors (8 MiB) -> exercises parallel worker wave (workerCount >= 2)
        // and verifies strict sequential emission order + bit-exact match against sequential reference encryption.
        val chunkSize = 0x20000 // 128 KiB = 4 sectors
        val subgroups = 4
        val totalSectors = subgroups * 64 // 256 sectors
        val dataPartOff = 0x50000L
        val baseSector = (dataPartOff + 0x20000L) / 0x8000L
        val isoSize = (baseSector + totalSectors.toLong()) * 0x8000L
        val groupPayloadLen = 4 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE

        val titleId8 = byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x52, 0x4D, 0x43, 0x45)
        val titleKey = ByteArray(16) { (0x41 + it * 5).toByte() }
        val wiiCommonKey = byteArrayOf(
            0xEB.toByte(), 0xE4.toByte(), 0x2A.toByte(), 0x22.toByte(),
            0x5E.toByte(), 0x85.toByte(), 0x93.toByte(), 0xE4.toByte(),
            0x48.toByte(), 0xD9.toByte(), 0xC5.toByte(), 0x45.toByte(),
            0x73.toByte(), 0x81.toByte(), 0xAA.toByte(), 0xF7.toByte()
        )
        val encTitleKey = ByteArray(16).also { out ->
            val commonKey = javax.crypto.spec.SecretKeySpec(wiiCommonKey, "AES")
            val iv = ByteArray(16).also { titleId8.copyInto(it, 0) }
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, commonKey, javax.crypto.spec.IvParameterSpec(iv))
            cipher.doFinal(titleKey, 0, 16, out, 0)
        }

        val allPayloads = Array(subgroups) { subIdx ->
            ByteArray(64 * com.example.io.WiiClusterCrypto.PAYLOAD_SIZE) { i ->
                ((subIdx * 73 + (i / 31) * 19 + i) and 0xFF).toByte()
            }
        }
        val expectedEncrypted = Array(subgroups) { ByteArray(64 * com.example.io.WiiClusterCrypto.CLUSTER_SIZE) }
        val expectedH3 = ByteArray(subgroups * 20)
        val sha1 = java.security.MessageDigest.getInstance("SHA-1")
        for (s in 0 until subgroups) {
            val h2 = ByteArray(com.example.io.WiiClusterCrypto.H2_REGION_SIZE)
            com.example.io.WiiClusterCrypto.buildAndEncryptSubgroup(
                decryptedPayloads = allPayloads[s],
                clusterCount = 64,
                partKey = titleKey,
                exceptions = emptyList(),
                outClusters = expectedEncrypted[s],
                outH2Table = h2
            )
            sha1.reset()
            sha1.digest(h2).copyInto(expectedH3, s * 20)
        }

        val raw0All = ByteArray(0x50000)
        "RMCE01".toByteArray(Charsets.US_ASCII).copyInto(raw0All, 0)
        BinaryUtils.writeU32BE(raw0All, 0x18, BinaryUtils.WII_MAGIC.toLong())
        "Mario Kart Wii".toByteArray(Charsets.UTF_8).copyInto(raw0All, 0x20)
        BinaryUtils.writeU32BE(raw0All, 0x40000, 1L)
        BinaryUtils.writeU32BE(raw0All, 0x40004, 0x40020L shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40020, dataPartOff shr 2)
        BinaryUtils.writeU32BE(raw0All, 0x40024, 0L)
        BinaryUtils.writeU32BE(raw0All, 0x4FFFC, 0xC3F81A8EL)

        val raw1PartHeader = ByteArray(0x20000)
        encTitleKey.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_ENC_KEY_OFFSET)
        titleId8.copyInto(raw1PartHeader, com.example.io.WiiClusterCrypto.TICKET_TITLE_ID_OFFSET)
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2B4, 0x8000L shr 2)
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2B8, 0x20000L shr 2)
        BinaryUtils.writeU32BE(raw1PartHeader, 0x2BC, (totalSectors.toLong() * 0x8000L) shr 2)
        expectedH3.copyInto(raw1PartHeader, 0x8000)

        val baos = java.io.ByteArrayOutputStream()
        baos.write(ByteArray(0x48 + 0xDC))
        fun align4() { while (baos.size() % 4 != 0) baos.write(0) }

        val partGroups = subgroups * 16
        val totalGroups = 4 + partGroups
        val groupTable = ByteArray(totalGroups * 12)
        fun putGroup(idx: Int, off: Long, storedSize: Int, isCompressed: Boolean = false) {
            val base = idx * 12
            BinaryUtils.writeU32BE(groupTable, base, off shr 2)
            BinaryUtils.writeU32BE(groupTable, base + 4, storedSize.toLong() or if (isCompressed) 0x80000000L else 0L)
            BinaryUtils.writeU32BE(groupTable, base + 8, 0L)
        }

        align4(); var off = baos.size().toLong(); baos.write(raw0All, 0x00000, 0x20000); putGroup(0, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x20000, 0x20000); putGroup(1, off, 0x20000)
        align4(); off = baos.size().toLong(); baos.write(raw0All, 0x40000, 0x10000); putGroup(2, off, 0x10000)
        align4(); off = baos.size().toLong(); baos.write(raw1PartHeader); putGroup(3, off, raw1PartHeader.size)

        var gIdx = 4
        for (s in 0 until subgroups) {
            for (g in 0 until 16) {
                val uncomp = ByteArray(2 + groupPayloadLen) // Zstd-compressed: 2B n_exc=0, NO 4B align pad
                System.arraycopy(allPayloads[s], g * groupPayloadLen, uncomp, 2, groupPayloadLen)
                val comp = com.github.luben.zstd.Zstd.compress(uncomp)
                align4(); off = baos.size().toLong(); baos.write(comp)
                putGroup(gIdx++, off, comp.size, isCompressed = true)
            }
        }

        align4(); val partOffPos = baos.size().toLong()
        val partTable = ByteArray(0x30)
        titleKey.copyInto(partTable, 0)
        BinaryUtils.writeU32BE(partTable, 16, baseSector)
        BinaryUtils.writeU32BE(partTable, 20, totalSectors.toLong())
        BinaryUtils.writeU32BE(partTable, 24, 4L)
        BinaryUtils.writeU32BE(partTable, 28, partGroups.toLong())
        baos.write(partTable)

        val rawTable = ByteArray(48)
        java.nio.ByteBuffer.wrap(rawTable).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
            putLong(0, 0x80L); putLong(8, 0x4FF80L); putInt(16, 0); putInt(20, 3)
            putLong(24, dataPartOff); putLong(32, 0x20000L); putInt(40, 3); putInt(44, 1)
        }
        val rawTableZstd = com.github.luben.zstd.Zstd.compress(rawTable)
        align4(); val rawTablePos = baos.size().toLong(); baos.write(rawTableZstd)
        val groupTableZstd = com.github.luben.zstd.Zstd.compress(groupTable)
        align4(); val groupTablePos = baos.size().toLong(); baos.write(groupTableZstd)

        val archiveBytes = baos.toByteArray()
        val hdr = java.nio.ByteBuffer.wrap(archiveBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        hdr.putInt(0x00, com.example.io.WiiDiscHeaderParser.MAGIC_RVZ)
        hdr.putInt(0x04, 0x01000000)
        hdr.putInt(0x08, 0x01000000)
        hdr.putInt(0x0C, 0xDC)
        hdr.putLong(0x24, isoSize)
        hdr.putLong(0x2C, archiveBytes.size.toLong())
        hdr.putInt(0x48, 2)
        hdr.putInt(0x4C, com.example.io.RvzWiaDecoder.COMPRESSION_ZSTD)
        hdr.putInt(0x50, 3)
        hdr.putInt(0x54, chunkSize)
        "RMCE01".toByteArray(Charsets.US_ASCII).copyInto(archiveBytes, 0x58)
        BinaryUtils.writeU32BE(archiveBytes, 0x58 + 0x18, BinaryUtils.WII_MAGIC.toLong())
        hdr.putInt(0xD8, 1); hdr.putInt(0xDC, 0x30); hdr.putLong(0xE0, partOffPos)
        hdr.putInt(0xFC, 2); hdr.putLong(0x100, rawTablePos); hdr.putInt(0x108, rawTableZstd.size)
        hdr.putInt(0x10C, totalGroups); hdr.putLong(0x110, groupTablePos); hdr.putInt(0x118, groupTableZstd.size)

        val outIso = java.io.ByteArrayOutputStream(isoSize.toInt())
        var cursorCheck = 0L
        val (_, written) = com.example.io.RvzWiaDecoder.streamArchiveToConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            fallbackFileName = "RMCE01_parallel.rvz"
        ) { discOffset, bytes, length ->
            assertEquals("Parallel wave MUST emit strictly monotonic disc offsets", cursorCheck, discOffset)
            outIso.write(bytes, 0, length)
            cursorCheck += length.toLong()
        }
        assertEquals(isoSize, written)
        val isoBytes = outIso.toByteArray()
        val partDataStart = (baseSector * 0x8000L).toInt()
        for (s in 0 until subgroups) {
            val sliceStart = partDataStart + s * 64 * com.example.io.WiiClusterCrypto.CLUSTER_SIZE
            val sliceEnd = sliceStart + 64 * com.example.io.WiiClusterCrypto.CLUSTER_SIZE
            assertArrayEquals(
                "Subgroup #$s encrypted output must be bit-identical to sequential reference",
                expectedEncrypted[s],
                isoBytes.copyOfRange(sliceStart, sliceEnd)
            )
        }

        val wbfsSummary = com.example.io.RvzWiaDecoder.streamArchiveToWbfsConsumer(
            source = com.example.io.ByteArrayByteSource(archiveBytes),
            requestedSectorShift = 21,
            scrubEmptyBlocks = true,
            fallbackFileName = "RMCE01_parallel.rvz"
        ) { _, _, _, _, _ -> }
        assertEquals(subgroups, wbfsSummary.h3CheckedSubgroups)
        assertEquals(0, wbfsSummary.h3Mismatches)
    }

    @Test
    fun throttledProgressReporter_throttlesFrequentUpdatesAndEmitsFinal() {
        val reports = mutableListOf<Pair<Long, Double>>()
        val listener = object : com.example.io.TransferProgressListener {
            override fun onProgress(
                bytesProcessed: Long,
                totalBytes: Long,
                speedBytesPerSec: Double,
                etaSeconds: Long?,
                currentFile: String
            ) {
                reports.add(bytesProcessed to speedBytesPerSec)
            }
        }
        val reporter = com.example.io.ThrottledProgressReporter(
            totalBytes = 10_000_000L,
            listener = listener,
            minIntervalMs = 350L
        )
        // Rapid burst within a few ms should emit at most 1 non-forced update
        for (i in 1..20) {
            reporter.update(i * 400_000L, "RMCE01.wbfs", force = false)
        }
        assertTrue("Expected rapid updates to be throttled (got ${reports.size})", reports.size <= 2)
        reporter.update(10_000_000L, "RMCE01.wbfs", force = true)
        assertEquals(10_000_000L, reports.last().first)
        assertTrue("Expected positive smoothed throughput", reports.last().second > 0.0)
    }

    @Test
    fun discHeaderParser_extractsPathGameIdAndCleanFolderTitleFallback() {
        assertEquals(
            "RMCE01",
            DiscHeaderParser.extractGameIdFromPath("RMCE01.wbfs", "wbfs/Mario Kart Wii [RMCE01]")
        )
        assertEquals(
            "GMSE01",
            DiscHeaderParser.extractGameIdFromPath("game.iso", "games/Super Mario Sunshine [GMSE01]")
        )
        assertEquals(
            "Mario Kart Wii",
            DiscHeaderParser.extractCleanTitleFromPath("RMCE01.wbfs", "wbfs/Mario Kart Wii [RMCE01]", "RMCE01")
        )
        assertEquals(
            "Super Mario Sunshine",
            DiscHeaderParser.extractCleanTitleFromPath("game.iso", "games/Super Mario Sunshine [GMSE01]", "GMSE01")
        )
        assertEquals(
            "Metroid Prime",
            DiscHeaderParser.extractCleanTitleFromPath("Metroid_Prime_[GM8E01].nkit.iso", "/", "GM8E01")
        )
        assertEquals("", DiscHeaderParser.sanitizeInternalTitle("\u0000\u0007\uFFFD   "))
        assertEquals("New Super Mario Bros. Wii", DiscHeaderParser.sanitizeInternalTitle("  New Super\u0000Mario Bros. Wii  "))
    }

    @Test
    fun mq1PathCheck_readOnlyValidatesWiiAndGameCubePathsAndFlagsSafDuplicates() {
        val validWiiSplit = GameBackup(
            id = "wii_ok",
            gameId = "RMCE01",
            internalTitle = "Mario Kart Wii",
            displayTitle = "Mario Kart Wii",
            makerCode = "01",
            region = DiscRegion.USA,
            system = ConsoleSystem.WII,
            discNumber = 0,
            discVersion = 0,
            format = DiscFormat.WBFS,
            totalSizeBytes = 5_000_000_000L,
            virtualDiscSizeBytes = 4_699_979_776L,
            isDualLayer = false,
            parts = listOf(
                DiscPart("content://p0", "RMCE01.wbfs", 4_294_934_528L, 0),
                DiscPart("content://p1", "RMCE01.wbf1", 705_065_472L, 1)
            ),
            primaryUriString = "content://p0",
            parentFolderUriString = "content://folder",
            rootMountUriString = "content://usb",
            relativeFolderLabel = "/wbfs/Mario Kart Wii [RMCE01]"
        )
        assertNull(SelectionTransferToolkit.checkBackupMq1Path(validWiiSplit, rootFolderName = "USB"))

        val validGc = validWiiSplit.copy(
            id = "gc_ok",
            gameId = "GMSE01",
            internalTitle = "Super Mario Sunshine",
            displayTitle = "Super Mario Sunshine",
            system = ConsoleSystem.GAMECUBE,
            format = DiscFormat.ISO,
            parts = listOf(DiscPart("content://gc0", "game.iso", 1_459_978_240L, 0)),
            relativeFolderLabel = "/games/Super Mario Sunshine [GMSE01]"
        )
        assertNull(SelectionTransferToolkit.checkBackupMq1Path(validGc, rootFolderName = "USB"))

        val safDupWii = validWiiSplit.copy(
            id = "wii_dup",
            parts = listOf(DiscPart("content://dup", "RMCE01 (1).wbfs", 2_000_000_000L, 0))
        )
        val safDupIssue = SelectionTransferToolkit.checkBackupMq1Path(safDupWii, rootFolderName = "USB")
        assertTrue("Expected SAF duplicate suffix to be flagged", safDupIssue != null)
        assertTrue(safDupIssue!!.reason.contains("(1)"))

        val wrongFolderWii = validWiiSplit.copy(
            id = "wii_wrong_dir",
            relativeFolderLabel = "/wbfs/Mario Kart Wii",
            parts = listOf(DiscPart("content://p0", "RMCE01.wbfs", 2_000_000_000L, 0))
        )
        val wrongFolderIssue = SelectionTransferToolkit.checkBackupMq1Path(wrongFolderWii, rootFolderName = "USB")
        assertTrue("Expected missing [GAMEID] suffix to be flagged", wrongFolderIssue != null)

        val unbootableRvz = validWiiSplit.copy(
            id = "wii_rvz",
            format = DiscFormat.RVZ,
            parts = listOf(DiscPart("content://rvz", "RMCE01.rvz", 1_800_000_000L, 0))
        )
        val report = SelectionTransferToolkit.checkBackupsMq1Paths(
            backups = listOf(validWiiSplit, validGc, safDupWii, wrongFolderWii, unbootableRvz),
            targetLabel = "USB",
            rootFolderName = "USB"
        )
        assertEquals(5, report.totalChecked)
        assertEquals(2, report.validCount)
        assertEquals(3, report.invalidCount)
        assertFalse(report.allValid)
    }

    @Test
    fun gameCubeFormats_rvzWiaGcmCiso_mapToNintendontGameIsoAndDisc2Iso() {
        val gcHeader = ByteArray(0x60)
        "GMSE01".toByteArray(Charsets.US_ASCII).copyInto(gcHeader, 0)
        gcHeader[6] = 0 // Disc 1
        BinaryUtils.writeU32BE(gcHeader, 0x1C, BinaryUtils.GC_MAGIC.toLong())
        "Super Mario Sunshine".toByteArray(Charsets.US_ASCII).copyInto(gcHeader, 0x20)

        val parsed = DiscHeaderParser.parseNintendoDiscHeader(gcHeader, 0)
        assertTrue(parsed.validMagic)
        assertEquals(ConsoleSystem.GAMECUBE, parsed.system)
        assertEquals("GMSE01", parsed.gameId)
        assertEquals("Super Mario Sunshine", parsed.title)

        val baseBackup = GameBackup(
            id = "gc_test",
            gameId = "GMSE01",
            internalTitle = "Super Mario Sunshine",
            displayTitle = "Super Mario Sunshine",
            makerCode = "01",
            region = DiscRegion.USA,
            system = ConsoleSystem.GAMECUBE,
            discNumber = 0,
            discVersion = 0,
            format = DiscFormat.GCM,
            totalSizeBytes = 1_459_978_240L,
            virtualDiscSizeBytes = 1_459_978_240L,
            isDualLayer = false,
            parts = listOf(DiscPart("content://gc", "SuperMarioSunshine.gcm", 1_459_978_240L, 0)),
            primaryUriString = "content://gc",
            parentFolderUriString = "content://dir",
            rootMountUriString = "content://root",
            relativeFolderLabel = "/Downloads"
        )

        // All GameCube formats (.rvz, .wia, .gcm, .ciso, .iso) must target /games/<Titel> [<ID>]/game.iso
        for (fmt in listOf(DiscFormat.RVZ, DiscFormat.WIA, DiscFormat.GCM, DiscFormat.CISO, DiscFormat.ISO)) {
            val preview = SelectionTransferToolkit.buildMq1TargetPathPreview(
                backup = baseBackup.copy(format = fmt),
                targetDriveName = "USB",
                convertWiiIsoToWbfs = true
            )
            assertEquals("USB/games/Super Mario Sunshine [GMSE01]/game.iso", preview)
        }

        // Disc 2 must target disc2.iso
        val disc2Preview = SelectionTransferToolkit.buildMq1TargetPathPreview(
            backup = baseBackup.copy(
                gameId = "GGSEA4",
                displayTitle = "Metal Gear Solid Twin Snakes",
                discNumber = 1,
                format = DiscFormat.CISO
            ),
            targetDriveName = "USB",
            convertWiiIsoToWbfs = true
        )
        assertEquals("USB/games/Metal Gear Solid Twin Snakes [GGSEA4]/disc2.iso", disc2Preview)
    }

    @Test
    fun emulatorRomSupport_allNineWiiEmulators_extensionsTargetPathsAndNoDoubleNesting() {
        val defaultSettings = com.example.model.AppSettings(useWii64Folder = false, autoExtractRetroZipOnTransfer = true)
        val wii64Settings = defaultSettings.copy(useWii64Folder = true)

        // Direct extension -> ConsoleSystem -> default target directory checks
        val expectedMappings = listOf(
            Triple("z64", ConsoleSystem.N64, listOf("not64", "roms")),
            Triple("n64", ConsoleSystem.N64, listOf("not64", "roms")),
            Triple("v64", ConsoleSystem.N64, listOf("not64", "roms")),
            Triple("sfc", ConsoleSystem.SNES, listOf("snes9xgx", "roms")),
            Triple("smc", ConsoleSystem.SNES, listOf("snes9xgx", "roms")),
            Triple("nes", ConsoleSystem.NES, listOf("fceugx", "roms")),
            Triple("fds", ConsoleSystem.NES, listOf("fceugx", "roms")),
            Triple("gba", ConsoleSystem.GBA_GB, listOf("vbagx", "roms")),
            Triple("gb", ConsoleSystem.GBA_GB, listOf("vbagx", "roms")),
            Triple("gbc", ConsoleSystem.GBA_GB, listOf("vbagx", "roms")),
            Triple("md", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("gen", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("smd", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("sms", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("gg", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("sg", ConsoleSystem.SEGA, listOf("genplus", "roms")),
            Triple("pbp", ConsoleSystem.PS1, listOf("wiisx", "isos")),
            Triple("img", ConsoleSystem.PS1, listOf("wiisx", "isos")),
            Triple("pce", ConsoleSystem.PCE, listOf("roms", "pce")),
            Triple("a26", ConsoleSystem.ATARI, listOf("roms", "atari")),
            Triple("a78", ConsoleSystem.ATARI, listOf("roms", "atari")),
            Triple("atr", ConsoleSystem.ATARI, listOf("roms", "atari")),
            Triple("xex", ConsoleSystem.ATARI, listOf("roms", "atari"))
        )

        for ((ext, expectedSys, expectedPath) in expectedMappings) {
            val detected = com.example.tools.EmulatorRomSupport.systemForDirectExtension(ext)
            assertEquals("Extension .$ext mismatch", expectedSys, detected)
            assertTrue("Expected $expectedSys to be retro emulator", expectedSys.isRetroEmulator)
            assertEquals(
                expectedPath,
                com.example.tools.EmulatorRomSupport.defaultTargetSegments(expectedSys, defaultSettings)
            )
        }

        // N64 toggle to Wii64
        assertEquals(
            listOf("wii64", "roms"),
            com.example.tools.EmulatorRomSupport.defaultTargetSegments(ConsoleSystem.N64, wii64Settings)
        )
        // Arcade target path
        assertEquals(
            listOf("roms", "arcade"),
            com.example.tools.EmulatorRomSupport.defaultTargetSegments(ConsoleSystem.ARCADE, defaultSettings)
        )

        // No double-nesting if target drive is already /not64/roms or /roms
        assertEquals(
            emptyList<String>(),
            com.example.tools.EmulatorRomSupport.resolveTargetSubdir(
                ConsoleSystem.N64, defaultSettings, "primary:not64/roms", "roms"
            )
        )
        assertEquals(
            listOf("pce"),
            com.example.tools.EmulatorRomSupport.resolveTargetSubdir(
                ConsoleSystem.PCE, defaultSettings, "primary:roms", "roms"
            )
        )
    }

    @Test
    fun emulatorRomSupport_zipClassificationCueParsingAndSegaVsPs1Disambiguation() {
        // 1. Console ROM ZIP -> auto-extract true
        val n64Zip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            listOf("Super Mario 64 (USA).z64", "readme.txt"),
            relativeFolder = "/Downloads"
        )
        assertTrue(n64Zip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.N64, n64Zip.system)
        assertTrue(n64Zip.defaultExtractZip)

        val snesZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            listOf("Chrono Trigger.sfc"),
            relativeFolder = "/Downloads"
        )
        assertTrue(snesZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.SNES, snesZip.system)
        assertTrue(snesZip.defaultExtractZip)

        // 2. Arcade / Neo Geo ROMset ZIP -> ARCADE, defaultExtractZip == false (keep zipped!)
        val neoGeoZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            listOf("201-p1.p1", "201-c1.c1", "201-c2.c2", "201-s1.s1", "201-v1.v1", "201-m1.m1"),
            relativeFolder = "/Downloads"
        )
        assertTrue(neoGeoZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.ARCADE, neoGeoZip.system)
        assertFalse(neoGeoZip.defaultExtractZip)

        // 3. Wii Homebrew ZIP (boot.dol / meta.xml) MUST be rejected as ROM archive
        val homebrewZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            listOf("apps/usbloader_gx/boot.dol", "apps/usbloader_gx/meta.xml", "apps/usbloader_gx/icon.png"),
            relativeFolder = "/Downloads"
        )
        assertFalse(homebrewZip.isSupportedRomArchive)

        // 4. CUE sheet file parsing
        val cueText = """
            FILE "Sonic CD (USA) (Track 01).bin" BINARY
              TRACK 01 MODE1/2352
                INDEX 01 00:00:00
            FILE "Sonic CD (USA) (Track 02).bin" BINARY
              TRACK 02 AUDIO
                INDEX 01 00:00:00
        """.trimIndent()
        assertEquals(
            listOf("Sonic CD (USA) (Track 01).bin", "Sonic CD (USA) (Track 02).bin"),
            com.example.tools.EmulatorRomSupport.parseCueReferencedFiles(cueText)
        )

        // 5. Sega CD vs PS1 CUE/BIN binary header disambiguation
        val segaCdHeader = ByteArray(256).also {
            "SEGADISCSYSTEM  ".toByteArray(Charsets.US_ASCII).copyInto(it, 0x10)
        }
        assertEquals(
            ConsoleSystem.SEGA,
            com.example.tools.EmulatorRomSupport.detectCueBinSystem(segaCdHeader, "game.cue", "/Downloads")
        )

        val ps1Header = ByteArray(0x9400).also {
            "CD001".toByteArray(Charsets.US_ASCII).copyInto(it, 0x9319)
            "PLAYSTATION                     ".toByteArray(Charsets.US_ASCII).copyInto(it, 0x9320)
        }
        assertEquals(
            ConsoleSystem.PS1,
            com.example.tools.EmulatorRomSupport.detectCueBinSystem(ps1Header, "game.cue", "/Downloads")
        )
        assertTrue(
            com.example.tools.EmulatorRomSupport.detectPs1IsoHeader(ps1Header, "CrashBandicoot.iso", "/Downloads")
        )

        // 6. Path Checker validates retro emulator ROMs against their configured folder (read-only)
        val retroRomBackup = GameBackup(
            id = "snes_1",
            gameId = "SNS1A2",
            internalTitle = "",
            displayTitle = "Super Metroid",
            makerCode = "",
            region = DiscRegion.FREE,
            system = ConsoleSystem.SNES,
            discNumber = 0,
            discVersion = 0,
            format = DiscFormat.ROM,
            totalSizeBytes = 3_145_728L,
            virtualDiscSizeBytes = 3_145_728L,
            isDualLayer = false,
            parts = listOf(DiscPart("content://snes", "Super Metroid.sfc", 3_145_728L, 0)),
            primaryUriString = "content://snes",
            parentFolderUriString = "content://dir",
            rootMountUriString = "content://usb",
            relativeFolderLabel = "/snes9xgx/roms"
        )
        val pathCheckReport = SelectionTransferToolkit.checkBackupsMq1Paths(listOf(retroRomBackup), "USB")
        assertEquals(1, pathCheckReport.totalChecked)
        assertEquals(1, pathCheckReport.validCount)
        assertEquals(0, pathCheckReport.invalidCount)
    }

    @Test
    fun settingsRepository_serializesAndParsesEnabledSystemsOverridesAndCustomEmulators() {
        // 1. Enabled systems round-trip (non-empty, explicit empty sentinel, and blank default)
        val selected = setOf(
            ConsoleSystem.WII.name,
            ConsoleSystem.GAMECUBE.name,
            ConsoleSystem.SNES.name,
            ConsoleSystem.PS1.name
        )
        val encodedSelected = com.example.repository.SettingsRepository.serializeEnabledSystems(selected)
        assertEquals(selected, com.example.repository.SettingsRepository.parseEnabledSystems(encodedSelected))

        val encodedEmpty = com.example.repository.SettingsRepository.serializeEnabledSystems(emptySet())
        assertTrue(com.example.repository.SettingsRepository.parseEnabledSystems(encodedEmpty).isEmpty())
        assertEquals(
            com.example.model.EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS,
            com.example.repository.SettingsRepository.parseEnabledSystems("")
        )

        // 2. Per-emulator overrides round-trip
        val overrides = mapOf(
            ConsoleSystem.N64.name to com.example.model.EmulatorOverride(
                targetPath = "/wii64/roms/",
                autoExtractZip = false
            ),
            ConsoleSystem.ARCADE.name to com.example.model.EmulatorOverride(
                targetPath = "/roms/fbneo/",
                autoExtractZip = true
            )
        )
        val encodedOverrides = com.example.repository.SettingsRepository.serializeEmulatorOverrides(overrides)
        val parsedOverrides = com.example.repository.SettingsRepository.parseEmulatorOverrides(encodedOverrides)
        assertEquals(overrides, parsedOverrides)

        // 3. Custom emulators round-trip
        val customList = listOf(
            com.example.model.CustomEmulatorConfig(
                id = "custom_ws",
                name = "WonderSwan",
                extensions = listOf("ws", "wsc"),
                targetPath = "/roms/wonderswan/",
                autoExtractZip = true,
                enabled = true
            ),
            com.example.model.CustomEmulatorConfig(
                id = "custom_ngp",
                name = "Neo Geo Pocket",
                extensions = listOf("ngc", "ngp"),
                targetPath = "/roms/ngp/",
                autoExtractZip = false,
                enabled = false
            )
        )
        val encodedCustom = com.example.repository.SettingsRepository.serializeCustomEmulators(customList)
        val parsedCustom = com.example.repository.SettingsRepository.parseCustomEmulators(encodedCustom)
        assertEquals(customList, parsedCustom)
    }

    @Test
    fun appSettings_dynamicLibraryFiltersOnlyExposeEnabledSystemsAndCustomEmulators() {
        val customEnabled = com.example.model.CustomEmulatorConfig(
            id = "custom_ws",
            name = "WonderSwan",
            extensions = listOf("ws", "wsc"),
            targetPath = "/roms/wonderswan/",
            autoExtractZip = true,
            enabled = true
        )
        val customDisabled = com.example.model.CustomEmulatorConfig(
            id = "custom_vb",
            name = "Virtual Boy",
            extensions = listOf("vb"),
            targetPath = "/roms/vb/",
            autoExtractZip = true,
            enabled = false
        )
        val settings = com.example.model.AppSettings(
            enabledSystems = setOf(ConsoleSystem.WII.name, ConsoleSystem.N64.name),
            customEmulators = listOf(customEnabled, customDisabled)
        )

        val filters = settings.buildVisibleLibraryFilters()
        val keys = filters.map { it.key }
        assertTrue(keys.contains(com.example.model.LibraryFilterOption.KEY_ALL))
        assertTrue(keys.contains(ConsoleSystem.WII.name))
        assertTrue(keys.contains(ConsoleSystem.N64.name))
        assertFalse(keys.contains(ConsoleSystem.GAMECUBE.name))
        assertFalse(keys.contains(ConsoleSystem.SNES.name))
        assertTrue(keys.contains(com.example.model.LibraryFilterOption.customKey("custom_ws")))
        assertFalse(keys.contains(com.example.model.LibraryFilterOption.customKey("custom_vb")))
        assertTrue(keys.contains(com.example.model.LibraryFilterOption.KEY_SPLIT_ONLY))
        assertTrue(keys.contains(com.example.model.LibraryFilterOption.KEY_ISSUES_ONLY))
    }

    @Test
    fun emulatorRomSupport_customOverridesAndCustomEmulators_routingZipAndPathChecker() {
        val wonderSwan = com.example.model.CustomEmulatorConfig(
            id = "custom_ws",
            name = "WonderSwan",
            extensions = listOf("ws", "wsc"),
            targetPath = "/roms/wonderswan/",
            autoExtractZip = true,
            enabled = true
        )
        val settings = com.example.model.AppSettings(
            enabledSystems = setOf(
                ConsoleSystem.WII.name,
                ConsoleSystem.GAMECUBE.name,
                ConsoleSystem.N64.name,
                ConsoleSystem.ARCADE.name
            ),
            emulatorOverrides = mapOf(
                ConsoleSystem.N64.name to com.example.model.EmulatorOverride(
                    targetPath = "/custom_n64/roms/",
                    autoExtractZip = false
                )
            ),
            customEmulators = listOf(wonderSwan)
        )

        // Built-in override path and per-emulator auto-unzip
        assertEquals(
            listOf("custom_n64", "roms"),
            com.example.tools.EmulatorRomSupport.defaultTargetSegments(ConsoleSystem.N64, settings)
        )
        assertEquals(
            "/custom_n64/roms/",
            com.example.tools.EmulatorRomSupport.effectiveTargetPathDisplay(ConsoleSystem.N64, settings)
        )
        assertFalse(com.example.tools.EmulatorRomSupport.effectiveAutoExtractZip(ConsoleSystem.N64, settings))
        assertFalse(com.example.tools.EmulatorRomSupport.effectiveAutoExtractZip(ConsoleSystem.ARCADE, settings))

        // Custom emulator extension & ZIP classification
        assertEquals(
            wonderSwan,
            com.example.tools.EmulatorRomSupport.findCustomEmulatorForExtension("wsc", listOf(wonderSwan))
        )
        val wsZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            entryNames = listOf("Gunpey (Japan).ws", "readme.txt"),
            relativeFolder = "/Downloads",
            customEmulators = listOf(wonderSwan)
        )
        assertTrue(wsZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.CUSTOM_EMU, wsZip.system)
        assertEquals("custom_ws", wsZip.customEmulatorId)
        assertEquals("WonderSwan", wsZip.customEmulatorName)
        assertTrue(wsZip.defaultExtractZip)

        // Custom emulator target subdir resolution (avoiding double-nesting)
        assertEquals(
            listOf("roms", "wonderswan"),
            com.example.tools.EmulatorRomSupport.resolveTargetSubdir(
                system = ConsoleSystem.CUSTOM_EMU,
                settings = settings,
                treeDocId = "1A2B-3C4D:",
                targetRootName = "USB",
                customEmulatorId = "custom_ws"
            )
        )
        assertEquals(
            listOf("wonderswan"),
            com.example.tools.EmulatorRomSupport.resolveTargetSubdir(
                system = ConsoleSystem.CUSTOM_EMU,
                settings = settings,
                treeDocId = "1A2B-3C4D:roms",
                targetRootName = "roms",
                customEmulatorId = "custom_ws"
            )
        )

        // Read-only Path Checker across Wii, GameCube, overridden N64, Arcade ZIP, and Custom Emulator
        fun makeBackup(
            id: String,
            gameId: String,
            title: String,
            system: ConsoleSystem,
            format: DiscFormat,
            fileName: String,
            relFolder: String,
            customId: String? = null,
            customName: String? = null
        ) = GameBackup(
            id = id,
            gameId = gameId,
            internalTitle = title,
            displayTitle = title,
            makerCode = "01",
            region = DiscRegion.USA,
            system = system,
            discNumber = 0,
            discVersion = 0,
            format = format,
            totalSizeBytes = 1024L,
            virtualDiscSizeBytes = 1024L,
            isDualLayer = false,
            parts = listOf(DiscPart("content://$id", fileName, 1024L, 0)),
            primaryUriString = "content://$id",
            parentFolderUriString = "content://parent/$id",
            rootMountUriString = "content://usb",
            relativeFolderLabel = relFolder,
            customEmulatorId = customId,
            customEmulatorName = customName
        )

        val validWii = makeBackup(
            "w1", "RMCE01", "Mario Kart Wii", ConsoleSystem.WII, DiscFormat.WBFS,
            "RMCE01.wbfs", "/wbfs/Mario Kart Wii [RMCE01]"
        )
        val validGc = makeBackup(
            "gc1", "GMSE01", "Super Mario Sunshine", ConsoleSystem.GAMECUBE, DiscFormat.ISO,
            "game.iso", "/games/Super Mario Sunshine [GMSE01]"
        )
        val validN64Overridden = makeBackup(
            "n64_ok", "N64AAA", "Super Mario 64", ConsoleSystem.N64, DiscFormat.ROM,
            "Super Mario 64.z64", "/custom_n64/roms"
        )
        val wrongN64Folder = makeBackup(
            "n64_bad", "N64BBB", "Zelda OOT", ConsoleSystem.N64, DiscFormat.ROM,
            "Zelda (1).z64", "/not64/roms"
        )
        val validArcadeZip = makeBackup(
            "arc_ok", "ARC123", "Metal Slug", ConsoleSystem.ARCADE, DiscFormat.ZIP_ROM,
            "mslug.zip", "/roms/arcade"
        )
        val unextractedWsZip = makeBackup(
            "ws_zip", "CS1234", "Gunpey", ConsoleSystem.CUSTOM_EMU, DiscFormat.ZIP_ROM,
            "Gunpey.zip", "/roms/wonderswan",
            customId = "custom_ws", customName = "WonderSwan"
        )
        val validWsRom = makeBackup(
            "ws_ok", "CS5678", "Final Fantasy", ConsoleSystem.CUSTOM_EMU, DiscFormat.ROM,
            "Final Fantasy.wsc", "/roms/wonderswan",
            customId = "custom_ws", customName = "WonderSwan"
        )

        // Verify shouldExtractZip honours per-emulator override & custom emulator settings
        assertFalse(com.example.tools.EmulatorRomSupport.shouldExtractZip(validArcadeZip, settings))
        assertTrue(com.example.tools.EmulatorRomSupport.shouldExtractZip(unextractedWsZip, settings))

        val report = SelectionTransferToolkit.checkBackupsMq1Paths(
            backups = listOf(validWii, validGc, validN64Overridden, wrongN64Folder, validArcadeZip, unextractedWsZip, validWsRom),
            targetLabel = "USB",
            settings = settings
        )
        assertEquals(7, report.totalChecked)
        assertEquals(5, report.validCount)
        assertEquals(2, report.invalidCount)
        val issueGameIds = report.issues.map { it.gameId }.toSet()
        assertEquals(setOf("N64BBB", "CS1234"), issueGameIds)
        val wsIssue = report.issues.first { it.gameId == "CS1234" }
        assertEquals("WonderSwan", wsIssue.systemLabel)
        assertTrue(wsIssue.reason.contains("ZIP"))
    }

    @Test
    fun emulatorRomSupport_n64ByteOrderConversionAndGzArchiveInspection() {
        // Canonical Big-Endian .z64 magic: 80 37 12 40 + 4-byte payload 01 02 03 04
        val z64Expected = byteArrayOf(
            0x80.toByte(), 0x37, 0x12, 0x40,
            0x01, 0x02, 0x03, 0x04
        )
        // Byte-swapped .v64: 37 80 40 12 + 02 01 04 03
        val v64Bytes = byteArrayOf(
            0x37, 0x80.toByte(), 0x40, 0x12,
            0x02, 0x01, 0x04, 0x03
        )
        // Little-endian .n64: 40 12 37 80 + 04 03 02 01
        val n64Bytes = byteArrayOf(
            0x40, 0x12, 0x37, 0x80.toByte(),
            0x04, 0x03, 0x02, 0x01
        )

        assertEquals(
            com.example.tools.N64ByteOrder.BIG_ENDIAN_Z64,
            com.example.tools.EmulatorRomSupport.detectN64ByteOrder(z64Expected, z64Expected.size)
        )
        assertEquals(
            com.example.tools.N64ByteOrder.BYTE_SWAPPED_V64,
            com.example.tools.EmulatorRomSupport.detectN64ByteOrder(v64Bytes, v64Bytes.size)
        )
        assertEquals(
            com.example.tools.N64ByteOrder.LITTLE_ENDIAN_N64,
            com.example.tools.EmulatorRomSupport.detectN64ByteOrder(n64Bytes, n64Bytes.size)
        )

        val convertedV64 = v64Bytes.copyOf()
        com.example.tools.EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(
            convertedV64,
            convertedV64.size,
            com.example.tools.N64ByteOrder.BYTE_SWAPPED_V64
        )
        assertArrayEquals(z64Expected, convertedV64)

        val convertedN64 = n64Bytes.copyOf()
        com.example.tools.EmulatorRomSupport.convertN64ChunkToBigEndianInPlace(
            convertedN64,
            convertedN64.size,
            com.example.tools.N64ByteOrder.LITTLE_ENDIAN_N64
        )
        assertArrayEquals(z64Expected, convertedN64)

        assertEquals("Super Mario 64.z64", com.example.tools.EmulatorRomSupport.resolveN64TargetFileName("Super Mario 64.v64", true))
        assertEquals("Zelda OOT.z64", com.example.tools.EmulatorRomSupport.resolveN64TargetFileName("Zelda OOT.n64", true))
        assertEquals("Super Mario 64.v64", com.example.tools.EmulatorRomSupport.resolveN64TargetFileName("Super Mario 64.v64", false))

        // .gz archive inspection for N64 and SNES
        val n64Gz = com.example.tools.EmulatorRomSupport.inspectGzForRetroRom("Super Mario 64.v64.gz", "/Downloads")
        assertTrue(n64Gz.isSupportedRomArchive)
        assertEquals(ConsoleSystem.N64, n64Gz.system)
        assertEquals("Super Mario 64.v64", n64Gz.primaryEntryName)
        assertTrue(n64Gz.defaultExtractZip)

        val snesGz = com.example.tools.EmulatorRomSupport.inspectGzForRetroRom("Chrono Trigger.sfc.gz", "/Downloads")
        assertTrue(snesGz.isSupportedRomArchive)
        assertEquals(ConsoleSystem.SNES, snesGz.system)
        assertEquals("Chrono Trigger.sfc", snesGz.primaryEntryName)
        assertEquals(DiscFormat.ZIP_ROM, DiscFormat.fromExtension("gz"))
        assertEquals(DiscFormat.ZIP_ROM, DiscFormat.fromExtension("7z"))
    }

    @Test
    fun autoConvertSwitchAndOnlyWiiMode_previewSummaryAndFilters() {
        val wiiIso = GameBackup(
            id = "w1",
            gameId = "RMCE01",
            internalTitle = "Mario Kart Wii",
            displayTitle = "Mario Kart Wii",
            makerCode = "01",
            region = DiscRegion.USA,
            system = ConsoleSystem.WII,
            discNumber = 0,
            discVersion = 0,
            format = DiscFormat.ISO,
            totalSizeBytes = 4_699_979_776L,
            virtualDiscSizeBytes = 4_699_979_776L,
            isDualLayer = false,
            parts = listOf(DiscPart("content://w1", "MarioKartWii.iso", 4_699_979_776L, 0)),
            primaryUriString = "content://w1",
            parentFolderUriString = "content://p",
            rootMountUriString = "content://r",
            relativeFolderLabel = "/Downloads"
        )
        val gcIso = wiiIso.copy(
            id = "gc1",
            gameId = "GMSE01",
            internalTitle = "Super Mario Sunshine",
            displayTitle = "Super Mario Sunshine",
            system = ConsoleSystem.GAMECUBE,
            parts = listOf(DiscPart("content://gc1", "Sunshine.gcm", 1_459_978_240L, 0)),
            format = DiscFormat.GCM
        )
        val n64V64 = wiiIso.copy(
            id = "n64_1",
            gameId = "N64SM6",
            internalTitle = "Super Mario 64",
            displayTitle = "Super Mario 64",
            system = ConsoleSystem.N64,
            format = DiscFormat.ROM,
            parts = listOf(DiscPart("content://n64", "Super Mario 64.v64", 8_388_608L, 0))
        )

        val settingsOn = com.example.model.AppSettings(autoConvertAndFormat = true)
        val settingsOff = com.example.model.AppSettings(autoConvertAndFormat = false)

        // Auto-Convert ON: Wii -> /wbfs/, GC -> /games/.../game.iso, N64 .v64 -> .z64
        assertEquals(
            "USB/wbfs/Mario Kart Wii [RMCE01]/RMCE01.wbfs",
            SelectionTransferToolkit.buildMq1TargetPathPreview(wiiIso, "USB", true, settings = settingsOn, autoConvertAndFormat = true)
        )
        assertEquals(
            "USB/games/Super Mario Sunshine [GMSE01]/game.iso",
            SelectionTransferToolkit.buildMq1TargetPathPreview(gcIso, "USB", true, settings = settingsOn, autoConvertAndFormat = true)
        )
        assertEquals(
            "USB/not64/roms/Super Mario 64.z64",
            SelectionTransferToolkit.buildMq1TargetPathPreview(n64V64, "USB", true, settings = settingsOn, autoConvertAndFormat = true)
        )
        assertTrue(SelectionTransferToolkit.summarizeStandardDefaults(settingsOn).contains("Auto: AN"))

        // Auto-Convert OFF: 1:1 unmodified copy directly to target root
        assertEquals(
            "USB/MarioKartWii.iso (1:1 unverändert)",
            SelectionTransferToolkit.buildMq1TargetPathPreview(wiiIso, "USB", true, settings = settingsOff, autoConvertAndFormat = false)
        )
        assertEquals(
            "USB/Sunshine.gcm (1:1 unverändert)",
            SelectionTransferToolkit.buildMq1TargetPathPreview(gcIso, "USB", true, settings = settingsOff, autoConvertAndFormat = false)
        )
        assertEquals(
            "USB/Super Mario 64.v64 (1:1 unverändert)",
            SelectionTransferToolkit.buildMq1TargetPathPreview(n64V64, "USB", true, settings = settingsOff, autoConvertAndFormat = false)
        )
        assertTrue(SelectionTransferToolkit.summarizeStandardDefaults(settingsOff).contains("1:1 unverändert"))

        // "Nur Wii" mode: only Wii + Alle + Split Sets + Warnungen remain visible in library filters
        val onlyWiiSettings = com.example.model.AppSettings(
            enabledSystems = setOf(ConsoleSystem.WII.name),
            customEmulators = listOf(
                com.example.model.CustomEmulatorConfig(
                    id = "custom_ws",
                    name = "WonderSwan",
                    extensions = listOf("ws"),
                    targetPath = "/roms/ws/",
                    autoExtractZip = true,
                    enabled = false
                )
            )
        )
        val filterKeys = onlyWiiSettings.buildVisibleLibraryFilters().map { it.key }
        assertEquals(
            listOf(
                com.example.model.LibraryFilterOption.KEY_ALL,
                ConsoleSystem.WII.name,
                com.example.model.LibraryFilterOption.KEY_SPLIT_ONLY,
                com.example.model.LibraryFilterOption.KEY_ISSUES_ONLY
            ),
            filterKeys
        )
    }

    @Test
    fun extendedFormatsAndLanguage_resolveAccurately() {
        assertEquals(DiscFormat.CHD, DiscFormat.fromExtension("chd"))
        assertEquals(DiscFormat.WAD, DiscFormat.fromExtension("wad"))
        assertEquals(DiscFormat.HOMEBREW, DiscFormat.fromExtension("dol"))
        assertEquals(DiscFormat.HOMEBREW, DiscFormat.fromExtension("elf"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("ws"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("wsc"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("ngp"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("ngc"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("col"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("dsk"))
        assertEquals(DiscFormat.ROM, DiscFormat.fromExtension("tap"))

        assertEquals(ConsoleSystem.WONDERSWAN, com.example.tools.EmulatorRomSupport.systemForDirectExtension("wsc"))
        assertEquals(ConsoleSystem.NEOGEOPOCKET, com.example.tools.EmulatorRomSupport.systemForDirectExtension("ngc"))
        assertEquals(ConsoleSystem.COLECO, com.example.tools.EmulatorRomSupport.systemForDirectExtension("col"))
        assertEquals(ConsoleSystem.C64, com.example.tools.EmulatorRomSupport.systemForDirectExtension("tap"))
        assertEquals(ConsoleSystem.WAD, com.example.tools.EmulatorRomSupport.systemForDirectExtension("wad"))
        assertEquals(ConsoleSystem.HOMEBREW, com.example.tools.EmulatorRomSupport.systemForDirectExtension("dol"))

        assertEquals(listOf("wad"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.WAD))
        assertEquals(listOf("apps"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.HOMEBREW))
        assertEquals(listOf("roms", "wonderswan"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.WONDERSWAN))
        assertEquals(listOf("roms", "ngp"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.NEOGEOPOCKET))
        assertEquals(listOf("roms", "coleco"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.COLECO))
        assertEquals(listOf("roms", "c64"), com.example.tools.EmulatorRomSupport.builtInDefaultSegments(ConsoleSystem.C64))

        val chdZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            listOf("Sonic CD (USA).chd"),
            "genplus/roms"
        )
        assertTrue(chdZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.SEGA, chdZip.system)

        assertEquals(com.example.model.AppLanguage.DE, com.example.model.AppLanguage.fromCode("de"))
        assertEquals(com.example.model.AppLanguage.ES, com.example.model.AppLanguage.fromCode("es"))
        assertEquals(com.example.model.AppLanguage.FR, com.example.model.AppLanguage.fromCode("fr"))
        assertEquals(com.example.model.AppLanguage.IT, com.example.model.AppLanguage.fromCode("it"))
        assertEquals(com.example.model.AppLanguage.PT, com.example.model.AppLanguage.fromCode("pt"))
        assertEquals(com.example.model.AppLanguage.EN, com.example.model.AppLanguage.fromCode("en"))
        assertEquals(com.example.model.AppLanguage.SYSTEM, com.example.model.AppLanguage.fromCode("unknown"))
    }

    @Test
    fun demoLibraryFixtures_containsAllRequestedFormats() {
        val demos = com.example.model.DemoLibraryFixtures.buildDemoBackups()
        assertEquals(19, demos.size)
        assertTrue(demos.all { com.example.model.DemoLibraryFixtures.isDemoBackup(it) })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.WBFS && !it.isSplit })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.WBFS && it.isSplit && it.parts.size == 2 })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.RVZ })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.WIA })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.CISO })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.NKIT })
        assertTrue(demos.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.GCZ })
        assertTrue(demos.any { it.system == ConsoleSystem.GAMECUBE && it.format == DiscFormat.ISO })
        assertTrue(demos.any { it.system == ConsoleSystem.GAMECUBE && it.format == DiscFormat.GCM })
        assertTrue(demos.any { it.system == ConsoleSystem.GAMECUBE && it.format == DiscFormat.RVZ })
        assertTrue(demos.any { it.system == ConsoleSystem.WAD && it.format == DiscFormat.WAD })
        assertTrue(demos.any { it.system == ConsoleSystem.HOMEBREW && it.format == DiscFormat.HOMEBREW })
        assertTrue(demos.any { it.system == ConsoleSystem.N64 && it.primaryFileName.endsWith(".z64") })
        assertTrue(demos.any { it.system == ConsoleSystem.SNES && it.primaryFileName.endsWith(".sfc") })
        assertTrue(demos.any { it.system == ConsoleSystem.NES && it.primaryFileName.endsWith(".nes") })
        assertTrue(demos.any { it.system == ConsoleSystem.GBA_GB && it.primaryFileName.endsWith(".gba") })
        assertTrue(demos.any { it.system == ConsoleSystem.SEGA && it.primaryFileName.endsWith(".md") })
        assertTrue(demos.any { it.system == ConsoleSystem.PS1 && it.format == DiscFormat.CHD })
        assertTrue(demos.any { it.format == DiscFormat.ZIP_ROM && it.primaryFileName.endsWith(".zip") })
    }

    @Test
    fun demoLibraryFixtures_resolvesPlannedActionsAndTargetPaths() {
        val settings = com.example.model.AppSettings()
        val demos = com.example.model.DemoLibraryFixtures.buildDemoBackups().associateBy { it.id }

        val wiiRvz = demos.getValue("demo_wii_rvz")
        assertEquals(
            com.example.model.DemoPlannedAction.CONVERT_TO_WBFS,
            com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(wiiRvz, settings)
        )
        assertEquals(
            "/wbfs/Super Mario Galaxy [RMGP01]/RMGP01.wbfs",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(wiiRvz, settings)
        )

        val wiiSplit = demos.getValue("demo_wii_wbfs_split")
        assertEquals(
            com.example.model.DemoPlannedAction.COPY_WBFS_SPLIT,
            com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(wiiSplit, settings)
        )
        assertTrue(com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(wiiSplit, settings).contains(".wbf1"))

        val wiiNkit = demos.getValue("demo_wii_nkit")
        val nkitAction = com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(wiiNkit, settings)
        assertEquals(com.example.model.DemoPlannedAction.WARNING_NKIT, nkitAction)
        assertTrue(nkitAction.isWarning)

        val wiiGcz = demos.getValue("demo_wii_gcz")
        val gczAction = com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(wiiGcz, settings)
        assertEquals(com.example.model.DemoPlannedAction.WARNING_GCZ, gczAction)
        assertTrue(gczAction.isWarning)

        val gcGcm = demos.getValue("demo_gc_gcm")
        assertEquals(
            com.example.model.DemoPlannedAction.CONVERT_TO_GC_ISO,
            com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(gcGcm, settings)
        )
        assertEquals(
            "/games/Super Mario Sunshine [GMSP01]/game.iso",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(gcGcm, settings)
        )

        assertEquals(
            "/wad/USBLoaderGX_UNEO.wad",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(demos.getValue("demo_hbw_wad"), settings)
        )
        assertEquals(
            "/apps/nintendont/boot.dol",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(demos.getValue("demo_hbw_dol"), settings)
        )
        assertEquals(
            "/not64/roms/Super Mario 64.z64",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(demos.getValue("demo_emu_n64"), settings)
        )
        assertEquals(
            "/wiisx/isos/Crash Bandicoot.chd",
            com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(demos.getValue("demo_emu_ps1_chd"), settings)
        )
    }

    @Test
    fun homebrewMultiSource_validatesHttpsUrlsAndCuratedGitHubSpecs() {
        val client = com.example.io.HomebrewMultiSourceClient
        assertTrue(client.isValidHttpsRepoUrl("https://example.org/repo.json"))
        assertFalse(client.isValidHttpsRepoUrl("http://example.org/repo.json"))
        assertFalse(client.isValidHttpsRepoUrl("https://localhost"))
        assertFalse(client.isValidHttpsRepoUrl("https://bad url.org/repo.json"))

        assertEquals("WiiManagerMobile", client.USER_AGENT)
        assertEquals(45L * 60L * 1000L, client.GITHUB_CACHE_TTL_MS)

        val repoPairs = client.CURATED_GITHUB_REPOS.map { "${it.owner}/${it.repo}" }.toSet()
        assertTrue("wiidev/usbloadergx" in repoPairs)
        assertTrue("DacoTaco/priiloader" in repoPairs)
        assertTrue("Extrems/Not64" in repoPairs)
        assertTrue("niuus/Snes9xRX" in repoPairs)
        assertTrue("niuus/FCEUltraRX" in repoPairs)
        assertTrue("wiiflow/WiiFlow_Lite" in repoPairs)
        assertTrue("FIX94/Nintendont" in repoPairs)

        val nintendont = client.CURATED_GITHUB_REPOS.first { it.repo == "Nintendont" }
        assertTrue(nintendont.fallbackDirectDolUrl?.endsWith("loader.dol") == true)
    }

    @Test
    fun homebrewMultiSource_guardsArchiveRootPathAndNormalizesZipEntries() {
        assertEquals("apps/usbloadergx/boot.dol", HomebrewClient.normalizeArchiveRootPath("apps/usbloadergx/boot.dol"))
        assertEquals("apps/not64/meta.xml", HomebrewClient.normalizeArchiveRootPath("\\apps\\not64\\meta.xml"))
        assertNull(HomebrewClient.normalizeArchiveRootPath("  "))
        val threwZipSlip = runCatching {
            HomebrewClient.normalizeArchiveRootPath("apps/../../etc/passwd")
        }.isFailure
        assertTrue(threwZipSlip)
        val threwDot = runCatching {
            HomebrewClient.normalizeArchiveRootPath("apps/./boot.dol")
        }.isFailure
        assertTrue(threwDot)
    }

    @Test
    fun appUpdateChecker_comparesSemVerAndRollingLatestTimestampWithBuffer() {
        val checker = com.example.io.AppUpdateChecker
        assertEquals(
            "https://api.github.com/repos/Demlicc/WiiManager-mobile-/releases/latest",
            checker.releaseApiUrl("Demlicc", "WiiManager-mobile-")
        )
        assertEquals(
            "https://api.github.com/repos/Demlicc/WiiManager-mobile-/releases?per_page=5",
            checker.releasesListApiUrl("Demlicc", "WiiManager-mobile-")
        )
        assertEquals(3_600_000L, checker.AUTO_CHECK_COOLDOWN_MS)
        assertEquals(300_000L, checker.ROLLING_BUILD_BUFFER_MS)
        assertTrue(checker.isSafeHttpsUrl("https://github.com/Demlicc/WiiManager-mobile-/releases/latest"))
        assertFalse(checker.isSafeHttpsUrl("http://github.com/Demlicc/WiiManager-mobile-/releases/latest"))

        assertEquals(listOf(1, 2, 3), checker.parseSemVer("v1.2.3"))
        assertEquals(listOf(2, 0), checker.parseSemVer("2.0-beta"))
        assertNull(checker.parseSemVer("latest"))
        assertTrue(checker.compareSemVer(listOf(1, 2, 0), listOf(1, 1, 9)) > 0)
        assertEquals(0, checker.compareSemVer(listOf(1, 2), listOf(1, 2, 0)))

        val baseMs = checker.parseIso8601ToEpochMs("2026-12-27T12:00:00Z")
        assertTrue(baseMs > 0L)
        val fracMs = checker.parseIso8601ToEpochMs("2026-12-27T12:00:00.500Z")
        assertEquals(baseMs, fracMs)
        val offsetMs = checker.parseIso8601ToEpochMs("2026-12-27T14:00:00+02:00")
        assertEquals(baseMs, offsetMs)

        // SemVer comparison
        assertTrue(checker.isNewerRelease("v1.1.0", baseMs, "1.0", baseMs))
        assertFalse(checker.isNewerRelease("v1.0.0", baseMs + 4L * 60_000L, "1.0", baseMs))
        // Identical SemVer (e.g. v1.0 == 1.0) compares updated_at against build time + 5 min buffer
        assertTrue(checker.isNewerRelease("v1.0.0", baseMs + 6L * 60_000L, "1.0", baseMs))

        // Rolling "latest" tag with 5-minute buffer
        assertFalse(checker.isNewerRelease("latest", baseMs + 4L * 60_000L, "1.0", baseMs))
        assertFalse(checker.isNewerRelease("latest", baseMs + 5L * 60_000L, "1.0", baseMs))
        assertTrue(checker.isNewerRelease("latest", baseMs + 6L * 60_000L, "1.0", baseMs))

        assertEquals("semver:1.2.0", checker.buildUpdateKey("v1.2.0", baseMs))
        assertEquals("semver:1.0.0:${baseMs + 6L * 60_000L}", checker.buildUpdateKey("v1.0.0", baseMs + 6L * 60_000L, "1.0"))
        assertEquals("latest:$baseMs", checker.buildUpdateKey("latest", baseMs))
    }

    @Test
    fun homebrewImageLoader_normalizesUrlsAndBuildsSourceFallbacks() {
        val loader = com.example.io.HomebrewImageLoader
        assertEquals(
            "https://hbb1.oscwii.org/api/v3/contents/my%20app/icon.png",
            loader.normalizeIconUrl("  http://hbb1.oscwii.org/api/v3/contents/my app/icon.png  ")
        )
        assertEquals(
            "https://avatars.githubusercontent.com/u/1234?v=4",
            loader.normalizeIconUrl("https://avatars.githubusercontent.com/u/1234?v=4")
        )
        assertEquals(
            "https://example.org/icon.png",
            loader.normalizeIconUrl("//example.org/icon.png")
        )
        assertNull(loader.normalizeIconUrl("   "))
        assertNull(loader.normalizeIconUrl("null"))
        assertNull(loader.normalizeIconUrl("ftp://example.org/icon.png"))

        assertEquals(
            "https://hbb1.oscwii.org/api/v3/contents/usbloader%20gx/icon.png",
            loader.oscFallbackIconUrl("usbloader gx")
        )
        assertEquals(
            "https://github.com/FIX94.png?size=128",
            loader.githubOwnerAvatarUrl("FIX94")
        )
        assertNull(loader.githubOwnerAvatarUrl("invalid/owner"))
    }

    @Test
    fun wiiloadClient_v05HeaderZlibZipExtractionAndValidation() {
        val client = com.example.io.WiiloadClient

        // 1. Exact 16-byte Big-Endian Wiiload v0.5 header
        val header = client.buildHeader(
            argsLen = 9,
            compressedSize = 0x0001_0203L,
            uncompressedSize = 0x0004_0506L
        )
        assertEquals(16, header.size)
        assertEquals('H'.code.toByte(), header[0])
        assertEquals('A'.code.toByte(), header[1])
        assertEquals('X'.code.toByte(), header[2])
        assertEquals('X'.code.toByte(), header[3])
        assertEquals(0x00.toByte(), header[4])
        assertEquals(0x05.toByte(), header[5])
        assertEquals(9, BinaryUtils.readU16BE(header, 6))
        assertEquals(0x0001_0203L, BinaryUtils.readU32BE(header, 8))
        assertEquals(0x0004_0506L, BinaryUtils.readU32BE(header, 12))

        // 2. .dol payload uses standard Zlib (header 0x78, nowrap=false) and sets uncompressedSize
        val rawDol = ByteArray(2048) { ((it * 13) and 0x0F).toByte() }
        val dolPayload = client.preparePayloadFromBytes("boot.dol", rawDol)
        assertTrue(dolPayload.isCompressed)
        assertEquals("boot.dol\u0000", dolPayload.argsString)
        assertEquals(rawDol.size, dolPayload.uncompressedSize)
        assertEquals(0x78.toByte(), dolPayload.payloadBytes[0])

        val inflater = java.util.zip.Inflater(false)
        val inflated = try {
            inflater.setInput(dolPayload.payloadBytes)
            val baos = java.io.ByteArrayOutputStream(rawDol.size)
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                baos.write(buf, 0, n)
            }
            baos.toByteArray()
        } finally {
            inflater.end()
        }
        assertArrayEquals(rawDol, inflated)

        // 3. .zip payload stays uncompressed with uncompressedSize == 0
        val rawZip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02, 0x03, 0x04)
        val zipPayload = client.preparePayloadFromBytes("homebrew.zip", rawZip)
        assertFalse(zipPayload.isCompressed)
        assertEquals(0, zipPayload.uncompressedSize)
        assertEquals("homebrew.zip\u0000", zipPayload.argsString)
        assertArrayEquals(rawZip, zipPayload.payloadBytes)

        // 4. ZIP executable extraction prefers apps/*/boot.dol and rejects Zip-Slip (../) entries
        val tempZip = java.io.File.createTempFile("wiiload_test_", ".zip")
        try {
            val expectedDol = byteArrayOf(0x00, 0x00, 0x01, 0x00, 0x11, 0x22, 0x33, 0x44)
            java.util.zip.ZipOutputStream(java.io.FileOutputStream(tempZip)).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("../evil.dol"))
                zos.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("extra/other.elf"))
                zos.write(byteArrayOf(0x01, 0x02, 0x03, 0x04))
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("apps/testapp/boot.dol"))
                zos.write(expectedDol)
                zos.closeEntry()
            }
            val extracted = client.extractPreferredExecutableFromZip(tempZip)
            assertEquals("boot.dol", extracted?.first)
            assertArrayEquals(expectedDol, extracted?.second)
        } finally {
            tempZip.delete()
        }

        // 5. Host & port validation edge cases
        assertTrue(client.isValidHostOrIp("192.168.178.42"))
        assertTrue(client.isValidHostOrIp("wii.local"))
        assertFalse(client.isValidHostOrIp(""))
        assertFalse(client.isValidHostOrIp("999.999.999.999"))
        assertFalse(client.isValidHostOrIp("bad host!"))
        assertEquals(4299, client.parsePort(""))
        assertEquals(4299, client.parsePort("4299"))
        assertNull(client.parsePort("0"))
        assertNull(client.parsePort("70000"))
        assertNull(client.parsePort("abc"))
    }

    @Test
    fun homebrewScreen_stripSimpleMarkdownCleansLinksBoldAndHeadings() {
        val raw = "## **Release Notes** — See [Changelog](https://example.com/v2) and `boot.dol` ![badge](https://img.shields.io/test)"
        assertEquals(
            "Release Notes — See Changelog and boot.dol",
            com.example.ui.screens.stripSimpleMarkdown(raw)
        )
        assertEquals(
            "Fixed Wiimote sync",
            com.example.ui.screens.stripSimpleMarkdown("- *Fixed* **Wiimote** sync")
        )
    }

    @Test
    fun multiSystemConverter_zipDiscDetectionAndPs1AutoCue() {
        // 1. GameCube ISO inside ZIP detected via magic 0xC2339F3D at 0x1C
        val gcHeader = ByteArray(64)
        gcHeader[0x1C] = 0xC2.toByte()
        gcHeader[0x1D] = 0x33.toByte()
        gcHeader[0x1E] = 0x9F.toByte()
        gcHeader[0x1F] = 0x3D.toByte()
        val gcZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            entryNames = listOf("Melee.iso"),
            relativeFolder = "/Downloads",
            entryHeaderHints = mapOf("Melee.iso" to gcHeader)
        )
        assertTrue(gcZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.GAMECUBE, gcZip.system)
        assertEquals("ZIP → .iso", gcZip.summaryLabel)

        // 2. Wii ISO inside ZIP detected via magic 0x5D1C9EA3 at 0x18
        val wiiHeader = ByteArray(64)
        wiiHeader[0x18] = 0x5D.toByte()
        wiiHeader[0x19] = 0x1C.toByte()
        wiiHeader[0x1A] = 0x9E.toByte()
        wiiHeader[0x1B] = 0xA3.toByte()
        val wiiZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            entryNames = listOf("MarioKart.iso"),
            relativeFolder = "/Downloads",
            entryHeaderHints = mapOf("MarioKart.iso" to wiiHeader)
        )
        assertTrue(wiiZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.WII, wiiZip.system)

        // 3. Wii WBFS inside ZIP
        val wbfsZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            entryNames = listOf("RMCE01.wbfs"),
            relativeFolder = "/Downloads"
        )
        assertTrue(wbfsZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.WII, wbfsZip.system)
        assertEquals("ZIP → .wbfs", wbfsZip.summaryLabel)

        // 4. Standalone PS1 .bin inside ZIP triggers Auto-CUE hint
        val ps1BinZip = com.example.tools.EmulatorRomSupport.classifyZipEntryNames(
            entryNames = listOf("Crash Bandicoot.bin"),
            relativeFolder = "/Downloads"
        )
        assertTrue(ps1BinZip.isSupportedRomArchive)
        assertEquals(ConsoleSystem.PS1, ps1BinZip.system)
        assertEquals("ZIP → .bin (+ Auto-CUE)", ps1BinZip.summaryLabel)

        // 5. PS1 Auto-CUE sheet content matches exact WiiSXRX / WiiStation spec
        val cue = com.example.tools.EmulatorRomSupport.buildCueSheetContent("Crash Bandicoot.bin")
        assertTrue(cue.contains("FILE \"Crash Bandicoot.bin\" BINARY"))
        assertTrue(cue.contains("TRACK 01 MODE2/2352"))
        assertTrue(cue.contains("INDEX 01 00:00:00"))
    }

    @Test
    fun homebrewAlwaysOnByDefault_andLocalSelfTestsPass() {
        // 1. HOMEBREW is decoupled from normal console selection
        assertFalse(ConsoleSystem.HOMEBREW in ConsoleSystem.BUILT_IN_SELECTABLE)
        val onlyWiiSettings = com.example.model.AppSettings(
            enabledSystems = setOf(ConsoleSystem.WII.name)
        )
        assertTrue(onlyWiiSettings.homebrewFeatureEnabled)
        assertTrue(onlyWiiSettings.isSystemEnabled(ConsoleSystem.HOMEBREW))
        assertFalse(onlyWiiSettings.isSystemEnabled(ConsoleSystem.SNES))

        val disabledHomebrew = onlyWiiSettings.copy(homebrewFeatureEnabled = false)
        assertFalse(disabledHomebrew.isSystemEnabled(ConsoleSystem.HOMEBREW))

        // 2. Real local checks in DeveloperSelfTestRunner pass end-to-end
        val tempDir = java.nio.file.Files.createTempDirectory("wmm_selftest_unit").toFile()
        try {
            val localResults = listOf(
                com.example.tools.DeveloperSelfTestRunner.testWiiAndGcMagicDetection(),
                com.example.tools.DeveloperSelfTestRunner.testLfgPrngDeterminism(),
                com.example.tools.DeveloperSelfTestRunner.testH0H1H2ClusterHashing(),
                com.example.tools.DeveloperSelfTestRunner.testWbfsHeaderAndFat32Split(),
                com.example.tools.DeveloperSelfTestRunner.testN64ByteSwapInCacheDir(tempDir),
                com.example.tools.DeveloperSelfTestRunner.testPs1AutoCueInCacheDir(tempDir),
                com.example.tools.DeveloperSelfTestRunner.testWiiloadPacketRoundTrip(),
                com.example.tools.DeveloperSelfTestRunner.testCacheDirIoThroughput(tempDir)
            )
            localResults.forEach { result ->
                assertEquals(
                    "Self-test failed: ${result.title} -> ${result.detail}",
                    com.example.tools.SelfTestStatus.PASS,
                    result.status
                )
            }
            val report = com.example.tools.DeveloperSelfTestRunner.buildReportText(localResults)
            assertTrue(report.contains("8 PASS"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun universalArchive_filtersJunkSelectsDirectStreamingAndBuildsMultiTrackCue() {
        // 1. Junk filter skips nested macOS metadata, docs, images, and traversal paths
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("__MACOSX/game/._mario.rvz"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("pack/__MACOSX/foo.bin"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("sub/.DS_Store"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("readme.txt"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("info/release.nfo"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("cover/box.png"))
        assertTrue(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("../escape.iso"))
        assertFalse(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("roms/Mario Kart Wii.rvz"))
        assertFalse(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("disc/Track 01.bin"))
        assertFalse(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("disc/Crash.cue"))
        assertFalse(com.example.tools.EmulatorRomSupport.isJunkArchiveEntry("n64/Zelda.v64"))

        // 2. Direct streaming (0 MB temp) only for sequential formats; smart temp for random-access
        assertTrue(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.WII, "wbfs"))
        assertTrue(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.GAMECUBE, "iso"))
        assertTrue(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.GAMECUBE, "gcm"))
        assertTrue(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.N64, "v64"))
        assertTrue(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.PS1, "bin"))
        assertFalse(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.WII, "rvz"))
        assertFalse(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.WII, "wia"))
        assertFalse(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.WII, "iso"))
        assertFalse(com.example.tools.EmulatorRomSupport.canDirectStreamArchiveEntry(ConsoleSystem.GAMECUBE, "rvz"))

        // 3. Multi-track PS1 Auto-CUE emits Track 01 MODE2/2352 and subsequent AUDIO tracks
        val multiCue = com.example.tools.EmulatorRomSupport.buildMultiTrackCueSheetContent(
            listOf("Ridge Racer (Track 1).bin", "Ridge Racer (Track 2).bin", "Ridge Racer (Track 3).bin")
        )
        assertTrue(multiCue.contains("FILE \"Ridge Racer (Track 1).bin\" BINARY"))
        assertTrue(multiCue.contains("TRACK 01 MODE2/2352"))
        assertTrue(multiCue.contains("FILE \"Ridge Racer (Track 2).bin\" BINARY"))
        assertTrue(multiCue.contains("TRACK 02 AUDIO"))
        assertTrue(multiCue.contains("FILE \"Ridge Racer (Track 3).bin\" BINARY"))
        assertTrue(multiCue.contains("TRACK 03 AUDIO"))
    }

    @Test
    fun homebrewSizeResolver_buildsCacheKeysAndParsesHttpHeaders() {
        assertEquals(
            "https://example.org/a.zip|1.2.3",
            com.example.io.HomebrewSizeResolver.buildCacheKey(" https://example.org/a.zip ", " 1.2.3 ")
        )
        assertEquals(557300L, com.example.io.HomebrewSizeResolver.parseContentLengthHeader("557300"))
        assertEquals(0L, com.example.io.HomebrewSizeResolver.parseContentLengthHeader("-1"))
        assertEquals(0L, com.example.io.HomebrewSizeResolver.parseContentLengthHeader(null))
        assertEquals(1048576L, com.example.io.HomebrewSizeResolver.parseContentRangeTotalBytes("bytes 0-0/1048576"))
        assertEquals(2097152L, com.example.io.HomebrewSizeResolver.parseContentRangeTotalBytes("bytes */2097152"))
        assertEquals(0L, com.example.io.HomebrewSizeResolver.parseContentRangeTotalBytes("bytes 0-0/*"))
    }
}





