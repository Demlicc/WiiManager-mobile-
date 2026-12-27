package com.example.tools

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.io.ThrottledProgressReporter
import com.example.io.TransferProgressListener
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.DiscFormat
import com.example.model.EmulatorPathRules
import com.example.model.GameBackup
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.sevenz.SevenZFile

enum class N64ByteOrder(val label: String) {
    BIG_ENDIAN_Z64("Big-Endian (.z64)"),
    BYTE_SWAPPED_V64("Byte-Swapped (.v64)"),
    LITTLE_ENDIAN_N64("Little-Endian (.n64)"),
    UNKNOWN("Unbekannt")
}

data class EmulatorTargetProfile(
    val system: ConsoleSystem,
    val emulatorName: String,
    val defaultSegments: List<String>,
    val extensions: Set<String>,
    val defaultExtractZip: Boolean
) {
    val displayPath: String get() = "/${defaultSegments.joinToString("/")}/"
}

data class ZipRomInspection(
    val isSupportedRomArchive: Boolean,
    val system: ConsoleSystem,
    val primaryEntryName: String?,
    val primaryEntryExtension: String?,
    val matchingEntryCount: Int,
    val totalUncompressedBytes: Long,
    val defaultExtractZip: Boolean,
    val summaryLabel: String?,
    val customEmulatorId: String? = null,
    val customEmulatorName: String? = null
)

data class RetroTransferResult(
    val writtenFiles: List<String>,
    val totalBytesWritten: Long,
    val wasExtractedFromZip: Boolean,
    val wasN64ConvertedToZ64: Boolean = false
)

/**
 * Central registry and streaming transfer/unzip engine for all supported Wii Emulators:
 * - N64 (Not64 / Wii64): .z64, .n64, .v64 -> /not64/roms/ (or /wii64/roms/)
 * - SNES (Snes9x GX): .sfc, .smc -> /snes9xgx/roms/
 * - NES (FCE Ultra GX): .nes, .fds -> /fceugx/roms/
 * - GBA / GB / GBC (VBA GX / mGBA): .gba, .gb, .gbc -> /vbagx/roms/
 * - Sega (Genesis Plus GX): .md, .gen, .smd, .sms, .gg, .sg, Sega CD .cue/.bin -> /genplus/roms/
 * - PlayStation 1 (WiiSX / WiiSXRX): .bin/.cue, .iso, .img, .pbp -> /wiisx/isos/
 * - PC Engine / TG-16 (WiiEngine): .pce -> /roms/pce/
 * - Atari (Wii2600 / Wii7800 / WiiXL): .a26, .a78, .atr, .xex -> /roms/atari/
 * - Arcade / Neo Geo (RetroArch Wii / FBA): .zip -> /roms/arcade/
 */
object EmulatorRomSupport {

    val N64_EXTENSIONS = setOf("z64", "n64", "v64")
    val SNES_EXTENSIONS = setOf("sfc", "smc")
    val NES_EXTENSIONS = setOf("nes", "fds")
    val GBA_GB_EXTENSIONS = setOf("gba", "gb", "gbc")
    val SEGA_ROM_EXTENSIONS = setOf("md", "gen", "smd", "sms", "gg", "sg")
    val PS1_DIRECT_EXTENSIONS = setOf("pbp", "img")
    val DISC_SHEET_EXTENSIONS = setOf("cue", "bin")
    val PCE_EXTENSIONS = setOf("pce")
    val ATARI_EXTENSIONS = setOf("a26", "a78", "atr", "xex")
    val CHD_EXTENSIONS = setOf("chd")
    val WONDERSWAN_EXTENSIONS = setOf("ws", "wsc")
    val NGP_EXTENSIONS = setOf("ngp", "ngc")
    val COLECO_EXTENSIONS = setOf("col")
    val C64_EXTENSIONS = setOf("dsk", "tap")
    val WAD_EXTENSIONS = setOf("wad")
    val HOMEBREW_EXTENSIONS = setOf("dol", "elf")

    val ALL_UNAMBIGUOUS_RETRO_EXTENSIONS: Set<String> =
        N64_EXTENSIONS +
            SNES_EXTENSIONS +
            NES_EXTENSIONS +
            GBA_GB_EXTENSIONS +
            SEGA_ROM_EXTENSIONS +
            PS1_DIRECT_EXTENSIONS +
            PCE_EXTENSIONS +
            ATARI_EXTENSIONS +
            WONDERSWAN_EXTENSIONS +
            NGP_EXTENSIONS +
            COLECO_EXTENSIONS +
            C64_EXTENSIONS +
            WAD_EXTENSIONS +
            HOMEBREW_EXTENSIONS

    val ARCHIVE_EXTENSIONS = setOf("zip", "7z", "gz")

    val ALL_SCAN_RETRO_EXTENSIONS: Set<String> =
        ALL_UNAMBIGUOUS_RETRO_EXTENSIONS + DISC_SHEET_EXTENSIONS + CHD_EXTENSIONS + ARCHIVE_EXTENSIONS

    private val ARCADE_INNER_EXTS = setOf(
        "rom", "bin", "prom", "68k", "z80", "prg", "chr", "snd", "pcm", "adpcm",
        "p1", "p2", "c1", "c2", "c3", "c4", "s1", "v1", "v2", "m1", "sp", "pal"
    )
    private val ARCADE_CHIP_EXT_REGEX = Regex("^(?:ic|u|epr|mpr|opr|spr|v|c|p|s|m)?\\d+[a-z]?$", RegexOption.IGNORE_CASE)
    private val CUE_FILE_LINE_REGEX = Regex("""^\s*FILE\s+(?:"([^"]+)"|(\S+))\s+""", RegexOption.IGNORE_CASE)
    private val PS1_SERIAL_REGEX = Regex("""\b(?:SLUS|SLES|SCUS|SCES|SLPS|SLPM|SCPS|SLED|SCED)[-_]?\d{3}\.?\d{2}\b""", RegexOption.IGNORE_CASE)

    val profiles: List<EmulatorTargetProfile> = listOf(
        EmulatorTargetProfile(
            system = ConsoleSystem.N64,
            emulatorName = "Not64 / Wii64",
            defaultSegments = listOf("not64", "roms"),
            extensions = N64_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.SNES,
            emulatorName = "Snes9x GX",
            defaultSegments = listOf("snes9xgx", "roms"),
            extensions = SNES_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.NES,
            emulatorName = "FCE Ultra GX",
            defaultSegments = listOf("fceugx", "roms"),
            extensions = NES_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.GBA_GB,
            emulatorName = "VBA GX / mGBA",
            defaultSegments = listOf("vbagx", "roms"),
            extensions = GBA_GB_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.SEGA,
            emulatorName = "Genesis Plus GX",
            defaultSegments = listOf("genplus", "roms"),
            extensions = SEGA_ROM_EXTENSIONS + setOf("cue", "bin", "chd"),
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.PS1,
            emulatorName = "WiiSX / WiiSXRX",
            defaultSegments = listOf("wiisx", "isos"),
            extensions = setOf("bin", "cue", "iso", "img", "pbp", "chd"),
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.PCE,
            emulatorName = "WiiEngine",
            defaultSegments = listOf("roms", "pce"),
            extensions = PCE_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.ATARI,
            emulatorName = "Wii2600 / Wii7800 / WiiXL",
            defaultSegments = listOf("roms", "atari"),
            extensions = ATARI_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.ARCADE,
            emulatorName = "RetroArch Wii / FBA",
            defaultSegments = listOf("roms", "arcade"),
            extensions = setOf("zip"),
            defaultExtractZip = false
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.WONDERSWAN,
            emulatorName = "RetroArch Wii (Beetle WS)",
            defaultSegments = listOf("roms", "wonderswan"),
            extensions = WONDERSWAN_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.NEOGEOPOCKET,
            emulatorName = "RetroArch Wii (Beetle NGP)",
            defaultSegments = listOf("roms", "ngp"),
            extensions = NGP_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.COLECO,
            emulatorName = "WiiColEm",
            defaultSegments = listOf("roms", "coleco"),
            extensions = COLECO_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.C64,
            emulatorName = "Frodo / VICE Wii",
            defaultSegments = listOf("roms", "c64"),
            extensions = C64_EXTENSIONS,
            defaultExtractZip = true
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.WAD,
            emulatorName = "WiiWare / Virtual Console",
            defaultSegments = listOf("wad"),
            extensions = WAD_EXTENSIONS,
            defaultExtractZip = false
        ),
        EmulatorTargetProfile(
            system = ConsoleSystem.HOMEBREW,
            emulatorName = "Homebrew Channel",
            defaultSegments = listOf("apps"),
            extensions = HOMEBREW_EXTENSIONS,
            defaultExtractZip = false
        )
    )

    fun profileFor(system: ConsoleSystem): EmulatorTargetProfile? =
        profiles.firstOrNull { it.system == system }

    fun systemForDirectExtension(ext: String): ConsoleSystem? = when (ext.lowercase()) {
        in N64_EXTENSIONS -> ConsoleSystem.N64
        in SNES_EXTENSIONS -> ConsoleSystem.SNES
        in NES_EXTENSIONS -> ConsoleSystem.NES
        in GBA_GB_EXTENSIONS -> ConsoleSystem.GBA_GB
        in SEGA_ROM_EXTENSIONS -> ConsoleSystem.SEGA
        in PS1_DIRECT_EXTENSIONS -> ConsoleSystem.PS1
        in PCE_EXTENSIONS -> ConsoleSystem.PCE
        in ATARI_EXTENSIONS -> ConsoleSystem.ATARI
        in WONDERSWAN_EXTENSIONS -> ConsoleSystem.WONDERSWAN
        in NGP_EXTENSIONS -> ConsoleSystem.NEOGEOPOCKET
        in COLECO_EXTENSIONS -> ConsoleSystem.COLECO
        in C64_EXTENSIONS -> ConsoleSystem.C64
        in WAD_EXTENSIONS -> ConsoleSystem.WAD
        in HOMEBREW_EXTENSIONS -> ConsoleSystem.HOMEBREW
        else -> null
    }

    fun findCustomEmulatorForExtension(
        ext: String,
        customEmulators: List<CustomEmulatorConfig>
    ): CustomEmulatorConfig? {
        val clean = ext.trim().trimStart('.').lowercase()
        if (clean.isEmpty()) return null
        return customEmulators.firstOrNull { cfg ->
            cfg.enabled && clean in cfg.normalizedExtensions
        }
    }

    fun formatForRetroExtension(ext: String): DiscFormat = when (ext.lowercase()) {
        "zip", "7z", "gz" -> DiscFormat.ZIP_ROM
        "cue", "bin" -> DiscFormat.CUE_BIN
        "pbp" -> DiscFormat.PBP
        "img" -> DiscFormat.IMG
        "chd" -> DiscFormat.CHD
        "wad" -> DiscFormat.WAD
        "dol", "elf" -> DiscFormat.HOMEBREW
        "iso" -> DiscFormat.ISO
        in ALL_UNAMBIGUOUS_RETRO_EXTENSIONS -> DiscFormat.ROM
        else -> DiscFormat.UNKNOWN
    }

    /**
     * Detects the endianness of an N64 ROM from its 4-byte PI_BSD_DOM1 header magic:
     * - .z64 (Big-Endian / native): 80 37 12 40
     * - .v64 (Byte-Swapped):        37 80 40 12
     * - .n64 (Little-Endian):       40 12 37 80
     */
    fun detectN64ByteOrder(header: ByteArray, length: Int = header.size): N64ByteOrder {
        if (length < 4) return N64ByteOrder.UNKNOWN
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        return when {
            b0 == 0x80 && b1 == 0x37 && b2 == 0x12 && b3 == 0x40 -> N64ByteOrder.BIG_ENDIAN_Z64
            b0 == 0x37 && b1 == 0x80 && b2 == 0x40 && b3 == 0x12 -> N64ByteOrder.BYTE_SWAPPED_V64
            b0 == 0x40 && b1 == 0x12 && b2 == 0x37 && b3 == 0x80 -> N64ByteOrder.LITTLE_ENDIAN_N64
            else -> N64ByteOrder.UNKNOWN
        }
    }

    /**
     * Converts an N64 ROM chunk in-place into native Big-Endian (.z64) byte order.
     * Caller should pass 4-byte aligned lengths for streaming chunks.
     */
    fun convertN64ChunkToBigEndianInPlace(buf: ByteArray, length: Int, sourceOrder: N64ByteOrder) {
        when (sourceOrder) {
            N64ByteOrder.BYTE_SWAPPED_V64 -> {
                var i = 0
                while (i + 1 < length) {
                    val tmp = buf[i]
                    buf[i] = buf[i + 1]
                    buf[i + 1] = tmp
                    i += 2
                }
            }
            N64ByteOrder.LITTLE_ENDIAN_N64 -> {
                var i = 0
                while (i + 3 < length) {
                    val b0 = buf[i]
                    val b1 = buf[i + 1]
                    buf[i] = buf[i + 3]
                    buf[i + 1] = buf[i + 2]
                    buf[i + 2] = b1
                    buf[i + 3] = b0
                    i += 4
                }
            }
            N64ByteOrder.BIG_ENDIAN_Z64,
            N64ByteOrder.UNKNOWN -> Unit
        }
    }

    fun isN64ConvertibleExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext == "v64" || ext == "n64"
    }

    fun resolveN64TargetFileName(fileName: String, autoConvertN64ToZ64: Boolean): String {
        if (!autoConvertN64ToZ64) return fileName
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return if (ext == "v64" || ext == "n64") {
            "${fileName.substringBeforeLast('.')}.z64"
        } else {
            fileName
        }
    }

    fun builtInDefaultSegments(system: ConsoleSystem, useWii64Folder: Boolean = false): List<String> = when (system) {
        ConsoleSystem.WII -> listOf("wbfs")
        ConsoleSystem.GAMECUBE -> listOf("games")
        ConsoleSystem.N64 -> if (useWii64Folder) listOf("wii64", "roms") else listOf("not64", "roms")
        ConsoleSystem.SNES -> listOf("snes9xgx", "roms")
        ConsoleSystem.NES -> listOf("fceugx", "roms")
        ConsoleSystem.GBA_GB -> listOf("vbagx", "roms")
        ConsoleSystem.SEGA -> listOf("genplus", "roms")
        ConsoleSystem.PS1 -> listOf("wiisx", "isos")
        ConsoleSystem.PCE -> listOf("roms", "pce")
        ConsoleSystem.ATARI -> listOf("roms", "atari")
        ConsoleSystem.ARCADE -> listOf("roms", "arcade")
        ConsoleSystem.WONDERSWAN -> listOf("roms", "wonderswan")
        ConsoleSystem.NEOGEOPOCKET -> listOf("roms", "ngp")
        ConsoleSystem.COLECO -> listOf("roms", "coleco")
        ConsoleSystem.C64 -> listOf("roms", "c64")
        ConsoleSystem.WAD -> listOf("wad")
        ConsoleSystem.HOMEBREW -> listOf("apps")
        ConsoleSystem.CUSTOM_EMU -> listOf("roms", "custom")
        ConsoleSystem.UNKNOWN -> listOf("wbfs")
    }

    fun defaultTargetSegments(
        system: ConsoleSystem,
        settings: AppSettings,
        customEmulatorId: String? = null
    ): List<String> {
        if (system == ConsoleSystem.CUSTOM_EMU) {
            val custom = settings.findCustomEmulator(customEmulatorId)
            val parsed = custom?.let { EmulatorPathRules.parseTargetPathSegments(it.targetPath) }.orEmpty()
            return parsed.ifEmpty { listOf("roms", "custom") }
        }
        val overridePath = settings.emulatorOverrides[system.name]?.targetPath.orEmpty()
        if (overridePath.isNotBlank()) {
            val parsed = EmulatorPathRules.parseTargetPathSegments(overridePath)
            if (parsed.isNotEmpty()) return parsed
        }
        return builtInDefaultSegments(system, settings.useWii64Folder)
    }

    fun effectiveTargetPathDisplay(
        system: ConsoleSystem,
        settings: AppSettings,
        customEmulatorId: String? = null
    ): String {
        val segs = defaultTargetSegments(system, settings, customEmulatorId)
        return "/${segs.joinToString("/")}/"
    }

    fun effectiveAutoExtractZip(
        system: ConsoleSystem,
        settings: AppSettings,
        customEmulatorId: String? = null
    ): Boolean {
        if (system == ConsoleSystem.CUSTOM_EMU) {
            return settings.findCustomEmulator(customEmulatorId)?.autoExtractZip
                ?: settings.autoExtractRetroZipOnTransfer
        }
        settings.emulatorOverrides[system.name]?.let { return it.autoExtractZip }
        return if (system == ConsoleSystem.ARCADE || system == ConsoleSystem.WAD || system == ConsoleSystem.HOMEBREW) {
            false
        } else {
            settings.autoExtractRetroZipOnTransfer
        }
    }

    /**
     * Resolves target relative directory segments under the chosen SAF tree without double-nesting
     * (e.g. if user selected `/not64/roms` or `/not64` or `/roms` directly as target drive).
     */
    fun resolveTargetSubdir(
        system: ConsoleSystem,
        settings: AppSettings,
        treeDocId: String?,
        targetRootName: String,
        customEmulatorId: String? = null
    ): List<String> {
        val desired = defaultTargetSegments(system, settings, customEmulatorId)
        val rawPath = treeDocId?.substringAfter(':', treeDocId).orEmpty()
        val existingSegments = rawPath
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty {
                targetRootName.split('/', '\\').map { it.trim() }.filter { it.isNotEmpty() }
            }
        if (existingSegments.isEmpty()) return desired

        // If the end of existingSegments already matches a prefix of desired, drop the overlapping prefix
        val maxOverlap = minOf(existingSegments.size, desired.size)
        for (overlap in maxOverlap downTo 1) {
            val tailMatches = (0 until overlap).all { idx ->
                existingSegments[existingSegments.size - overlap + idx].equals(desired[idx], ignoreCase = true)
            }
            if (tailMatches) {
                return desired.drop(overlap)
            }
        }
        return desired
    }

    fun shouldExtractZip(backup: GameBackup, settings: AppSettings): Boolean {
        if (backup.format != DiscFormat.ZIP_ROM) return false
        val ext = backup.primaryFileName.substringAfterLast('.', "").lowercase()
        if (ext == "7z" || ext == "gz") {
            // Emulators cannot load .7z or .gz directly, so always unpack when Auto-Convert is active
            return true
        }
        return effectiveAutoExtractZip(backup.system, settings, backup.customEmulatorId)
    }

    fun parseCueReferencedFiles(cueText: String): List<String> {
        val result = mutableListOf<String>()
        cueText.lineSequence().forEach { line ->
            val match = CUE_FILE_LINE_REGEX.find(line) ?: return@forEach
            val rawName = (match.groupValues[1].ifBlank { match.groupValues[2] }).trim()
            val clean = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
            if (clean.isNotEmpty() && result.none { it.equals(clean, ignoreCase = true) }) {
                result.add(clean)
            }
        }
        return result
    }

    fun detectCueBinSystem(
        binHeaderBytes: ByteArray?,
        fileName: String,
        relativeFolder: String
    ): ConsoleSystem {
        if (binHeaderBytes != null && binHeaderBytes.isNotEmpty()) {
            val ascii = extractAsciiLower(binHeaderBytes, minOf(binHeaderBytes.size, 65_536))
            if (ascii.contains("segadiscsystem") ||
                ascii.contains("segabootdisc") ||
                ascii.contains("sega mega drive") ||
                ascii.contains("sega genesis")
            ) {
                return ConsoleSystem.SEGA
            }
            if (ascii.contains("playstation") || PS1_SERIAL_REGEX.containsMatchIn(ascii)) {
                return ConsoleSystem.PS1
            }
        }
        val combined = "$relativeFolder/$fileName".lowercase()
        if (combined.contains("segacd") ||
            combined.contains("sega cd") ||
            combined.contains("sega-cd") ||
            combined.contains("mega-cd") ||
            combined.contains("megacd") ||
            combined.contains("genplus") ||
            combined.contains("genesis")
        ) {
            return ConsoleSystem.SEGA
        }
        return ConsoleSystem.PS1
    }

    fun detectPs1IsoHeader(
        headerBytes: ByteArray,
        fileName: String,
        relativeFolder: String
    ): Boolean {
        // Check ISO-9660 primary volume descriptor (Mode 1 @ 0x8000 or Mode 2 Raw @ 0x9318)
        if (headerBytes.size >= 0x8030) {
            val pvdMagic = String(headerBytes, 0x8001, 5, Charsets.US_ASCII)
            if (pvdMagic == "CD001") {
                val sysId = String(headerBytes, 0x8008, 32, Charsets.US_ASCII)
                if (sysId.contains("PLAYSTATION", ignoreCase = true)) return true
            }
        }
        if (headerBytes.size >= 0x9340) {
            val mode2Magic = String(headerBytes, 0x9319, 5, Charsets.US_ASCII)
            if (mode2Magic == "CD001") {
                val sysId = String(headerBytes, 0x9320, 32, Charsets.US_ASCII)
                if (sysId.contains("PLAYSTATION", ignoreCase = true)) return true
            }
        }
        val ascii = extractAsciiLower(headerBytes, minOf(headerBytes.size, 65_536))
        if (ascii.contains("playstation") || PS1_SERIAL_REGEX.containsMatchIn(ascii)) {
            return true
        }
        val pathLower = "$relativeFolder/$fileName".lowercase()
        return pathLower.contains("wiisx") ||
            pathLower.contains("/ps1/") ||
            pathLower.contains("/psx/") ||
            pathLower.contains("playstation")
    }

    /**
     * Pure-JVM classifier for ZIP entry names (unit-testable).
     * Distinguishes console ROM zips (auto-unzip candidates), Arcade/Neo Geo ROMsets (keep zipped),
     * and non-ROM archives (Homebrew zips, APKs, random docs -> rejected).
     */
    fun classifyZipEntryNames(
        entryNames: List<String>,
        relativeFolder: String = "",
        totalUncompressedBytes: Long = 0L,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ZipRomInspection {
        val cleanNames = entryNames
            .map { it.replace('\\', '/').trim('/') }
            .filter { name ->
                name.isNotEmpty() &&
                    !name.endsWith("/") &&
                    !name.startsWith("__MACOSX/", ignoreCase = true) &&
                    !name.substringAfterLast('/').startsWith(".")
            }

        if (cleanNames.isEmpty()) {
            return ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
        }

        // Reject Wii Homebrew zips & Android APKs
        val hasHomebrewOrApkMarker = cleanNames.any { path ->
            val base = path.substringAfterLast('/').lowercase()
            base == "boot.dol" || base == "boot.elf" || base == "meta.xml" ||
                base == "androidmanifest.xml" || base == "classes.dex"
        }
        if (hasHomebrewOrApkMarker) {
            return ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
        }

        // 1. Check enabled user-defined custom emulator extensions first so explicit overrides always win
        if (customEmulators.isNotEmpty()) {
            val customMatches = cleanNames.mapNotNull { entry ->
                val ext = entry.substringAfterLast('.', "").lowercase()
                val cfg = findCustomEmulatorForExtension(ext, customEmulators) ?: return@mapNotNull null
                Triple(entry, ext, cfg)
            }
            if (customMatches.isNotEmpty()) {
                val primary = customMatches.first()
                return ZipRomInspection(
                    isSupportedRomArchive = true,
                    system = ConsoleSystem.CUSTOM_EMU,
                    primaryEntryName = primary.first.substringAfterLast('/'),
                    primaryEntryExtension = primary.second,
                    matchingEntryCount = customMatches.size,
                    totalUncompressedBytes = totalUncompressedBytes,
                    defaultExtractZip = primary.third.autoExtractZip,
                    summaryLabel = "ZIP → .${primary.second} (${primary.third.name})",
                    customEmulatorId = primary.third.id,
                    customEmulatorName = primary.third.name
                )
            }
        }

        // 1b. Check unambiguous built-in console ROM extensions
        val directMatches = cleanNames.mapNotNull { entry ->
            val ext = entry.substringAfterLast('.', "").lowercase()
            val sys = systemForDirectExtension(ext) ?: return@mapNotNull null
            Triple(entry, ext, sys)
        }
        if (directMatches.isNotEmpty()) {
            val primary = directMatches.first()
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = primary.third,
                primaryEntryName = primary.first.substringAfterLast('/'),
                primaryEntryExtension = primary.second,
                matchingEntryCount = directMatches.size,
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = true,
                summaryLabel = "ZIP → .${primary.second}"
            )
        }

        // 2. Check .cue/.bin or .iso disc images inside ZIP
        val cueEntry = cleanNames.firstOrNull { it.endsWith(".cue", ignoreCase = true) }
        if (cueEntry != null) {
            val sys = detectCueBinSystem(null, cueEntry, relativeFolder)
            val discFiles = cleanNames.count {
                val ext = it.substringAfterLast('.', "").lowercase()
                ext == "cue" || ext == "bin" || ext == "img" || ext == "iso"
            }
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = sys,
                primaryEntryName = cueEntry.substringAfterLast('/'),
                primaryEntryExtension = "cue",
                matchingEntryCount = discFiles.coerceAtLeast(1),
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = true,
                summaryLabel = "ZIP → CUE/BIN"
            )
        }

        val chdEntry = cleanNames.firstOrNull { it.endsWith(".chd", ignoreCase = true) }
        if (chdEntry != null) {
            val sys = detectCueBinSystem(null, chdEntry, relativeFolder)
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = sys,
                primaryEntryName = chdEntry.substringAfterLast('/'),
                primaryEntryExtension = "chd",
                matchingEntryCount = cleanNames.count { it.endsWith(".chd", ignoreCase = true) }.coerceAtLeast(1),
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = true,
                summaryLabel = "ZIP → .chd"
            )
        }

        val ps1IsoEntry = cleanNames.firstOrNull { it.endsWith(".iso", ignoreCase = true) }
        val folderLower = relativeFolder.lowercase()
        if (ps1IsoEntry != null && (folderLower.contains("wiisx") || folderLower.contains("psx") || folderLower.contains("ps1") || folderLower.contains("playstation"))) {
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = ConsoleSystem.PS1,
                primaryEntryName = ps1IsoEntry.substringAfterLast('/'),
                primaryEntryExtension = "iso",
                matchingEntryCount = 1,
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = true,
                summaryLabel = "ZIP → .iso (PS1)"
            )
        }

        // 3. Check Arcade / Neo Geo ROMset (RetroArch Wii / FBA) -> keep zipped!
        val inArcadeFolder = folderLower.contains("arcade") ||
            folderLower.contains("neogeo") ||
            folderLower.contains("neo-geo") ||
            folderLower.contains("fba") ||
            folderLower.contains("fbneo") ||
            folderLower.contains("mame") ||
            folderLower.contains("cps1") ||
            folderLower.contains("cps2") ||
            folderLower.contains("cps3")

        val arcadeLikeEntries = cleanNames.count { entry ->
            val ext = entry.substringAfterLast('.', "").lowercase()
            ext in ARCADE_INNER_EXTS || ARCADE_CHIP_EXT_REGEX.matches(ext)
        }
        val nonDocEntries = cleanNames.count { entry ->
            val ext = entry.substringAfterLast('.', "").lowercase()
            ext !in setOf("txt", "nfo", "md", "pdf", "jpg", "jpeg", "png", "xml", "json", "html")
        }

        if (inArcadeFolder && nonDocEntries > 0) {
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = ConsoleSystem.ARCADE,
                primaryEntryName = cleanNames.first().substringAfterLast('/'),
                primaryEntryExtension = "zip",
                matchingEntryCount = cleanNames.size,
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = false,
                summaryLabel = "Arcade ZIP (${cleanNames.size} ROMs)"
            )
        }
        if (arcadeLikeEntries >= 2 && arcadeLikeEntries * 2 >= nonDocEntries.coerceAtLeast(1)) {
            return ZipRomInspection(
                isSupportedRomArchive = true,
                system = ConsoleSystem.ARCADE,
                primaryEntryName = cleanNames.first().substringAfterLast('/'),
                primaryEntryExtension = "zip",
                matchingEntryCount = arcadeLikeEntries,
                totalUncompressedBytes = totalUncompressedBytes,
                defaultExtractZip = false,
                summaryLabel = "Arcade ZIP ($arcadeLikeEntries ROMs)"
            )
        }

        return ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
    }

    /**
     * Quickly inspects ZIP entry headers from SAF without decompressing payload streams.
     */
    fun inspectZipForRetroRom(
        context: Context,
        uri: Uri,
        relativeFolder: String,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ZipRomInspection {
        return runCatching {
            val names = mutableListOf<String>()
            var uncompressed = 0L
            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                ZipInputStream(BufferedInputStream(rawIn, 64 * 1024)).use { zis ->
                    var count = 0
                    while (count < 512) {
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory) {
                            names.add(entry.name)
                            if (entry.size > 0L) uncompressed += entry.size
                        }
                        zis.closeEntry()
                        count++
                    }
                }
            }
            classifyZipEntryNames(names, relativeFolder, uncompressed, customEmulators)
        }.getOrElse {
            ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
        }
    }

    /**
     * Pure-JVM classifier for .gz single-file ROM archives (e.g. `SuperMario64.z64.gz`).
     */
    fun inspectGzForRetroRom(
        fileName: String,
        relativeFolder: String,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ZipRomInspection {
        val innerName = if (fileName.endsWith(".gz", ignoreCase = true)) {
            fileName.dropLast(3)
        } else {
            fileName
        }
        if (innerName.isBlank() || !innerName.contains('.')) {
            return ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
        }
        val base = classifyZipEntryNames(listOf(innerName), relativeFolder, 0L, customEmulators)
        if (!base.isSupportedRomArchive) return base
        return base.copy(
            defaultExtractZip = true,
            summaryLabel = base.summaryLabel?.replaceFirst("ZIP →", "GZ →") ?: "GZ → $innerName"
        )
    }

    /**
     * Inspects a .7z archive header using Apache Commons Compress SevenZFile without decompressing payloads.
     */
    fun inspectSevenZipForRetroRom(
        context: Context,
        uri: Uri,
        relativeFolder: String,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ZipRomInspection {
        return runCatching {
            withSevenZFile(context, uri) { sevenZ ->
                val names = mutableListOf<String>()
                var uncompressed = 0L
                var count = 0
                for (entry in sevenZ.entries) {
                    if (count >= 512) break
                    if (!entry.isDirectory) {
                        names.add(entry.name)
                        if (entry.size > 0L) uncompressed += entry.size
                    }
                    count++
                }
                val base = classifyZipEntryNames(names, relativeFolder, uncompressed, customEmulators)
                if (!base.isSupportedRomArchive) {
                    base
                } else {
                    base.copy(
                        defaultExtractZip = true,
                        summaryLabel = base.summaryLabel?.replaceFirst("ZIP →", "7Z →") ?: "7Z ROM"
                    )
                }
            }
        }.getOrElse {
            ZipRomInspection(false, ConsoleSystem.UNKNOWN, null, null, 0, 0L, false, null)
        }
    }

    /**
     * Unified archive inspector supporting .zip, .7z, and .gz ROM archives.
     */
    fun inspectArchiveForRetroRom(
        context: Context,
        uri: Uri,
        fileName: String,
        relativeFolder: String,
        customEmulators: List<CustomEmulatorConfig> = emptyList()
    ): ZipRomInspection {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "7z" -> inspectSevenZipForRetroRom(context, uri, relativeFolder, customEmulators)
            "gz" -> inspectGzForRetroRom(fileName, relativeFolder, customEmulators)
            else -> inspectZipForRetroRom(context, uri, relativeFolder, customEmulators)
        }
    }

    private fun openSevenZFileWithOptionalTemp(
        context: Context,
        uri: Uri
    ): Triple<SevenZFile, AutoCloseable?, File?> {
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
            val fis = FileInputStream(pfd.fileDescriptor)
            val opened = runCatching {
                SevenZFile.builder().setSeekableByteChannel(fis.channel).get()
            }.getOrNull()
            if (opened != null) {
                return Triple(opened, AutoCloseable {
                    runCatching { fis.close() }
                    runCatching { pfd.close() }
                }, null)
            }
            runCatching { fis.close() }
            runCatching { pfd.close() }
        }

        // Fallback for non-seekable SAF document providers: stage into cacheDir and always clean up
        val tmp = File.createTempFile("wmm_7z_", ".7z", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedOutputStream(FileOutputStream(tmp), 512 * 1024).use { out ->
                    input.copyTo(out, 256 * 1024)
                    out.flush()
                }
            } ?: throw IOException("Konnte .7z-Archiv nicht öffnen")
            val sevenZ = SevenZFile.builder().setFile(tmp).get()
            return Triple(sevenZ, null, tmp)
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private inline fun <T> withSevenZFile(
        context: Context,
        uri: Uri,
        block: (SevenZFile) -> T
    ): T {
        val (sevenZ, extraCloseable, tempFile) = openSevenZFileWithOptionalTemp(context, uri)
        try {
            return sevenZ.use(block)
        } finally {
            runCatching { extraCloseable?.close() }
            tempFile?.delete()
        }
    }

    fun generateRetroStableId(
        system: ConsoleSystem,
        fileName: String,
        customEmulatorId: String? = null
    ): String {
        val prefix = when (system) {
            ConsoleSystem.N64 -> "N64"
            ConsoleSystem.SNES -> "SNS"
            ConsoleSystem.NES -> "NES"
            ConsoleSystem.GBA_GB -> "GBA"
            ConsoleSystem.SEGA -> "SEG"
            ConsoleSystem.PS1 -> "PS1"
            ConsoleSystem.PCE -> "PCE"
            ConsoleSystem.ATARI -> "ATR"
            ConsoleSystem.ARCADE -> "ARC"
            ConsoleSystem.WONDERSWAN -> "WSW"
            ConsoleSystem.NEOGEOPOCKET -> "NGP"
            ConsoleSystem.COLECO -> "COL"
            ConsoleSystem.C64 -> "C64"
            ConsoleSystem.WAD -> "WAD"
            ConsoleSystem.HOMEBREW -> "HBW"
            ConsoleSystem.CUSTOM_EMU -> "EMU"
            else -> "ROM"
        }
        val seed = "${system.name}:${customEmulatorId.orEmpty()}:${fileName.lowercase()}"
        val crc = java.util.zip.CRC32().apply {
            update(seed.toByteArray(Charsets.UTF_8))
        }.value
        return prefix + String.format("%03X", crc and 0xFFFL)
    }

    /**
     * Copies any backup's source part file(s) 1:1 byte-for-byte into [targetDir] without
     * conversion, extraction, splitting, byte-swapping, or renaming.
     * Used when the "Auto-Konvertieren / Formatieren" switch is turned OFF.
     */
    suspend fun copyRawPartsUnmodifiedToTarget(
        context: Context,
        backup: GameBackup,
        targetDir: DocumentFile,
        ioBufferSizeBytes: Int = 4 * 1024 * 1024,
        progressListener: TransferProgressListener? = null
    ): RetroTransferResult {
        val safeBufSize = ioBufferSizeBytes.coerceIn(512 * 1024, 8 * 1024 * 1024)
        val createdUris = mutableListOf<Uri>()
        val writtenNames = mutableListOf<String>()
        val totalExpected = backup.totalSizeBytes.coerceAtLeast(1L)
        val reporter = ThrottledProgressReporter(totalExpected, progressListener)
        val buffer = ByteArray(safeBufSize)
        var totalWritten = 0L

        try {
            for (part in backup.parts) {
                currentCoroutineContext().ensureActive()
                val cleanName = sanitizeOutputFileName(part.fileName).ifBlank { part.fileName }
                val outDoc = SafTreeHelper.createOrReplaceFile(
                    context = context,
                    directory = targetDir,
                    fileName = cleanName,
                    mimeType = "application/octet-stream"
                )
                createdUris.add(outDoc.uri)

                val copied = copySinglePartStreaming(
                    context = context,
                    srcUri = Uri.parse(part.uriString),
                    dstUri = outDoc.uri,
                    buffer = buffer,
                    onChunk = { delta ->
                        totalWritten += delta
                        reporter.update(totalWritten, cleanName)
                    }
                )
                if (copied < 0L) {
                    throw IOException("Konnte Quelldatei nicht lesen: ${part.fileName}")
                }
                writtenNames.add(cleanName)
            }
            reporter.update(totalWritten, writtenNames.lastOrNull().orEmpty(), force = true)
            return RetroTransferResult(
                writtenFiles = writtenNames,
                totalBytesWritten = totalWritten,
                wasExtractedFromZip = false,
                wasN64ConvertedToZ64 = false
            )
        } catch (t: Throwable) {
            createdUris.forEach { uri -> SafTreeHelper.deleteDocumentSafely(context, uri) }
            throw t
        }
    }

    /**
     * Transfers a Retro ROM / disc image set (including .cue + .bin tracks) to the emulator's
     * target SAF directory, optionally auto-extracting .zip/.7z/.gz archives and auto-converting
     * N64 .v64/.n64 ROMs into Big-Endian .z64.
     */
    suspend fun transferRetroRomToTarget(
        context: Context,
        backup: GameBackup,
        targetDir: DocumentFile,
        extractZip: Boolean,
        ioBufferSizeBytes: Int = 4 * 1024 * 1024,
        progressListener: TransferProgressListener? = null,
        autoConvertN64ToZ64: Boolean = true
    ): RetroTransferResult {
        val safeBufSize = ioBufferSizeBytes.coerceIn(512 * 1024, 8 * 1024 * 1024)
        val createdUris = mutableListOf<Uri>()
        val writtenNames = mutableListOf<String>()
        var anyN64Converted = false

        try {
            if (extractZip && backup.format == DiscFormat.ZIP_ROM) {
                val srcUri = Uri.parse(backup.primaryUriString)
                val archiveExt = backup.primaryFileName.substringAfterLast('.', "").lowercase()
                val expectedTotal = backup.virtualDiscSizeBytes.coerceAtLeast(backup.totalSizeBytes)
                val reporter = ThrottledProgressReporter(expectedTotal, progressListener)
                var totalWritten = 0L

                when (archiveExt) {
                    "gz" -> {
                        val innerName = sanitizeOutputFileName(
                            backup.primaryFileName.dropLast(3).ifBlank { "rom.bin" }
                        )
                        context.contentResolver.openInputStream(srcUri)?.use { rawIn ->
                            GZIPInputStream(BufferedInputStream(rawIn, minOf(safeBufSize, 2 * 1024 * 1024))).use { gzis ->
                                val (outName, converted) = writeStreamWithOptionalN64Conversion(
                                    context = context,
                                    input = gzis,
                                    targetDir = targetDir,
                                    originalLeafName = innerName,
                                    isN64System = backup.system == ConsoleSystem.N64,
                                    autoConvertN64ToZ64 = autoConvertN64ToZ64,
                                    bufferSize = safeBufSize,
                                    onCreatedUri = { createdUris.add(it) },
                                    onDeltaWritten = { delta, name ->
                                        totalWritten += delta
                                        reporter.update(totalWritten, name)
                                    }
                                )
                                writtenNames.add(outName)
                                if (converted) anyN64Converted = true
                            }
                        } ?: throw IOException("Konnte GZ-Archiv nicht öffnen: ${backup.primaryFileName}")
                    }
                    "7z" -> {
                        withSevenZFile(context, srcUri) { sevenZ ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val entry = sevenZ.nextEntry ?: break
                                if (entry.isDirectory) continue
                                val rawName = entry.name.replace('\\', '/').trim('/')
                                if (rawName.isEmpty() ||
                                    rawName.startsWith("__MACOSX/", ignoreCase = true) ||
                                    rawName.contains("..")
                                ) continue
                                val leafName = sanitizeOutputFileName(rawName.substringAfterLast('/'))
                                if (leafName.isEmpty() || leafName.startsWith(".") ||
                                    leafName.equals("Thumbs.db", ignoreCase = true)
                                ) continue

                                val entryStream = object : InputStream() {
                                    override fun read(): Int {
                                        val one = ByteArray(1)
                                        val n = sevenZ.read(one, 0, 1)
                                        return if (n <= 0) -1 else one[0].toInt() and 0xFF
                                    }
                                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                                        return sevenZ.read(b, off, len)
                                    }
                                }
                                val (outName, converted) = writeStreamWithOptionalN64Conversion(
                                    context = context,
                                    input = entryStream,
                                    targetDir = targetDir,
                                    originalLeafName = leafName,
                                    isN64System = backup.system == ConsoleSystem.N64,
                                    autoConvertN64ToZ64 = autoConvertN64ToZ64,
                                    bufferSize = safeBufSize,
                                    onCreatedUri = { createdUris.add(it) },
                                    onDeltaWritten = { delta, name ->
                                        totalWritten += delta
                                        reporter.update(totalWritten, name)
                                    }
                                )
                                writtenNames.add(outName)
                                if (converted) anyN64Converted = true
                            }
                        }
                    }
                    else -> {
                        context.contentResolver.openInputStream(srcUri)?.use { rawIn ->
                            ZipInputStream(BufferedInputStream(rawIn, minOf(safeBufSize, 2 * 1024 * 1024))).use { zis ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val entry = zis.nextEntry ?: break
                                    if (entry.isDirectory) {
                                        zis.closeEntry()
                                        continue
                                    }
                                    val rawName = entry.name.replace('\\', '/').trim('/')
                                    if (rawName.isEmpty() ||
                                        rawName.startsWith("__MACOSX/", ignoreCase = true) ||
                                        rawName.contains("..")
                                    ) {
                                        zis.closeEntry()
                                        continue
                                    }
                                    val leafName = sanitizeOutputFileName(rawName.substringAfterLast('/'))
                                    if (leafName.isEmpty() || leafName.startsWith(".") ||
                                        leafName.equals("Thumbs.db", ignoreCase = true)
                                    ) {
                                        zis.closeEntry()
                                        continue
                                    }

                                    val (outName, converted) = writeStreamWithOptionalN64Conversion(
                                        context = context,
                                        input = zis,
                                        targetDir = targetDir,
                                        originalLeafName = leafName,
                                        isN64System = backup.system == ConsoleSystem.N64,
                                        autoConvertN64ToZ64 = autoConvertN64ToZ64,
                                        bufferSize = safeBufSize,
                                        onCreatedUri = { createdUris.add(it) },
                                        onDeltaWritten = { delta, name ->
                                            totalWritten += delta
                                            reporter.update(totalWritten, name)
                                        }
                                    )
                                    writtenNames.add(outName)
                                    if (converted) anyN64Converted = true
                                    zis.closeEntry()
                                }
                            }
                        } ?: throw IOException("Konnte ZIP-Archiv nicht öffnen: ${backup.primaryFileName}")
                    }
                }

                if (writtenNames.isEmpty()) {
                    throw IOException("Keine entpackbaren ROM-Dateien in ${backup.primaryFileName} gefunden")
                }
                reporter.update(totalWritten, writtenNames.last(), force = true)
                return RetroTransferResult(
                    writtenFiles = writtenNames,
                    totalBytesWritten = totalWritten,
                    wasExtractedFromZip = true,
                    wasN64ConvertedToZ64 = anyN64Converted
                )
            } else {
                // Direct copy of all parts (single ROM, Arcade .zip, PS1 .iso/.pbp/.img, or .cue + .bin tracks)
                // With automatic N64 .v64/.n64 -> Big-Endian .z64 conversion when enabled
                val totalExpected = backup.totalSizeBytes.coerceAtLeast(1L)
                val reporter = ThrottledProgressReporter(totalExpected, progressListener)
                val buffer = ByteArray(safeBufSize)
                var totalWritten = 0L

                for (part in backup.parts) {
                    currentCoroutineContext().ensureActive()
                    val cleanName = sanitizeOutputFileName(part.fileName).ifBlank { part.fileName }
                    val srcUri = Uri.parse(part.uriString)

                    if (backup.system == ConsoleSystem.N64 &&
                        autoConvertN64ToZ64 &&
                        isN64ConvertibleExtension(cleanName)
                    ) {
                        context.contentResolver.openInputStream(srcUri)?.use { rawIn ->
                            val (outName, converted) = writeStreamWithOptionalN64Conversion(
                                context = context,
                                input = BufferedInputStream(rawIn, minOf(safeBufSize, 2 * 1024 * 1024)),
                                targetDir = targetDir,
                                originalLeafName = cleanName,
                                isN64System = true,
                                autoConvertN64ToZ64 = true,
                                bufferSize = safeBufSize,
                                onCreatedUri = { createdUris.add(it) },
                                onDeltaWritten = { delta, name ->
                                    totalWritten += delta
                                    reporter.update(totalWritten, name)
                                }
                            )
                            writtenNames.add(outName)
                            if (converted) anyN64Converted = true
                        } ?: throw IOException("Konnte Quelldatei nicht lesen: ${part.fileName}")
                    } else {
                        val outDoc = SafTreeHelper.createOrReplaceFile(
                            context = context,
                            directory = targetDir,
                            fileName = cleanName,
                            mimeType = "application/octet-stream"
                        )
                        createdUris.add(outDoc.uri)

                        val copied = copySinglePartStreaming(
                            context = context,
                            srcUri = srcUri,
                            dstUri = outDoc.uri,
                            buffer = buffer,
                            onChunk = { delta ->
                                totalWritten += delta
                                reporter.update(totalWritten, cleanName)
                            }
                        )
                        if (copied < 0L) {
                            throw IOException("Konnte Quelldatei nicht lesen: ${part.fileName}")
                        }
                        writtenNames.add(cleanName)
                    }
                }

                reporter.update(totalWritten, writtenNames.lastOrNull().orEmpty(), force = true)
                return RetroTransferResult(
                    writtenFiles = writtenNames,
                    totalBytesWritten = totalWritten,
                    wasExtractedFromZip = false,
                    wasN64ConvertedToZ64 = anyN64Converted
                )
            }
        } catch (t: Throwable) {
            createdUris.forEach { uri -> SafTreeHelper.deleteDocumentSafely(context, uri) }
            throw t
        }
    }

    /**
     * Streams [input] into [targetDir], automatically detecting N64 .v64 (byte-swapped) and
     * .n64 (little-endian) ROM headers and converting them on-the-fly into Big-Endian .z64 when enabled.
     */
    private suspend fun writeStreamWithOptionalN64Conversion(
        context: Context,
        input: InputStream,
        targetDir: DocumentFile,
        originalLeafName: String,
        isN64System: Boolean,
        autoConvertN64ToZ64: Boolean,
        bufferSize: Int,
        onCreatedUri: (Uri) -> Unit,
        onDeltaWritten: (Long, String) -> Unit
    ): Pair<String, Boolean> {
        val alignedBufSize = ((bufferSize.coerceAtLeast(65_536)) / 4) * 4
        val buffer = ByteArray(alignedBufSize)

        // Read initial header bytes (at least 4 bytes if available) to detect N64 byte order before creating output file
        var initialLen = 0
        while (initialLen < 4) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer, initialLen, 4 - initialLen)
            if (n <= 0) break
            initialLen += n
        }

        val shouldInspectN64 = isN64System && autoConvertN64ToZ64 && isN64ConvertibleExtension(originalLeafName)
        val detectedOrder = if (shouldInspectN64 && initialLen >= 4) {
            detectN64ByteOrder(buffer, initialLen)
        } else {
            N64ByteOrder.UNKNOWN
        }
        val needsByteSwap = detectedOrder == N64ByteOrder.BYTE_SWAPPED_V64 ||
            detectedOrder == N64ByteOrder.LITTLE_ENDIAN_N64
        val finalName = if (shouldInspectN64 && detectedOrder != N64ByteOrder.UNKNOWN) {
            resolveN64TargetFileName(originalLeafName, true)
        } else {
            originalLeafName
        }

        val outDoc = SafTreeHelper.createOrReplaceFile(
            context = context,
            directory = targetDir,
            fileName = finalName,
            mimeType = "application/octet-stream"
        )
        onCreatedUri(outDoc.uri)

        context.contentResolver.openFileDescriptor(outDoc.uri, "w")?.use { pfd ->
            BufferedOutputStream(FileOutputStream(pfd.fileDescriptor), alignedBufSize).use { bos ->
                var carry = initialLen
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer, carry, buffer.size - carry)
                    if (read <= 0) break
                    val total = carry + read
                    if (needsByteSwap) {
                        val aligned = (total / 4) * 4
                        if (aligned > 0) {
                            convertN64ChunkToBigEndianInPlace(buffer, aligned, detectedOrder)
                            bos.write(buffer, 0, aligned)
                            onDeltaWritten(aligned.toLong(), finalName)
                        }
                        val rem = total - aligned
                        if (rem > 0) {
                            System.arraycopy(buffer, aligned, buffer, 0, rem)
                        }
                        carry = rem
                    } else {
                        bos.write(buffer, 0, total)
                        onDeltaWritten(total.toLong(), finalName)
                        carry = 0
                    }
                }
                if (carry > 0) {
                    if (needsByteSwap) {
                        convertN64ChunkToBigEndianInPlace(buffer, carry, detectedOrder)
                    }
                    bos.write(buffer, 0, carry)
                    onDeltaWritten(carry.toLong(), finalName)
                }
                bos.flush()
            }
        } ?: throw IOException("Konnte Zieldatei nicht schreiben: $finalName")

        return finalName to (needsByteSwap || (shouldInspectN64 && detectedOrder == N64ByteOrder.BIG_ENDIAN_Z64))
    }

    private suspend fun copySinglePartStreaming(
        context: Context,
        srcUri: Uri,
        dstUri: Uri,
        buffer: ByteArray,
        onChunk: (Long) -> Unit
    ): Long {
        var total = 0L
        context.contentResolver.openFileDescriptor(srcUri, "r")?.use { inPfd ->
            context.contentResolver.openFileDescriptor(dstUri, "w")?.use { outPfd ->
                FileInputStream(inPfd.fileDescriptor).use { fis ->
                    FileOutputStream(outPfd.fileDescriptor).use { fos ->
                        val inCh = fis.channel
                        val outCh = fos.channel
                        val statSize = inPfd.statSize
                        if (statSize > 0L) {
                            var pos = 0L
                            val chunkSize = buffer.size.toLong()
                            while (pos < statSize) {
                                currentCoroutineContext().ensureActive()
                                val toTransfer = minOf(chunkSize, statSize - pos)
                                val transferred = inCh.transferTo(pos, toTransfer, outCh)
                                if (transferred <= 0L) break
                                pos += transferred
                                total += transferred
                                onChunk(transferred)
                            }
                            if (pos >= statSize) return total
                        }
                        // Fallback buffered stream copy for non-seekable SAF providers
                        if (total == 0L) {
                            BufferedInputStream(fis, buffer.size).use { bis ->
                                BufferedOutputStream(fos, buffer.size).use { bos ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = bis.read(buffer)
                                        if (read <= 0) break
                                        bos.write(buffer, 0, read)
                                        total += read.toLong()
                                        onChunk(read.toLong())
                                    }
                                    bos.flush()
                                }
                            }
                        }
                    }
                }
            } ?: throw IOException("Konnte SAF-Zieldatei nicht öffnen")
        } ?: return -1L
        return total
    }

    private fun sanitizeOutputFileName(name: String): String {
        return name
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trimEnd('.')
    }

    private fun extractAsciiLower(bytes: ByteArray, limit: Int): String {
        val len = minOf(bytes.size, limit)
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            val c = bytes[i].toInt() and 0xFF
            if (c in 0x20..0x7E) {
                sb.append(c.toChar().lowercaseChar())
            } else {
                sb.append(' ')
            }
        }
        return sb.toString()
    }
}
