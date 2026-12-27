package com.example.model

enum class DiscFormat(
    val displayName: String,
    val extension: String,
    val supportsPureKotlinConversion: Boolean,
    val requiresNativeBridgeForTranscode: Boolean
) {
    ISO("ISO (Raw Disc)", "iso", true, false),
    GCM("GCM (GameCube)", "gcm", true, false),
    WBFS("WBFS", "wbfs", true, false),
    CISO("CISO", "ciso", true, false),
    GCZ("GCZ (Dolphin)", "gcz", false, true),
    WIA("WIA (Wiimm)", "wia", true, false),
    RVZ("RVZ (Dolphin)", "rvz", true, false),
    NKIT("NKit ISO", "iso", false, true),
    ROM("Retro ROM", "rom", false, false),
    ZIP_ROM("ROM-Archiv (ZIP/7z/GZ)", "zip", false, false),
    CUE_BIN("CUE/BIN Disc", "cue", false, false),
    PBP("PS1 EBOOT (PBP)", "pbp", false, false),
    IMG("Disc Image (IMG)", "img", false, false),
    CHD("CHD Disc Image", "chd", false, false),
    WAD("WAD (WiiWare/VC)", "wad", false, false),
    HOMEBREW("Homebrew (DOL/ELF)", "dol", false, false),
    UNKNOWN("Unknown", "", false, false);

    companion object {
        fun fromExtension(ext: String): DiscFormat = when (ext.lowercase()) {
            "iso" -> ISO
            "gcm" -> GCM
            "wbfs" -> WBFS
            "ciso" -> CISO
            "gcz" -> GCZ
            "wia" -> WIA
            "rvz" -> RVZ
            "zip", "7z", "gz" -> ZIP_ROM
            "cue", "bin" -> CUE_BIN
            "pbp" -> PBP
            "img" -> IMG
            "chd" -> CHD
            "wad" -> WAD
            "dol", "elf" -> HOMEBREW
            "z64", "n64", "v64",
            "sfc", "smc",
            "nes", "fds",
            "gba", "gb", "gbc",
            "md", "gen", "smd", "sms", "gg", "sg",
            "pce",
            "a26", "a78", "atr", "xex",
            "ws", "wsc",
            "ngp", "ngc",
            "col",
            "dsk", "tap" -> ROM
            else -> UNKNOWN
        }
    }
}

enum class ConsoleSystem(val label: String) {
    WII("Wii"),
    GAMECUBE("GameCube"),
    N64("N64"),
    SNES("SNES"),
    NES("NES"),
    GBA_GB("GBA / GB"),
    SEGA("Sega"),
    PS1("PS1"),
    PCE("PC Engine"),
    ATARI("Atari"),
    ARCADE("Arcade"),
    WONDERSWAN("WonderSwan"),
    NEOGEOPOCKET("Neo Geo Pocket"),
    COLECO("ColecoVision"),
    C64("C64"),
    WAD("WiiWare / VC"),
    HOMEBREW("Homebrew"),
    CUSTOM_EMU("Emulator"),
    UNKNOWN("Disc");

    val isNintendoDisc: Boolean
        get() = this == WII || this == GAMECUBE

    val isRetroEmulator: Boolean
        get() = this == N64 ||
            this == SNES ||
            this == NES ||
            this == GBA_GB ||
            this == SEGA ||
            this == PS1 ||
            this == PCE ||
            this == ATARI ||
            this == ARCADE ||
            this == WONDERSWAN ||
            this == NEOGEOPOCKET ||
            this == COLECO ||
            this == C64 ||
            this == WAD ||
            this == HOMEBREW ||
            this == CUSTOM_EMU

    companion object {
        val BUILT_IN_SELECTABLE: List<ConsoleSystem> = listOf(
            WII,
            GAMECUBE,
            N64,
            SNES,
            NES,
            GBA_GB,
            SEGA,
            PS1,
            PCE,
            ATARI,
            ARCADE,
            WONDERSWAN,
            NEOGEOPOCKET,
            COLECO,
            C64,
            WAD,
            HOMEBREW
        )
    }
}

enum class DiscRegion(val code: Char, val label: String, val shortCode: String) {
    USA('E', "North America (NTSC-U)", "NTSC-U"),
    PAL('P', "Europe / Australia (PAL)", "PAL"),
    JAPAN('J', "Japan (NTSC-J)", "NTSC-J"),
    KOREA('K', "Korea (NTSC-K)", "KOR"),
    TAIWAN('W', "Taiwan / HK", "TWN"),
    PAL_OTHER('X', "Europe (Alt)", "PAL-X"),
    PAL_DE('D', "Germany (PAL)", "PAL-D"),
    PAL_FR('F', "France (PAL)", "PAL-F"),
    PAL_ES('S', "Spain (PAL)", "PAL-S"),
    PAL_IT('I', "Italy (PAL)", "PAL-I"),
    FREE('A', "Region Free", "ALL"),
    UNKNOWN('?', "Unknown Region", "UNK");

    companion object {
        fun fromGameId(gameId: String): DiscRegion {
            val ch = gameId.getOrNull(3)?.uppercaseChar() ?: return UNKNOWN
            return entries.firstOrNull { it.code == ch } ?: UNKNOWN
        }
    }
}

/**
 * Automatic mq1-style folder and filename standard:
 * - Folder: `<Full Title> [<GAMEID>]` (e.g. `Mario Kart Wii [RMCE01]`)
 * - File base inside folder: `<GAMEID>` (e.g. `RMCE01.wbfs`, `RMCE01.wbf1`, `RMCE01.iso`)
 */
object Mq1Naming {
    private val ILLEGAL_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    fun sanitizeName(input: String): String {
        return input.replace(ILLEGAL_CHARS, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.')
    }

    fun formatGameFolderName(title: String, gameId: String): String {
        val cleanTitle = sanitizeName(title).ifBlank { gameId }
        val cleanId = sanitizeName(gameId).ifBlank { "UNKNOWN" }
        return "$cleanTitle [$cleanId]"
    }

    fun formatGameFileBaseName(gameId: String, fallbackTitle: String): String {
        val cleanId = sanitizeName(gameId)
        return if (cleanId.length >= 4 && !cleanId.contains('?')) {
            cleanId
        } else {
            sanitizeName(fallbackTitle).ifBlank { "BACKUP" }
        }
    }
}

enum class SplitPreset(val label: String, val maxBytes: Long, val description: String) {
    FAT32_4GB(
        label = "FAT32 (4 GiB - 32 KiB)",
        maxBytes = 4_294_934_528L, // 4 * 1024^3 - 32768 (standard wit / WBM FAT32 split)
        description = "4,294,934,528 B — Optimal 32 KiB-aligned FAT32 limit"
    ),
    FAT32_EXACT(
        label = "FAT32 Max (4 GiB - 1 B)",
        maxBytes = 4_294_967_295L,
        description = "4,294,967,295 B — Maximum unsigned 32-bit file size"
    ),
    TWO_GB(
        label = "2 GiB",
        maxBytes = 2_147_483_648L,
        description = "2,147,483,648 B — Legacy 2 GiB chunk limit"
    ),
    ONE_GB(
        label = "1 GiB",
        maxBytes = 1_073_741_824L,
        description = "1,073,741,824 B — Compact chunks for slow storage"
    ),
    NONE(
        label = "No Split (Single File)",
        maxBytes = Long.MAX_VALUE,
        description = "exFAT / NTFS / EXT4 — Write as a single contiguous file"
    ),
    CUSTOM(
        label = "Custom Size",
        maxBytes = 2_147_483_648L,
        description = "User-defined split boundary in MiB (32 KiB aligned)"
    )
}
