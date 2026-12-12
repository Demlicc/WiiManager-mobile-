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
import com.example.model.GameBackup
import com.example.model.Qm1Naming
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
    fun qm1NamingAndFat32SplitLimit_matchStandardSpec() {
        assertEquals(
            "The Legend of Zelda [RMCE01]",
            Qm1Naming.formatGameFolderName("The Legend of Zelda: ?", "RMCE01")
        )
        assertEquals(
            "RMCE01",
            Qm1Naming.formatGameFileBaseName("RMCE01", "Mario Kart Wii")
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
            SelectionTransferToolkit.buildQm1TargetPathPreview(sample, "USB", true)
        )
        assertEquals(
            "USB/wbfs/MKW Custom/MKW.wbfs",
            SelectionTransferToolkit.buildQm1TargetPathPreview(sample, "USB", true, "MKW Custom", "MKW")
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
    fun laggedFibonacciGenerator_generatesDeterministicBytes() {
        val lfg1 = com.example.io.LaggedFibonacciGenerator()
        val buf1 = ByteArray(1024)
        lfg1.fillBuffer(buf1, 0, 1024)

        val lfg2 = com.example.io.LaggedFibonacciGenerator()
        val buf2 = ByteArray(1024)
        lfg2.fillBuffer(buf2, 0, 1024)

        assertArrayEquals(buf1, buf2)
        assertFalse(buf1.all { it == 0.toByte() })
    }

    @Test
    fun wiiSectorCrypto_generatesValidHashTreeAndEncrypts() {
        val payload = ByteArray(com.example.io.WiiSectorCrypto.SECTOR_DATA_SIZE)
        for (i in payload.indices) {
            payload[i] = (i % 256).toByte()
        }

        val header = ByteArray(com.example.io.WiiSectorCrypto.SECTOR_HEADER_SIZE)
        com.example.io.WiiSectorCrypto.buildHashHeader(payload, 0, header, 0)

        // Ensure H0 is non-zero
        assertFalse(header.copyOfRange(0, 620).all { it == 0.toByte() })

        // Full sector = header + payload
        val sector = ByteArray(com.example.io.WiiSectorCrypto.SECTOR_TOTAL_SIZE)
        System.arraycopy(header, 0, sector, 0, com.example.io.WiiSectorCrypto.SECTOR_HEADER_SIZE)
        System.arraycopy(payload, 0, sector, com.example.io.WiiSectorCrypto.SECTOR_HEADER_SIZE, com.example.io.WiiSectorCrypto.SECTOR_DATA_SIZE)

        com.example.io.WiiSectorCrypto.encryptSectorInPlace(sector, 0, com.example.io.WiiSectorCrypto.COMMON_KEY_RETAIL)

        // After encryption, bytes should not equal the plain payload
        assertFalse(sector.copyOfRange(0x400, 0x420).contentEquals(payload.copyOfRange(0, 0x20)))
    }

    @Test
    fun rvzDecoder_decompressBlockHandlesPurgeAndNone() {
        val purgeBuf = ByteArray(512) { 0xFF.toByte() }
        com.example.io.RvzDecoder.decompressBlock(
            codec = com.example.io.RvzDecoder.COMPRESSION_PURGE,
            compressedData = ByteArray(0),
            compressedLen = 0,
            outputBuffer = purgeBuf,
            expectedLen = 512
        )
        assertTrue(purgeBuf.all { it == 0.toByte() })

        val rawInput = byteArrayOf(1, 2, 3, 4, 5)
        val rawOutput = ByteArray(5)
        com.example.io.RvzDecoder.decompressBlock(
            codec = com.example.io.RvzDecoder.COMPRESSION_NONE,
            compressedData = rawInput,
            compressedLen = 5,
            outputBuffer = rawOutput,
            expectedLen = 5
        )
        assertArrayEquals(rawInput, rawOutput)
    }
}
