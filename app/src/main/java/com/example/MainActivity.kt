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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.audio.BackgroundMusicManager
import com.example.io.LocaleHelper
import com.example.io.SafTreeHelper
import com.example.model.AppLanguage
import com.example.model.AppThemeMode
import com.example.model.GameBackup
import com.example.ui.components.WiiBottomNavBar
import com.example.ui.components.WiiDiscLogoMark
import com.example.ui.components.WiiDriveStatusChip
import com.example.ui.components.WiiNavBarItem
import com.example.ui.dialogs.BackupDetailBottomSheet
import com.example.ui.dialogs.CheatManagerDialog
import com.example.ui.dialogs.ConfirmDeleteDialog
import com.example.ui.dialogs.ConversionTutorialDialog
import com.example.ui.dialogs.ConvertBackupDialog
import com.example.ui.dialogs.ImportTransferDialog
import com.example.ui.dialogs.MergeBackupDialog
import com.example.ui.dialogs.Mq1PathCheckDialog
import com.example.ui.dialogs.OnboardingGuideDialog
import com.example.ui.dialogs.QuickConvertDialog
import com.example.ui.dialogs.SplitBackupDialog
import com.example.ui.dialogs.isDirectConvertible
import com.example.ui.screens.HomebrewScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.QueueScreen
import com.example.ui.screens.ToolsSettingsScreen
import com.example.ui.theme.TinyWiiTheme
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.ActiveBackupDialog
import com.example.viewmodel.AppTab
import com.example.viewmodel.TinyWiiViewModel

class MainActivity : ComponentActivity() {
    private lateinit var backgroundMusicManager: BackgroundMusicManager
    private val bgmLifecycleObserver = LifecycleEventObserver { _, event ->
        if (!::backgroundMusicManager.isInitialized) return@LifecycleEventObserver
        when (event) {
            Lifecycle.Event.ON_RESUME -> backgroundMusicManager.onAppResume()
            Lifecycle.Event.ON_PAUSE -> backgroundMusicManager.onAppPause()
            Lifecycle.Event.ON_STOP -> backgroundMusicManager.onAppStop()
            Lifecycle.Event.ON_DESTROY -> backgroundMusicManager.onAppDestroy(isFinishing = isFinishing)
            else -> Unit
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.io.HomebrewImageLoader.installAsGlobalImageLoader(applicationContext)
        backgroundMusicManager = BackgroundMusicManager.getInstance(applicationContext)
        lifecycle.addObserver(bgmLifecycleObserver)
        enableEdgeToEdge()
        setContent {
            val viewModel: TinyWiiViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val themeMode = uiState.settings.themeMode
            val isDark = themeMode == AppThemeMode.WII_BLACK
            val view = LocalView.current

            if (!view.isInEditMode) {
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !isDark
                    controller.isAppearanceLightNavigationBars = !isDark
                }
            }

            TinyWiiTheme(themeMode = themeMode) {
                TinyWiiApp(
                    viewModel = viewModel,
                    backgroundMusicManager = backgroundMusicManager
                )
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
    viewModel: TinyWiiViewModel = viewModel(),
    backgroundMusicManager: BackgroundMusicManager? = null
) {
    val context = LocalContext.current
    val musicManager = remember(context, backgroundMusicManager) {
        backgroundMusicManager ?: BackgroundMusicManager.getInstance(context.applicationContext)
    }
    DisposableEffect(musicManager, viewModel) {
        musicManager.setLogCallback { severity, message ->
            viewModel.logBgmEvent(severity, message)
        }
        onDispose {
            musicManager.setLogCallback(null)
        }
    }
    val bgmEnabled by musicManager.isEnabled.collectAsStateWithLifecycle()
    val bgmVolume by musicManager.volume.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val toolsState by viewModel.toolsUiState.collectAsStateWithLifecycle()
    val homebrewState by viewModel.homebrewUiState.collectAsStateWithLifecycle()
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val pendingTargetRequest by viewModel.pendingTargetRequest.collectAsStateWithLifecycle()
    val showOnboardingGuide by viewModel.showOnboardingGuide.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val wiiloadTestState by viewModel.wiiloadTestState.collectAsStateWithLifecycle()
    val showWiiConnectionDialog by viewModel.showWiiConnectionDialog.collectAsStateWithLifecycle()
    val pendingWiiloadAction by viewModel.pendingWiiloadAction.collectAsStateWithLifecycle()
    val homebrewSourceToggles by viewModel.homebrewSourceToggles.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }
    var openHomebrewSourcesOnTools by remember { mutableStateOf(false) }
    var quickConvertBackup by remember { mutableStateOf<GameBackup?>(null) }
    var showConversionTutorial by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    if (currentTab != AppTab.LIBRARY) {
        BackHandler { currentTab = AppTab.LIBRARY }
    }

    LaunchedEffect(Unit) {
        viewModel.triggerStartupAutoUpdateCheck()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissSnackbar()
        }
    }

    // Android 8+ Unknown-App-Sources Settings Launcher for in-app APK updates
    val installPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.onReturnedFromInstallPermissionSettings()
    }

    LaunchedEffect(appUpdateState.needsInstallPermission) {
        if (appUpdateState.needsInstallPermission) {
            runCatching {
                installPermissionLauncher.launch(
                    com.example.io.AppUpdateInstaller.createManageUnknownAppSourcesIntent(context)
                )
            }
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
    val wii = WiiTheme.colors
    val visibleTabs = remember(uiState.settings.homebrewFeatureEnabled) {
        if (uiState.settings.homebrewFeatureEnabled) {
            AppTab.entries
        } else {
            AppTab.entries.filter { it != AppTab.HOMEBREW }
        }
    }
    LaunchedEffect(uiState.settings.homebrewFeatureEnabled, currentTab) {
        if (!uiState.settings.homebrewFeatureEnabled && currentTab == AppTab.HOMEBREW) {
            currentTab = AppTab.LIBRARY
        }
    }
    val navItems = visibleTabs.map { tab ->
        WiiNavBarItem(
            id = tab.name,
            label = tabLabel(tab),
            selectedIcon = tabIconVector(tab, selected = true),
            unselectedIcon = tabIconVector(tab, selected = false),
            badgeCount = if (tab == AppTab.QUEUE) activeJobsCount else 0
        )
    }

    var showDriveMenu by remember { mutableStateOf(false) }
    val hasTargetDrive = !uiState.settings.targetDriveName.isNullOrBlank()
    val driveChipLabel = if (hasTargetDrive) {
        uiState.settings.targetDriveName ?: stringResource(R.string.drive_active_target)
    } else {
        stringResource(R.string.drive_select_usb_sd_short)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 720.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                WiiDiscLogoMark(size = 32.dp, accentColor = wii.accentCyan)
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            if (currentTab == AppTab.LIBRARY) {
                                Box {
                                    WiiDriveStatusChip(
                                        label = driveChipLabel,
                                        isConnected = hasTargetDrive,
                                        onClick = { showDriveMenu = true },
                                        modifier = Modifier.testTag("set_target_drive_button")
                                    )
                                    DropdownMenu(
                                        expanded = showDriveMenu,
                                        onDismissRequest = { showDriveMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.CreateNewFolder,
                                                    contentDescription = null,
                                                    tint = wii.accentCyan
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_add_internal_folder)) },
                                            onClick = {
                                                showDriveMenu = false
                                                mountFolderLauncher.launch(null)
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.Usb,
                                                    contentDescription = null,
                                                    tint = wii.accentCyan
                                                )
                                            },
                                            text = {
                                                Text(
                                                    text = uiState.settings.targetDriveName?.let {
                                                        stringResource(R.string.action_change_target_usb_sd, it)
                                                    } ?: stringResource(R.string.action_set_target_usb_sd)
                                                )
                                            },
                                            onClick = {
                                                showDriveMenu = false
                                                targetDriveLauncher.launch(null)
                                            }
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { showConversionTutorial = true },
                                    modifier = Modifier.testTag("library_help_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                                        contentDescription = stringResource(R.string.action_conversion_help),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.rescanLibrary() },
                                    enabled = !uiState.isScanning && uiState.settings.mountedFolders.isNotEmpty(),
                                    modifier = Modifier.testTag("rescan_library_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.action_rescan),
                                        tint = if (!uiState.isScanning && uiState.settings.mountedFolders.isNotEmpty()) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                        }
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = wii.navBarContainer,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    HorizontalDivider(thickness = 1.dp, color = wii.navBarBorder)
                }
            },
            floatingActionButton = {
                if (currentTab == AppTab.LIBRARY && uiState.selectedIds.isEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = { importGamesLauncher.launch(arrayOf("*/*")) },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = wii.accentCyan,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        elevation = FloatingActionButtonDefaults.elevation(
                            defaultElevation = if (wii.isDark) 8.dp else 6.dp,
                            pressedElevation = 10.dp
                        ),
                        modifier = Modifier
                            .shadow(
                                elevation = 12.dp,
                                shape = RoundedCornerShape(16.dp),
                                ambientColor = wii.accentCyan.copy(alpha = 0.48f),
                                spotColor = wii.accentCyan.copy(alpha = 0.56f)
                            )
                            .testTag("import_games_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_add_game),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            bottomBar = {
                if (!useRail) {
                    WiiBottomNavBar(
                        items = navItems,
                        selectedId = currentTab.name,
                        onSelect = { id ->
                            currentTab = AppTab.valueOf(id)
                        }
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = wii.navBarContainer
                    ) {
                        visibleTabs.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}"),
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = wii.accentCyan,
                                    selectedTextColor = wii.accentCyan,
                                    indicatorColor = wii.cyanGlowSubtle,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                icon = { TabIcon(tab = tab, selected = selected, activeJobsCount = activeJobsCount) },
                                label = { Text(tabLabel(tab), maxLines = 1) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        AppTab.LIBRARY -> {
                            val cheatSetsByGameId = remember(toolsState.savedCheatSets) {
                                toolsState.savedCheatSets.associateBy { it.gameId.uppercase() }
                            }
                            LibraryScreen(
                                state = uiState,
                                onMountFolder = { mountFolderLauncher.launch(null) },
                                onRemoveMountedFolder = { viewModel.removeMountedFolder(it) },
                                onImportGames = { importGamesLauncher.launch(arrayOf("*/*")) },
                                onPickTargetDrive = { targetDriveLauncher.launch(null) },
                                onRescan = { viewModel.rescanLibrary() },
                                onSourceTabChange = { viewModel.setSourceTab(it) },
                                onSearchChange = { viewModel.setSearchQuery(it) },
                                onFilterChange = { viewModel.setActiveFilterKey(it) },
                                onSortChange = { viewModel.setSortOrder(it) },
                                onCardClick = { viewModel.openDetail(it) },
                                onTransferSingle = { backup ->
                                    when {
                                        backup.isDirectConvertible() -> quickConvertBackup = backup
                                        com.example.model.DemoLibraryFixtures.isDemoBackup(backup) ->
                                            viewModel.simulateDemoTransfer(backup)
                                        else -> viewModel.openTransferDialogForSingle(backup)
                                    }
                                },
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
                                },
                                onOpenConversionTutorial = { showConversionTutorial = true },
                                cheatSetsByGameId = cheatSetsByGameId,
                                onOpenCheats = { backup ->
                                    viewModel.openCheatManager(backup.gameId, backup.displayTitle)
                                },
                                onToggleCheatsMaster = { gid, title, enabled ->
                                    viewModel.toggleCheatMasterEnabled(gid, title, enabled)
                                }
                            )
                        }

                        AppTab.HOMEBREW -> HomebrewScreen(
                            uiState = homebrewState,
                            targetDriveUri = uiState.settings.targetDriveUri,
                            targetDriveName = uiState.settings.targetDriveName,
                            wiiIpAddress = uiState.settings.wiiIpAddress,
                            onOpenWiiConnection = { viewModel.openWiiConnectionDialog() },
                            onLaunchOnWii = { app -> viewModel.requestLaunchHomebrewOnWii(app) },
                            onEnsureLoaded = { viewModel.ensureHomebrewCatalogLoaded() },
                            onRefresh = { viewModel.refreshHomebrewCatalog() },
                            onSearchChange = { viewModel.setHomebrewSearch(it) },
                            onCategoryChange = { viewModel.setHomebrewCategory(it) },
                            onSourceFilterChange = { viewModel.setHomebrewSourceFilter(it) },
                            onAddCustomRepo = { viewModel.upsertCustomHomebrewRepo(it) },
                            onToggleCustomRepoEnabled = { id, enabled ->
                                viewModel.toggleCustomHomebrewRepoEnabled(id, enabled)
                            },
                            onDeleteCustomRepo = { viewModel.deleteCustomHomebrewRepo(it) },
                            onTogglePreset = { preset, enabled ->
                                viewModel.setHomebrewPresetEnabled(preset, enabled)
                            },
                            onOpenHomebrewSourcesSettings = {
                                openHomebrewSourcesOnTools = true
                                currentTab = AppTab.TOOLS
                            },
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
                            onCancelJob = { viewModel.cancelJob(it) },
                            onHandoffCloudFile = { file, name, source ->
                                viewModel.handoffCloudTempFileToConverter(file, name, source)
                            },
                            onLogFtpEvent = { sev, msg ->
                                viewModel.logFtpEvent(sev, msg)
                            },
                            onLogCloudEvent = { sev, msg ->
                                viewModel.logCloudNasEvent(sev, msg)
                            }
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
                            onUpdateThemeMode = { viewModel.updateThemeMode(it) },
                            onUpdateAppLanguage = { lang ->
                                if (lang != uiState.settings.appLanguage) {
                                    LocaleHelper.saveLanguage(context, lang)
                                    viewModel.updateAppLanguage(lang)
                                    (context as? ComponentActivity)?.recreate()
                                }
                            },
                            onUpdateDemoLibraryEnabled = { enabled ->
                                viewModel.updateDemoLibraryEnabled(enabled)
                            },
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
                            customHomebrewRepoErrors = homebrewState.customRepoErrors,
                            homebrewSourceToggles = homebrewSourceToggles,
                            onToggleHomebrewOsc = { enabled ->
                                viewModel.setHomebrewOscEnabled(enabled)
                            },
                            onToggleHomebrewGitHub = { enabled ->
                                viewModel.setHomebrewGitHubCuratedEnabled(enabled)
                            },
                            onToggleHomebrewPreset = { preset, enabled ->
                                viewModel.setHomebrewPresetEnabled(preset, enabled)
                            },
                            autoOpenHomebrewSources = openHomebrewSourcesOnTools,
                            onConsumedAutoOpenHomebrewSources = { openHomebrewSourcesOnTools = false },
                            onUpsertCustomHomebrewRepo = { repo ->
                                viewModel.upsertCustomHomebrewRepo(repo)
                            },
                            onToggleCustomHomebrewRepoEnabled = { id, enabled ->
                                viewModel.toggleCustomHomebrewRepoEnabled(id, enabled)
                            },
                            onDeleteCustomHomebrewRepo = { id ->
                                viewModel.deleteCustomHomebrewRepo(id)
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
                            onToggleCheatMaster = { gid, title, enabled ->
                                viewModel.toggleCheatMasterEnabled(gid, title, enabled)
                            },
                            onFetchAllCovers = { viewModel.fetchAllMissingCovers() },
                            onOpenOnboardingGuide = { viewModel.openOnboardingGuide() },
                            isCheckingUpdates = appUpdateState.isChecking,
                            updateStatusMessage = appUpdateState.statusMessage,
                            updateStatusIsError = appUpdateState.statusIsError,
                            lastUpdateCheckMs = appUpdateState.lastCheckedAtMs,
                            onToggleAutoCheckUpdates = { viewModel.updateAutoCheckUpdates(it) },
                            onCheckForUpdatesNow = { viewModel.checkForAppUpdates(manual = true) },
                            wiiloadTestState = wiiloadTestState,
                            onOpenWiiConnectionDialog = { viewModel.openWiiConnectionDialog() },
                            onTestWiiConnection = {
                                viewModel.testWiiConnection(
                                    uiState.settings.wiiIpAddress,
                                    uiState.settings.wiiPort.toString()
                                )
                            },
                            onUpdateHomebrewFeatureEnabled = { enabled ->
                                viewModel.updateHomebrewFeatureEnabled(enabled)
                            },
                            bgmEnabled = bgmEnabled,
                            bgmVolume = bgmVolume,
                            bgmTrackCount = musicManager.trackCount,
                            onToggleBgm = { enabled -> musicManager.setEnabled(enabled) },
                            onUpdateBgmVolume = { vol -> musicManager.setVolume(vol) },
                            onLogSelfTestSummary = { p, w, f, detail ->
                                viewModel.logSelfTestSummary(p, w, f, detail)
                            },
                            onLogAppSelfTestReport = { report ->
                                viewModel.logAppSelfTestReport(report)
                            },
                            onLogFtpEvent = { sev, msg ->
                                viewModel.logFtpEvent(sev, msg)
                            },
                            onLogCloudEvent = { sev, msg ->
                                viewModel.logCloudNasEvent(sev, msg)
                            },
                            onHandoffCloudFile = { file, name, source ->
                                viewModel.handoffCloudTempFileToConverter(file, name, source)
                            }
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

    // In-App GitHub Update Dialog
    appUpdateState.availableUpdate?.let { updateInfo ->
        com.example.ui.dialogs.AppUpdateDialog(
            updateInfo = updateInfo,
            updateState = appUpdateState,
            onDownloadAndInstall = { viewModel.downloadAndInstallUpdate() },
            onCancelDownload = { viewModel.cancelUpdateDownload() },
            onOpenInstallSettings = {
                runCatching {
                    installPermissionLauncher.launch(
                        com.example.io.AppUpdateInstaller.createManageUnknownAppSourcesIntent(context)
                    )
                }
            },
            onOpenInBrowser = { viewModel.openUpdateInBrowser() },
            onLater = { viewModel.dismissUpdateDialogLater() },
            onSkip = { viewModel.skipAvailableUpdate() }
        )
    }

    if (showWiiConnectionDialog) {
        com.example.ui.dialogs.WiiConnectionDialog(
            initialIp = uiState.settings.wiiIpAddress,
            initialPort = uiState.settings.wiiPort,
            testState = wiiloadTestState,
            hasPendingLaunch = pendingWiiloadAction != null,
            onTestConnection = { ip, port -> viewModel.testWiiConnection(ip, port) },
            onSave = { ip, port -> viewModel.saveWiiConnection(ip, port) },
            onInputChanged = { viewModel.resetWiiloadTestState() },
            onDismiss = { viewModel.dismissWiiConnectionDialog() }
        )
    }

    quickConvertBackup?.let { backup ->
        QuickConvertDialog(
            backup = backup,
            settings = uiState.settings,
            onPickTargetDrive = { targetDriveLauncher.launch(null) },
            onStartConversion = { destUri, destName ->
                if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
                    viewModel.simulateDemoTransfer(backup)
                } else {
                    viewModel.confirmImportOrTransfer(
                        backups = listOf(backup),
                        destRootUri = destUri,
                        destRootName = destName,
                        convertWiiIsoToWbfs = true,
                        scrubEmptyBlocks = uiState.settings.scrubEmptyBlocksOnWbfs,
                        scrubUpdatePartitions = uiState.settings.scrubUpdatePartitions,
                        wbfsSectorShift = uiState.settings.wbfsSectorShift,
                        splitPreset = uiState.settings.defaultSplitPreset,
                        customSplitMb = uiState.settings.customSplitSizeMb,
                        extractRetroZip = if (backup.system.isRetroEmulator &&
                            backup.format == com.example.model.DiscFormat.ZIP_ROM &&
                            backup.system != com.example.model.ConsoleSystem.ARCADE
                        ) true else null,
                        autoConvertAndFormat = true
                    )
                }
                quickConvertBackup = null
            },
            onDismiss = { quickConvertBackup = null }
        )
    }

    if (showConversionTutorial) {
        ConversionTutorialDialog(
            onDismiss = { showConversionTutorial = false }
        )
    }

    // Detail Sheet (or interactive read-only Format & Target Preview for Demo entries)
    uiState.detailBackup?.let { backup ->
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            com.example.ui.dialogs.DemoFormatDetailDialog(
                backup = backup,
                settings = uiState.settings,
                onSimulateTransfer = { viewModel.simulateDemoTransfer(backup) },
                onDismiss = { viewModel.openDetail(null) }
            )
        } else {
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
                onSendToWii = {
                    viewModel.openDetail(null)
                    viewModel.sendLibraryBackupToWii(backup)
                },
                onRequestDelete = { viewModel.openDialog(ActiveBackupDialog.ConfirmDelete(listOf(backup))) }
            )
        }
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
                    onToggleMasterEnabled = { enabled ->
                        viewModel.toggleCheatMasterEnabled(cheatSet.gameId, cheatSet.gameTitle, enabled)
                    },
                    onToggleEntry = { viewModel.toggleCheatEntry(it) },
                    onAddCustomEntry = { name, hex, note ->
                        viewModel.addCustomCheatEntry(name, hex, note)
                    },
                    onUpdateEntry = { entryId, name, hex, note ->
                        viewModel.updateCheatEntry(entryId, name, hex, note)
                    },
                    onDeleteEntry = { viewModel.deleteCheatEntry(it) },
                    onDeleteAllCheats = { viewModel.deleteAllCheatsForGame(cheatSet.gameId) },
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

private fun tabIconVector(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.LIBRARY -> if (selected) Icons.Filled.Album else Icons.Outlined.Album
    AppTab.HOMEBREW -> if (selected) Icons.Filled.CloudDownload else Icons.Outlined.CloudDownload
    AppTab.QUEUE -> if (selected) Icons.Filled.SwapVert else Icons.Outlined.SwapVert
    AppTab.LOGS -> if (selected) Icons.AutoMirrored.Filled.ReceiptLong else Icons.AutoMirrored.Outlined.ReceiptLong
    AppTab.TOOLS -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
}

@Composable
private fun TabIcon(tab: AppTab, selected: Boolean, activeJobsCount: Int) {
    val icon = tabIconVector(tab, selected)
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
