package com.example.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppSettings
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
        val DEFAULT_VERIFY_TRANSFER = booleanPreferencesKey("default_verify_transfer")
        val HAS_SEEN_ONBOARDING = booleanPreferencesKey("has_seen_onboarding")
    }

    val settingsFlow: Flow<AppSettings> = context.tinyWiiDataStore.data.map { prefs ->
        val rawFolders = prefs[Keys.MOUNTED_FOLDERS].orEmpty()
        val folders = parseMountedFolders(rawFolders)
        val splitPreset = prefs[Keys.SPLIT_PRESET]?.let { name ->
            SplitPreset.entries.firstOrNull { it.name == name }
        } ?: SplitPreset.FAT32_4GB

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
            defaultVerifyAfterTransfer = prefs[Keys.DEFAULT_VERIFY_TRANSFER] ?: false,
            hasSeenOnboarding = prefs[Keys.HAS_SEEN_ONBOARDING] ?: false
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
}
