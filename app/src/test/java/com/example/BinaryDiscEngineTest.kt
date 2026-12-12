package com.example

import com.example.io.BinaryUtils
import com.example.io.CoverArtManager
import com.example.io.CoverArtType
import com.example.io.DiscHeaderParser
import com.example.io.HomebrewClient
import com.example.model.ConsoleSystem
import com.example.model.DiscRegion
import com.example.model.Qm1Naming
import com.example.model.SplitPreset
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
}
