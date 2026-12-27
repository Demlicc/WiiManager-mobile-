package com.example.model

import com.example.tools.EmulatorRomSupport

enum class DemoPlannedAction(val isWarning: Boolean = false) {
    CONVERT_TO_WBFS,
    COPY_WBFS_SPLIT,
    CONVERT_TO_GC_ISO,
    EXTRACT_ARCHIVE,
    KEEP_ARCHIVE_COPY,
    ROUTE_WAD,
    ROUTE_HOMEBREW,
    DIRECT_COPY,
    WARNING_NKIT(isWarning = true),
    WARNING_GCZ(isWarning = true)
}

/**
 * In-memory mock library containing all supported Wii, GameCube, Homebrew/WAD,
 * and Retro Emulator formats for safe UI & dialog testing without touching USB/SD storage.
 */
object DemoLibraryFixtures {

    const val DEMO_URI_PREFIX = "demo://format-test/"
    const val DEMO_MOUNT_URI = "demo://format-test/root"

    fun isDemoBackup(backup: GameBackup): Boolean =
        backup.primaryUriString.startsWith(DEMO_URI_PREFIX) ||
            backup.rootMountUriString.startsWith(DEMO_URI_PREFIX)

    fun resolveDemoPlannedAction(backup: GameBackup, settings: AppSettings): DemoPlannedAction {
        return when {
            backup.format == DiscFormat.NKIT -> DemoPlannedAction.WARNING_NKIT
            backup.format == DiscFormat.GCZ -> DemoPlannedAction.WARNING_GCZ
            backup.system == ConsoleSystem.WAD || backup.format == DiscFormat.WAD ->
                DemoPlannedAction.ROUTE_WAD
            backup.system == ConsoleSystem.HOMEBREW || backup.format == DiscFormat.HOMEBREW ->
                DemoPlannedAction.ROUTE_HOMEBREW
            backup.system == ConsoleSystem.WII -> when {
                backup.format == DiscFormat.WBFS && backup.isSplit -> DemoPlannedAction.COPY_WBFS_SPLIT
                backup.format == DiscFormat.WBFS -> DemoPlannedAction.DIRECT_COPY
                else -> DemoPlannedAction.CONVERT_TO_WBFS
            }
            backup.system == ConsoleSystem.GAMECUBE -> when {
                backup.format == DiscFormat.ISO -> DemoPlannedAction.DIRECT_COPY
                else -> DemoPlannedAction.CONVERT_TO_GC_ISO
            }
            backup.format == DiscFormat.ZIP_ROM -> {
                if (EmulatorRomSupport.shouldExtractZip(backup, settings)) {
                    DemoPlannedAction.EXTRACT_ARCHIVE
                } else {
                    DemoPlannedAction.KEEP_ARCHIVE_COPY
                }
            }
            else -> DemoPlannedAction.DIRECT_COPY
        }
    }

    fun resolveDemoTargetPath(backup: GameBackup, settings: AppSettings): String {
        val cleanTitle = backup.displayTitle.removePrefix("Demo:").trim().ifBlank { backup.displayTitle }
        return when (backup.system) {
            ConsoleSystem.WII -> {
                val folder = Mq1Naming.formatGameFolderName(cleanTitle, backup.gameId)
                val base = Mq1Naming.formatGameFileBaseName(backup.gameId, cleanTitle)
                val suffix = if (backup.isSplit && backup.format == DiscFormat.WBFS) " (+ .wbf1)" else ""
                "/wbfs/$folder/$base.wbfs$suffix"
            }
            ConsoleSystem.GAMECUBE -> {
                val folder = Mq1Naming.formatGameFolderName(cleanTitle, backup.gameId)
                "/games/$folder/game.iso"
            }
            ConsoleSystem.WAD -> "/wad/${backup.primaryFileName}"
            ConsoleSystem.HOMEBREW -> {
                val appSlug = backup.relativeFolderLabel.substringAfterLast('/').ifBlank { "homebrew_app" }
                "/apps/$appSlug/${backup.primaryFileName}"
            }
            else -> {
                val baseDir = EmulatorRomSupport.effectiveTargetPathDisplay(
                    system = backup.system,
                    settings = settings,
                    customEmulatorId = backup.customEmulatorId
                )
                val targetFile = if (
                    backup.format == DiscFormat.ZIP_ROM &&
                    EmulatorRomSupport.shouldExtractZip(backup, settings)
                ) {
                    backup.primaryFileName.substringBeforeLast('.') + "/*"
                } else {
                    backup.primaryFileName
                }
                "$baseDir$targetFile"
            }
        }
    }

    fun resolveDemoSourceFormatLabel(backup: GameBackup): String {
        return if (backup.isSplit && backup.format == DiscFormat.WBFS) {
            ".wbfs + .wbf1"
        } else {
            val file = backup.primaryFileName.lowercase()
            when {
                file.endsWith(".nkit.iso") -> ".nkit.iso"
                file.contains('.') -> ".${file.substringAfterLast('.')}"
                else -> backup.format.displayName
            }
        }
    }

    fun buildDemoBackups(): List<GameBackup> {
        val now = System.currentTimeMillis()
        val gib = 1024L * 1024L * 1024L
        val mib = 1024L * 1024L

        fun demoEntry(
            slug: String,
            gameId: String,
            title: String,
            system: ConsoleSystem,
            format: DiscFormat,
            fileName: String,
            sizeBytes: Long,
            virtualSizeBytes: Long = sizeBytes,
            region: DiscRegion = DiscRegion.PAL,
            sourceType: StorageSourceType = StorageSourceType.INTERNAL,
            relativeFolder: String,
            compressionLabel: String? = null,
            verificationState: VerificationState = VerificationState.HEADER_OK,
            issues: List<String> = emptyList(),
            extraParts: List<DiscPart> = emptyList(),
            isDualLayer: Boolean = false
        ): GameBackup {
            val primaryUri = "$DEMO_URI_PREFIX$slug/$fileName"
            val parts = listOf(
                DiscPart(
                    uriString = primaryUri,
                    fileName = fileName,
                    sizeBytes = if (extraParts.isEmpty()) sizeBytes else (sizeBytes - extraParts.sumOf { it.sizeBytes }).coerceAtLeast(1L),
                    partIndex = 0
                )
            ) + extraParts
            return GameBackup(
                id = "demo_$slug",
                gameId = gameId,
                internalTitle = title,
                displayTitle = title,
                makerCode = if (system.isNintendoDisc && gameId.length >= 6) gameId.substring(4, 6) else "",
                region = region,
                system = system,
                discNumber = 0,
                discVersion = 0,
                format = format,
                totalSizeBytes = sizeBytes,
                virtualDiscSizeBytes = virtualSizeBytes,
                isDualLayer = isDualLayer,
                parts = parts,
                primaryUriString = primaryUri,
                parentFolderUriString = "$DEMO_URI_PREFIX$slug",
                rootMountUriString = DEMO_MOUNT_URI,
                relativeFolderLabel = relativeFolder,
                wbfsSectorSizeBytes = if (format == DiscFormat.WBFS) 2 * mib.toInt() else 0,
                compressionLabel = compressionLabel,
                verificationState = verificationState,
                lastModifiedMillis = now,
                issues = issues,
                sourceType = sourceType,
                mountDisplayName = "Demo Vault"
            )
        }

        return listOf(
            // --- Wii ---
            demoEntry(
                slug = "wii_wbfs",
                gameId = "RMCP01",
                title = "Demo: Mario Kart Wii",
                system = ConsoleSystem.WII,
                format = DiscFormat.WBFS,
                fileName = "RMCP01.wbfs",
                sizeBytes = (2.6 * gib).toLong(),
                virtualSizeBytes = 4_699_979_776L,
                relativeFolder = "/wbfs/Mario Kart Wii [RMCP01]",
                verificationState = VerificationState.VERIFIED_FULL
            ),
            demoEntry(
                slug = "wii_wbfs_split",
                gameId = "RSBP01",
                title = "Demo: Super Smash Bros. Brawl (Split)",
                system = ConsoleSystem.WII,
                format = DiscFormat.WBFS,
                fileName = "RSBP01.wbfs",
                sizeBytes = (6.8 * gib).toLong(),
                virtualSizeBytes = 8_511_160_320L,
                relativeFolder = "/wbfs/Super Smash Bros. Brawl [RSBP01]",
                compressionLabel = "WBFS Split (.wbfs + .wbf1)",
                verificationState = VerificationState.VERIFIED_FULL,
                isDualLayer = true,
                extraParts = listOf(
                    DiscPart(
                        uriString = "${DEMO_URI_PREFIX}wii_wbfs_split/RSBP01.wbf1",
                        fileName = "RSBP01.wbf1",
                        sizeBytes = (2.8 * gib).toLong(),
                        partIndex = 1
                    )
                )
            ),
            demoEntry(
                slug = "wii_rvz",
                gameId = "RMGP01",
                title = "Demo: Super Mario Galaxy",
                system = ConsoleSystem.WII,
                format = DiscFormat.RVZ,
                fileName = "Super Mario Galaxy [RMGP01].rvz",
                sizeBytes = (3.1 * gib).toLong(),
                virtualSizeBytes = 4_699_979_776L,
                relativeFolder = "/Downloads/Wii",
                compressionLabel = "RVZ Zstd (Level 5)"
            ),
            demoEntry(
                slug = "wii_wia",
                gameId = "SMNP01",
                title = "Demo: New Super Mario Bros. Wii",
                system = ConsoleSystem.WII,
                format = DiscFormat.WIA,
                fileName = "New Super Mario Bros. Wii [SMNP01].wia",
                sizeBytes = (410L * mib),
                virtualSizeBytes = 4_699_979_776L,
                relativeFolder = "/Downloads/Wii",
                compressionLabel = "WIA LZMA2"
            ),
            demoEntry(
                slug = "wii_ciso",
                gameId = "RSPE01",
                title = "Demo: Wii Sports",
                system = ConsoleSystem.WII,
                format = DiscFormat.CISO,
                fileName = "Wii Sports [RSPE01].ciso",
                sizeBytes = (320L * mib),
                virtualSizeBytes = 4_699_979_776L,
                region = DiscRegion.USA,
                relativeFolder = "/Downloads/Wii",
                compressionLabel = "CISO (2 MiB blocks)"
            ),
            demoEntry(
                slug = "wii_nkit",
                gameId = "RZDP01",
                title = "Demo: Twilight Princess (NKit)",
                system = ConsoleSystem.WII,
                format = DiscFormat.NKIT,
                fileName = "Zelda Twilight Princess [RZDP01].nkit.iso",
                sizeBytes = (1.1 * gib).toLong(),
                virtualSizeBytes = 4_699_979_776L,
                relativeFolder = "/Downloads/Wii",
                compressionLabel = "NKit Scrubbed",
                verificationState = VerificationState.WARNING,
                issues = listOf("NKit ISO: Convert to clean ISO on PC first")
            ),
            demoEntry(
                slug = "wii_gcz",
                gameId = "SUKP01",
                title = "Demo: Kirby's Adventure Wii (GCZ)",
                system = ConsoleSystem.WII,
                format = DiscFormat.GCZ,
                fileName = "Kirby Adventure Wii [SUKP01].gcz",
                sizeBytes = (1.3 * gib).toLong(),
                virtualSizeBytes = 4_699_979_776L,
                relativeFolder = "/Downloads/Wii",
                compressionLabel = "GCZ Deflate (16 KiB blocks)",
                verificationState = VerificationState.WARNING,
                issues = listOf("GCZ: Optional native codec required")
            ),

            // --- GameCube ---
            demoEntry(
                slug = "gc_iso",
                gameId = "GALP01",
                title = "Demo: Super Smash Bros. Melee",
                system = ConsoleSystem.GAMECUBE,
                format = DiscFormat.ISO,
                fileName = "game.iso",
                sizeBytes = 1_459_978_240L,
                virtualSizeBytes = 1_459_978_240L,
                relativeFolder = "/games/Super Smash Bros. Melee [GALP01]",
                sourceType = StorageSourceType.USB_SD,
                verificationState = VerificationState.VERIFIED_FULL
            ),
            demoEntry(
                slug = "gc_gcm",
                gameId = "GMSP01",
                title = "Demo: Super Mario Sunshine",
                system = ConsoleSystem.GAMECUBE,
                format = DiscFormat.GCM,
                fileName = "Super Mario Sunshine [GMSP01].gcm",
                sizeBytes = 1_459_978_240L,
                virtualSizeBytes = 1_459_978_240L,
                relativeFolder = "/Downloads/GameCube",
                compressionLabel = "GCM → Nintendont ISO"
            ),
            demoEntry(
                slug = "gc_rvz",
                gameId = "GZLP01",
                title = "Demo: Zelda The Wind Waker",
                system = ConsoleSystem.GAMECUBE,
                format = DiscFormat.RVZ,
                fileName = "Wind Waker [GZLP01].rvz",
                sizeBytes = (920L * mib),
                virtualSizeBytes = 1_459_978_240L,
                relativeFolder = "/Downloads/GameCube",
                compressionLabel = "RVZ Zstd (Level 5)"
            ),

            // --- Homebrew / Channels ---
            demoEntry(
                slug = "hbw_wad",
                gameId = "WADUNEO",
                title = "Demo: USB Loader GX Forwarder",
                system = ConsoleSystem.WAD,
                format = DiscFormat.WAD,
                fileName = "USBLoaderGX_UNEO.wad",
                sizeBytes = 4L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/wad",
                compressionLabel = ".wad (WiiWare / Virtual Console)",
                sourceType = StorageSourceType.USB_SD
            ),
            demoEntry(
                slug = "hbw_dol",
                gameId = "HBWDOL",
                title = "Demo: Nintendont Loader",
                system = ConsoleSystem.HOMEBREW,
                format = DiscFormat.HOMEBREW,
                fileName = "boot.dol",
                sizeBytes = 2L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/apps/nintendont",
                compressionLabel = ".dol (Homebrew Channel)",
                sourceType = StorageSourceType.USB_SD
            ),

            // --- Retro Emulators ---
            demoEntry(
                slug = "emu_n64",
                gameId = "N64D01",
                title = "Demo: Super Mario 64",
                system = ConsoleSystem.N64,
                format = DiscFormat.ROM,
                fileName = "Super Mario 64.z64",
                sizeBytes = 8L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/not64/roms",
                compressionLabel = ".z64 (Not64 / Wii64)"
            ),
            demoEntry(
                slug = "emu_snes",
                gameId = "SNSD01",
                title = "Demo: Super Mario World",
                system = ConsoleSystem.SNES,
                format = DiscFormat.ROM,
                fileName = "Super Mario World.sfc",
                sizeBytes = 512L * 1024L,
                region = DiscRegion.FREE,
                relativeFolder = "/snes9xgx/roms",
                compressionLabel = ".sfc (Snes9x GX)"
            ),
            demoEntry(
                slug = "emu_nes",
                gameId = "NESD01",
                title = "Demo: Super Mario Bros. 3",
                system = ConsoleSystem.NES,
                format = DiscFormat.ROM,
                fileName = "Super Mario Bros. 3.nes",
                sizeBytes = 384L * 1024L,
                region = DiscRegion.FREE,
                relativeFolder = "/fceugx/roms",
                compressionLabel = ".nes (FCE Ultra GX)"
            ),
            demoEntry(
                slug = "emu_gba",
                gameId = "GBAD01",
                title = "Demo: Mario Kart Super Circuit",
                system = ConsoleSystem.GBA_GB,
                format = DiscFormat.ROM,
                fileName = "Mario Kart Super Circuit.gba",
                sizeBytes = 4L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/vbagx/roms",
                compressionLabel = ".gba (VBA GX / mGBA)"
            ),
            demoEntry(
                slug = "emu_sega",
                gameId = "SEGD01",
                title = "Demo: Sonic the Hedgehog 2",
                system = ConsoleSystem.SEGA,
                format = DiscFormat.ROM,
                fileName = "Sonic the Hedgehog 2.md",
                sizeBytes = 1L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/genplus/roms",
                compressionLabel = ".md (Genesis Plus GX)"
            ),
            demoEntry(
                slug = "emu_ps1_chd",
                gameId = "PS1D01",
                title = "Demo: Crash Bandicoot (CHD)",
                system = ConsoleSystem.PS1,
                format = DiscFormat.CHD,
                fileName = "Crash Bandicoot.chd",
                sizeBytes = 240L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/wiisx/isos",
                compressionLabel = "PS1 (CHD)"
            ),
            demoEntry(
                slug = "emu_zip",
                gameId = "ARCD01",
                title = "Demo: Metal Slug Archive (ZIP)",
                system = ConsoleSystem.ARCADE,
                format = DiscFormat.ZIP_ROM,
                fileName = "mslug.zip",
                sizeBytes = 18L * mib,
                region = DiscRegion.FREE,
                relativeFolder = "/roms/arcade",
                compressionLabel = "ZIP (Arcade ROMset)"
            )
        )
    }
}
