package com.example.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.io.LocaleHelper
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.EmulatorOverride
import com.example.model.EmulatorPathRules
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSourceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tinyWiiDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tinywii_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val MOUNTED_FOLDERS = stringPreferencesKey("mounted_folders_serialized")
        val TARGET_URI = stringPreferencesKey("target_drive_uri")
        val TARGET_NAME = stringPreferencesKey("target_drive_name")
        val SPLIT_PRESET = stringPreferencesKey("split_preset")
        val CUSTOM_SPLIT_MB = intPreferencesKey("custom_split_mb")
        val SCRUB_EMPTY = booleanPreferencesKey("scrub_empty_blocks")
        val SCRUB_UPDATE = booleanPreferencesKey("scrub_update_partitions")
        val WBFS_SHIFT = intPreferencesKey("wbfs_sector_shift")
        val BUFFER_KB = intPreferencesKey("io_buffer_kb")
        val DEFAULT_CONVERT_WBFS = booleanPreferencesKey("default_convert_wbfs")
        val AUTO_CONVERT_AND_FORMAT = booleanPreferencesKey("auto_convert_and_format")
        val DEFAULT_VERIFY_TRANSFER = booleanPreferencesKey("default_verify_transfer")
        val HAS_SEEN_ONBOARDING = booleanPreferencesKey("has_seen_onboarding")
        val USE_WII64_FOLDER = booleanPreferencesKey("use_wii64_folder")
        val AUTO_EXTRACT_RETRO_ZIP = booleanPreferencesKey("auto_extract_retro_zip")
        val ENABLED_SYSTEMS = stringPreferencesKey("enabled_systems_serialized")
        val EMULATOR_OVERRIDES = stringPreferencesKey("emulator_overrides_serialized")
        val CUSTOM_EMULATORS = stringPreferencesKey("custom_emulators_serialized")
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
        val APP_LANGUAGE = stringPreferencesKey("app_language_code")
        val DEMO_LIBRARY_ENABLED = booleanPreferencesKey("demo_library_enabled")
        val CUSTOM_HOMEBREW_REPOS = stringPreferencesKey("custom_homebrew_repos_serialized")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val SKIPPED_UPDATE_KEY = stringPreferencesKey("skipped_update_key")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val WII_IP_ADDRESS = stringPreferencesKey("wii_ip_address")
        val WII_PORT = intPreferencesKey("wii_port")
        val HOMEBREW_FEATURE_ENABLED = booleanPreferencesKey("homebrew_feature_enabled")
    }

    val settingsFlow: Flow<AppSettings> = context.tinyWiiDataStore.data.map { prefs ->
        val rawFolders = prefs[Keys.MOUNTED_FOLDERS].orEmpty()
        val folders = parseMountedFolders(rawFolders)
        val splitPreset = prefs[Keys.SPLIT_PRESET]?.let { name ->
            SplitPreset.entries.firstOrNull { it.name == name }
        } ?: SplitPreset.FAT32_4GB

        val enabledSystems = prefs[Keys.ENABLED_SYSTEMS]?.let { raw ->
            parseEnabledSystems(raw)
        } ?: EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS

        val overrides = parseEmulatorOverrides(prefs[Keys.EMULATOR_OVERRIDES].orEmpty())
        val customEmulators = parseCustomEmulators(prefs[Keys.CUSTOM_EMULATORS].orEmpty())
        val themeMode = prefs[Keys.THEME_MODE]?.let { raw ->
            AppThemeMode.entries.firstOrNull { it.name == raw }
        } ?: AppThemeMode.WII_BLACK
        val appLanguage = AppLanguage.fromCode(prefs[Keys.APP_LANGUAGE])

        AppSettings(
            mountedFolders = folders,
            targetDriveUri = prefs[Keys.TARGET_URI],
            targetDriveName = prefs[Keys.TARGET_NAME],
            defaultSplitPreset = splitPreset,
            customSplitSizeMb = prefs[Keys.CUSTOM_SPLIT_MB] ?: 2048,
            scrubEmptyBlocksOnWbfs = prefs[Keys.SCRUB_EMPTY] ?: true,
            scrubUpdatePartitions = prefs[Keys.SCRUB_UPDATE] ?: false,
            wbfsSectorShift = prefs[Keys.WBFS_SHIFT] ?: 21,
            ioBufferSizeKb = (prefs[Keys.BUFFER_KB] ?: 4096).coerceIn(1024, 8192),
            defaultConvertWiiIsoToWbfs = prefs[Keys.DEFAULT_CONVERT_WBFS] ?: true,
            autoConvertAndFormat = prefs[Keys.AUTO_CONVERT_AND_FORMAT] ?: true,
            defaultVerifyAfterTransfer = prefs[Keys.DEFAULT_VERIFY_TRANSFER] ?: false,
            hasSeenOnboarding = prefs[Keys.HAS_SEEN_ONBOARDING] ?: false,
            useWii64Folder = prefs[Keys.USE_WII64_FOLDER] ?: false,
            autoExtractRetroZipOnTransfer = prefs[Keys.AUTO_EXTRACT_RETRO_ZIP] ?: true,
            enabledSystems = enabledSystems,
            emulatorOverrides = overrides,
            customEmulators = customEmulators,
            themeMode = themeMode,
            appLanguage = appLanguage,
            demoLibraryEnabled = prefs[Keys.DEMO_LIBRARY_ENABLED] ?: false,
            customHomebrewRepos = parseCustomHomebrewRepos(prefs[Keys.CUSTOM_HOMEBREW_REPOS].orEmpty()),
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            skippedUpdateKey = prefs[Keys.SKIPPED_UPDATE_KEY]?.takeIf { it.isNotBlank() },
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            wiiIpAddress = prefs[Keys.WII_IP_ADDRESS].orEmpty().trim(),
            wiiPort = (prefs[Keys.WII_PORT] ?: 4299).coerceIn(1, 65535),
            homebrewFeatureEnabled = prefs[Keys.HOMEBREW_FEATURE_ENABLED] ?: true
        )
    }

    suspend fun addMountedFolder(folder: MountedFolder) {
        context.tinyWiiDataStore.edit { prefs ->
            val current = parseMountedFolders(prefs[Keys.MOUNTED_FOLDERS].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.uriString == folder.uriString }
            if (idx < 0) {
                current.add(folder)
            } else {
                current[idx] = current[idx].copy(
                    displayName = folder.displayName,
                    sourceType = folder.sourceType
                )
            }
            prefs[Keys.MOUNTED_FOLDERS] = serializeMountedFolders(current)
        }
    }

    suspend fun updateMountSourceType(uriString: String, sourceType: StorageSourceType) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseMountedFolders(prefs[Keys.MOUNTED_FOLDERS].orEmpty()).map { folder ->
                if (folder.uriString == uriString) folder.copy(sourceType = sourceType) else folder
            }
            prefs[Keys.MOUNTED_FOLDERS] = serializeMountedFolders(updated)
        }
    }

    suspend fun removeMountedFolder(uriString: String) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseMountedFolders(prefs[Keys.MOUNTED_FOLDERS].orEmpty())
                .filterNot { it.uriString == uriString }
            prefs[Keys.MOUNTED_FOLDERS] = serializeMountedFolders(updated)
            if (prefs[Keys.TARGET_URI] == uriString) {
                prefs.remove(Keys.TARGET_URI)
                prefs.remove(Keys.TARGET_NAME)
            }
        }
    }

    suspend fun setTargetDrive(uriString: String?, displayName: String?) {
        context.tinyWiiDataStore.edit { prefs ->
            if (uriString == null) {
                prefs.remove(Keys.TARGET_URI)
                prefs.remove(Keys.TARGET_NAME)
            } else {
                prefs[Keys.TARGET_URI] = uriString
                prefs[Keys.TARGET_NAME] = displayName ?: "Target Drive"
            }
        }
    }

    suspend fun updateSplitPreset(preset: SplitPreset, customMb: Int? = null) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.SPLIT_PRESET] = preset.name
            if (customMb != null) {
                prefs[Keys.CUSTOM_SPLIT_MB] = customMb.coerceIn(64, 16_384)
            }
        }
    }

    suspend fun updateConversionOptions(
        scrubEmpty: Boolean,
        scrubUpdate: Boolean,
        wbfsShift: Int,
        bufferKb: Int
    ) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.SCRUB_EMPTY] = scrubEmpty
            prefs[Keys.SCRUB_UPDATE] = scrubUpdate
            prefs[Keys.WBFS_SHIFT] = wbfsShift.coerceIn(21, 23)
            prefs[Keys.BUFFER_KB] = bufferKb.coerceIn(1024, 8192)
        }
    }

    suspend fun updateTransferDefaults(
        convertWiiIsoToWbfs: Boolean,
        verifyAfterTransfer: Boolean
    ) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_CONVERT_WBFS] = convertWiiIsoToWbfs
            prefs[Keys.DEFAULT_VERIFY_TRANSFER] = verifyAfterTransfer
        }
    }

    suspend fun setOnboardingSeen(seen: Boolean = true) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_ONBOARDING] = seen
        }
    }

    suspend fun updateEmulatorSettings(
        useWii64Folder: Boolean,
        autoExtractRetroZipOnTransfer: Boolean
    ) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.USE_WII64_FOLDER] = useWii64Folder
            prefs[Keys.AUTO_EXTRACT_RETRO_ZIP] = autoExtractRetroZipOnTransfer
        }
    }

    suspend fun updateAutoConvertAndFormat(enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.AUTO_CONVERT_AND_FORMAT] = enabled
        }
    }

    suspend fun updateThemeMode(mode: AppThemeMode) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun updateAppLanguage(language: AppLanguage) {
        LocaleHelper.saveLanguage(context, language)
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.APP_LANGUAGE] = language.code
        }
    }

    suspend fun updateDemoLibraryEnabled(enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.DEMO_LIBRARY_ENABLED] = enabled
        }
    }

    suspend fun upsertCustomHomebrewRepo(repo: com.example.model.CustomHomebrewRepo) {
        context.tinyWiiDataStore.edit { prefs ->
            val current = parseCustomHomebrewRepos(prefs[Keys.CUSTOM_HOMEBREW_REPOS].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == repo.id }
            if (idx >= 0) current[idx] = repo else current.add(repo)
            prefs[Keys.CUSTOM_HOMEBREW_REPOS] = serializeCustomHomebrewRepos(current)
        }
    }

    suspend fun toggleCustomHomebrewRepoEnabled(id: String, enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseCustomHomebrewRepos(prefs[Keys.CUSTOM_HOMEBREW_REPOS].orEmpty()).map { repo ->
                if (repo.id == id) repo.copy(enabled = enabled) else repo
            }
            prefs[Keys.CUSTOM_HOMEBREW_REPOS] = serializeCustomHomebrewRepos(updated)
        }
    }

    suspend fun deleteCustomHomebrewRepo(id: String) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseCustomHomebrewRepos(prefs[Keys.CUSTOM_HOMEBREW_REPOS].orEmpty())
                .filterNot { it.id == id }
            prefs[Keys.CUSTOM_HOMEBREW_REPOS] = serializeCustomHomebrewRepos(updated)
        }
    }

    suspend fun updateAutoCheckUpdates(enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun setSkippedUpdateKey(updateKey: String?) {
        context.tinyWiiDataStore.edit { prefs ->
            if (updateKey.isNullOrBlank()) {
                prefs.remove(Keys.SKIPPED_UPDATE_KEY)
            } else {
                prefs[Keys.SKIPPED_UPDATE_KEY] = updateKey
            }
        }
    }

    suspend fun setLastUpdateCheckMs(timestampMs: Long) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.LAST_UPDATE_CHECK_MS] = timestampMs
        }
    }

    suspend fun updateWiiConnection(ipAddress: String, port: Int) {
        context.tinyWiiDataStore.edit { prefs ->
            val cleanIp = ipAddress.trim()
            if (cleanIp.isEmpty()) {
                prefs.remove(Keys.WII_IP_ADDRESS)
            } else {
                prefs[Keys.WII_IP_ADDRESS] = cleanIp
            }
            prefs[Keys.WII_PORT] = port.coerceIn(1, 65535)
        }
    }

    suspend fun updateHomebrewFeatureEnabled(enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.HOMEBREW_FEATURE_ENABLED] = enabled
        }
    }

    suspend fun updateEnabledSystems(
        enabledSystems: Set<String>,
        disableCustomEmulators: Boolean = false
    ) {
        context.tinyWiiDataStore.edit { prefs ->
            prefs[Keys.ENABLED_SYSTEMS] = serializeEnabledSystems(enabledSystems)
            if (disableCustomEmulators) {
                val updatedCustom = parseCustomEmulators(prefs[Keys.CUSTOM_EMULATORS].orEmpty())
                    .map { it.copy(enabled = false) }
                prefs[Keys.CUSTOM_EMULATORS] = serializeCustomEmulators(updatedCustom)
            }
        }
    }

    suspend fun setOnlyWiiMode() {
        updateEnabledSystems(
            enabledSystems = setOf(ConsoleSystem.WII.name),
            disableCustomEmulators = true
        )
    }

    suspend fun toggleSystemEnabled(system: ConsoleSystem, enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            val current = prefs[Keys.ENABLED_SYSTEMS]?.let { parseEnabledSystems(it) }
                ?: EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS
            val updated = if (enabled) current + system.name else current - system.name
            prefs[Keys.ENABLED_SYSTEMS] = serializeEnabledSystems(updated)
        }
    }

    suspend fun updateEmulatorOverride(
        system: ConsoleSystem,
        targetPath: String,
        autoExtractZip: Boolean
    ) {
        val cleanPath = EmulatorPathRules.normalizeTargetPath(targetPath)
        context.tinyWiiDataStore.edit { prefs ->
            val current = parseEmulatorOverrides(prefs[Keys.EMULATOR_OVERRIDES].orEmpty()).toMutableMap()
            current[system.name] = EmulatorOverride(
                targetPath = cleanPath,
                autoExtractZip = autoExtractZip
            )
            prefs[Keys.EMULATOR_OVERRIDES] = serializeEmulatorOverrides(current)
            if (system == ConsoleSystem.N64) {
                prefs[Keys.USE_WII64_FOLDER] = cleanPath.equals("/wii64/roms/", ignoreCase = true)
            }
        }
    }

    suspend fun upsertCustomEmulator(config: CustomEmulatorConfig) {
        val sanitized = config.copy(
            name = config.name.replace("\t", " ").replace("\n", " ").trim(),
            extensions = config.extensions
                .map { it.trim().trimStart('.').lowercase() }
                .filter { it.isNotEmpty() }
                .distinct(),
            targetPath = EmulatorPathRules.normalizeTargetPath(config.targetPath)
        )
        context.tinyWiiDataStore.edit { prefs ->
            val current = parseCustomEmulators(prefs[Keys.CUSTOM_EMULATORS].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == sanitized.id }
            if (idx >= 0) {
                current[idx] = sanitized
            } else {
                current.add(sanitized)
            }
            prefs[Keys.CUSTOM_EMULATORS] = serializeCustomEmulators(current)
        }
    }

    suspend fun toggleCustomEmulatorEnabled(id: String, enabled: Boolean) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseCustomEmulators(prefs[Keys.CUSTOM_EMULATORS].orEmpty()).map { item ->
                if (item.id == id) item.copy(enabled = enabled) else item
            }
            prefs[Keys.CUSTOM_EMULATORS] = serializeCustomEmulators(updated)
        }
    }

    suspend fun deleteCustomEmulator(id: String) {
        context.tinyWiiDataStore.edit { prefs ->
            val updated = parseCustomEmulators(prefs[Keys.CUSTOM_EMULATORS].orEmpty())
                .filterNot { it.id == id }
            prefs[Keys.CUSTOM_EMULATORS] = serializeCustomEmulators(updated)
        }
    }

    private fun serializeMountedFolders(list: List<MountedFolder>): String {
        return list.joinToString("\n") { folder ->
            val safeName = folder.displayName.replace("\t", " ").replace("\n", " ")
            "${folder.uriString}\t$safeName\t${folder.addedAtMillis}\t${folder.sourceType.name}"
        }
    }

    private fun parseMountedFolders(raw: String): List<MountedFolder> {
        if (raw.isBlank()) return emptyList()
        return raw.lines()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.isEmpty() || parts[0].isBlank()) return@mapNotNull null
                val parsedSource = parts.getOrNull(3)?.let { rawType ->
                    StorageSourceType.entries.firstOrNull { it.name == rawType }
                } ?: StorageSourceType.INTERNAL
                MountedFolder(
                    uriString = parts[0],
                    displayName = parts.getOrNull(1)?.ifBlank { "Folder" } ?: "Folder",
                    addedAtMillis = parts.getOrNull(2)?.toLongOrNull() ?: 0L,
                    sourceType = parsedSource
                )
            }
    }

    companion object {
        private const val EMPTY_SET_SENTINEL = "__NONE__"

        fun serializeEnabledSystems(enabled: Set<String>): String {
            if (enabled.isEmpty()) return EMPTY_SET_SENTINEL
            return enabled.sorted().joinToString(",")
        }

        fun parseEnabledSystems(raw: String): Set<String> {
            if (raw.isBlank()) return EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS
            if (raw.trim() == EMPTY_SET_SENTINEL) return emptySet()
            val validNames = ConsoleSystem.BUILT_IN_SELECTABLE.map { it.name }.toSet()
            return raw.split(',')
                .map { it.trim() }
                .filter { it in validNames }
                .toSet()
        }

        fun serializeEmulatorOverrides(map: Map<String, EmulatorOverride>): String {
            return map.entries.joinToString("\n") { (sysName, ov) ->
                val safePath = ov.targetPath.replace("\t", "").replace("\n", "").trim()
                "$sysName\t$safePath\t${ov.autoExtractZip}"
            }
        }

        fun parseEmulatorOverrides(raw: String): Map<String, EmulatorOverride> {
            if (raw.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, EmulatorOverride>()
            raw.lines().filter { it.isNotBlank() }.forEach { line ->
                val parts = line.split("\t")
                val sysName = parts.getOrNull(0)?.trim().orEmpty()
                if (sysName.isNotEmpty()) {
                    val path = parts.getOrNull(1)?.trim().orEmpty()
                    val autoExtract = parts.getOrNull(2)?.toBooleanStrictOrNull() ?: true
                    out[sysName] = EmulatorOverride(targetPath = path, autoExtractZip = autoExtract)
                }
            }
            return out
        }

        fun serializeCustomEmulators(list: List<CustomEmulatorConfig>): String {
            return list.joinToString("\n") { cfg ->
                val safeId = cfg.id.replace("\t", "").replace("\n", "").trim()
                val safeName = cfg.name.replace("\t", " ").replace("\n", " ").trim()
                val safeExts = cfg.normalizedExtensions.sorted().joinToString(",")
                val safePath = cfg.displayTargetPath.replace("\t", "").replace("\n", "")
                "$safeId\t$safeName\t$safeExts\t$safePath\t${cfg.autoExtractZip}\t${cfg.enabled}"
            }
        }

        fun parseCustomEmulators(raw: String): List<CustomEmulatorConfig> {
            if (raw.isBlank()) return emptyList()
            return raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split("\t")
                val id = parts.getOrNull(0)?.trim().orEmpty()
                val name = parts.getOrNull(1)?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                val exts = EmulatorPathRules.parseExtensionsInput(parts.getOrNull(2).orEmpty())
                val path = EmulatorPathRules.normalizeTargetPath(parts.getOrNull(3).orEmpty())
                val autoExtract = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: true
                val enabled = parts.getOrNull(5)?.toBooleanStrictOrNull() ?: true
                CustomEmulatorConfig(
                    id = id,
                    name = name,
                    extensions = exts,
                    targetPath = path,
                    autoExtractZip = autoExtract,
                    enabled = enabled
                )
            }
        }

        fun serializeCustomHomebrewRepos(list: List<com.example.model.CustomHomebrewRepo>): String {
            return list.joinToString("\n") { repo ->
                val safeId = repo.id.replace("\t", "").replace("\n", "").trim()
                val safeName = repo.name.replace("\t", " ").replace("\n", " ").trim()
                val safeUrl = repo.url.replace("\t", "").replace("\n", "").trim()
                val safeApi = repo.resolvedApiUrl.orEmpty().replace("\t", "").replace("\n", "").trim()
                "$safeId\t$safeName\t$safeUrl\t${repo.enabled}\t${repo.repoType.name}\t$safeApi\t${repo.isWiiUOnly}"
            }
        }

        fun parseCustomHomebrewRepos(raw: String): List<com.example.model.CustomHomebrewRepo> {
            if (raw.isBlank()) return emptyList()
            return raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split("\t")
                val id = parts.getOrNull(0)?.trim().orEmpty()
                val name = parts.getOrNull(1)?.trim().orEmpty()
                val url = parts.getOrNull(2)?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty() || url.isEmpty()) return@mapNotNull null
                val enabled = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: true
                val repoType = com.example.model.HomebrewRepoType.fromStored(parts.getOrNull(4))
                val resolvedApiUrl = parts.getOrNull(5)?.trim()?.takeIf { it.isNotBlank() }
                val isWiiUOnly = parts.getOrNull(6)?.toBooleanStrictOrNull() ?: false
                com.example.model.CustomHomebrewRepo(
                    id = id,
                    name = name,
                    url = url,
                    enabled = enabled,
                    repoType = repoType,
                    resolvedApiUrl = resolvedApiUrl,
                    isWiiUOnly = isWiiUOnly
                )
            }
        }
    }
}
