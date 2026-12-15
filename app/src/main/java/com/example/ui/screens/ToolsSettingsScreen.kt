package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.GameBackup
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSpaceInfo
import com.example.model.WadFileInfo
import com.example.ui.screens.tools.ToolsCheatsSection
import com.example.ui.screens.tools.ToolsCoversCreditsSection
import com.example.ui.screens.tools.ToolsSectionFilter
import com.example.ui.screens.tools.ToolsSystemsEmulatorsSection
import com.example.ui.screens.tools.ToolsTransferSection
import com.example.ui.screens.tools.ToolsWadSection
import com.example.viewmodel.ToolsUiState

@Composable
fun ToolsSettingsScreen(
    settings: AppSettings,
    toolsState: ToolsUiState,
    backups: List<GameBackup>,
    cachedCoversCount: Int,
    targetStorageSpace: StorageSpaceInfo?,
    duplicateGameIds: Map<String, List<GameBackup>>,
    onMountFolder: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onSetMountAsTarget: (MountedFolder) -> Unit,
    onToggleMountSourceType: (MountedFolder) -> Unit,
    onRemoveMount: (String) -> Unit,
    onUpdateSplitPreset: (SplitPreset, Int?) -> Unit,
    onUpdateConversionOptions: (Boolean, Boolean, Int, Int) -> Unit,
    onUpdateTransferDefaults: (Boolean, Boolean) -> Unit,
    onUpdateAutoConvertAndFormat: (Boolean) -> Unit,
    onToggleSystemEnabled: (ConsoleSystem, Boolean) -> Unit,
    onUpdateEnabledSystems: (Set<String>) -> Unit,
    onSelectOnlyWii: () -> Unit,
    onUpdateEmulatorOverride: (ConsoleSystem, String, Boolean) -> Unit,
    onUpsertCustomEmulator: (CustomEmulatorConfig) -> Unit,
    onToggleCustomEmulatorEnabled: (String, Boolean) -> Unit,
    onDeleteCustomEmulator: (String) -> Unit,
    onExportGameList: (asCsv: Boolean) -> Unit,
    onCheckMq1Paths: () -> Unit,
    onPickWadFile: () -> Unit,
    onPickWadPartsForMerge: () -> Unit,
    onSelectWad: (WadFileInfo) -> Unit,
    onSplitWadChunks: (WadFileInfo, Uri, String, Int) -> Unit,
    onUnpackWad: (WadFileInfo, Uri, String) -> Unit,
    onOpenCheatManager: (String, String) -> Unit,
    onFetchAllCovers: () -> Unit,
    onOpenOnboardingGuide: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSection by rememberSaveable { mutableStateOf(ToolsSectionFilter.ALL) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Tools & Einstellungen", style = MaterialTheme.typography.titleLarge)

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(ToolsSectionFilter.entries) { filter ->
                FilterChip(
                    selected = selectedSection == filter,
                    onClick = { selectedSection = filter },
                    label = { Text(filter.label) },
                    modifier = Modifier.testTag("tools_filter_${filter.name.lowercase()}")
                )
            }
        }

        if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.SYSTEMS) {
            ToolsSystemsEmulatorsSection(
                settings = settings,
                onToggleSystemEnabled = onToggleSystemEnabled,
                onUpdateEnabledSystems = onUpdateEnabledSystems,
                onSelectOnlyWii = onSelectOnlyWii,
                onUpdateEmulatorOverride = onUpdateEmulatorOverride,
                onUpsertCustomEmulator = onUpsertCustomEmulator,
                onToggleCustomEmulatorEnabled = onToggleCustomEmulatorEnabled,
                onDeleteCustomEmulator = onDeleteCustomEmulator
            )
        }

        if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.TRANSFER) {
            ToolsTransferSection(
                settings = settings,
                targetStorageSpace = targetStorageSpace,
                duplicateGameIds = duplicateGameIds,
                backupCount = backups.size,
                onMountFolder = onMountFolder,
                onPickTargetDrive = onPickTargetDrive,
                onSetMountAsTarget = onSetMountAsTarget,
                onToggleMountSourceType = onToggleMountSourceType,
                onRemoveMount = onRemoveMount,
                onUpdateSplitPreset = onUpdateSplitPreset,
                onUpdateConversionOptions = onUpdateConversionOptions,
                onUpdateTransferDefaults = onUpdateTransferDefaults,
                onUpdateAutoConvertAndFormat = onUpdateAutoConvertAndFormat,
                onExportGameList = onExportGameList,
                onCheckMq1Paths = onCheckMq1Paths
            )
        }

        if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.WAD) {
            ToolsWadSection(
                scannedWads = toolsState.scannedWads,
                activeWad = toolsState.activeWad,
                settings = settings,
                onPickWadFile = onPickWadFile,
                onPickWadPartsForMerge = onPickWadPartsForMerge,
                onSelectWad = onSelectWad,
                onPickTargetDest = onPickTargetDest,
                onSplitWadChunks = onSplitWadChunks,
                onUnpackWad = onUnpackWad
            )
        }

        if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.CHEATS) {
            ToolsCheatsSection(
                backups = backups,
                savedCheatSets = toolsState.savedCheatSets,
                onOpenCheatManager = onOpenCheatManager
            )
        }

        if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.COVERS_INFO) {
            ToolsCoversCreditsSection(
                cachedCoversCount = cachedCoversCount,
                onFetchAllCovers = onFetchAllCovers,
                onOpenOnboardingGuide = onOpenOnboardingGuide
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}
