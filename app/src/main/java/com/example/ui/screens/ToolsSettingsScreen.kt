package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.model.AppLanguage
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.CustomHomebrewRepo
import com.example.model.GameBackup
import com.example.model.HomebrewPresetId
import com.example.model.HomebrewSourceToggles
import com.example.model.LogSeverity
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSpaceInfo
import com.example.model.WadFileInfo
import com.example.ui.components.MonoTagChip
import com.example.ui.dialogs.CloudNasManagerSheet
import com.example.ui.dialogs.DeveloperSelfTestDialog
import com.example.ui.dialogs.FtpTransferSheet
import com.example.ui.dialogs.HomebrewSourcesSettingsSheet
import com.example.ui.dialogs.ManageCustomReposDialog
import com.example.ui.screens.tools.AboutCreditsDialog
import com.example.ui.screens.tools.AppSelfTestSheet
import com.example.ui.screens.tools.CheatManagerPickerDialog
import com.example.ui.screens.tools.EmulatorsManagerDialog
import com.example.ui.screens.tools.LanguageSelectionDialog
import com.example.ui.screens.tools.SettingsGroupCard
import com.example.ui.screens.tools.SettingsInlineActionPill
import com.example.ui.screens.tools.SettingsQuickTile
import com.example.ui.screens.tools.SettingsRow
import com.example.ui.screens.tools.SettingsRowDivider
import com.example.ui.screens.tools.SettingsSectionHeader
import com.example.ui.screens.tools.SplitOptionsDialog
import com.example.ui.screens.tools.StorageMountsDialog
import com.example.ui.screens.tools.WadManagerDialog
import com.example.ui.screens.tools.WiiloadToolDialog
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.ToolsUiState
import com.example.viewmodel.WiiloadTestState
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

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
    homebrewSourceToggles: HomebrewSourceToggles = HomebrewSourceToggles(),
    onToggleHomebrewOsc: (Boolean) -> Unit = {},
    onToggleHomebrewGitHub: (Boolean) -> Unit = {},
    onToggleHomebrewPreset: (HomebrewPresetId, Boolean) -> Unit = { _, _ -> },
    autoOpenHomebrewSources: Boolean = false,
    onConsumedAutoOpenHomebrewSources: () -> Unit = {},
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
    onToggleCheatMaster: (gameId: String, title: String, enabled: Boolean) -> Unit = { _, _, _ -> },
    onFetchAllCovers: () -> Unit,
    onOpenOnboardingGuide: () -> Unit,
    isCheckingUpdates: Boolean = false,
    updateStatusMessage: String? = null,
    updateStatusIsError: Boolean = false,
    lastUpdateCheckMs: Long = 0L,
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onCheckForUpdatesNow: () -> Unit = {},
    wiiloadTestState: WiiloadTestState = WiiloadTestState.Idle,
    onOpenWiiConnectionDialog: () -> Unit = {},
    onTestWiiConnection: () -> Unit = {},
    onUpdateHomebrewFeatureEnabled: (Boolean) -> Unit = {},
    bgmEnabled: Boolean = true,
    bgmVolume: Float = 0.15f,
    bgmTrackCount: Int = 0,
    onToggleBgm: (Boolean) -> Unit = {},
    onUpdateBgmVolume: (Float) -> Unit = {},
    onLogSelfTestSummary: (Int, Int, Int, String) -> Unit = { _, _, _, _ -> },
    onLogAppSelfTestReport: (com.example.tools.AppSelfTestReport) -> Unit = {},
    onLogFtpEvent: (LogSeverity, String) -> Unit = { _, _ -> },
    onLogCloudEvent: (LogSeverity, String) -> Unit = { _, _ -> },
    onHandoffCloudFile: (java.io.File, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors

    var showWiiloadDialog by remember { mutableStateOf(false) }
    var showFtpTransferSheet by remember { mutableStateOf(false) }
    var showCloudNasSheet by remember { mutableStateOf(false) }
    var showManageCustomReposDialog by remember { mutableStateOf(false) }
    var showHomebrewSourcesSheet by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showSplitOptionsDialog by remember { mutableStateOf(false) }
    var showEmulatorsDialog by remember { mutableStateOf(false) }
    var showWadDialog by remember { mutableStateOf(false) }
    var showCheatsDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showSelfTestDialog by remember { mutableStateOf(false) }
    var showAppSelfTestSheet by remember { mutableStateOf(false) }

    LaunchedEffect(autoOpenHomebrewSources) {
        if (autoOpenHomebrewSources) {
            showHomebrewSourcesSheet = true
            onConsumedAutoOpenHomebrewSources()
        }
    }

    val wiiHasIp = settings.wiiIpAddress.isNotBlank()
    val wiiStatusDot = when {
        wiiloadTestState is WiiloadTestState.Success -> StatusSuccess
        wiiloadTestState is WiiloadTestState.Error -> MaterialTheme.colorScheme.error
        wiiHasIp -> wii.accentCyan
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }

    val activeBuiltInCount = remember(settings.enabledSystems) {
        ConsoleSystem.BUILT_IN_SELECTABLE.count { settings.isSystemEnabled(it) }
    }
    val themeLabel = if (settings.themeMode == AppThemeMode.WII_BLACK) {
        stringResource(R.string.theme_wii_black_title)
    } else {
        stringResource(R.string.theme_wii_white_title)
    }
    val languageLabel = if (settings.appLanguage == AppLanguage.SYSTEM) {
        stringResource(R.string.language_system_default)
    } else {
        settings.appLanguage.nativeLabel
    }
    val sectorSizeMb = when (settings.wbfsSectorShift) {
        21 -> 2
        23 -> 8
        else -> 4
    }
    val bufferSizeMb = (settings.ioBufferSizeKb / 1024).coerceAtLeast(1)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.tools_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(Modifier.height(12.dp))

            // 1. Compact 2-Column Quick Access Grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val canCheckPaths = backups.isNotEmpty() || !settings.targetDriveUri.isNullOrBlank()
                if (settings.homebrewFeatureEnabled) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsQuickTile(
                            icon = Icons.Filled.Cast,
                            title = stringResource(R.string.tools_quick_wiiload_title),
                            subtitle = if (wiiHasIp) {
                                "${settings.wiiIpAddress}:${settings.wiiPort}"
                            } else {
                                stringResource(R.string.tools_quick_wiiload_unconfigured)
                            },
                            accentColor = if (wiiHasIp && wiiloadTestState is WiiloadTestState.Success) {
                                StatusSuccess
                            } else {
                                wii.accentCyan
                            },
                            statusDotColor = wiiStatusDot,
                            onClick = { showWiiloadDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tools_wiiload_section")
                        )

                        SettingsQuickTile(
                            icon = Icons.AutoMirrored.Filled.FactCheck,
                            title = stringResource(R.string.tools_quick_path_checker_title),
                            subtitle = stringResource(R.string.tools_quick_path_checker_subtitle),
                            accentColor = wii.accentCyan,
                            enabled = canCheckPaths,
                            onClick = onCheckMq1Paths,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("check_mq1_paths_button")
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsQuickTile(
                            icon = Icons.Filled.Public,
                            title = stringResource(R.string.tools_quick_repos_title),
                            subtitle = stringResource(
                                R.string.tools_quick_repos_subtitle,
                                settings.customHomebrewRepos.size
                            ),
                            accentColor = StatusWarning,
                            statusDotColor = if (settings.customHomebrewRepos.any { it.enabled }) StatusSuccess else null,
                            onClick = { showManageCustomReposDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_manage_custom_repos_button")
                        )

                        SettingsQuickTile(
                            icon = Icons.AutoMirrored.Filled.HelpOutline,
                            title = stringResource(R.string.tools_quick_guide_title),
                            subtitle = stringResource(R.string.tools_quick_guide_subtitle),
                            accentColor = wii.homebrewBadgeAccent,
                            onClick = onOpenOnboardingGuide,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("reopen_onboarding_guide_button")
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsQuickTile(
                            icon = Icons.AutoMirrored.Filled.FactCheck,
                            title = stringResource(R.string.tools_quick_path_checker_title),
                            subtitle = stringResource(R.string.tools_quick_path_checker_subtitle),
                            accentColor = wii.accentCyan,
                            enabled = canCheckPaths,
                            onClick = onCheckMq1Paths,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("check_mq1_paths_button")
                        )

                        SettingsQuickTile(
                            icon = Icons.AutoMirrored.Filled.HelpOutline,
                            title = stringResource(R.string.tools_quick_guide_title),
                            subtitle = stringResource(R.string.tools_quick_guide_subtitle),
                            accentColor = wii.homebrewBadgeAccent,
                            onClick = onOpenOnboardingGuide,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("reopen_onboarding_guide_button")
                        )
                    }
                }
            }

            // 2. Section 1: Storage & Conversion
            SettingsSectionHeader(title = stringResource(R.string.tools_section_storage_conversion))
            SettingsGroupCard {
                SettingsRow(
                    icon = Icons.Filled.Storage,
                    title = stringResource(R.string.tools_row_storage_title),
                    subtitle = if (settings.targetDriveName.isNullOrBlank()) {
                        stringResource(R.string.tools_row_storage_none, settings.mountedFolders.size)
                    } else {
                        stringResource(
                            R.string.tools_row_storage_value,
                            settings.targetDriveName,
                            settings.mountedFolders.size
                        )
                    },
                    onClick = { showStorageDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_storage")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Wifi,
                    title = stringResource(R.string.tools_row_ftp_title),
                    subtitle = stringResource(R.string.tools_row_ftp_subtitle),
                    iconTint = wii.accentCyan,
                    iconContainerColor = wii.cyanGlowSubtle,
                    onClick = { showFtpTransferSheet = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_ftp_transfer")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Cloud,
                    title = stringResource(R.string.tools_row_cloud_nas_title),
                    subtitle = stringResource(R.string.tools_row_cloud_nas_subtitle),
                    iconTint = wii.accentCyan,
                    iconContainerColor = wii.cyanGlowSubtle,
                    onClick = { showCloudNasSheet = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_cloud_nas")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.SwapHoriz,
                    title = stringResource(R.string.tools_row_transfer_mode_title),
                    subtitle = if (settings.autoConvertAndFormat) {
                        stringResource(R.string.tools_row_transfer_mode_auto)
                    } else {
                        stringResource(R.string.tools_row_transfer_mode_copy)
                    },
                    subtitleColor = if (settings.autoConvertAndFormat) {
                        wii.accentCyan
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    trailing = {
                        Switch(
                            checked = settings.autoConvertAndFormat,
                            onCheckedChange = onUpdateAutoConvertAndFormat,
                            modifier = Modifier.testTag("switch_auto_convert_and_format")
                        )
                    }
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Tune,
                    title = stringResource(R.string.tools_row_split_title),
                    subtitle = stringResource(
                        R.string.tools_row_split_subtitle,
                        settings.defaultSplitPreset.label,
                        sectorSizeMb,
                        bufferSizeMb
                    ),
                    onClick = { showSplitOptionsDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_split")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.VideogameAsset,
                    title = stringResource(R.string.tools_row_emulators_title),
                    subtitle = stringResource(
                        R.string.tools_row_emulators_subtitle,
                        activeBuiltInCount,
                        settings.customEmulators.size
                    ),
                    iconTint = wii.retroBadgeAccent,
                    iconContainerColor = wii.retroBadgeContainer,
                    onClick = { showEmulatorsDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_emulators")
                )

                if (settings.homebrewFeatureEnabled) {
                    SettingsRowDivider()

                    val activeSources = homebrewSourceToggles.enabledCount(settings.customHomebrewRepos)
                    val totalSources = homebrewSourceToggles.totalCount(settings.customHomebrewRepos)
                    SettingsRow(
                        icon = Icons.Filled.Public,
                        title = stringResource(R.string.tools_homebrew_sources_title),
                        subtitle = stringResource(
                            R.string.tools_homebrew_sources_count,
                            activeSources,
                            totalSources
                        ),
                        subtitleColor = if (activeSources == 0) {
                            StatusWarning
                        } else {
                            wii.accentCyan
                        },
                        iconTint = wii.accentCyan,
                        iconContainerColor = wii.cyanGlowSubtle,
                        onClick = { showHomebrewSourcesSheet = true },
                        showChevron = true,
                        modifier = Modifier.testTag("tools_row_homebrew_sources")
                    )
                }

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.FolderZip,
                    title = stringResource(R.string.tools_row_wad_title),
                    subtitle = stringResource(
                        R.string.tools_row_wad_subtitle,
                        toolsState.scannedWads.size
                    ),
                    iconTint = wii.homebrewBadgeAccent,
                    iconContainerColor = wii.homebrewBadgeContainer,
                    onClick = { showWadDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_wad")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Code,
                    title = stringResource(R.string.tools_row_cheats_title),
                    subtitle = stringResource(
                        R.string.tools_row_cheats_subtitle,
                        toolsState.savedCheatSets.size
                    ),
                    onClick = { showCheatsDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_cheats")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Description,
                    title = stringResource(R.string.tools_row_export_title),
                    subtitle = stringResource(
                        R.string.tools_row_export_subtitle,
                        backups.size,
                        duplicateGameIds.size
                    ),
                    subtitleColor = if (duplicateGameIds.isNotEmpty()) {
                        StatusWarning
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            SettingsInlineActionPill(
                                label = stringResource(R.string.tools_export_txt),
                                enabled = backups.isNotEmpty(),
                                onClick = { onExportGameList(false) },
                                modifier = Modifier.testTag("export_gamelist_txt_button")
                            )
                            SettingsInlineActionPill(
                                label = stringResource(R.string.tools_export_csv),
                                enabled = backups.isNotEmpty(),
                                onClick = { onExportGameList(true) },
                                modifier = Modifier.testTag("export_gamelist_csv_button")
                            )
                        }
                    }
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.ImageSearch,
                    title = stringResource(R.string.tools_row_covers_title),
                    subtitle = stringResource(R.string.tools_row_covers_subtitle, cachedCoversCount),
                    trailing = {
                        SettingsInlineActionPill(
                            label = stringResource(R.string.tools_row_covers_action),
                            onClick = onFetchAllCovers,
                            modifier = Modifier.testTag("fetch_all_covers_button")
                        )
                    }
                )
            }

            // 3. Section 2: Appearance & Language
            SettingsSectionHeader(title = stringResource(R.string.tools_section_appearance_language))
            SettingsGroupCard {
                val isWhite = settings.themeMode == AppThemeMode.WII_WHITE
                val toggleTheme = {
                    onUpdateThemeMode(if (isWhite) AppThemeMode.WII_BLACK else AppThemeMode.WII_WHITE)
                }
                SettingsRow(
                    icon = Icons.Filled.Palette,
                    title = stringResource(R.string.tools_row_theme_title),
                    subtitle = themeLabel,
                    onClick = toggleTheme,
                    trailing = {
                        Switch(
                            checked = isWhite,
                            onCheckedChange = { checked ->
                                onUpdateThemeMode(if (checked) AppThemeMode.WII_WHITE else AppThemeMode.WII_BLACK)
                            },
                            modifier = Modifier.testTag("theme_quick_switch")
                        )
                    },
                    modifier = Modifier.testTag("tools_row_theme")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Language,
                    title = stringResource(R.string.tools_row_language_title),
                    subtitle = languageLabel,
                    onClick = { showLanguageDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_language")
                )
            }

            // 3b. Section: Audio & Music
            SettingsSectionHeader(title = stringResource(R.string.tools_section_audio_music))
            SettingsGroupCard {
                val bgmSubtitle = when {
                    bgmTrackCount == 0 -> stringResource(R.string.tools_row_bgm_subtitle_empty)
                    bgmEnabled -> stringResource(R.string.tools_row_bgm_subtitle_on, bgmTrackCount)
                    else -> stringResource(R.string.tools_row_bgm_subtitle_off)
                }
                SettingsRow(
                    icon = if (bgmEnabled) Icons.Filled.MusicNote else Icons.Filled.MusicOff,
                    title = stringResource(R.string.tools_row_bgm_title),
                    subtitle = bgmSubtitle,
                    iconTint = if (bgmEnabled) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    iconContainerColor = if (bgmEnabled) wii.cyanGlowSubtle else wii.tileSurfaceElevated,
                    subtitleColor = if (bgmEnabled && bgmTrackCount > 0) {
                        wii.accentCyan
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = { onToggleBgm(!bgmEnabled) },
                    trailing = {
                        Switch(
                            checked = bgmEnabled,
                            onCheckedChange = onToggleBgm,
                            modifier = Modifier.testTag("bgm_enabled_switch")
                        )
                    },
                    modifier = Modifier.testTag("tools_row_bgm")
                )

                AnimatedVisibility(visible = bgmEnabled) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsRowDivider()
                        val volumePercent = (bgmVolume.coerceIn(0f, 1f) * 100f).roundToInt()
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(wii.cyanGlowSubtle)
                                ) {
                                    Icon(
                                        imageVector = if (volumePercent == 0) {
                                            Icons.AutoMirrored.Filled.VolumeOff
                                        } else {
                                            Icons.AutoMirrored.Filled.VolumeUp
                                        },
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.tools_row_bgm_volume_title),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                MonoTagChip(
                                    text = "$volumePercent%",
                                    containerColor = wii.cyanGlowSubtle,
                                    contentColor = wii.accentCyan
                                )
                            }
                            Slider(
                                value = bgmVolume.coerceIn(0f, 1f),
                                onValueChange = onUpdateBgmVolume,
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = wii.accentCyan,
                                    activeTrackColor = wii.accentCyan,
                                    inactiveTrackColor = wii.tileBorder
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 46.dp)
                                    .testTag("bgm_volume_slider")
                            )
                        }
                    }
                }
            }

            // 4. Section 3: App & Updates
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsSectionHeader(title = stringResource(R.string.tools_section_app_updates))
                MonoTagChip(
                    text = "v${BuildConfig.VERSION_NAME}",
                    containerColor = wii.cyanGlowSubtle,
                    contentColor = wii.accentCyan,
                    modifier = Modifier.testTag("tools_app_version_badge")
                )
            }
            SettingsGroupCard {
                val formattedLastCheck = remember(lastUpdateCheckMs) {
                    if (lastUpdateCheckMs > 0L) {
                        DateFormat.getDateTimeInstance(
                            DateFormat.SHORT,
                            DateFormat.SHORT,
                            Locale.getDefault()
                        ).format(Date(lastUpdateCheckMs))
                    } else {
                        null
                    }
                }
                val repoSlug = "${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}"
                val updateSubtitle = when {
                    !updateStatusMessage.isNullOrBlank() -> updateStatusMessage
                    formattedLastCheck != null -> stringResource(R.string.update_last_checked, formattedLastCheck)
                    else -> stringResource(R.string.tools_row_updates_version, BuildConfig.VERSION_NAME, repoSlug)
                }
                val updateSubtitleColor = when {
                    isCheckingUpdates -> wii.accentCyan
                    !updateStatusMessage.isNullOrBlank() && updateStatusIsError -> MaterialTheme.colorScheme.error
                    !updateStatusMessage.isNullOrBlank() -> StatusSuccess
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }

                SettingsRow(
                    icon = Icons.Filled.SystemUpdate,
                    title = "${stringResource(R.string.tools_row_updates_title)} • v${BuildConfig.VERSION_NAME}",
                    subtitle = updateSubtitle,
                    subtitleColor = updateSubtitleColor,
                    trailing = {
                        if (isCheckingUpdates) {
                            CircularProgressIndicator(
                                color = wii.accentCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .size(20.dp)
                            )
                        } else {
                            SettingsInlineActionPill(
                                label = stringResource(R.string.tools_row_updates_btn),
                                onClick = onCheckForUpdatesNow,
                                modifier = Modifier.testTag("check_updates_now_button")
                            )
                        }
                    },
                    modifier = Modifier.testTag("update_status_row")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.SystemUpdate,
                    title = stringResource(R.string.update_auto_check_title),
                    subtitle = stringResource(R.string.update_auto_check_subtitle),
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    iconContainerColor = wii.tileSurfaceElevated,
                    trailing = {
                        Switch(
                            checked = settings.autoCheckUpdates,
                            onCheckedChange = onToggleAutoCheckUpdates,
                            modifier = Modifier.testTag("auto_check_updates_switch")
                        )
                    }
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Info,
                    title = stringResource(R.string.tools_row_about_title),
                    subtitle = stringResource(R.string.tools_row_about_subtitle),
                    onClick = { showAboutDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("tools_row_about")
                )
            }

            // 5. Section 4: Developer & Testing (visually subtle at bottom)
            SettingsSectionHeader(title = stringResource(R.string.tools_section_developer_test))
            SettingsGroupCard(subtle = true) {
                SettingsRow(
                    icon = Icons.Filled.Verified,
                    title = stringResource(R.string.app_selftest_row_title),
                    subtitle = stringResource(R.string.app_selftest_row_subtitle),
                    iconTint = wii.accentCyan,
                    iconContainerColor = wii.cyanGlowSubtle,
                    onClick = { showAppSelfTestSheet = true },
                    showChevron = true,
                    modifier = Modifier.testTag("open_app_selftest_button")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.Science,
                    title = stringResource(R.string.selftest_row_title),
                    subtitle = stringResource(R.string.selftest_row_subtitle),
                    iconTint = wii.accentCyan,
                    iconContainerColor = wii.cyanGlowSubtle,
                    onClick = { showSelfTestDialog = true },
                    showChevron = true,
                    modifier = Modifier.testTag("open_selftest_button")
                )

                SettingsRowDivider()

                SettingsRow(
                    icon = Icons.Filled.BugReport,
                    title = stringResource(R.string.settings_demo_library_title),
                    subtitle = if (settings.demoLibraryEnabled) {
                        stringResource(R.string.demo_mode_active_banner)
                    } else {
                        stringResource(R.string.settings_demo_library_subtitle)
                    },
                    iconTint = if (settings.demoLibraryEnabled) wii.retroBadgeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    iconContainerColor = if (settings.demoLibraryEnabled) wii.retroBadgeContainer else wii.tileSurfaceElevated,
                    subtitleColor = if (settings.demoLibraryEnabled) wii.retroBadgeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = {
                        Switch(
                            checked = settings.demoLibraryEnabled,
                            onCheckedChange = onUpdateDemoLibraryEnabled,
                            modifier = Modifier.testTag("demo_library_switch")
                        )
                    }
                )
            }

            // Generous bottom breathing room so bottom navigation never overlaps the last row
            Spacer(Modifier.height(28.dp))
        }
    }

    // Modal Dialogs keeping every single tool & setting 1 tap away
    if (showWiiloadDialog) {
        WiiloadToolDialog(
            wiiIpAddress = settings.wiiIpAddress,
            wiiPort = settings.wiiPort,
            testState = wiiloadTestState,
            onOpenConfigDialog = onOpenWiiConnectionDialog,
            onTestConnection = onTestWiiConnection,
            onDismiss = { showWiiloadDialog = false }
        )
    }

    if (showFtpTransferSheet) {
        FtpTransferSheet(
            fallbackWiiIp = settings.wiiIpAddress,
            targetDriveName = settings.targetDriveName,
            onDownloadAndConvert = onHandoffCloudFile,
            onLogFtpEvent = onLogFtpEvent,
            onDismiss = { showFtpTransferSheet = false }
        )
    }

    if (showCloudNasSheet) {
        CloudNasManagerSheet(
            targetDriveName = settings.targetDriveName,
            onPickTargetDrive = onPickTargetDrive,
            onHandoffDownloadedFile = onHandoffCloudFile,
            onLogCloudEvent = onLogCloudEvent,
            onDismiss = { showCloudNasSheet = false }
        )
    }

    if (showHomebrewSourcesSheet) {
        HomebrewSourcesSettingsSheet(
            sourceToggles = homebrewSourceToggles,
            customRepos = settings.customHomebrewRepos,
            onToggleOsc = onToggleHomebrewOsc,
            onToggleGitHubCurated = onToggleHomebrewGitHub,
            onTogglePreset = onToggleHomebrewPreset,
            onToggleCustomRepo = onToggleCustomHomebrewRepoEnabled,
            onOpenManageCustomRepos = { showManageCustomReposDialog = true },
            onDismiss = { showHomebrewSourcesSheet = false }
        )
    }

    if (showManageCustomReposDialog) {
        ManageCustomReposDialog(
            repos = settings.customHomebrewRepos,
            repoErrors = customHomebrewRepoErrors,
            sourceToggles = homebrewSourceToggles,
            onTogglePreset = onToggleHomebrewPreset,
            onAddRepo = onUpsertCustomHomebrewRepo,
            onToggleRepoEnabled = onToggleCustomHomebrewRepoEnabled,
            onDeleteRepo = onDeleteCustomHomebrewRepo,
            onDismiss = { showManageCustomReposDialog = false }
        )
    }

    if (showStorageDialog) {
        StorageMountsDialog(
            settings = settings,
            targetStorageSpace = targetStorageSpace,
            onMountFolder = onMountFolder,
            onPickTargetDrive = onPickTargetDrive,
            onSetMountAsTarget = onSetMountAsTarget,
            onToggleMountSourceType = onToggleMountSourceType,
            onRemoveMount = onRemoveMount,
            onDismiss = { showStorageDialog = false }
        )
    }

    if (showSplitOptionsDialog) {
        SplitOptionsDialog(
            settings = settings,
            onUpdateSplitPreset = onUpdateSplitPreset,
            onUpdateConversionOptions = onUpdateConversionOptions,
            onUpdateTransferDefaults = onUpdateTransferDefaults,
            onUpdateAutoConvertAndFormat = onUpdateAutoConvertAndFormat,
            onDismiss = { showSplitOptionsDialog = false }
        )
    }

    if (showEmulatorsDialog) {
        EmulatorsManagerDialog(
            settings = settings,
            onToggleSystemEnabled = onToggleSystemEnabled,
            onUpdateEnabledSystems = onUpdateEnabledSystems,
            onSelectOnlyWii = onSelectOnlyWii,
            onUpdateEmulatorOverride = onUpdateEmulatorOverride,
            onUpsertCustomEmulator = onUpsertCustomEmulator,
            onToggleCustomEmulatorEnabled = onToggleCustomEmulatorEnabled,
            onDeleteCustomEmulator = onDeleteCustomEmulator,
            onUpdateHomebrewFeatureEnabled = onUpdateHomebrewFeatureEnabled,
            onDismiss = { showEmulatorsDialog = false }
        )
    }

    if (showWadDialog) {
        WadManagerDialog(
            scannedWads = toolsState.scannedWads,
            activeWad = toolsState.activeWad,
            settings = settings,
            onPickWadFile = onPickWadFile,
            onPickWadPartsForMerge = onPickWadPartsForMerge,
            onSelectWad = onSelectWad,
            onPickTargetDest = onPickTargetDest,
            onSplitWadChunks = onSplitWadChunks,
            onUnpackWad = onUnpackWad,
            onDismiss = { showWadDialog = false }
        )
    }

    if (showCheatsDialog) {
        CheatManagerPickerDialog(
            backups = backups,
            savedCheatSets = toolsState.savedCheatSets,
            onOpenCheatManager = onOpenCheatManager,
            onToggleCheatMaster = onToggleCheatMaster,
            onDismiss = { showCheatsDialog = false }
        )
    }

    if (showLanguageDialog) {
        LanguageSelectionDialog(
            selectedLanguage = settings.appLanguage,
            onSelectLanguage = onUpdateAppLanguage,
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showAboutDialog) {
        AboutCreditsDialog(
            onDismiss = { showAboutDialog = false }
        )
    }

    if (showSelfTestDialog) {
        DeveloperSelfTestDialog(
            settings = settings,
            onLogSummary = onLogSelfTestSummary,
            onDismiss = { showSelfTestDialog = false }
        )
    }

    if (showAppSelfTestSheet) {
        AppSelfTestSheet(
            settings = settings,
            onLogReport = onLogAppSelfTestReport,
            onDismiss = { showAppSelfTestSheet = false }
        )
    }
}
