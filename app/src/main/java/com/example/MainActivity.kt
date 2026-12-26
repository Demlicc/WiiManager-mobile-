package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.io.SafTreeHelper
import com.example.ui.dialogs.BackupDetailBottomSheet
import com.example.ui.dialogs.CheatManagerDialog
import com.example.ui.dialogs.ConfirmDeleteDialog
import com.example.ui.dialogs.ConvertBackupDialog
import com.example.ui.dialogs.ImportTransferDialog
import com.example.ui.dialogs.MergeBackupDialog
import com.example.ui.dialogs.Mq1PathCheckDialog
import com.example.ui.dialogs.OnboardingGuideDialog
import com.example.ui.dialogs.SplitBackupDialog
import com.example.ui.screens.HomebrewScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.QueueScreen
import com.example.ui.screens.ToolsSettingsScreen
import com.example.ui.theme.TinyWiiTheme
import com.example.viewmodel.ActiveBackupDialog
import com.example.viewmodel.AppTab
import com.example.viewmodel.TinyWiiViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TinyWiiTheme {
                TinyWiiApp()
            }
        }
    }
}

private class OpenWritableDocumentTree : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        return super.createIntent(context, input).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TinyWiiApp(
    viewModel: TinyWiiViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val toolsState by viewModel.toolsUiState.collectAsStateWithLifecycle()
    val homebrewState by viewModel.homebrewUiState.collectAsStateWithLifecycle()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val pendingTargetRequest by viewModel.pendingTargetRequest.collectAsStateWithLifecycle()
    val showOnboardingGuide by viewModel.showOnboardingGuide.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }
    val snackbarHostState = remember { SnackbarHostState() }

    if (currentTab != AppTab.LIBRARY) {
        BackHandler { currentTab = AppTab.LIBRARY }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissSnackbar()
        }
    }

    // SAF Directory Launchers (immediately persist read+write URI grant in callback)
    val mountFolderLauncher = rememberLauncherForActivityResult(
        contract = OpenWritableDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SafTreeHelper.takePersistablePermission(context, uri)
            viewModel.onMountFolderPicked(uri, alsoSetAsTarget = false)
        }
    }

    val targetDriveLauncher = rememberLauncherForActivityResult(
        contract = OpenWritableDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SafTreeHelper.takePersistablePermission(context, uri)
            viewModel.onMountFolderPicked(uri, alsoSetAsTarget = true)
        }
    }

    // SAF Multi-File Picker for importing games from Internal Storage / Downloads -> USB / SD
    val importGamesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.onImportDocumentsPicked(uris)
        }
    }

    // SAF Single File Picker for inspecting / splitting a WAD file
    val pickWadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.inspectWadFromUri(uri)
    }

    // SAF Multi-File Picker for merging .wad.0, .wad.1 chunks
    val mergeWadPartsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val targetUri = uiState.settings.targetDriveUri?.let { Uri.parse(it) }
            if (targetUri != null) {
                viewModel.mergeWadChunkUris(
                    uris = uris,
                    destRootUri = targetUri,
                    destRootName = uiState.settings.targetDriveName ?: "Target"
                )
            }
        }
    }

    // SAF Single File Picker for importing Gecko .txt / .gct cheats
    val importCheatFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importCheatsFromUri(uri)
    }

    var pendingCustomDestCallback by remember { mutableStateOf<((Uri, String) -> Unit)?>(null) }
    val customDestLauncher = rememberLauncherForActivityResult(
        contract = OpenWritableDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SafTreeHelper.takePersistablePermission(context, uri)
            val name = SafTreeHelper.getTreeDisplayName(context, uri)
            pendingCustomDestCallback?.invoke(uri, name)
        }
        pendingCustomDestCallback = null
    }

    // One-time SAF folder picker triggered automatically ONLY when no default target drive is saved yet
    val autoTargetDrivePickerLauncher = rememberLauncherForActivityResult(
        contract = OpenWritableDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SafTreeHelper.takePersistablePermission(context, uri)
            viewModel.onAutoTargetDrivePicked(uri)
        } else {
            viewModel.cancelPendingTargetRequest()
        }
    }

    LaunchedEffect(pendingTargetRequest) {
        if (pendingTargetRequest != null) {
            autoTargetDrivePickerLauncher.launch(null)
        }
    }

    val activeJobsCount = jobs.count { !it.status.isTerminal }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 720.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = stringResource(R.string.app_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                                icon = { TabIcon(tab = tab, selected = selected, activeJobsCount = activeJobsCount) },
                                label = { Text(tabLabel(tab), maxLines = 1) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}"),
                                icon = { TabIcon(tab = tab, selected = selected, activeJobsCount = activeJobsCount) },
                                label = { Text(tabLabel(tab), maxLines = 1) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        AppTab.LIBRARY -> LibraryScreen(
                            state = uiState,
                            onMountFolder = { mountFolderLauncher.launch(null) },
                            onImportGames = { importGamesLauncher.launch(arrayOf("*/*")) },
                            onPickTargetDrive = { targetDriveLauncher.launch(null) },
                            onRescan = { viewModel.rescanLibrary() },
                            onSourceTabChange = { viewModel.setSourceTab(it) },
                            onSearchChange = { viewModel.setSearchQuery(it) },
                            onFilterChange = { viewModel.setActiveFilterKey(it) },
                            onSortChange = { viewModel.setSortOrder(it) },
                            onCardClick = { viewModel.openDetail(it) },
                            onToggleSelect = { viewModel.toggleSelection(it) },
                            onSelectAll = { viewModel.selectAllVisible() },
                            onClearSelection = { viewModel.clearSelection() },
                            onTransferSelected = { viewModel.openTransferDialogForSelection() },
                            onVerifySelected = { viewModel.verifySelected(fullHash = true) },
                            onDeleteSelected = {
                                val selectedList = uiState.allBackups.filter { it.id in uiState.selectedIds }
                                if (selectedList.isNotEmpty()) {
                                    viewModel.openDialog(ActiveBackupDialog.ConfirmDelete(selectedList))
                                }
                            }
                        )

                        AppTab.HOMEBREW -> HomebrewScreen(
                            uiState = homebrewState,
                            targetDriveUri = uiState.settings.targetDriveUri,
                            targetDriveName = uiState.settings.targetDriveName,
                            onEnsureLoaded = { viewModel.ensureHomebrewCatalogLoaded() },
                            onRefresh = { viewModel.refreshHomebrewCatalog() },
                            onSearchChange = { viewModel.setHomebrewSearch(it) },
                            onCategoryChange = { viewModel.setHomebrewCategory(it) },
                            onPickTargetDrive = { targetDriveLauncher.launch(null) },
                            onRequestInstallApp = { app ->
                                viewModel.requestInstallHomebrewApp(app)
                            },
                            onInstallCustomZip = { slug, url, uri, name ->
                                viewModel.installCustomHomebrewZip(slug, url, uri, name)
                            },
                            onPickCustomDestAndInstall = { cb ->
                                pendingCustomDestCallback = cb
                                customDestLauncher.launch(null)
                            },
                            onCancelJob = { viewModel.cancelJob(it) }
                        )

                        AppTab.QUEUE -> QueueScreen(
                            jobs = jobs,
                            onCancelJob = { viewModel.cancelJob(it) },
                            onClearFinished = { viewModel.clearFinishedJobs() }
                        )

                        AppTab.LOGS -> LogsScreen(
                            logs = logs,
                            onClearLogs = { viewModel.clearLogs() }
                        )

                        AppTab.TOOLS -> ToolsSettingsScreen(
                            settings = uiState.settings,
                            toolsState = toolsState,
                            backups = uiState.allBackups,
                            cachedCoversCount = uiState.cachedCoversCount,
                            targetStorageSpace = uiState.targetStorageSpace,
                            duplicateGameIds = uiState.duplicateGameIds,
                            onMountFolder = { mountFolderLauncher.launch(null) },
                            onPickTargetDrive = { targetDriveLauncher.launch(null) },
                            onPickTargetDest = { cb ->
                                pendingCustomDestCallback = cb
                                customDestLauncher.launch(null)
                            },
                            onSetMountAsTarget = { viewModel.setExistingMountAsTarget(it) },
                            onToggleMountSourceType = { viewModel.toggleMountSourceType(it) },
                            onRemoveMount = { viewModel.removeMountedFolder(it) },
                            onUpdateSplitPreset = { preset, mb -> viewModel.updateSplitPreset(preset, mb) },
                            onUpdateConversionOptions = { empty, upd, shift, buf ->
                                viewModel.updateConversionOptions(empty, upd, shift, buf)
                            },
                            onUpdateTransferDefaults = { convertWbfs, verifyAfter ->
                                viewModel.updateTransferDefaults(convertWbfs, verifyAfter)
                            },
                            onUpdateAutoConvertAndFormat = { enabled ->
                                viewModel.updateAutoConvertAndFormat(enabled)
                            },
                            onToggleSystemEnabled = { system, enabled ->
                                viewModel.toggleSystemEnabled(system, enabled)
                            },
                            onUpdateEnabledSystems = { enabledSet ->
                                viewModel.updateEnabledSystems(enabledSet)
                            },
                            onSelectOnlyWii = {
                                viewModel.selectOnlyWii()
                            },
                            onUpdateEmulatorOverride = { system, targetPath, autoExtract ->
                                viewModel.updateEmulatorOverride(system, targetPath, autoExtract)
                            },
                            onUpsertCustomEmulator = { config ->
                                viewModel.upsertCustomEmulator(config)
                            },
                            onToggleCustomEmulatorEnabled = { id, enabled ->
                                viewModel.toggleCustomEmulatorEnabled(id, enabled)
                            },
                            onDeleteCustomEmulator = { id ->
                                viewModel.deleteCustomEmulator(id)
                            },
                            onExportGameList = { asCsv -> viewModel.exportGameListToTarget(asCsv) },
                            onCheckMq1Paths = { viewModel.checkTargetDriveMq1Paths() },
                            onPickWadFile = { pickWadLauncher.launch(arrayOf("*/*")) },
                            onPickWadPartsForMerge = {
                                if (uiState.settings.targetDriveUri == null) {
                                    targetDriveLauncher.launch(null)
                                } else {
                                    mergeWadPartsLauncher.launch(arrayOf("*/*"))
                                }
                            },
                            onSelectWad = { viewModel.selectActiveWad(it) },
                            onSplitWadChunks = { wad, uri, name, mb ->
                                viewModel.splitWadChunks(wad, uri, name, mb)
                            },
                            onUnpackWad = { wad, uri, name ->
                                viewModel.unpackWadToComponents(wad, uri, name)
                            },
                            onOpenCheatManager = { gid, title ->
                                viewModel.openCheatManager(gid, title)
                            },
                            onFetchAllCovers = { viewModel.fetchAllMissingCovers() },
                            onOpenOnboardingGuide = { viewModel.openOnboardingGuide() }
                        )
                    }
                }
            }
        }
    }

    // First-Launch / Re-openable Onboarding Guide (decoupled from drive mount state)
    val currentOnboardingStep by viewModel.currentOnboardingStep.collectAsStateWithLifecycle()
    if (showOnboardingGuide) {
        OnboardingGuideDialog(
            stepIndex = currentOnboardingStep,
            onStepChange = { viewModel.setOnboardingStep(it) },
            targetDriveName = uiState.settings.targetDriveName,
            enabledSystems = uiState.settings.enabledSystems,
            onToggleSystemEnabled = { system, enabled ->
                viewModel.toggleSystemEnabled(system, enabled)
            },
            onUpdateEnabledSystems = { enabledSet ->
                viewModel.updateEnabledSystems(enabledSet)
            },
            onSelectOnlyWii = {
                viewModel.selectOnlyWii()
            },
            onPickTargetDriveNow = {
                // Keep onboarding open on current step so user sees confirmation and can continue with "Weiter"
                targetDriveLauncher.launch(null)
            },
            onDismiss = { viewModel.dismissOnboardingGuide() }
        )
    }

    // Detail Sheet
    uiState.detailBackup?.let { backup ->
        BackupDetailBottomSheet(
            backup = backup,
            settings = uiState.settings,
            coverFilePath = uiState.coverPaths[backup.gameId],
            discArtFilePath = uiState.discArtPaths[backup.gameId],
            onDismiss = { viewModel.openDetail(null) },
            onRefreshArtwork = { viewModel.fetchDetailArtwork(backup, forceRefresh = true) },
            onTransferToTarget = { viewModel.openTransferDialogForSingle(backup) },
            onOpenConvert = { viewModel.openDialog(ActiveBackupDialog.Convert(backup)) },
            onOpenSplit = { viewModel.openDialog(ActiveBackupDialog.Split(backup)) },
            onOpenMerge = { viewModel.openDialog(ActiveBackupDialog.Merge(backup)) },
            onOpenCheats = { viewModel.openCheatManager(backup.gameId, backup.displayTitle) },
            onVerifyHeader = { viewModel.verifySingle(backup, fullHash = false) },
            onVerifyFullHash = { viewModel.verifySingle(backup, fullHash = true) },
            onCheckMq1Path = { viewModel.checkSingleBackupMq1Path(backup) },
            onRequestDelete = { viewModel.openDialog(ActiveBackupDialog.ConfirmDelete(listOf(backup))) }
        )
    }

    // Operation Dialogs
    when (val dialog = uiState.activeDialog) {
        is ActiveBackupDialog.ImportTransfer -> ImportTransferDialog(
            backups = dialog.backups,
            isImportFromPicker = dialog.isImportFromExternalPicker,
            settings = uiState.settings,
            onDismiss = { viewModel.openDialog(null) },
            onPickTargetDest = { cb ->
                pendingCustomDestCallback = cb
                customDestLauncher.launch(null)
            },
            onConfirmTransfer = { destUri, destName, convertWbfs, scrubEmpty, scrubUpdate, shift, splitPreset, mb, customFolder, customFile, extractRetroZip, autoConvertAndFormat ->
                viewModel.confirmImportOrTransfer(
                    backups = dialog.backups,
                    destRootUri = destUri,
                    destRootName = destName,
                    convertWiiIsoToWbfs = convertWbfs,
                    scrubEmptyBlocks = scrubEmpty,
                    scrubUpdatePartitions = scrubUpdate,
                    wbfsSectorShift = shift,
                    splitPreset = splitPreset,
                    customSplitMb = mb,
                    customFolderName = customFolder,
                    customFileBaseName = customFile,
                    extractRetroZip = extractRetroZip,
                    autoConvertAndFormat = autoConvertAndFormat
                )
            }
        )

        is ActiveBackupDialog.CheatManager -> {
            val cheatSet = toolsState.activeCheatSet
            if (cheatSet != null) {
                CheatManagerDialog(
                    cheatSet = cheatSet,
                    isFetchingOnline = toolsState.isFetchingCheats,
                    settings = uiState.settings,
                    onDismiss = { viewModel.closeCheatManager() },
                    onToggleEntry = { viewModel.toggleCheatEntry(it) },
                    onAddCustomEntry = { name, hex, note ->
                        viewModel.addCustomCheatEntry(name, hex, note)
                    },
                    onDeleteEntry = { viewModel.deleteCheatEntry(it) },
                    onImportCheatFile = { importCheatFileLauncher.launch(arrayOf("*/*")) },
                    onFetchOnline = { viewModel.fetchOnlineCheats() },
                    onPickTargetDest = { cb ->
                        pendingCustomDestCallback = cb
                        customDestLauncher.launch(null)
                    },
                    onExportGct = { uri, name ->
                        viewModel.exportActiveCheatsToTarget(uri, name)
                    }
                )
            }
        }

        is ActiveBackupDialog.Convert -> ConvertBackupDialog(
            backup = dialog.backup,
            settings = uiState.settings,
            onDismiss = { viewModel.openDialog(null) },
            onPickCustomDest = { cb ->
                pendingCustomDestCallback = cb
                customDestLauncher.launch(null)
            },
            onConfirmConvert = { format, uri, name, preset, mb, scrubEmpty, scrubUpdate, wbfsShift ->
                viewModel.startConversion(
                    backup = dialog.backup,
                    targetFormat = format,
                    destDirUri = uri,
                    destDirName = name,
                    splitPreset = preset,
                    customSplitMb = mb,
                    scrubEmptyBlocks = scrubEmpty,
                    scrubUpdatePartitions = scrubUpdate,
                    wbfsSectorShift = wbfsShift
                )
            }
        )

        is ActiveBackupDialog.Split -> SplitBackupDialog(
            backup = dialog.backup,
            settings = uiState.settings,
            onDismiss = { viewModel.openDialog(null) },
            onPickCustomDest = { cb ->
                pendingCustomDestCallback = cb
                customDestLauncher.launch(null)
            },
            onConfirmSplit = { uri, name, preset, mb ->
                viewModel.startSplit(dialog.backup, uri, name, preset, mb)
            }
        )

        is ActiveBackupDialog.Merge -> MergeBackupDialog(
            backup = dialog.backup,
            settings = uiState.settings,
            onDismiss = { viewModel.openDialog(null) },
            onPickCustomDest = { cb ->
                pendingCustomDestCallback = cb
                customDestLauncher.launch(null)
            },
            onConfirmMerge = { uri, name ->
                viewModel.startMerge(dialog.backup, uri, name)
            }
        )

        is ActiveBackupDialog.ConfirmDelete -> ConfirmDeleteDialog(
            backups = dialog.backups,
            onDismiss = { viewModel.openDialog(null) },
            onConfirmDelete = { viewModel.confirmDeleteBackups(dialog.backups) }
        )

        is ActiveBackupDialog.Mq1PathCheck -> Mq1PathCheckDialog(
            report = dialog.report,
            onDismiss = { viewModel.openDialog(null) }
        )

        null -> Unit
    }
}

@Composable
private fun TabIcon(tab: AppTab, selected: Boolean, activeJobsCount: Int) {
    val icon = when (tab) {
        AppTab.LIBRARY -> if (selected) Icons.Filled.Album else Icons.Outlined.Album
        AppTab.HOMEBREW -> if (selected) Icons.Filled.CloudDownload else Icons.Outlined.CloudDownload
        AppTab.QUEUE -> if (selected) Icons.Filled.SwapVert else Icons.Outlined.SwapVert
        AppTab.LOGS -> if (selected) Icons.Filled.ReceiptLong else Icons.Outlined.ReceiptLong
        AppTab.TOOLS -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
    }
    if (tab == AppTab.QUEUE && activeJobsCount > 0) {
        BadgedBox(badge = { Badge { Text(activeJobsCount.toString()) } }) {
            Icon(imageVector = icon, contentDescription = tabLabel(tab))
        }
    } else {
        Icon(imageVector = icon, contentDescription = tabLabel(tab))
    }
}

@Composable
private fun tabLabel(tab: AppTab): String = when (tab) {
    AppTab.LIBRARY -> stringResource(R.string.nav_library)
    AppTab.HOMEBREW -> stringResource(R.string.nav_homebrew)
    AppTab.QUEUE -> stringResource(R.string.nav_queue)
    AppTab.LOGS -> stringResource(R.string.nav_logs)
    AppTab.TOOLS -> stringResource(R.string.nav_tools)
}
