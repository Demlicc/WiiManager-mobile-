package com.example.model

enum class StorageSourceType(val label: String, val shortBadge: String) {
    INTERNAL("Interner Speicher", "INTERN"),
    USB_SD("USB / SD-Karte", "USB / SD")
}

enum class AppThemeMode(val label: String, val subtitle: String) {
    WII_BLACK("Wii Black", "Graphit & Cyan (Standard)"),
    WII_WHITE("Wii White", "Classic Menü-Weiß")
}

enum class AppLanguage(val code: String, val nativeLabel: String) {
    SYSTEM("system", "System Default"),
    EN("en", "English"),
    DE("de", "Deutsch"),
    ES("es", "Español"),
    FR("fr", "Français"),
    IT("it", "Italiano"),
    PT("pt", "Português");

    companion object {
        fun fromCode(code: String?): AppLanguage {
            val clean = code?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.code == clean || it.name.equals(clean, ignoreCase = true) }
                ?: SYSTEM
        }
    }
}

data class MountedFolder(
    val uriString: String,
    val displayName: String,
    val addedAtMillis: Long = System.currentTimeMillis(),
    val sourceType: StorageSourceType = StorageSourceType.INTERNAL
)

/**
 * Per-emulator customization for any built-in Wii emulator (custom USB/SD target path and ZIP auto-extract).
 */
data class EmulatorOverride(
    val targetPath: String = "",
    val autoExtractZip: Boolean = true
)

/**
 * User-defined custom emulator entry configured under Tools -> Systeme & Emulatoren.
 */
data class CustomEmulatorConfig(
    val id: String,
    val name: String,
    val extensions: List<String>,
    val targetPath: String,
    val autoExtractZip: Boolean = true,
    val enabled: Boolean = true
) {
    val normalizedExtensions: Set<String>
        get() = extensions
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    val displayTargetPath: String
        get() = EmulatorPathRules.normalizeTargetPath(targetPath)
}

object EmulatorPathRules {
    val DEFAULT_ENABLED_SYSTEMS: Set<String> = ConsoleSystem.BUILT_IN_SELECTABLE
        .map { it.name }
        .toSet()

    fun parseTargetPathSegments(rawPath: String): List<String> {
        return rawPath
            .replace('\\', '/')
            .split('/')
            .map { seg ->
                seg.replace(Regex("[\\\\:*?\"<>|\\p{Cntrl}]"), "").trim()
            }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
    }

    fun normalizeTargetPath(rawPath: String): String {
        val segments = parseTargetPathSegments(rawPath)
        return if (segments.isEmpty()) "/roms/" else "/${segments.joinToString("/")}/"
    }

    fun parseExtensionsInput(rawInput: String): List<String> {
        return rawInput
            .split(',', ';', ' ', '\n', '\t')
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() } }
            .distinct()
    }
}

data class AppSettings(
    val mountedFolders: List<MountedFolder> = emptyList(),
    val targetDriveUri: String? = null,
    val targetDriveName: String? = null,
    val defaultSplitPreset: SplitPreset = SplitPreset.FAT32_4GB,
    val customSplitSizeMb: Int = 2048,
    val scrubEmptyBlocksOnWbfs: Boolean = true,
    val scrubUpdatePartitions: Boolean = false,
    val wbfsSectorShift: Int = 21, // 1 << 21 = 2 MiB (Single Layer standard)
    val ioBufferSizeKb: Int = 4096, // 4 MiB high-throughput streaming buffer
    val defaultConvertWiiIsoToWbfs: Boolean = true,
    val autoConvertAndFormat: Boolean = true,
    val defaultVerifyAfterTransfer: Boolean = false,
    val hasSeenOnboarding: Boolean = false,
    val useWii64Folder: Boolean = false,
    val autoExtractRetroZipOnTransfer: Boolean = true,
    val enabledSystems: Set<String> = EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS,
    val emulatorOverrides: Map<String, EmulatorOverride> = emptyMap(),
    val customEmulators: List<CustomEmulatorConfig> = emptyList(),
    val themeMode: AppThemeMode = AppThemeMode.WII_BLACK,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val demoLibraryEnabled: Boolean = false,
    val customHomebrewRepos: List<CustomHomebrewRepo> = emptyList(),
    val autoCheckUpdates: Boolean = true,
    val skippedUpdateKey: String? = null,
    val lastUpdateCheckMs: Long = 0L,
    val wiiIpAddress: String = "",
    val wiiPort: Int = 4299,
    val homebrewFeatureEnabled: Boolean = true
) {
    fun resolveMaxSplitBytes(): Long {
        return when (defaultSplitPreset) {
            SplitPreset.CUSTOM -> {
                val raw = customSplitSizeMb.coerceAtLeast(64).toLong() * 1024L * 1024L
                // Align to 32 KiB boundary for FAT32/WBFS cluster friendliness
                (raw / 32768L) * 32768L
            }
            else -> defaultSplitPreset.maxBytes
        }
    }

    fun isSystemEnabled(system: ConsoleSystem): Boolean {
        return when (system) {
            ConsoleSystem.HOMEBREW -> homebrewFeatureEnabled
            ConsoleSystem.CUSTOM_EMU -> customEmulators.any { it.enabled }
            ConsoleSystem.UNKNOWN -> true
            else -> system.name in enabledSystems
        }
    }

    fun isBackupSystemEnabled(backup: GameBackup): Boolean {
        if (backup.system == ConsoleSystem.CUSTOM_EMU) {
            val id = backup.customEmulatorId ?: return customEmulators.any { it.enabled }
            return customEmulators.firstOrNull { it.id == id }?.enabled ?: false
        }
        return isSystemEnabled(backup.system)
    }

    fun activeCustomEmulators(): List<CustomEmulatorConfig> =
        customEmulators.filter { it.enabled }

    fun findCustomEmulator(id: String?): CustomEmulatorConfig? =
        if (id.isNullOrBlank()) null else customEmulators.firstOrNull { it.id == id }

    /**
     * Builds the dynamic Library filter chips containing ONLY enabled built-in systems
     * and enabled user-defined custom emulators, plus utility filters.
     */
    fun buildVisibleLibraryFilters(): List<LibraryFilterOption> = buildList {
        add(LibraryFilterOption(LibraryFilterOption.KEY_ALL, "Alle"))
        ConsoleSystem.BUILT_IN_SELECTABLE.forEach { sys ->
            if (sys.name in enabledSystems) {
                add(LibraryFilterOption(sys.name, sys.label))
            }
        }
        customEmulators.filter { it.enabled }.forEach { custom ->
            add(LibraryFilterOption(LibraryFilterOption.customKey(custom.id), custom.name))
        }
        add(LibraryFilterOption(LibraryFilterOption.KEY_SPLIT_ONLY, "Split Sets"))
        add(LibraryFilterOption(LibraryFilterOption.KEY_ISSUES_ONLY, "Warnungen"))
    }
}
