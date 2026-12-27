package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.CustomHomebrewRepo
import com.example.model.GameBackup
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSpaceInfo
import com.example.model.WadFileInfo
import com.example.ui.components.WiiChannelChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.WiiConsoleBackdrop
import com.example.ui.dialogs.ManageCustomReposDialog
import com.example.ui.screens.tools.ToolsSectionCard
import com.example.ui.screens.tools.ToolsCheatsSection
import com.example.ui.screens.tools.ToolsCoversCreditsSection
import com.example.ui.screens.tools.ToolsDemoSection
import com.example.ui.screens.tools.ToolsLanguageSection
import com.example.ui.screens.tools.ToolsSectionFilter
import com.example.ui.screens.tools.ToolsSystemsEmulatorsSection
import com.example.ui.screens.tools.ToolsThemeSection
import com.example.ui.screens.tools.ToolsTransferSection
import com.example.ui.screens.tools.ToolsWadSection
import com.example.ui.theme.WiiTheme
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
    onUpdateThemeMode: (AppThemeMode) -> Unit,
    onUpdateAppLanguage: (AppLanguage) -> Unit,
    onUpdateDemoLibraryEnabled: (Boolean) -> Unit,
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
    customHomebrewRepoErrors: Map<String, String> = emptyMap(),
    onUpsertCustomHomebrewRepo: (CustomHomebrewRepo) -> Unit = {},
    onToggleCustomHomebrewRepoEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteCustomHomebrewRepo: (String) -> Unit = {},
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
    isCheckingUpdates: Boolean = false,
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onCheckForUpdatesNow: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedSection by rememberSaveable { mutableStateOf(ToolsSectionFilter.ALL) }
    var showManageCustomReposDialog by remember { mutableStateOf(false) }
    val wii = WiiTheme.colors

    Box(modifier = modifier.fillMaxSize()) {
        WiiConsoleBackdrop(emphasizeArtwork = false)

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.tools_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(ToolsSectionFilter.entries) { filter ->
                    val chipAccent = when (filter) {
                        ToolsSectionFilter.WAD -> wii.homebrewBadgeAccent
                        ToolsSectionFilter.SYSTEMS -> wii.retroBadgeAccent
                        else -> wii.accentCyan
                    }
                    val filterLabel = when (filter) {
                        ToolsSectionFilter.ALL -> stringResource(R.string.tools_tab_all)
                        ToolsSectionFilter.DESIGN -> stringResource(R.string.tools_tab_design)
                        ToolsSectionFilter.SYSTEMS -> stringResource(R.string.tools_tab_systems)
                        ToolsSectionFilter.TRANSFER -> stringResource(R.string.tools_tab_transfer)
                        ToolsSectionFilter.WAD -> stringResource(R.string.tools_tab_wad)
                        ToolsSectionFilter.CHEATS -> stringResource(R.string.tools_tab_cheats)
                        ToolsSectionFilter.COVERS_INFO -> stringResource(R.string.tools_tab_about)
                    }
                    WiiChannelChip(
                        label = filterLabel,
                        selected = selectedSection == filter,
                        onClick = { selectedSection = filter },
                        accentColor = chipAccent,
                        modifier = Modifier.testTag("tools_filter_${filter.name.lowercase()}")
                    )
                }
            }

            if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.DESIGN) {
                ToolsThemeSection(
                    selectedMode = settings.themeMode,
                    onSelectThemeMode = onUpdateThemeMode
                )
                ToolsLanguageSection(
                    selectedLanguage = settings.appLanguage,
                    onSelectLanguage = onUpdateAppLanguage
                )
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

            if (selectedSection == ToolsSectionFilter.ALL || selectedSection == ToolsSectionFilter.COVERS_INFO) {
                ToolsSectionCard(title = stringResource(R.string.homebrew_repos_settings_title)) {
                    Text(
                        text = stringResource(
                            R.string.homebrew_repos_settings_subtitle,
                            settings.customHomebrewRepos.size
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    WiiChannelOutlinedButton(
                        onClick = { showManageCustomReposDialog = true },
                        highlighted = settings.customHomebrewRepos.any { it.enabled },
                        modifier = Modifier.testTag("settings_manage_custom_repos_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Public,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.homebrew_repos_settings_manage_btn))
                    }
                }

                ToolsSectionCard(title = stringResource(R.string.update_section_title)) {
                    Text(
                        text = stringResource(
                            R.string.update_current_version,
                            com.example.BuildConfig.VERSION_NAME
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = wii.accentCyan
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(R.string.update_auto_check_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.update_auto_check_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoCheckUpdates,
                            onCheckedChange = onToggleAutoCheckUpdates,
                            modifier = Modifier.testTag("auto_check_updates_switch")
                        )
                    }
                    WiiChannelOutlinedButton(
                        onClick = onCheckForUpdatesNow,
                        enabled = !isCheckingUpdates,
                        highlighted = !isCheckingUpdates,
                        modifier = Modifier.testTag("check_updates_now_button")
                    ) {
                        if (isCheckingUpdates) {
                            CircularProgressIndicator(
                                color = wii.accentCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.update_checking))
                        } else {
                            Icon(
                                imageVector = Icons.Filled.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.update_btn_check_now))
                        }
                    }
                }

                ToolsDemoSection(
                    demoLibraryEnabled = settings.demoLibraryEnabled,
                    onToggleDemoLibrary = onUpdateDemoLibraryEnabled
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showManageCustomReposDialog) {
        ManageCustomReposDialog(
            repos = settings.customHomebrewRepos,
            repoErrors = customHomebrewRepoErrors,
            onAddRepo = onUpsertCustomHomebrewRepo,
            onToggleRepoEnabled = onToggleCustomHomebrewRepoEnabled,
            onDeleteRepo = onDeleteCustomHomebrewRepo,
            onDismiss = { showManageCustomReposDialog = false }
        )
    }
}
