package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.io.CoverArtManager
import com.example.io.CoverArtType
import com.example.io.HomebrewClient
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.AppThemeMode
import com.example.model.BackupJob
import com.example.model.CheatEntry
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.DiscFormat
import com.example.model.DiscPart
import com.example.model.DiscVerificationReport
import com.example.model.GameBackup
import com.example.model.GameCheatSet
import com.example.model.HomebrewApp
import com.example.model.HomebrewCatalogState
import com.example.model.HomebrewCategory
import com.example.model.JobOperationType
import com.example.model.LibraryFilterOption
import com.example.model.LibrarySortOrder
import com.example.model.LogEntry
import com.example.model.LogSeverity
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSourceType
import com.example.model.StorageSpaceInfo
import com.example.model.WadFileInfo
import com.example.repository.BackupLibraryRepository
import com.example.repository.JobQueueManager
import com.example.repository.SettingsRepository
import com.example.tools.CheatCodeManager
import com.example.tools.Mq1PathCheckReport
import com.example.tools.SelectionTransferToolkit
import com.example.tools.WadProcessor
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class AppTab {
    LIBRARY,
    HOMEBREW,
    QUEUE,
    LOGS,
    TOOLS // Rightmost tab per spec
}

sealed interface ActiveBackupDialog {
    data class Convert(val backup: GameBackup) : ActiveBackupDialog
    data class ImportTransfer(val backups: List<GameBackup>, val isImportFromExternalPicker: Boolean) : ActiveBackupDialog
    data class Split(val backup: GameBackup) : ActiveBackupDialog
    data class Merge(val backup: GameBackup) : ActiveBackupDialog
    data class ConfirmDelete(val backups: List<GameBackup>) : ActiveBackupDialog
    data class CheatManager(val gameId: String, val gameTitle: String) : ActiveBackupDialog
    data class Mq1PathCheck(val report: Mq1PathCheckReport) : ActiveBackupDialog
}

sealed interface PendingTargetRequest {
    data class GamesImportOrTransfer(
        val backups: List<GameBackup>,
        val isImportFromExternalPicker: Boolean
    ) : PendingTargetRequest

    data class HomebrewInstall(
        val app: HomebrewApp
    ) : PendingTargetRequest

    data class HomebrewCustomZip(
        val slug: String,
        val zipUrl: String
    ) : PendingTargetRequest
}

data class LibraryUiState(
    val settings: AppSettings = AppSettings(),
    val allBackups: List<GameBackup> = emptyList(),
    val visibleBackups: List<GameBackup> = emptyList(),
    val selectedSourceTab: StorageSourceType = StorageSourceType.INTERNAL,
    val internalBackupCount: Int = 0,
    val externalBackupCount: Int = 0,
    val searchQuery: String = "",
    val activeFilterKey: String = LibraryFilterOption.KEY_ALL,
    val availableFilters: List<LibraryFilterOption> = AppSettings().buildVisibleLibraryFilters(),
    val sortOrder: LibrarySortOrder = LibrarySortOrder.TITLE_ASC,
    val selectedIds: Set<String> = emptySet(),
    val isScanning: Boolean = false,
    val scanStatusText: String = "",
    val detailBackup: GameBackup? = null,
    val activeDialog: ActiveBackupDialog? = null,
    val snackbarMessage: String? = null,
    val coverPaths: Map<String, String> = emptyMap(),
    val discArtPaths: Map<String, String> = emptyMap(),
    val cachedCoversCount: Int = 0,
    val targetStorageSpace: StorageSpaceInfo? = null,
    val duplicateGameIds: Map<String, List<GameBackup>> = emptyMap()
)

data class ToolsUiState(
    val scannedWads: List<WadFileInfo> = emptyList(),
    val activeWad: WadFileInfo? = null,
    val activeCheatSet: GameCheatSet? = null,
    val savedCheatSets: List<GameCheatSet> = emptyList(),
    val isFetchingCheats: Boolean = false
)

data class HomebrewUiState(
    val catalogState: HomebrewCatalogState = HomebrewCatalogState.Loading,
    val visibleApps: List<HomebrewApp> = emptyList(),
    val searchQuery: String = "",
    val selectedCategory: HomebrewCategory = HomebrewCategory.ALL,
    val selectedSourceFilter: com.example.model.HomebrewSourceFilter = com.example.model.HomebrewSourceFilter.ALL,
    val visibleSourceFilters: List<com.example.model.HomebrewSourceFilter> = listOf(
        com.example.model.HomebrewSourceFilter.ALL,
        com.example.model.HomebrewSourceFilter.OSC,
        com.example.model.HomebrewSourceFilter.GITHUB
    ),
    val sourceToggles: com.example.model.HomebrewSourceToggles = com.example.model.HomebrewSourceToggles(),
    val hasAnyEnabledSource: Boolean = true,
    val githubStatus: com.example.model.GitHubFeedStatus = com.example.model.GitHubFeedStatus.IDLE,
    val githubFromCache: Boolean = false,
    val githubErrorDetail: String? = null,
    val customRepos: List<com.example.model.CustomHomebrewRepo> = emptyList(),
    val customRepoErrors: Map<String, String> = emptyMap(),
    val homebrewJobsBySlug: Map<String, BackupJob> = emptyMap()
)

data class AppUpdateUiState(
    val isChecking: Boolean = false,
    val availableUpdate: com.example.io.AppUpdateInfo? = null,
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val needsInstallPermission: Boolean = false,
    val downloadError: String? = null,
    val statusMessage: String? = null,
    val statusIsError: Boolean = false,
    val lastCheckedAtMs: Long = 0L
)

sealed interface WiiloadTestState {
    data object Idle : WiiloadTestState
    data object Testing : WiiloadTestState
    data class Success(val host: String, val port: Int, val latencyMs: Long) : WiiloadTestState
    data class Error(val message: String) : WiiloadTestState
}

sealed interface PendingWiiloadAction {
    data class LaunchHomebrew(val app: HomebrewApp) : PendingWiiloadAction
    data class SendLocalUri(val uri: Uri, val fileName: String, val gameIdHint: String = "WIILOAD") : PendingWiiloadAction
}

class TinyWiiViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val settingsRepo = SettingsRepository(context)
    private val libraryRepo = BackupLibraryRepository(context)

    private lateinit var jobQueueManager: JobQueueManager

    private val _allBackups = MutableStateFlow<List<GameBackup>>(emptyList())
    private val _selectedSourceTab = MutableStateFlow(StorageSourceType.INTERNAL)
    private val _searchQuery = MutableStateFlow("")
    private val _activeFilterKey = MutableStateFlow(LibraryFilterOption.KEY_ALL)
    private val _sortOrder = MutableStateFlow(LibrarySortOrder.TITLE_ASC)
    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isScanning = MutableStateFlow(false)
    private val _scanStatusText = MutableStateFlow("")
    private val _detailBackupId = MutableStateFlow<String?>(null)
    private val _activeDialog = MutableStateFlow<ActiveBackupDialog?>(null)
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    private val _coverPaths = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _discArtPaths = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _cachedCoversCount = MutableStateFlow(CoverArtManager.countCachedCovers(context))
    private val _targetStorageSpace = MutableStateFlow<StorageSpaceInfo?>(null)

    private val _scannedWads = MutableStateFlow<List<WadFileInfo>>(emptyList())
    private val _activeWad = MutableStateFlow<WadFileInfo?>(null)
    private val _activeCheatSet = MutableStateFlow<GameCheatSet?>(null)
    private val _savedCheatSets = MutableStateFlow<List<GameCheatSet>>(CheatCodeManager.listSavedCheatGameIds(context))
    private val _isFetchingCheats = MutableStateFlow(false)

    private val homebrewSourcePrefs = com.example.repository.HomebrewSourcePreferences(context)
    val homebrewSourceToggles: StateFlow<com.example.model.HomebrewSourceToggles> = homebrewSourcePrefs.togglesFlow

    private val _homebrewCatalog = MutableStateFlow<HomebrewCatalogState>(HomebrewCatalogState.Loading)
    private val _homebrewOscApps = MutableStateFlow<List<HomebrewApp>>(emptyList())
    private val _homebrewGithubApps = MutableStateFlow<List<HomebrewApp>>(emptyList())
    private val _homebrewPresetAppsById = MutableStateFlow<Map<com.example.model.HomebrewPresetId, List<HomebrewApp>>>(emptyMap())
    private val _homebrewCustomApps = MutableStateFlow<List<HomebrewApp>>(emptyList())
    private val _homebrewSourceFilter = MutableStateFlow(com.example.model.HomebrewSourceFilter.ALL)
    private val _homebrewGithubStatus = MutableStateFlow(com.example.model.GitHubFeedStatus.IDLE)
    private val _homebrewGithubFromCache = MutableStateFlow(false)
    private val _homebrewGithubError = MutableStateFlow<String?>(null)
    private val _homebrewCustomRepoErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _homebrewSearch = MutableStateFlow("")
    private val _homebrewCategory = MutableStateFlow(HomebrewCategory.ALL)
    private val _pendingTargetRequest = MutableStateFlow<PendingTargetRequest?>(null)
    val pendingTargetRequest: StateFlow<PendingTargetRequest?> = _pendingTargetRequest
    private val _showOnboardingGuide = MutableStateFlow(false)
    val showOnboardingGuide: StateFlow<Boolean> = _showOnboardingGuide
    private val _currentOnboardingStep = MutableStateFlow(0)
    val currentOnboardingStep: StateFlow<Int> = _currentOnboardingStep
    private val _appUpdateState = MutableStateFlow(AppUpdateUiState())
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState
    private val _wiiloadTestState = MutableStateFlow<WiiloadTestState>(WiiloadTestState.Idle)
    val wiiloadTestState: StateFlow<WiiloadTestState> = _wiiloadTestState
    private val _showWiiConnectionDialog = MutableStateFlow(false)
    val showWiiConnectionDialog: StateFlow<Boolean> = _showWiiConnectionDialog
    private val _pendingWiiloadAction = MutableStateFlow<PendingWiiloadAction?>(null)
    val pendingWiiloadAction: StateFlow<PendingWiiloadAction?> = _pendingWiiloadAction
    private var autoUpdateCheckLaunched = false
    private var homebrewLoadedOnce = false

    private var scanJob: Job? = null
    private var coverBatchJob: Job? = null
    private var updateDownloadJob: Job? = null
    private val coverSemaphore = Semaphore(3)

    init {
        jobQueueManager = JobQueueManager(
            context = context,
            onVerificationCompleted = { backupId, report ->
                applyVerificationToBackup(backupId, report)
            },
            onLibraryMutated = {
                rescanLibrary()
                refreshTargetStorageSpace()
            }
        )
        viewModelScope.launch {
            val updateCleanup = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.io.HomebrewImageLoader.cleanupLegacyDefaultCoilCache(context)
                com.example.tools.EmulatorRomSupport.cleanupStreamTempDir(context)
                com.example.cloud.CloudNasClient.cleanupAllTempFilesOnStartup(context)
                cleanupOrphanedRootCacheTempFiles(context)
                com.example.io.AppUpdateInstaller.cleanupCachedUpdateApks(context)
            }
            if (updateCleanup.deletedFiles > 0) {
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "UPDATE",
                    "Cleaned up ${updateCleanup.deletedFiles} cached update APK file(s) (${com.example.io.BinaryUtils.formatByteSize(updateCleanup.freedBytes)} freed)."
                )
            }
            val initialSettings = settingsRepo.settingsFlow.first()
            if (!initialSettings.hasSeenOnboarding) {
                _showOnboardingGuide.value = true
            }
            refreshTargetStorageSpace(initialSettings.targetDriveUri)
            if (initialSettings.mountedFolders.isNotEmpty()) {
                rescanLibrary()
            } else {
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "INIT",
                    "Wii Manager Mobile ready. Mount a folder/USB drive or import files."
                )
            }
            if (initialSettings.lastUpdateCheckMs > 0L) {
                _appUpdateState.update { it.copy(lastCheckedAtMs = initialSettings.lastUpdateCheckMs) }
            }
            triggerStartupAutoUpdateCheck(initialSettings)
        }
    }

    fun triggerStartupAutoUpdateCheck(preloadedSettings: AppSettings? = null) {
        if (autoUpdateCheckLaunched) return
        autoUpdateCheckLaunched = true
        viewModelScope.launch {
            val settings = preloadedSettings ?: settingsRepo.settingsFlow.first()
            if (settings.lastUpdateCheckMs > 0L && _appUpdateState.value.lastCheckedAtMs == 0L) {
                _appUpdateState.update { it.copy(lastCheckedAtMs = settings.lastUpdateCheckMs) }
            }
            if (!settings.autoCheckUpdates) return@launch
            checkForAppUpdates(manual = false)
        }
    }

    fun openOnboardingGuide() {
        _currentOnboardingStep.value = 0
        _showOnboardingGuide.value = true
    }

    fun setOnboardingStep(stepIndex: Int) {
        _currentOnboardingStep.value = stepIndex.coerceIn(0, 3)
    }

    fun dismissOnboardingGuide() {
        _showOnboardingGuide.value = false
        viewModelScope.launch {
            settingsRepo.setOnboardingSeen(true)
        }
    }

    val jobs: StateFlow<List<BackupJob>> = jobQueueManager.jobs
    val logs: StateFlow<List<LogEntry>> = jobQueueManager.logs

    private val filterParamsFlow = combine(
        _selectedSourceTab,
        _searchQuery,
        _activeFilterKey,
        _sortOrder,
        _selectedIds
    ) { sourceTab, query, filterKey, sort, selected ->
        FilterParams(sourceTab, query, filterKey, sort, selected)
    }

    private val scanStateFlow = combine(
        _isScanning,
        _scanStatusText,
        _detailBackupId,
        _activeDialog,
        _snackbarMessage
    ) { scanning, status, detailId, dialog, snackbar ->
        ScanUiParams(scanning, status, detailId, dialog, snackbar)
    }

    private val coverAndSpaceFlow = combine(
        _coverPaths,
        _discArtPaths,
        _cachedCoversCount,
        _targetStorageSpace
    ) { covers, discs, count, space ->
        CoverAndSpace(covers, discs, count, space)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        settingsRepo.settingsFlow,
        _allBackups,
        filterParamsFlow,
        scanStateFlow,
        coverAndSpaceFlow
    ) { settings, realBackups, filterParams, scanParams, coverSpace ->
        val backups = if (settings.demoLibraryEnabled) {
            realBackups + com.example.model.DemoLibraryFixtures.buildDemoBackups()
        } else {
            realBackups
        }
        val availableFilters = settings.buildVisibleLibraryFilters()
        val effectiveFilterKey = if (availableFilters.any { it.key == filterParams.filterKey }) {
            filterParams.filterKey
        } else {
            LibraryFilterOption.KEY_ALL
        }
        // Strict separation: never mix Internal Storage and USB/SD-Card backups in the visible list
        val sourceBackups = backups.filter { it.sourceType == filterParams.sourceTab }
        val filtered = filterAndSort(
            backups = sourceBackups,
            query = filterParams.query,
            filterKey = effectiveFilterKey,
            sortOrder = filterParams.sort
        )
        val detail = scanParams.detailId?.let { id -> backups.firstOrNull { it.id == id } }
        val visibleIdSet = filtered.map { it.id }.toSet()
        LibraryUiState(
            settings = settings,
            allBackups = backups,
            visibleBackups = filtered,
            selectedSourceTab = filterParams.sourceTab,
            internalBackupCount = backups.count { it.sourceType == StorageSourceType.INTERNAL },
            externalBackupCount = backups.count { it.sourceType == StorageSourceType.USB_SD },
            searchQuery = filterParams.query,
            activeFilterKey = effectiveFilterKey,
            availableFilters = availableFilters,
            sortOrder = filterParams.sort,
            selectedIds = filterParams.selected.intersect(visibleIdSet),
            isScanning = scanParams.isScanning,
            scanStatusText = scanParams.scanStatusText,
            detailBackup = detail,
            activeDialog = scanParams.activeDialog,
            snackbarMessage = scanParams.snackbarMessage,
            coverPaths = coverSpace.coverPaths,
            discArtPaths = coverSpace.discArtPaths,
            cachedCoversCount = coverSpace.cachedCoversCount,
            targetStorageSpace = coverSpace.targetStorageSpace,
            duplicateGameIds = SelectionTransferToolkit.findDuplicateGameIds(backups)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    val toolsUiState: StateFlow<ToolsUiState> = combine(
        _scannedWads,
        _activeWad,
        _activeCheatSet,
        _savedCheatSets,
        _isFetchingCheats
    ) { wads, activeWad, activeCheat, savedCheats, fetching ->
        ToolsUiState(
            scannedWads = wads,
            activeWad = activeWad,
            activeCheatSet = activeCheat,
            savedCheatSets = savedCheats,
            isFetchingCheats = fetching
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ToolsUiState()
    )

    private data class HomebrewMetaState(
        val sourceFilter: com.example.model.HomebrewSourceFilter,
        val githubStatus: com.example.model.GitHubFeedStatus,
        val githubFromCache: Boolean,
        val githubError: String?,
        val customRepos: List<com.example.model.CustomHomebrewRepo>,
        val customRepoErrors: Map<String, String>,
        val sourceToggles: com.example.model.HomebrewSourceToggles
    )

    private val homebrewMetaFlow = combine(
        _homebrewSourceFilter,
        _homebrewGithubStatus,
        _homebrewGithubFromCache,
        _homebrewGithubError,
        settingsRepo.settingsFlow
    ) { sourceFilter, ghStatus, ghCache, ghError, settings ->
        val syncedRepos = settings.customHomebrewRepos.map { repo ->
            repo.copy(enabled = homebrewSourcePrefs.isCustomRepoEnabledOrDefault(repo.id, repo.enabled))
        }
        HomebrewMetaState(
            sourceFilter = sourceFilter,
            githubStatus = ghStatus,
            githubFromCache = ghCache,
            githubError = ghError,
            customRepos = syncedRepos,
            customRepoErrors = emptyMap(),
            sourceToggles = homebrewSourcePrefs.currentToggles()
        )
    }.combine(_homebrewCustomRepoErrors) { meta, errors ->
        meta.copy(customRepoErrors = errors)
    }.combine(homebrewSourcePrefs.togglesFlow) { meta, toggles ->
        meta.copy(sourceToggles = toggles)
    }

    private data class RawHomebrewBuckets(
        val osc: List<HomebrewApp>,
        val github: List<HomebrewApp>,
        val presets: Map<com.example.model.HomebrewPresetId, List<HomebrewApp>>,
        val custom: List<HomebrewApp>
    )

    private val combinedHomebrewAppsFlow = combine(
        _homebrewOscApps,
        _homebrewGithubApps,
        _homebrewPresetAppsById,
        _homebrewCustomApps
    ) { osc, gh, presets, custom ->
        RawHomebrewBuckets(osc = osc, github = gh, presets = presets, custom = custom)
    }

    val homebrewUiState: StateFlow<HomebrewUiState> = combine(
        _homebrewCatalog,
        combinedHomebrewAppsFlow,
        _homebrewSearch,
        _homebrewCategory,
        homebrewMetaFlow
    ) { catalog, buckets, query, category, meta ->
        val toggles = meta.sourceToggles
        val enabledCustomRepoIds = meta.customRepos.filter { it.enabled }.map { it.id }.toSet()
        val hasAnyEnabled = toggles.hasAnyEnabledSource(meta.customRepos)

        val mergedApps = buildList {
            if (toggles.githubCuratedEnabled) addAll(buckets.github)
            if (toggles.githubSearchEnabled) {
                addAll(buckets.presets[com.example.model.HomebrewPresetId.GITHUB_WII_SEARCH].orEmpty())
            }
            if (toggles.forTheUsersWiiUEnabled) {
                addAll(buckets.presets[com.example.model.HomebrewPresetId.FORTHEUSERS_WIIU].orEmpty())
            }
            if (toggles.wiibrewEnabled) {
                addAll(buckets.presets[com.example.model.HomebrewPresetId.WIIBREW_WIKI].orEmpty())
            }
            addAll(buckets.custom.filter { it.sourceRepoId == null || it.sourceRepoId in enabledCustomRepoIds })
            if (toggles.oscEnabled) addAll(buckets.osc)
        }

        val visibleSourceFilters = buildList {
            if (!hasAnyEnabled) return@buildList
            add(com.example.model.HomebrewSourceFilter.ALL)
            if (toggles.oscEnabled) add(com.example.model.HomebrewSourceFilter.OSC)
            val hasGitHub = toggles.githubCuratedEnabled ||
                toggles.githubSearchEnabled ||
                meta.customRepos.any {
                    it.enabled && (it.repoType == com.example.model.HomebrewRepoType.GITHUB_RELEASES ||
                        it.repoType == com.example.model.HomebrewRepoType.GITHUB_SEARCH)
                }
            if (hasGitHub) add(com.example.model.HomebrewSourceFilter.GITHUB)
            val hasWiki = toggles.wiibrewEnabled ||
                meta.customRepos.any { it.enabled && it.repoType == com.example.model.HomebrewRepoType.MEDIAWIKI }
            if (hasWiki) add(com.example.model.HomebrewSourceFilter.WIKI)
            val hasCustom = toggles.forTheUsersWiiUEnabled ||
                meta.customRepos.any { it.enabled && it.repoType != com.example.model.HomebrewRepoType.MEDIAWIKI }
            if (hasCustom) add(com.example.model.HomebrewSourceFilter.CUSTOM)
        }

        val effectiveSourceFilter = if (meta.sourceFilter in visibleSourceFilters) {
            meta.sourceFilter
        } else {
            com.example.model.HomebrewSourceFilter.ALL
        }

        val q = query.trim().lowercase()
        val visible = mergedApps.filter { app ->
            val srcMatch = when (effectiveSourceFilter) {
                com.example.model.HomebrewSourceFilter.ALL -> true
                com.example.model.HomebrewSourceFilter.OSC -> app.source == com.example.model.HomebrewSource.OSC
                com.example.model.HomebrewSourceFilter.GITHUB -> app.source == com.example.model.HomebrewSource.GITHUB
                com.example.model.HomebrewSourceFilter.WIKI -> app.source == com.example.model.HomebrewSource.WIKI || app.isWikiEntry
                com.example.model.HomebrewSourceFilter.CUSTOM -> app.source == com.example.model.HomebrewSource.CUSTOM
            }
            val catMatch = category == HomebrewCategory.ALL || app.category == category
            val qMatch = q.isEmpty() ||
                app.name.lowercase().contains(q) ||
                app.slug.lowercase().contains(q) ||
                app.author.lowercase().contains(q) ||
                app.shortDescription.lowercase().contains(q)
            srcMatch && catMatch && qMatch
        }

        val effectiveCatalog = when {
            !hasAnyEnabled -> HomebrewCatalogState.Success(emptyList())
            mergedApps.isNotEmpty() -> HomebrewCatalogState.Success(mergedApps)
            catalog is HomebrewCatalogState.Success -> HomebrewCatalogState.Success(mergedApps)
            else -> catalog
        }

        val filteredRepoErrors = meta.customRepoErrors.filterKeys { it in enabledCustomRepoIds }

        HomebrewUiState(
            catalogState = effectiveCatalog,
            visibleApps = visible,
            searchQuery = query,
            selectedCategory = category,
            selectedSourceFilter = effectiveSourceFilter,
            visibleSourceFilters = visibleSourceFilters,
            sourceToggles = toggles,
            hasAnyEnabledSource = hasAnyEnabled,
            githubStatus = if (toggles.githubCuratedEnabled) meta.githubStatus else com.example.model.GitHubFeedStatus.IDLE,
            githubFromCache = if (toggles.githubCuratedEnabled) meta.githubFromCache else false,
            githubErrorDetail = if (toggles.githubCuratedEnabled) meta.githubError else null,
            customRepos = meta.customRepos,
            customRepoErrors = filteredRepoErrors
        )
    }.combine(jobQueueManager.jobs) { state, allJobs ->
        val jobsBySlug = allJobs
            .filter { it.operation == JobOperationType.HOMEBREW_INSTALL || it.operation == JobOperationType.WIILOAD_SEND }
            .sortedByDescending { !it.status.isTerminal }
            .distinctBy { it.gameId }
            .associateBy { it.gameId }
        state.copy(homebrewJobsBySlug = jobsBySlug)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomebrewUiState()
    )

    private data class FilterParams(
        val sourceTab: StorageSourceType,
        val query: String,
        val filterKey: String,
        val sort: LibrarySortOrder,
        val selected: Set<String>
    )

    private data class ScanUiParams(
        val isScanning: Boolean,
        val scanStatusText: String,
        val detailId: String?,
        val activeDialog: ActiveBackupDialog?,
        val snackbarMessage: String?
    )

    private data class CoverAndSpace(
        val coverPaths: Map<String, String>,
        val discArtPaths: Map<String, String>,
        val cachedCoversCount: Int,
        val targetStorageSpace: StorageSpaceInfo?
    )

    private fun refreshTargetStorageSpace(explicitUri: String? = uiState.value.settings.targetDriveUri) {
        viewModelScope.launch(Dispatchers.IO) {
            val uriStr = explicitUri ?: settingsRepo.settingsFlow.first().targetDriveUri
            _targetStorageSpace.value = uriStr?.let { SafTreeHelper.queryStorageSpace(context, Uri.parse(it)) }
        }
    }

    // --- Game Cover Cache (GameTDB) ---

    private fun prefetchCoversForBackups(backups: List<GameBackup>, forceRefresh: Boolean = false) {
        coverBatchJob?.cancel()
        coverBatchJob = viewModelScope.launch(Dispatchers.IO) {
            var anyAdded = false
            backups.distinctBy { it.gameId }.forEach { backup ->
                if (backup.system.isRetroEmulator) return@forEach
                val gid = backup.gameId
                if (!CoverArtManager.isValidGameId(gid)) return@forEach
                launch {
                    coverSemaphore.withPermit {
                        val cover3d = CoverArtManager.getOrFetchCover(
                            context = context,
                            gameId = gid,
                            title = backup.displayTitle,
                            system = backup.system,
                            region = backup.region,
                            artType = CoverArtType.COVER_3D,
                            forceRefresh = forceRefresh
                        )
                        val cover2d = if (cover3d == null) {
                            CoverArtManager.getOrFetchCover(
                                context = context,
                                gameId = gid,
                                title = backup.displayTitle,
                                system = backup.system,
                                region = backup.region,
                                artType = CoverArtType.COVER_2D,
                                forceRefresh = forceRefresh
                            )
                        } else null

                        val bestCover = cover3d ?: cover2d
                        if (bestCover != null) {
                            _coverPaths.update { it + (gid to bestCover.absolutePath) }
                            anyAdded = true
                        }
                    }
                }
            }
            if (anyAdded) {
                _cachedCoversCount.value = CoverArtManager.countCachedCovers(context)
            }
        }
    }

    fun fetchDetailArtwork(backup: GameBackup, forceRefresh: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val gid = backup.gameId
            if (!CoverArtManager.isValidGameId(gid)) return@launch
            val cover = CoverArtManager.getOrFetchCover(
                context, gid, backup.displayTitle, backup.system, backup.region, CoverArtType.COVER_3D, forceRefresh
            ) ?: CoverArtManager.getOrFetchCover(
                context, gid, backup.displayTitle, backup.system, backup.region, CoverArtType.COVER_2D, forceRefresh
            )
            val disc = CoverArtManager.getOrFetchCover(
                context, gid, backup.displayTitle, backup.system, backup.region, CoverArtType.DISC, forceRefresh
            )
            CoverArtManager.getOrFetchCover(
                context, gid, backup.displayTitle, backup.system, backup.region, CoverArtType.COVER_FULL, forceRefresh
            )
            if (cover != null) _coverPaths.update { it + (gid to cover.absolutePath) }
            if (disc != null) _discArtPaths.update { it + (gid to disc.absolutePath) }
            _cachedCoversCount.value = CoverArtManager.countCachedCovers(context)
            if (forceRefresh) {
                _snackbarMessage.value = if (cover != null) {
                    "Cover art updated for ${backup.displayTitle}"
                } else {
                    "No cover art found on GameTDB for $gid"
                }
            }
        }
    }

    fun fetchAllMissingCovers() {
        val list = uiState.value.allBackups
        if (list.isEmpty()) {
            _snackbarMessage.value = "Scan a backup folder first to fetch covers"
            return
        }
        prefetchCoversForBackups(list, forceRefresh = true)
        _snackbarMessage.value = "Fetching GameTDB covers for ${list.distinctBy { it.gameId }.size} game(s)…"
    }

    // --- Persisted Default Target Drive Resolution ---

    private suspend fun resolveValidDefaultTarget(): Pair<Uri, String>? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val settings = settingsRepo.settingsFlow.first()
        val savedUriStr = settings.targetDriveUri
        if (!savedUriStr.isNullOrBlank()) {
            val savedUri = runCatching { Uri.parse(savedUriStr) }.getOrNull()
            if (savedUri != null && SafTreeHelper.hasTreeWritePermission(context, savedUri)) {
                val resolvedName = settings.targetDriveName?.takeIf { it.isNotBlank() }
                    ?: SafTreeHelper.getTreeDisplayName(context, savedUri)
                return@withContext savedUri to resolvedName
            }
        }

        // If user already mounted a writable USB/SD folder, adopt and persist it automatically as default target
        val writableUsbMount = settings.mountedFolders.firstOrNull { folder ->
            folder.sourceType == StorageSourceType.USB_SD &&
                runCatching { SafTreeHelper.hasTreeWritePermission(context, Uri.parse(folder.uriString)) }
                    .getOrDefault(false)
        }
        if (writableUsbMount != null) {
            val usbUri = Uri.parse(writableUsbMount.uriString)
            SafTreeHelper.takePersistablePermission(context, usbUri)
            settingsRepo.setTargetDrive(writableUsbMount.uriString, writableUsbMount.displayName)
            refreshTargetStorageSpace(writableUsbMount.uriString)
            return@withContext usbUri to writableUsbMount.displayName
        }

        null
    }

    private suspend fun persistDefaultTargetDrive(treeUri: Uri, explicitName: String? = null): String {
        val granted = SafTreeHelper.takePersistablePermission(context, treeUri)
        val name = explicitName?.takeIf { it.isNotBlank() } ?: SafTreeHelper.getTreeDisplayName(context, treeUri)
        val detectedSource = SafTreeHelper.detectStorageSourceType(context, treeUri)
        if (!granted) {
            jobQueueManager.log(LogSeverity.WARNING, "SAF", "Eingeschränkte URI-Berechtigung für Ziel $name")
        }
        settingsRepo.addMountedFolder(
            MountedFolder(
                uriString = treeUri.toString(),
                displayName = name,
                sourceType = detectedSource
            )
        )
        settingsRepo.setTargetDrive(treeUri.toString(), name)
        refreshTargetStorageSpace(treeUri.toString())
        jobQueueManager.log(
            LogSeverity.SUCCESS,
            "TARGET",
            "Standard-Ziel dauerhaft gespeichert: '$name' (${detectedSource.label})"
        )
        runCatching {
            val syncedActive = CheatCodeManager.syncAllSavedCheatsToDrive(context, treeUri)
            if (syncedActive > 0) {
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "CHEATS",
                    "Gespeicherte Cheats synchronisiert ($syncedActive aktiv → /codes/)"
                )
            }
        }
        return name
    }

    fun onAutoTargetDrivePicked(treeUri: Uri) {
        val pending = _pendingTargetRequest.value
        _pendingTargetRequest.value = null
        viewModelScope.launch {
            val destName = persistDefaultTargetDrive(treeUri)
            when (pending) {
                is PendingTargetRequest.GamesImportOrTransfer -> {
                    enqueueGamesWithDefaultSettings(
                        backups = pending.backups,
                        destRootUri = treeUri,
                        destRootName = destName,
                        isImport = pending.isImportFromExternalPicker
                    )
                }
                is PendingTargetRequest.HomebrewInstall -> {
                    installHomebrewApp(pending.app, treeUri, destName)
                }
                is PendingTargetRequest.HomebrewCustomZip -> {
                    installCustomHomebrewZip(pending.slug, pending.zipUrl, treeUri, destName)
                }
                null -> {
                    _snackbarMessage.value = "Standard-Ziel gespeichert: $destName"
                }
            }
            rescanLibrary()
        }
    }

    fun cancelPendingTargetRequest() {
        _pendingTargetRequest.value = null
    }

    private suspend fun enqueueGamesWithDefaultSettings(
        backups: List<GameBackup>,
        destRootUri: Uri,
        destRootName: String,
        isImport: Boolean
    ) {
        val settings = settingsRepo.settingsFlow.first()
        val splitBytes = if (settings.defaultSplitPreset == SplitPreset.CUSTOM) {
            (settings.customSplitSizeMb.coerceAtLeast(64).toLong() * 1024L * 1024L / 32768L) * 32768L
        } else {
            settings.defaultSplitPreset.maxBytes
        }
        backups.forEach { backup ->
            jobQueueManager.enqueueTransferOrganized(
                backup = backup,
                targetRootUri = destRootUri,
                targetRootName = destRootName,
                convertToWbfsForWii = settings.defaultConvertWiiIsoToWbfs,
                scrubEmptyBlocks = settings.scrubEmptyBlocksOnWbfs,
                scrubUpdatePartitions = settings.scrubUpdatePartitions,
                wbfsSectorShift = settings.wbfsSectorShift,
                splitBytes = splitBytes,
                settings = settings,
                autoConvertAndFormat = settings.autoConvertAndFormat
            )
        }
        clearSelection()
        _activeDialog.value = null
        _detailBackupId.value = null
        val verb = if (isImport) "Import" else "Übertragung"
        if (!settings.autoConvertAndFormat) {
            _snackbarMessage.value = "$verb gestartet (${backups.size}) → $destRootName/ (1:1 unverändert)"
            return
        }
        val subFolderHint = when {
            backups.all { it.system == ConsoleSystem.GAMECUBE } -> "games/"
            backups.all { it.system.isRetroEmulator } -> {
                val distinctKeys = backups.map { it.system to it.customEmulatorId }.distinct()
                if (distinctKeys.size == 1) {
                    val (sys, customId) = distinctKeys.first()
                    com.example.tools.EmulatorRomSupport
                        .defaultTargetSegments(sys, settings, customId)
                        .joinToString("/") + "/"
                } else {
                    "Emulator-Ordner/"
                }
            }
            else -> "wbfs/"
        }
        _snackbarMessage.value = "$verb gestartet (${backups.size}) → $destRootName/$subFolderHint"
    }

    // --- SAF Import from Internal Storage -> USB / SD / Target ---

    fun onImportDocumentsPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try {
                // Separate picked .wad files if user chose WAD via Import button!
                val docsWithNames = uris.map { uri ->
                    val name = DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment ?: ""
                    uri to name
                }
                val wadOnlyUris = docsWithNames.filter { it.second.endsWith(".wad", ignoreCase = true) }
                if (wadOnlyUris.isNotEmpty() && wadOnlyUris.size == docsWithNames.size) {
                    val info = WadProcessor.inspectWad(context, wadOnlyUris.first().first, wadOnlyUris.first().second)
                    _activeWad.value = info
                    _snackbarMessage.value = "WAD erkannt (${info.fileName}) — unter Tools → WAD-Manager verfügbar"
                    return@launch
                }

                val currentSettings = settingsRepo.settingsFlow.first()
                val parsedBackups = libraryRepo.parsePickedDocumentsForImport(uris, currentSettings)
                if (parsedBackups.isEmpty()) {
                    _snackbarMessage.value = "Keine unterstützten Wii-, GameCube- oder Emulator-Dateien ausgewählt"
                    return@launch
                }
                parsedBackups.forEach { b ->
                    if (!b.system.isRetroEmulator && CoverArtManager.isValidGameId(b.gameId)) {
                        CoverArtManager.getOrFetchCover(
                            context, b.gameId, b.displayTitle, b.system, b.region, CoverArtType.COVER_3D
                        )?.let { file ->
                            _coverPaths.update { it + (b.gameId to file.absolutePath) }
                        }
                    }
                }

                // Resolve & persist any writable mounted USB/SD folder before opening dialog
                resolveValidDefaultTarget()
                _activeDialog.value = ActiveBackupDialog.ImportTransfer(
                    backups = parsedBackups,
                    isImportFromExternalPicker = true
                )
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to inspect selected files"
                _snackbarMessage.value = msg
                jobQueueManager.log(LogSeverity.ERROR, "IMPORT", msg)
            }
        }
    }

    fun openTransferDialogForSelection() {
        val selected = uiState.value.allBackups.filter { it.id in uiState.value.selectedIds }
        if (selected.isEmpty()) return
        viewModelScope.launch {
            resolveValidDefaultTarget()
            _activeDialog.value = ActiveBackupDialog.ImportTransfer(
                backups = selected,
                isImportFromExternalPicker = false
            )
        }
    }

    fun openTransferDialogForSingle(backup: GameBackup) {
        viewModelScope.launch {
            resolveValidDefaultTarget()
            _activeDialog.value = ActiveBackupDialog.ImportTransfer(
                backups = listOf(backup),
                isImportFromExternalPicker = false
            )
        }
    }

    fun confirmImportOrTransfer(
        backups: List<GameBackup>,
        destRootUri: Uri,
        destRootName: String,
        convertWiiIsoToWbfs: Boolean,
        scrubEmptyBlocks: Boolean,
        scrubUpdatePartitions: Boolean,
        wbfsSectorShift: Int,
        splitPreset: SplitPreset,
        customSplitMb: Int,
        customFolderName: String? = null,
        customFileBaseName: String? = null,
        extractRetroZip: Boolean? = null,
        autoConvertAndFormat: Boolean = true
    ) {
        viewModelScope.launch {
            if (backups.any { com.example.model.DemoLibraryFixtures.isDemoBackup(it) }) {
                _activeDialog.value = null
                _snackbarMessage.value = demoBlockedNotice()
                return@launch
            }
            val writable = kotlinx.coroutines.withContext(Dispatchers.IO) {
                SafTreeHelper.hasTreeWritePermission(context, destRootUri)
            }
            if (!writable) {
                jobQueueManager.log(
                    LogSeverity.ERROR,
                    "SAF",
                    "Keine Schreibrechte für Ziel '$destRootName' ($destRootUri)"
                )
                _snackbarMessage.value =
                    "Keine Schreibrechte für '$destRootName' — bitte Ziel-Ordner (z. B. USB/wbfs) neu auswählen"
                return@launch
            }
            val settings = settingsRepo.settingsFlow.first()
            val hasCurrentValid = settings.targetDriveUri?.let { saved ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { SafTreeHelper.hasTreeWritePermission(context, Uri.parse(saved)) }
                        .getOrDefault(false)
                }
            } == true
            if (!hasCurrentValid) {
                persistDefaultTargetDrive(destRootUri, explicitName = destRootName)
            }
            val splitBytes = if (splitPreset == SplitPreset.CUSTOM) {
                (customSplitMb.coerceAtLeast(64).toLong() * 1024L * 1024L / 32768L) * 32768L
            } else {
                splitPreset.maxBytes
            }
            backups.forEach { backup ->
                jobQueueManager.enqueueTransferOrganized(
                    backup = backup,
                    targetRootUri = destRootUri,
                    targetRootName = destRootName,
                    convertToWbfsForWii = convertWiiIsoToWbfs,
                    scrubEmptyBlocks = scrubEmptyBlocks,
                    scrubUpdatePartitions = scrubUpdatePartitions,
                    wbfsSectorShift = wbfsSectorShift,
                    splitBytes = splitBytes,
                    settings = settings,
                    customFolderName = if (backups.size == 1) customFolderName else null,
                    customFileBaseName = if (backups.size == 1) customFileBaseName else null,
                    extractRetroZip = extractRetroZip,
                    autoConvertAndFormat = autoConvertAndFormat
                )
            }
            clearSelection()
            _activeDialog.value = null
            _detailBackupId.value = null
            _snackbarMessage.value = if (autoConvertAndFormat) {
                "Übertragung gestartet (${backups.size}) → $destRootName"
            } else {
                "1:1 Kopie gestartet (${backups.size}) → $destRootName/ (unverändert)"
            }
        }
    }

    // --- WAD Manager & WAD Splitting (Tools) ---

    fun selectActiveWad(wad: WadFileInfo?) {
        _activeWad.value = wad
    }

    fun inspectWadFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val info = WadProcessor.inspectWad(context, uri)
                _activeWad.value = info
                _scannedWads.update { list ->
                    (listOf(info) + list.filterNot { it.uriString == info.uriString })
                }
                jobQueueManager.log(
                    if (info.isValid) LogSeverity.SUCCESS else LogSeverity.WARNING,
                    "WAD",
                    "Inspected ${info.fileName} (${info.titleIdHex}, IOS${info.requiredIosNumber})"
                )
            } catch (e: Exception) {
                val msg = e.message ?: "WAD inspection failed"
                _snackbarMessage.value = msg
                jobQueueManager.log(LogSeverity.ERROR, "WAD", msg)
            }
        }
    }

    fun splitWadChunks(wadInfo: WadFileInfo, destRootUri: Uri, destRootName: String, chunkSizeMb: Int) {
        val chunkBytes = chunkSizeMb.coerceAtLeast(1).toLong() * 1024L * 1024L
        jobQueueManager.enqueueWadSplit(
            wadInfo = wadInfo,
            targetRootUri = destRootUri,
            targetRootName = destRootName,
            chunkBytes = chunkBytes,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _snackbarMessage.value = "WAD Split gestartet (${chunkSizeMb} MiB Chunks) -> $destRootName"
    }

    fun unpackWadToComponents(wadInfo: WadFileInfo, destRootUri: Uri, destRootName: String) {
        jobQueueManager.enqueueWadUnpack(
            wadInfo = wadInfo,
            targetRootUri = destRootUri,
            targetRootName = destRootName,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _snackbarMessage.value = "WAD Entpacken/Aufspalten in Komponenten gestartet -> $destRootName"
    }

    fun mergeWadChunkUris(uris: List<Uri>, destRootUri: Uri, destRootName: String) {
        viewModelScope.launch {
            if (uris.size < 2) {
                _snackbarMessage.value = "Bitte mindestens 2 WAD-Teildateien (.wad.0, .wad.1) auswählen"
                return@launch
            }
            val partRegex = Regex("^(.+\\.wad)\\.(\\d+)$", RegexOption.IGNORE_CASE)
            val parsedParts = uris.mapNotNull { uri ->
                val doc = DocumentFile.fromSingleUri(context, uri)
                val name = doc?.name ?: uri.lastPathSegment ?: return@mapNotNull null
                val match = partRegex.matchEntire(name)
                val idx = match?.groupValues?.getOrNull(2)?.toIntOrNull()
                    ?: name.substringAfterLast('.').toIntOrNull()
                    ?: 0
                val size = doc?.length()?.takeIf { it > 0L } ?: runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                }.getOrDefault(0L)
                DiscPart(uri.toString(), name, size, idx)
            }.sortedBy { it.partIndex }

            val base = parsedParts.first().fileName.substringBeforeLast(".wad", "merged_title")
            jobQueueManager.enqueueWadMerge(
                chunkParts = parsedParts,
                mergedBaseName = base,
                targetRootUri = destRootUri,
                targetRootName = destRootName,
                ioBufferKb = uiState.value.settings.ioBufferSizeKb
            )
            _snackbarMessage.value = "WAD Merge (${parsedParts.size} Teile) gestartet"
        }
    }

    // --- Ocarina / Gecko Cheat Codes (.gct / .txt) ---

    fun openCheatManager(gameId: String, gameTitle: String) {
        val cleanId = gameId.trim().uppercase()
        val loaded = CheatCodeManager.loadSavedCheatSet(context, cleanId, gameTitle)
        _activeCheatSet.value = loaded
        _activeDialog.value = ActiveBackupDialog.CheatManager(cleanId, loaded.gameTitle)
    }

    fun closeCheatManager() {
        _activeCheatSet.value = null
        if (_activeDialog.value is ActiveBackupDialog.CheatManager) {
            _activeDialog.value = null
        }
    }

    private fun syncCheatSetToTargetIfConnected(cheatSet: GameCheatSet) {
        val targetUriStr = uiState.value.settings.targetDriveUri ?: return
        viewModelScope.launch {
            runCatching {
                val result = CheatCodeManager.syncCheatSetToTargetDrive(
                    context = context,
                    targetRootUri = Uri.parse(targetUriStr),
                    cheatSet = cheatSet
                )
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "CHEATS",
                    "${cheatSet.gameId}: $result"
                )
            }.onFailure { err ->
                jobQueueManager.log(
                    LogSeverity.WARNING,
                    "CHEATS",
                    "Cheat-Sync fehlgeschlagen für ${cheatSet.gameId}: ${err.message}"
                )
            }
        }
    }

    fun toggleCheatMasterEnabled(gameId: String, gameTitle: String, enabled: Boolean) {
        val cleanId = gameId.trim().uppercase()
        val base = _activeCheatSet.value?.takeIf { it.gameId.equals(cleanId, ignoreCase = true) }
            ?: CheatCodeManager.loadSavedCheatSet(context, cleanId, gameTitle)
        if (base.entries.isEmpty()) return
        val updated = base.copy(masterEnabled = enabled)
        if (_activeCheatSet.value?.gameId.equals(cleanId, ignoreCase = true)) {
            _activeCheatSet.value = updated
        }
        CheatCodeManager.saveCheatSetLocally(context, updated)
        _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
        syncCheatSetToTargetIfConnected(updated)
        _snackbarMessage.value = if (enabled) {
            if (updated.enabledCount > 0) {
                "${cleanId}.gct aktiviert (${updated.enabledCount} Cheat(s))"
            } else {
                "Cheats für $cleanId eingeschaltet (noch kein Einzel-Cheat aktiv)"
            }
        } else {
            "${cleanId}.gct deaktiviert (Liste bleibt gespeichert)"
        }
    }

    fun toggleCheatEntry(entryId: String) {
        val current = _activeCheatSet.value ?: return
        val updated = current.copy(
            entries = current.entries.map { if (it.id == entryId) it.copy(enabled = !it.enabled) else it }
        )
        _activeCheatSet.value = updated
        CheatCodeManager.saveCheatSetLocally(context, updated)
        _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
        syncCheatSetToTargetIfConnected(updated)
    }

    fun addCustomCheatEntry(name: String, rawHexBlock: String, note: String) {
        val current = _activeCheatSet.value ?: return
        val (validLines, invalidLines) = CheatCodeManager.validateHexInput(rawHexBlock)
        if (validLines.isEmpty() || invalidLines.isNotEmpty()) {
            _snackbarMessage.value = "Ungültiges Gecko-Hex-Format (erwartet z. B. 04123456 00000063)"
            return
        }
        val entry = CheatEntry(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "Custom Cheat" },
            codeLines = validLines,
            note = note.trim(),
            enabled = true
        )
        val updated = current.copy(entries = current.entries + entry)
        _activeCheatSet.value = updated
        CheatCodeManager.saveCheatSetLocally(context, updated)
        _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
        syncCheatSetToTargetIfConnected(updated)
    }

    fun updateCheatEntry(entryId: String, name: String, rawHexBlock: String, note: String) {
        val current = _activeCheatSet.value ?: return
        val (validLines, invalidLines) = CheatCodeManager.validateHexInput(rawHexBlock)
        if (validLines.isEmpty() || invalidLines.isNotEmpty()) {
            _snackbarMessage.value = "Ungültiges Gecko-Hex-Format (erwartet z. B. 04123456 00000063)"
            return
        }
        val updated = current.copy(
            entries = current.entries.map { entry ->
                if (entry.id == entryId) {
                    entry.copy(
                        name = name.trim().ifBlank { entry.name },
                        codeLines = validLines,
                        note = note.trim()
                    )
                } else {
                    entry
                }
            }
        )
        _activeCheatSet.value = updated
        CheatCodeManager.saveCheatSetLocally(context, updated)
        _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
        syncCheatSetToTargetIfConnected(updated)
    }

    fun deleteCheatEntry(entryId: String) {
        val current = _activeCheatSet.value ?: return
        val updated = current.copy(entries = current.entries.filterNot { it.id == entryId })
        _activeCheatSet.value = updated
        CheatCodeManager.saveCheatSetLocally(context, updated)
        _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
        syncCheatSetToTargetIfConnected(updated)
    }

    fun deleteAllCheatsForGame(gameId: String) {
        val cleanId = gameId.trim().uppercase()
        val targetUri = uiState.value.settings.targetDriveUri?.let { Uri.parse(it) }
        viewModelScope.launch {
            CheatCodeManager.deleteAllCheatsForGame(context, targetUri, cleanId)
            _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
            if (_activeCheatSet.value?.gameId.equals(cleanId, ignoreCase = true)) {
                _activeCheatSet.value = GameCheatSet(
                    gameId = cleanId,
                    gameTitle = _activeCheatSet.value?.gameTitle ?: cleanId
                )
            }
            _snackbarMessage.value = "Alle Cheats (.gct & .txt) für $cleanId entfernt"
        }
    }

    fun importCheatsFromUri(uri: Uri) {
        val current = _activeCheatSet.value ?: return
        viewModelScope.launch {
            try {
                val imported = CheatCodeManager.importCheatsFromUri(
                    context = context,
                    uri = uri,
                    targetGameId = current.gameId,
                    targetTitle = current.gameTitle
                )
                val merged = current.copy(entries = current.entries + imported.entries)
                _activeCheatSet.value = merged
                CheatCodeManager.saveCheatSetLocally(context, merged)
                _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
                syncCheatSetToTargetIfConnected(merged)
                _snackbarMessage.value = "${imported.entries.size} Cheat(s) importiert für ${current.gameId}"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "Cheat-Import fehlgeschlagen"
            }
        }
    }

    fun fetchOnlineCheats() {
        val current = _activeCheatSet.value ?: return
        viewModelScope.launch {
            _isFetchingCheats.value = true
            try {
                val fetched = CheatCodeManager.fetchOnlineGeckoTxt(current.gameId, current.gameTitle)
                val existingNames = current.entries.map { it.name }.toSet()
                val newEntries = fetched.entries.filterNot { it.name in existingNames }
                val updated = current.copy(entries = current.entries + newEntries)
                _activeCheatSet.value = updated
                CheatCodeManager.saveCheatSetLocally(context, updated)
                _savedCheatSets.value = CheatCodeManager.listSavedCheatGameIds(context)
                syncCheatSetToTargetIfConnected(updated)
                _snackbarMessage.value = "${newEntries.size} Online-Cheat(s) für ${current.gameId} geladen"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "Online-Cheat-Abruf fehlgeschlagen"
            } finally {
                _isFetchingCheats.value = false
            }
        }
    }

    fun exportActiveCheatsToTarget(destRootUri: Uri, destRootName: String) {
        val current = _activeCheatSet.value ?: return
        if (current.enabledCount == 0) {
            _snackbarMessage.value = "Bitte mindestens einen Cheat aktivieren"
            return
        }
        jobQueueManager.enqueueCheatExport(current, destRootUri, destRootName)
        _snackbarMessage.value = "Exportiere ${current.gameId}.gct nach $destRootName/codes/"
    }

    // --- Selection & Toolkit Utilities ---

    fun exportGameListToTarget(asCsv: Boolean) {
        val state = uiState.value
        val targetUriStr = state.settings.targetDriveUri
        if (targetUriStr == null) {
            _snackbarMessage.value = "Bitte zuerst ein Ziel-Laufwerk festlegen"
            return
        }
        if (state.allBackups.isEmpty()) {
            _snackbarMessage.value = "Keine gescannten Backups für Export vorhanden"
            return
        }
        viewModelScope.launch {
            try {
                val fileName = SelectionTransferToolkit.exportGameListToSaf(
                    context = context,
                    targetRootUri = Uri.parse(targetUriStr),
                    backups = state.allBackups,
                    asCsv = asCsv
                )
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "EXPORT",
                    "Exported ${state.allBackups.size} titles -> ${state.settings.targetDriveName}/$fileName"
                )
                _snackbarMessage.value = "Spieleliste exportiert: $fileName"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "Export fehlgeschlagen"
            }
        }
    }

    /**
     * Strictly read-only Path Checker on the target drive (or scanned library) covering
     * Wii (/wbfs/), GameCube (/games/), and active built-in/custom emulator folders.
     * Never renames, moves, creates, or modifies any files or folders.
     */
    fun checkTargetDriveMq1Paths() {
        val state = uiState.value
        val currentSettings = state.settings
        val targetUriStr = currentSettings.targetDriveUri
        val targetName = currentSettings.targetDriveName ?: "Ziel-Laufwerk"
        if (targetUriStr.isNullOrBlank() && state.allBackups.isEmpty()) {
            _snackbarMessage.value = "Bitte zuerst ein Ziel-Laufwerk wählen oder Ordner mounten"
            return
        }
        viewModelScope.launch {
            _isScanning.value = true
            _scanStatusText.value = "Path Checker prüft $targetName (nur lesend)…"
            try {
                val backupsToCheck: List<GameBackup>
                val reportLabel: String
                val rootNameForCheck: String?
                if (!targetUriStr.isNullOrBlank()) {
                    backupsToCheck = libraryRepo.scanTargetDriveReadOnly(
                        rootUri = Uri.parse(targetUriStr),
                        displayName = targetName,
                        settings = currentSettings
                    ) { status -> _scanStatusText.value = "Path Checker: $status" }
                    reportLabel = targetName
                    rootNameForCheck = targetName
                } else {
                    backupsToCheck = state.allBackups
                    reportLabel = "Gemountete Bibliothek"
                    rootNameForCheck = null
                }

                val report = SelectionTransferToolkit.checkBackupsMq1Paths(
                    backups = backupsToCheck,
                    targetLabel = reportLabel,
                    rootFolderName = rootNameForCheck,
                    settings = currentSettings
                )
                val sev = if (report.issues.isEmpty()) LogSeverity.SUCCESS else LogSeverity.WARNING
                jobQueueManager.log(
                    sev,
                    "PATH_CHECK",
                    "Path Checker ($reportLabel, nur lesend): ${report.validCount}/${report.totalChecked} korrekt, ${report.invalidCount} abweichend"
                )
                _activeDialog.value = ActiveBackupDialog.Mq1PathCheck(report)
            } catch (e: Exception) {
                val msg = e.message ?: "Path Checker fehlgeschlagen"
                jobQueueManager.log(LogSeverity.ERROR, "PATH_CHECK", msg)
                _snackbarMessage.value = msg
            } finally {
                _isScanning.value = false
                _scanStatusText.value = ""
            }
        }
    }

    // --- Homebrew Catalog ---

    fun ensureHomebrewCatalogLoaded() {
        if (!homebrewLoadedOnce) {
            refreshHomebrewCatalog(forceGitHub = false)
        }
    }

    fun refreshHomebrewCatalog(forceGitHub: Boolean = true) {
        homebrewLoadedOnce = true
        viewModelScope.launch {
            val toggles = homebrewSourcePrefs.currentToggles()
            val repos = settingsRepo.settingsFlow.first().customHomebrewRepos.map { repo ->
                repo.copy(enabled = homebrewSourcePrefs.isCustomRepoEnabledOrDefault(repo.id, repo.enabled))
            }

            if (!toggles.hasAnyEnabledSource(repos)) {
                _homebrewOscApps.value = emptyList()
                _homebrewGithubApps.value = emptyList()
                _homebrewPresetAppsById.value = emptyMap()
                _homebrewCustomApps.value = emptyList()
                _homebrewCustomRepoErrors.value = emptyMap()
                _homebrewGithubStatus.value = com.example.model.GitHubFeedStatus.IDLE
                _homebrewCatalog.value = HomebrewCatalogState.Success(emptyList())
                return@launch
            }

            if (_homebrewOscApps.value.isEmpty() &&
                _homebrewGithubApps.value.isEmpty() &&
                _homebrewCustomApps.value.isEmpty() &&
                _homebrewPresetAppsById.value.values.all { it.isEmpty() }
            ) {
                _homebrewCatalog.value = HomebrewCatalogState.Loading
            }

            // Launch ONLY enabled sources independently so one failing or disabled source never blocks others
            if (toggles.oscEnabled) {
                launch { fetchOscCatalogInternal() }
            } else {
                _homebrewOscApps.value = emptyList()
            }

            if (toggles.githubCuratedEnabled) {
                launch { fetchGitHubCuratedInternal(forceGitHub) }
            } else {
                _homebrewGithubApps.value = emptyList()
                _homebrewGithubStatus.value = com.example.model.GitHubFeedStatus.IDLE
                _homebrewGithubError.value = null
            }

            com.example.model.HomebrewPresetId.entries.forEach { preset ->
                if (toggles.isPresetEnabled(preset)) {
                    launch { fetchPresetSourceInternal(preset) }
                } else {
                    _homebrewPresetAppsById.update { it - preset }
                }
            }

            launch {
                refreshCustomHomebrewReposInternal()
            }
        }
    }

    private suspend fun fetchOscCatalogInternal() {
        try {
            val apps = HomebrewClient.fetchCatalog()
            _homebrewOscApps.value = apps
            _homebrewCatalog.value = HomebrewCatalogState.Success(apps)
            jobQueueManager.log(
                LogSeverity.SUCCESS,
                "HOMEBREW",
                "Loaded ${apps.size} apps from Open Shop Channel v3"
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to fetch Open Shop Channel catalog"
            if (_homebrewOscApps.value.isEmpty() &&
                _homebrewGithubApps.value.isEmpty() &&
                _homebrewCustomApps.value.isEmpty() &&
                _homebrewPresetAppsById.value.values.all { it.isEmpty() }
            ) {
                _homebrewCatalog.value = HomebrewCatalogState.Error(msg)
            }
            jobQueueManager.log(LogSeverity.ERROR, "HOMEBREW", msg)
        }
    }

    private suspend fun fetchGitHubCuratedInternal(forceGitHub: Boolean) {
        _homebrewGithubStatus.value = com.example.model.GitHubFeedStatus.LOADING
        val res = com.example.io.HomebrewMultiSourceClient.fetchCuratedGitHubReleases(
            context = context,
            forceRefresh = forceGitHub
        )
        _homebrewGithubApps.value = res.apps
        _homebrewGithubStatus.value = res.status
        _homebrewGithubFromCache.value = res.fromCache
        _homebrewGithubError.value = res.errorDetail
        if (res.apps.isNotEmpty() && _homebrewCatalog.value !is HomebrewCatalogState.Success) {
            _homebrewCatalog.value = HomebrewCatalogState.Success(res.apps)
        }
        when (res.status) {
            com.example.model.GitHubFeedStatus.OK ->
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "GITHUB",
                    "Loaded ${res.apps.size} curated GitHub releases" + if (res.fromCache) " (cache)" else ""
                )
            com.example.model.GitHubFeedStatus.RATE_LIMITED ->
                jobQueueManager.log(
                    LogSeverity.WARNING,
                    "GITHUB",
                    "GitHub API rate limit reached (${res.errorDetail ?: "403/429"})"
                )
            com.example.model.GitHubFeedStatus.ERROR ->
                jobQueueManager.log(
                    LogSeverity.WARNING,
                    "GITHUB",
                    "GitHub Releases error: ${res.errorDetail}"
                )
            else -> Unit
        }
    }

    private suspend fun fetchPresetSourceInternal(preset: com.example.model.HomebrewPresetId) {
        val displayName = when (preset) {
            com.example.model.HomebrewPresetId.WIIBREW_WIKI -> "WiiBrew"
            com.example.model.HomebrewPresetId.GITHUB_WII_SEARCH -> "GitHub Wii-Homebrew"
            com.example.model.HomebrewPresetId.FORTHEUSERS_WIIU -> "ForTheUsers (Wii U)"
        }
        val res = com.example.io.HomebrewMultiSourceClient.fetchSingleCustomRepo(preset.toVirtualRepo(displayName))
        if (res.errorDetail != null) {
            jobQueueManager.log(LogSeverity.WARNING, "PRESET", "$displayName: ${res.errorDetail}", preset.url)
        } else {
            _homebrewPresetAppsById.update { it + (preset to res.apps) }
            if (res.apps.isNotEmpty() && _homebrewCatalog.value !is HomebrewCatalogState.Success) {
                _homebrewCatalog.value = HomebrewCatalogState.Success(res.apps)
            }
            jobQueueManager.log(LogSeverity.SUCCESS, "PRESET", "Loaded ${res.apps.size} entries from $displayName")
        }
    }

    private suspend fun refreshCustomHomebrewReposInternal() {
        val repos = settingsRepo.settingsFlow.first().customHomebrewRepos.map { repo ->
            repo.copy(enabled = homebrewSourcePrefs.isCustomRepoEnabledOrDefault(repo.id, repo.enabled))
        }
        val results = com.example.io.HomebrewMultiSourceClient.fetchCustomRepos(repos)
        val mergedApps = results.flatMap { it.apps }
        val errors = LinkedHashMap<String, String>()
        results.forEach { res ->
            if (res.errorDetail != null) {
                errors[res.repo.id] = res.errorDetail
                jobQueueManager.log(
                    LogSeverity.WARNING,
                    "REPO",
                    "${res.repo.name}: ${res.errorDetail}",
                    res.repo.url
                )
            } else {
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "REPO",
                    "Loaded ${res.apps.size} app(s) from ${res.repo.name}"
                )
            }
        }
        _homebrewCustomApps.value = mergedApps
        _homebrewCustomRepoErrors.value = errors
        if (mergedApps.isNotEmpty() && _homebrewCatalog.value !is HomebrewCatalogState.Success) {
            _homebrewCatalog.value = HomebrewCatalogState.Success(mergedApps)
        }
    }

    fun setHomebrewOscEnabled(enabled: Boolean) {
        homebrewSourcePrefs.setOscEnabled(enabled)
        if (!enabled) {
            _homebrewOscApps.value = emptyList()
        } else if (homebrewLoadedOnce) {
            viewModelScope.launch { fetchOscCatalogInternal() }
        }
    }

    fun setHomebrewGitHubCuratedEnabled(enabled: Boolean) {
        homebrewSourcePrefs.setGitHubCuratedEnabled(enabled)
        if (!enabled) {
            _homebrewGithubApps.value = emptyList()
            _homebrewGithubStatus.value = com.example.model.GitHubFeedStatus.IDLE
            _homebrewGithubError.value = null
        } else if (homebrewLoadedOnce) {
            viewModelScope.launch { fetchGitHubCuratedInternal(forceGitHub = false) }
        }
    }

    fun setHomebrewPresetEnabled(preset: com.example.model.HomebrewPresetId, enabled: Boolean) {
        homebrewSourcePrefs.setPresetEnabled(preset, enabled)
        if (!enabled) {
            _homebrewPresetAppsById.update { it - preset }
        } else if (homebrewLoadedOnce) {
            viewModelScope.launch { fetchPresetSourceInternal(preset) }
        }
    }

    fun setHomebrewSearch(query: String) {
        _homebrewSearch.value = query
    }

    fun setHomebrewCategory(category: HomebrewCategory) {
        _homebrewCategory.value = category
    }

    fun setHomebrewSourceFilter(filter: com.example.model.HomebrewSourceFilter) {
        _homebrewSourceFilter.value = filter
    }

    fun upsertCustomHomebrewRepo(repo: com.example.model.CustomHomebrewRepo) {
        homebrewSourcePrefs.saveCustomRepoEnabled(repo.id, repo.enabled)
        viewModelScope.launch {
            settingsRepo.upsertCustomHomebrewRepo(repo)
            refreshCustomHomebrewReposInternal()
        }
    }

    fun toggleCustomHomebrewRepoEnabled(id: String, enabled: Boolean) {
        homebrewSourcePrefs.saveCustomRepoEnabled(id, enabled)
        viewModelScope.launch {
            settingsRepo.toggleCustomHomebrewRepoEnabled(id, enabled)
            refreshCustomHomebrewReposInternal()
        }
    }

    fun deleteCustomHomebrewRepo(id: String) {
        homebrewSourcePrefs.removeCustomRepoState(id)
        viewModelScope.launch {
            settingsRepo.deleteCustomHomebrewRepo(id)
            refreshCustomHomebrewReposInternal()
        }
    }

    fun requestInstallHomebrewApp(app: HomebrewApp) {
        viewModelScope.launch {
            val defaultTarget = resolveValidDefaultTarget()
            if (defaultTarget != null) {
                installHomebrewApp(app, defaultTarget.first, defaultTarget.second)
            } else {
                _pendingTargetRequest.value = PendingTargetRequest.HomebrewInstall(app)
                _snackbarMessage.value = "Bitte einmalig Ziel-Laufwerk (USB/SD) für /apps/ auswählen"
            }
        }
    }

    fun installHomebrewApp(app: HomebrewApp, destUri: Uri, destName: String) {
        viewModelScope.launch {
            val currentSettings = settingsRepo.settingsFlow.first()
            val hasCurrentValid = currentSettings.targetDriveUri?.let {
                runCatching { SafTreeHelper.hasTreeWritePermission(context, Uri.parse(it)) }.getOrDefault(false)
            } == true
            if (!hasCurrentValid) {
                persistDefaultTargetDrive(destUri, destName)
            }
        }
        jobQueueManager.enqueueHomebrewInstall(
            app = app,
            targetRootUri = destUri,
            targetRootName = destName,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _snackbarMessage.value = "Download gestartet: ${app.name} → $destName/apps/${app.slug}/"
    }

    fun installCustomHomebrewZip(slug: String, zipUrl: String, destUri: Uri, destName: String) {
        val cleanSlug = slug.trim().ifBlank {
            Uri.parse(zipUrl).lastPathSegment?.substringBeforeLast('.')?.ifBlank { "custom_wii" } ?: "custom_wii"
        }
        val customApp = HomebrewApp(
            slug = cleanSlug,
            name = cleanSlug,
            author = "Direct URL",
            version = "Stream",
            category = HomebrewCategory.UTILITIES,
            shortDescription = zipUrl,
            longDescription = zipUrl,
            downloadsCount = 0,
            iconUrl = null,
            archiveUrl = zipUrl.trim(),
            archiveSizeBytes = 0L,
            archiveMd5Hex = null
        )
        installHomebrewApp(customApp, destUri, destName)
    }

    // --- Wiiload (TCP Port 4299) ---

    fun openWiiConnectionDialog(pendingAction: PendingWiiloadAction? = null) {
        _pendingWiiloadAction.value = pendingAction
        _wiiloadTestState.value = WiiloadTestState.Idle
        _showWiiConnectionDialog.value = true
    }

    fun dismissWiiConnectionDialog() {
        _showWiiConnectionDialog.value = false
        _pendingWiiloadAction.value = null
    }

    fun resetWiiloadTestState() {
        _wiiloadTestState.value = WiiloadTestState.Idle
    }

    fun saveWiiConnection(rawIp: String, rawPort: String) {
        val localized = com.example.io.LocaleHelper.wrapContext(context)
        val cleanIp = com.example.io.WiiloadClient.normalizeHost(rawIp)
        if (!com.example.io.WiiloadClient.isValidHostOrIp(cleanIp)) {
            _wiiloadTestState.value = WiiloadTestState.Error(
                localized.getString(com.example.R.string.wiiload_err_invalid_ip)
            )
            return
        }
        val port = com.example.io.WiiloadClient.parsePort(rawPort, com.example.io.WiiloadClient.DEFAULT_PORT)
        if (port == null) {
            _wiiloadTestState.value = WiiloadTestState.Error(
                localized.getString(com.example.R.string.wiiload_err_invalid_port)
            )
            return
        }
        val pending = _pendingWiiloadAction.value
        _pendingWiiloadAction.value = null
        _showWiiConnectionDialog.value = false
        viewModelScope.launch {
            settingsRepo.updateWiiConnection(cleanIp, port)
            jobQueueManager.log(
                LogSeverity.INFO,
                "WIILOAD",
                "Saved Wii target: $cleanIp:$port"
            )
            when (pending) {
                is PendingWiiloadAction.LaunchHomebrew -> {
                    launchHomebrewOnWiiNow(pending.app, cleanIp, port)
                }
                is PendingWiiloadAction.SendLocalUri -> {
                    sendLocalUriToWiiNow(pending.uri, pending.fileName, cleanIp, port, pending.gameIdHint)
                }
                null -> {
                    _snackbarMessage.value = localized.getString(
                        com.example.R.string.wiiload_status_target,
                        cleanIp,
                        port
                    )
                }
            }
        }
    }

    fun testWiiConnection(rawIp: String, rawPort: String) {
        val localized = com.example.io.LocaleHelper.wrapContext(context)
        val cleanIp = com.example.io.WiiloadClient.normalizeHost(rawIp)
        if (!com.example.io.WiiloadClient.isValidHostOrIp(cleanIp)) {
            _wiiloadTestState.value = WiiloadTestState.Error(
                localized.getString(com.example.R.string.wiiload_err_invalid_ip)
            )
            return
        }
        val port = com.example.io.WiiloadClient.parsePort(rawPort, com.example.io.WiiloadClient.DEFAULT_PORT)
        if (port == null) {
            _wiiloadTestState.value = WiiloadTestState.Error(
                localized.getString(com.example.R.string.wiiload_err_invalid_port)
            )
            return
        }
        viewModelScope.launch {
            _wiiloadTestState.value = WiiloadTestState.Testing
            when (val res = com.example.io.WiiloadClient.testConnection(cleanIp, port)) {
                is com.example.io.WiiloadTestResult.Connected -> {
                    _wiiloadTestState.value = WiiloadTestState.Success(res.host, res.port, res.latencyMs)
                    jobQueueManager.log(
                        LogSeverity.SUCCESS,
                        "WIILOAD",
                        "Connection OK: ${res.host}:${res.port} (${res.latencyMs} ms)"
                    )
                }
                is com.example.io.WiiloadTestResult.Failed -> {
                    val msg = jobQueueManager.formatWiiloadError(res.kind, cleanIp, port, res.detail)
                    _wiiloadTestState.value = WiiloadTestState.Error(msg)
                    jobQueueManager.log(
                        LogSeverity.WARNING,
                        "WIILOAD",
                        "Connection test failed ($cleanIp:$port): $msg"
                    )
                }
            }
        }
    }

    fun requestLaunchHomebrewOnWii(app: HomebrewApp) {
        val ip = uiState.value.settings.wiiIpAddress.trim()
        val port = uiState.value.settings.wiiPort.coerceIn(1, 65535)
        if (ip.isEmpty() || !com.example.io.WiiloadClient.isValidHostOrIp(ip)) {
            openWiiConnectionDialog(PendingWiiloadAction.LaunchHomebrew(app))
            return
        }
        launchHomebrewOnWiiNow(app, ip, port)
    }

    private fun launchHomebrewOnWiiNow(app: HomebrewApp, ip: String, port: Int) {
        val localized = com.example.io.LocaleHelper.wrapContext(context)
        jobQueueManager.enqueueWiiloadHomebrew(app, ip, port)
        _snackbarMessage.value = localized.getString(
            com.example.R.string.wiiload_queued_snackbar,
            app.name,
            "$ip:$port"
        )
    }

    fun sendLibraryBackupToWii(backup: GameBackup) {
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        val uri = runCatching { Uri.parse(backup.primaryUriString) }.getOrNull() ?: return
        val ip = uiState.value.settings.wiiIpAddress.trim()
        val port = uiState.value.settings.wiiPort.coerceIn(1, 65535)
        if (ip.isEmpty() || !com.example.io.WiiloadClient.isValidHostOrIp(ip)) {
            openWiiConnectionDialog(
                PendingWiiloadAction.SendLocalUri(uri, backup.primaryFileName, backup.gameId)
            )
            return
        }
        sendLocalUriToWiiNow(uri, backup.primaryFileName, ip, port, backup.gameId)
    }

    private fun sendLocalUriToWiiNow(
        uri: Uri,
        fileName: String,
        ip: String,
        port: Int,
        gameIdHint: String = "WIILOAD"
    ) {
        val localized = com.example.io.LocaleHelper.wrapContext(context)
        jobQueueManager.enqueueWiiloadLocalUri(uri, fileName, ip, port, gameIdHint)
        _snackbarMessage.value = localized.getString(
            com.example.R.string.wiiload_queued_snackbar,
            fileName,
            "$ip:$port"
        )
    }

    // --- Library & Mounts ---

    fun onMountFolderPicked(treeUri: Uri, alsoSetAsTarget: Boolean = false) {
        viewModelScope.launch {
            val granted = SafTreeHelper.takePersistablePermission(context, treeUri)
            val name = SafTreeHelper.getTreeDisplayName(context, treeUri)
            val detectedSource = SafTreeHelper.detectStorageSourceType(context, treeUri)
            if (!granted) {
                jobQueueManager.log(LogSeverity.WARNING, "SAF", "Eingeschränkte URI-Berechtigung für $name")
            }
            val currentSettings = settingsRepo.settingsFlow.first()
            // Mount with classified sourceType (INTERNAL vs USB_SD) so both sources never mix
            settingsRepo.addMountedFolder(
                MountedFolder(
                    uriString = treeUri.toString(),
                    displayName = name,
                    sourceType = detectedSource
                )
            )
            val shouldPersistTarget = alsoSetAsTarget ||
                (detectedSource == StorageSourceType.USB_SD && currentSettings.targetDriveUri == null)
            if (shouldPersistTarget) {
                settingsRepo.setTargetDrive(treeUri.toString(), name)
                refreshTargetStorageSpace(treeUri.toString())
                if (alsoSetAsTarget && currentSettings.mountedFolders.none { it.sourceType == StorageSourceType.INTERNAL }) {
                    _selectedSourceTab.value = detectedSource
                } else if (!alsoSetAsTarget) {
                    _selectedSourceTab.value = detectedSource
                }
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "TARGET",
                    "Standard-Ziel-Laufwerk dauerhaft gesetzt: '$name' (${detectedSource.label})"
                )
                _snackbarMessage.value = "Standard-Ziel (${detectedSource.shortBadge}): $name"
            } else {
                _selectedSourceTab.value = detectedSource
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "MOUNT",
                    "Ordner gemountet: '$name' (${detectedSource.label})"
                )
                _snackbarMessage.value = "${detectedSource.shortBadge} gemountet: $name"
            }
            rescanLibrary()
        }
    }

    fun removeMountedFolder(uriString: String) {
        viewModelScope.launch {
            settingsRepo.removeMountedFolder(uriString)
            _allBackups.update { list -> list.filterNot { it.rootMountUriString == uriString } }
            refreshTargetStorageSpace()
            jobQueueManager.log(LogSeverity.INFO, "MOUNT", "Ordner getrennt: $uriString")
        }
    }

    fun setExistingMountAsTarget(folder: MountedFolder) {
        viewModelScope.launch {
            settingsRepo.setTargetDrive(folder.uriString, folder.displayName)
            refreshTargetStorageSpace(folder.uriString)
            _snackbarMessage.value = "Ziel-Laufwerk: ${folder.displayName} (${folder.sourceType.shortBadge})"
        }
    }

    fun toggleMountSourceType(folder: MountedFolder) {
        val nextType = if (folder.sourceType == StorageSourceType.INTERNAL) {
            StorageSourceType.USB_SD
        } else {
            StorageSourceType.INTERNAL
        }
        viewModelScope.launch {
            settingsRepo.updateMountSourceType(folder.uriString, nextType)
            _allBackups.update { list ->
                list.map { item ->
                    if (item.rootMountUriString == folder.uriString) {
                        item.copy(sourceType = nextType)
                    } else {
                        item
                    }
                }
            }
            _selectedSourceTab.value = nextType
            _snackbarMessage.value = "${folder.displayName} -> ${nextType.label}"
        }
    }

    fun rescanLibrary() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val currentSettings = settingsRepo.settingsFlow.first()
            val folders = currentSettings.mountedFolders
            if (folders.isEmpty()) {
                _allBackups.value = emptyList()
                _scannedWads.value = emptyList()
                _isScanning.value = false
                return@launch
            }
            _isScanning.value = true
            _scanStatusText.value = "Initializing SAF scan…"
            try {
                val result = libraryRepo.scanMountedFolders(folders, currentSettings) { status ->
                    _scanStatusText.value = status
                }
                _allBackups.value = result.backups
                _scannedWads.value = result.wads
                if (_activeWad.value == null && result.wads.isNotEmpty()) {
                    _activeWad.value = result.wads.first()
                }

                val cachedMap = buildMap {
                    result.backups.forEach { b ->
                        val f = CoverArtManager.getLocalCoverFile(context, b.gameId, CoverArtType.COVER_3D)
                            ?: CoverArtManager.getLocalCoverFile(context, b.gameId, CoverArtType.COVER_2D)
                        if (f != null) put(b.gameId, f.absolutePath)
                    }
                }
                if (cachedMap.isNotEmpty()) {
                    _coverPaths.update { it + cachedMap }
                }
                prefetchCoversForBackups(result.backups, forceRefresh = false)
                refreshTargetStorageSpace()
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "SCAN",
                    "Scan finished: ${result.backups.size} disc(s), ${result.wads.size} WAD(s) across ${folders.size} mount(s)"
                )
            } catch (_: CancellationException) {
                // Superseded by newer scan
            } catch (e: Exception) {
                val msg = e.message ?: "Scan error"
                _snackbarMessage.value = msg
                jobQueueManager.log(LogSeverity.ERROR, "SCAN", msg)
            } finally {
                _isScanning.value = false
                _scanStatusText.value = ""
            }
        }
    }

    fun setSourceTab(sourceType: StorageSourceType) {
        _selectedSourceTab.value = sourceType
        _selectedIds.value = emptySet()
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setActiveFilterKey(filterKey: String) {
        _activeFilterKey.value = filterKey
    }

    fun setSortOrder(order: LibrarySortOrder) {
        _sortOrder.value = order
    }

    fun toggleSelection(backupId: String) {
        _selectedIds.update { current ->
            if (backupId in current) current - backupId else current + backupId
        }
    }

    fun selectAllVisible() {
        _selectedIds.value = uiState.value.visibleBackups.map { it.id }.toSet()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    private fun demoBlockedNotice(): String {
        val localizedCtx = com.example.io.LocaleHelper.wrapContext(context)
        return localizedCtx.getString(com.example.R.string.demo_mode_action_blocked)
    }

    fun simulateDemoTransfer(backup: GameBackup) {
        val localizedCtx = com.example.io.LocaleHelper.wrapContext(context)
        val settings = uiState.value.settings
        val planned = com.example.model.DemoLibraryFixtures.resolveDemoPlannedAction(backup, settings)
        val targetPath = com.example.model.DemoLibraryFixtures.resolveDemoTargetPath(backup, settings)
        val opLabel = localizedCtx.getString(com.example.R.string.demo_sim_op_label)
        val fileName = backup.primaryFileName
        val stageReading = localizedCtx.getString(com.example.R.string.demo_sim_stage_reading, fileName)
        val stageProcessing = localizedCtx.getString(com.example.R.string.demo_sim_stage_processing, fileName)
        val stageVerifying = localizedCtx.getString(com.example.R.string.demo_sim_stage_verifying, targetPath)
        val doneSummary = localizedCtx.getString(com.example.R.string.demo_sim_done, targetPath)
        val cancelledSummary = localizedCtx.getString(com.example.R.string.demo_sim_cancelled)
        val logMessage = localizedCtx.getString(
            com.example.R.string.demo_log_simulated,
            backup.displayTitle,
            com.example.model.DemoLibraryFixtures.resolveDemoSourceFormatLabel(backup),
            targetPath
        )

        jobQueueManager.enqueueDemoSimulation(
            backup = backup,
            operationLabel = opLabel,
            targetPath = targetPath,
            stageReading = stageReading,
            stageProcessing = stageProcessing,
            stageVerifying = stageVerifying,
            doneSummary = doneSummary,
            cancelledSummary = cancelledSummary,
            logMessage = logMessage,
            isWarning = planned.isWarning
        )
        _snackbarMessage.value = localizedCtx.getString(
            com.example.R.string.demo_sim_started,
            backup.displayTitle
        )
    }

    fun openDetail(backup: GameBackup?) {
        _detailBackupId.value = backup?.id
        if (backup != null && !com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            fetchDetailArtwork(backup, forceRefresh = false)
        }
    }

    fun openDialog(dialog: ActiveBackupDialog?) {
        _activeDialog.value = dialog
    }

    fun dismissSnackbar() {
        _snackbarMessage.value = null
    }

    fun verifySelected(fullHash: Boolean) {
        val state = uiState.value
        val selected = state.allBackups.filter { it.id in state.selectedIds }
        if (selected.any { com.example.model.DemoLibraryFixtures.isDemoBackup(it) }) {
            clearSelection()
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        selected.forEach { backup ->
            jobQueueManager.enqueueVerify(backup, fullHash, state.settings.ioBufferSizeKb)
        }
        clearSelection()
        _snackbarMessage.value = "Queued verification for ${selected.size} item(s)"
    }

    fun verifySingle(backup: GameBackup, fullHash: Boolean) {
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        jobQueueManager.enqueueVerify(backup, fullHash, uiState.value.settings.ioBufferSizeKb)
        _snackbarMessage.value = if (fullHash) {
            "Queued full CRC32/SHA-1 check"
        } else {
            "Queued header & split-set check"
        }
    }

    fun startConversion(
        backup: GameBackup,
        targetFormat: DiscFormat,
        destDirUri: Uri,
        destDirName: String,
        splitPreset: SplitPreset,
        customSplitMb: Int,
        scrubEmptyBlocks: Boolean,
        scrubUpdatePartitions: Boolean,
        wbfsSectorShift: Int
    ) {
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            _activeDialog.value = null
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        viewModelScope.launch {
            val writable = kotlinx.coroutines.withContext(Dispatchers.IO) {
                SafTreeHelper.hasTreeWritePermission(context, destDirUri)
            }
            if (!writable) {
                jobQueueManager.log(
                    LogSeverity.ERROR,
                    "SAF",
                    "Keine Schreibrechte für Ziel '$destDirName' ($destDirUri)"
                )
                _snackbarMessage.value =
                    "Keine Schreibrechte für '$destDirName' — bitte Ziel-Ordner (z. B. USB/wbfs) neu auswählen"
                return@launch
            }
            val settings = settingsRepo.settingsFlow.first()
            val hasCurrentValid = settings.targetDriveUri?.let { saved ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { SafTreeHelper.hasTreeWritePermission(context, Uri.parse(saved)) }
                        .getOrDefault(false)
                }
            } == true
            if (!hasCurrentValid) {
                persistDefaultTargetDrive(destDirUri, destDirName)
            }
            val splitBytes = if (splitPreset == SplitPreset.CUSTOM) {
                (customSplitMb.coerceAtLeast(64).toLong() * 1024L * 1024L / 32768L) * 32768L
            } else {
                splitPreset.maxBytes
            }
            jobQueueManager.enqueueConversion(
                backup = backup,
                targetFormat = targetFormat,
                targetRootUri = destDirUri,
                targetDirName = destDirName,
                splitBytes = splitBytes,
                scrubEmptyBlocks = scrubEmptyBlocks,
                scrubUpdatePartitions = scrubUpdatePartitions,
                wbfsSectorShift = wbfsSectorShift,
                settings = settings
            )
            _activeDialog.value = null
            _snackbarMessage.value = "Create queued (${backup.format.name} → ${targetFormat.name})"
        }
    }

    fun startSplit(
        backup: GameBackup,
        destDirUri: Uri,
        destDirName: String,
        splitPreset: SplitPreset,
        customSplitMb: Int
    ) {
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            _activeDialog.value = null
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        val splitBytes = if (splitPreset == SplitPreset.CUSTOM) {
            (customSplitMb.coerceAtLeast(64).toLong() * 1024L * 1024L / 32768L) * 32768L
        } else {
            splitPreset.maxBytes
        }
        jobQueueManager.enqueueSplit(
            backup = backup,
            targetDirUri = destDirUri,
            targetDirName = destDirName,
            splitBytes = splitBytes,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _activeDialog.value = null
        _snackbarMessage.value = "Split job queued"
    }

    fun startMerge(backup: GameBackup, destDirUri: Uri, destDirName: String) {
        if (com.example.model.DemoLibraryFixtures.isDemoBackup(backup)) {
            _activeDialog.value = null
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        jobQueueManager.enqueueMerge(
            backup = backup,
            targetDirUri = destDirUri,
            targetDirName = destDirName,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _activeDialog.value = null
        _snackbarMessage.value = "Merge job queued"
    }

    fun checkSingleBackupMq1Path(backup: GameBackup) {
        val currentSettings = uiState.value.settings
        val label = backup.mountDisplayName.ifBlank { backup.sourceType.label }
        val issue = SelectionTransferToolkit.checkBackupMq1Path(
            backup = backup,
            rootFolderName = backup.mountDisplayName.takeIf { it.isNotBlank() },
            settings = currentSettings
        )
        val report = com.example.tools.Mq1PathCheckReport(
            targetLabel = label,
            totalChecked = 1,
            validCount = if (issue == null) 1 else 0,
            issues = listOfNotNull(issue)
        )
        val sev = if (report.issues.isEmpty()) LogSeverity.SUCCESS else LogSeverity.WARNING
        jobQueueManager.log(
            sev,
            "PATH_CHECK",
            if (report.issues.isEmpty()) {
                "Path Checker OK: ${backup.displayTitle} [${backup.gameId}] (${backup.relativeFolderLabel}/${backup.primaryFileName})"
            } else {
                "Path Checker abweichend: ${backup.displayTitle} [${backup.gameId}] — ${report.issues.first().reason}"
            }
        )
        _activeDialog.value = ActiveBackupDialog.Mq1PathCheck(report)
    }

    fun confirmDeleteBackups(backups: List<GameBackup>) {
        if (backups.any { com.example.model.DemoLibraryFixtures.isDemoBackup(it) }) {
            _activeDialog.value = null
            clearSelection()
            _snackbarMessage.value = demoBlockedNotice()
            return
        }
        viewModelScope.launch {
            var deletedCount = 0
            for (b in backups) {
                if (libraryRepo.deleteBackup(b)) {
                    deletedCount++
                    jobQueueManager.log(LogSeverity.WARNING, "DELETE", "Deleted ${b.displayTitle} [${b.gameId}]")
                }
            }
            val removedIds = backups.map { it.id }.toSet()
            _allBackups.update { list -> list.filterNot { it.id in removedIds } }
            _selectedIds.update { it - removedIds }
            if (_detailBackupId.value in removedIds) _detailBackupId.value = null
            _activeDialog.value = null
            _snackbarMessage.value = "Deleted $deletedCount backup(s)"
        }
    }

    fun cancelJob(jobId: String) = jobQueueManager.cancelJob(jobId)
    fun clearFinishedJobs() = jobQueueManager.clearFinishedJobs()
    fun clearLogs() = jobQueueManager.clearLogs()

    fun logFtpEvent(severity: LogSeverity, message: String) {
        jobQueueManager.log(severity, "FTP", message)
    }

    fun logCloudNasEvent(severity: LogSeverity, message: String) {
        jobQueueManager.log(severity, "CLOUD_NAS", message)
    }

    fun logBgmEvent(severity: LogSeverity, message: String) {
        jobQueueManager.log(severity, "BGM", message)
    }

    /**
     * Hands a file downloaded into `cacheDir/wmm_cloud_tmp/` off to the existing
     * conversion & USB/SD transfer pipeline, awaits job completion/cancellation,
     * and guarantees temporary file deletion in `finally`.
     */
    fun handoffCloudTempFileToConverter(
        tempFile: java.io.File,
        originalName: String,
        sourceLabel: String
    ) {
        viewModelScope.launch {
            try {
                val target = resolveValidDefaultTarget()
                if (target == null) {
                    val msg = context.getString(com.example.R.string.cloud_error_no_target_drive)
                    jobQueueManager.log(LogSeverity.WARNING, "CLOUD_NAS", "$sourceLabel -> $originalName: $msg")
                    _snackbarMessage.value = msg
                    return@launch
                }
                val (destRootUri, destRootName) = target
                val settings = settingsRepo.settingsFlow.first()
                val parsedBackups = libraryRepo.parsePickedDocumentsForImport(
                    uris = listOf(Uri.fromFile(tempFile)),
                    settings = settings
                )
                if (parsedBackups.isEmpty()) {
                    val msg = context.getString(com.example.R.string.cloud_error_unsupported_file, originalName)
                    jobQueueManager.log(LogSeverity.WARNING, "CLOUD_NAS", "$sourceLabel -> $msg")
                    _snackbarMessage.value = msg
                    return@launch
                }

                val existingJobIds = jobQueueManager.jobs.value.map { it.id }.toSet()
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "CLOUD_NAS",
                    "Converter handoff ($sourceLabel): '$originalName' -> $destRootName"
                )
                enqueueGamesWithDefaultSettings(
                    backups = parsedBackups,
                    destRootUri = destRootUri,
                    destRootName = destRootName,
                    isImport = true
                )
                val newJobIds = jobQueueManager.jobs.value.map { it.id }.toSet() - existingJobIds
                if (newJobIds.isNotEmpty()) {
                    // Wait until all enqueued conversion/transfer job(s) finish, fail, or are cancelled
                    jobQueueManager.jobs.first { currentList ->
                        newJobIds.all { id ->
                            val job = currentList.firstOrNull { it.id == id }
                            job == null || job.status.isTerminal
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "Conversion handoff failed"
                jobQueueManager.log(LogSeverity.ERROR, "CLOUD_NAS", "Handoff failed ($originalName): $msg")
                _snackbarMessage.value = msg
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
                    com.example.cloud.CloudNasClient.deleteTempFileQuietly(tempFile)
                }
                jobQueueManager.log(LogSeverity.INFO, "CLOUD_NAS", "Cleaned up temporary cache file: $originalName")
            }
        }
    }

    fun updateSplitPreset(preset: SplitPreset, customMb: Int? = null) {
        viewModelScope.launch { settingsRepo.updateSplitPreset(preset, customMb) }
    }

    fun updateConversionOptions(scrubEmpty: Boolean, scrubUpdate: Boolean, wbfsShift: Int, bufferKb: Int) {
        viewModelScope.launch {
            settingsRepo.updateConversionOptions(scrubEmpty, scrubUpdate, wbfsShift, bufferKb)
        }
    }

    fun updateTransferDefaults(convertWiiIsoToWbfs: Boolean, verifyAfterTransfer: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateTransferDefaults(convertWiiIsoToWbfs, verifyAfterTransfer)
        }
    }

    fun updateAutoConvertAndFormat(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateAutoConvertAndFormat(enabled)
        }
    }

    fun updateThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsRepo.updateThemeMode(mode)
        }
    }

    fun updateAppLanguage(language: com.example.model.AppLanguage) {
        viewModelScope.launch {
            settingsRepo.updateAppLanguage(language)
        }
    }

    fun updateDemoLibraryEnabled(enabled: Boolean) {
        if (!enabled) {
            val activeDetail = _detailBackupId.value
            if (activeDetail != null && activeDetail.startsWith("demo_")) {
                _detailBackupId.value = null
            }
            _selectedIds.update { ids -> ids.filterNot { it.startsWith("demo_") }.toSet() }
        }
        viewModelScope.launch {
            settingsRepo.updateDemoLibraryEnabled(enabled)
        }
    }

    fun updateEmulatorSettings(useWii64Folder: Boolean, autoExtractRetroZip: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateEmulatorSettings(useWii64Folder, autoExtractRetroZip)
        }
    }

    fun toggleSystemEnabled(system: ConsoleSystem, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.toggleSystemEnabled(system, enabled)
        }
    }

    fun updateEnabledSystems(enabledSystems: Set<String>) {
        viewModelScope.launch {
            settingsRepo.updateEnabledSystems(enabledSystems)
        }
    }

    fun selectOnlyWii() {
        viewModelScope.launch {
            settingsRepo.setOnlyWiiMode()
            _snackbarMessage.value = "Nur Wii aktiv – alle anderen Systeme & Emulatoren deaktiviert"
        }
    }

    fun updateHomebrewFeatureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateHomebrewFeatureEnabled(enabled)
        }
    }

    fun logSelfTestSummary(passCount: Int, warnCount: Int, failCount: Int, detail: String) {
        val severity = when {
            failCount > 0 -> LogSeverity.ERROR
            warnCount > 0 -> LogSeverity.WARNING
            else -> LogSeverity.INFO
        }
        jobQueueManager.log(
            severity = severity,
            tag = "SELFTEST",
            message = "Selbsttest: $passCount PASS • $warnCount WARN • $failCount FAIL",
            detail = detail
        )
    }

    fun logAppSelfTestReport(report: com.example.tools.AppSelfTestReport) {
        report.entries.forEach { entry ->
            val sev = when (entry.status) {
                com.example.tools.AppSelfTestStatus.FAIL -> LogSeverity.ERROR
                com.example.tools.AppSelfTestStatus.WARN -> LogSeverity.WARNING
                com.example.tools.AppSelfTestStatus.PASS,
                com.example.tools.AppSelfTestStatus.SKIP -> LogSeverity.INFO
            }
            jobQueueManager.log(
                severity = sev,
                tag = "APP-TEST",
                message = entry.formatLine(),
                detail = "${entry.durationMs} ms"
            )
        }
        val summarySeverity = when {
            report.failCount > 0 -> LogSeverity.ERROR
            report.warnCount > 0 -> LogSeverity.WARNING
            else -> LogSeverity.INFO
        }
        jobQueueManager.log(
            severity = summarySeverity,
            tag = "APP-TEST",
            message = "App-Selbsttest: ${report.summaryLine()}",
            detail = report.buildPlainTextReport()
        )
    }

    fun updateEmulatorOverride(system: ConsoleSystem, targetPath: String, autoExtractZip: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateEmulatorOverride(system, targetPath, autoExtractZip)
            _snackbarMessage.value = "${system.label}: Zielordner & ZIP-Option gespeichert"
        }
    }

    fun upsertCustomEmulator(config: CustomEmulatorConfig) {
        viewModelScope.launch {
            settingsRepo.upsertCustomEmulator(config)
            _snackbarMessage.value = "Emulator gespeichert: ${config.name} (${config.displayTargetPath})"
            if (uiState.value.settings.mountedFolders.isNotEmpty()) {
                rescanLibrary()
            }
        }
    }

    fun toggleCustomEmulatorEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.toggleCustomEmulatorEnabled(id, enabled)
            if (uiState.value.settings.mountedFolders.isNotEmpty()) {
                rescanLibrary()
            }
        }
    }

    fun deleteCustomEmulator(id: String) {
        viewModelScope.launch {
            settingsRepo.deleteCustomEmulator(id)
            _snackbarMessage.value = "Eigener Emulator entfernt"
            if (uiState.value.settings.mountedFolders.isNotEmpty()) {
                rescanLibrary()
            }
        }
    }

    // --- In-App GitHub Update Checker ---

    fun updateAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateAutoCheckUpdates(enabled)
        }
    }

    fun checkForAppUpdates(manual: Boolean) {
        if (_appUpdateState.value.isChecking) return
        viewModelScope.launch {
            val currentSettings = settingsRepo.settingsFlow.first()
            _appUpdateState.update {
                it.copy(
                    isChecking = true,
                    statusMessage = context.getString(com.example.R.string.update_checking),
                    statusIsError = false
                )
            }
            val result = com.example.io.AppUpdateChecker.checkForUpdates(
                skippedUpdateKey = currentSettings.skippedUpdateKey,
                ignoreSkipped = manual
            )

            when (result) {
                is com.example.io.AppUpdateCheckResult.UpdateAvailable -> {
                    val checkedAt = System.currentTimeMillis()
                    settingsRepo.setLastUpdateCheckMs(checkedAt)
                    _appUpdateState.value = AppUpdateUiState(
                        isChecking = false,
                        availableUpdate = result.info,
                        statusMessage = context.getString(
                            com.example.R.string.update_status_available,
                            result.info.displayVersion
                        ),
                        statusIsError = false,
                        lastCheckedAtMs = checkedAt
                    )
                    jobQueueManager.log(
                        LogSeverity.INFO,
                        "UPDATE",
                        "Update available: ${result.info.displayVersion} (tag=${result.info.tagName})"
                    )
                }
                is com.example.io.AppUpdateCheckResult.UpToDate -> {
                    val checkedAt = System.currentTimeMillis()
                    settingsRepo.setLastUpdateCheckMs(checkedAt)
                    val msg = context.getString(com.example.R.string.update_up_to_date)
                    _appUpdateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = msg,
                            statusIsError = false,
                            lastCheckedAtMs = checkedAt
                        )
                    }
                    jobQueueManager.log(
                        LogSeverity.INFO,
                        "UPDATE",
                        "App is up to date (v${com.example.BuildConfig.VERSION_NAME}, repo=${com.example.BuildConfig.GITHUB_OWNER}/${com.example.BuildConfig.GITHUB_REPO})."
                    )
                    if (manual) {
                        _snackbarMessage.value = msg
                    }
                }
                is com.example.io.AppUpdateCheckResult.Skipped -> {
                    val checkedAt = System.currentTimeMillis()
                    settingsRepo.setLastUpdateCheckMs(checkedAt)
                    jobQueueManager.log(
                        LogSeverity.INFO,
                        "UPDATE",
                        "Skipped update ${result.info.displayVersion} (tag=${result.info.tagName})."
                    )
                    if (manual) {
                        _appUpdateState.value = AppUpdateUiState(
                            isChecking = false,
                            availableUpdate = result.info,
                            statusMessage = context.getString(
                                com.example.R.string.update_status_available,
                                result.info.displayVersion
                            ),
                            statusIsError = false,
                            lastCheckedAtMs = checkedAt
                        )
                    } else {
                        _appUpdateState.update {
                            it.copy(
                                isChecking = false,
                                statusMessage = context.getString(
                                    com.example.R.string.update_skipped_notice,
                                    result.info.displayVersion
                                ),
                                statusIsError = false,
                                lastCheckedAtMs = checkedAt
                            )
                        }
                    }
                }
                is com.example.io.AppUpdateCheckResult.Error -> {
                    // Never store lastUpdateCheckMs after a failed request so errors do not block future checks.
                    val failText = context.getString(
                        com.example.R.string.update_check_failed,
                        result.message
                    )
                    _appUpdateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = failText,
                            statusIsError = true
                        )
                    }
                    jobQueueManager.log(
                        if (result.isRateLimited) LogSeverity.WARNING else LogSeverity.ERROR,
                        "UPDATE",
                        "Update check failed: ${result.message}"
                    )
                    if (manual) {
                        _snackbarMessage.value = failText
                    }
                }
            }
        }
    }

    fun dismissUpdateDialogLater() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _appUpdateState.update {
            it.copy(
                availableUpdate = null,
                isDownloading = false,
                downloadedBytes = 0L,
                totalBytes = 0L,
                downloadedApkPath = null,
                needsInstallPermission = false,
                downloadError = null
            )
        }
    }

    fun skipAvailableUpdate() {
        val info = _appUpdateState.value.availableUpdate ?: return
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        viewModelScope.launch {
            settingsRepo.setSkippedUpdateKey(info.updateKey)
            val notice = context.getString(
                com.example.R.string.update_skipped_notice,
                info.displayVersion
            )
            _appUpdateState.update {
                AppUpdateUiState(
                    statusMessage = notice,
                    statusIsError = false,
                    lastCheckedAtMs = it.lastCheckedAtMs
                )
            }
            _snackbarMessage.value = notice
        }
    }

    fun downloadAndInstallUpdate() {
        val state = _appUpdateState.value
        val info = state.availableUpdate ?: return
        if (state.isDownloading) return

        // If already downloaded in this session, go straight to permission check & installer
        val existingPath = state.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val existingFile = java.io.File(existingPath)
            if (existingFile.exists() && existingFile.isFile && existingFile.length() > 0L) {
                tryLaunchDownloadedUpdateInstaller(existingFile, info)
                return
            }
        }

        if (info.apkDownloadUrl.isNullOrBlank() || info.apkFileName.isBlank()) {
            openUpdateInBrowser()
            return
        }

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _appUpdateState.update {
                it.copy(
                    isDownloading = true,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSizeBytes,
                    downloadedApkPath = null,
                    needsInstallPermission = false,
                    downloadError = null
                )
            }
            jobQueueManager.log(
                LogSeverity.INFO,
                "UPDATE",
                "Downloading ${info.apkFileName} (${info.displayVersion}) into cacheDir/wmm_updates/…"
            )

            val result = com.example.io.AppUpdateInstaller.downloadUpdateApk(
                context = context,
                updateInfo = info,
                onProgress = { bytesRead, totalBytes ->
                    _appUpdateState.update {
                        it.copy(
                            downloadedBytes = bytesRead,
                            totalBytes = if (totalBytes > 0L) totalBytes else it.totalBytes
                        )
                    }
                }
            )

            result.fold(
                onSuccess = { apkFile ->
                    _appUpdateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadedBytes = apkFile.length(),
                            totalBytes = apkFile.length().coerceAtLeast(it.totalBytes),
                            downloadedApkPath = apkFile.absolutePath,
                            downloadError = null
                        )
                    }
                    jobQueueManager.log(
                        LogSeverity.INFO,
                        "UPDATE",
                        "Downloaded ${apkFile.name} (${com.example.io.BinaryUtils.formatByteSize(apkFile.length())})."
                    )
                    tryLaunchDownloadedUpdateInstaller(apkFile, info)
                },
                onFailure = { error ->
                    val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    val fallbackMsg = context.getString(
                        com.example.R.string.update_download_failed_fallback,
                        reason
                    )
                    _appUpdateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadError = fallbackMsg
                        )
                    }
                    jobQueueManager.log(
                        LogSeverity.WARNING,
                        "UPDATE",
                        "In-app APK download failed ($reason) — falling back to GitHub release page (${info.htmlUrl})."
                    )
                    _snackbarMessage.value = fallbackMsg
                    com.example.io.AppUpdateChecker.openUrlInBrowser(context, info.htmlUrl)
                }
            )
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _appUpdateState.update {
            it.copy(
                isDownloading = false,
                downloadedBytes = 0L,
                totalBytes = 0L
            )
        }
    }

    fun onReturnedFromInstallPermissionSettings() {
        val state = _appUpdateState.value
        val info = state.availableUpdate ?: return
        val path = state.downloadedApkPath ?: return
        val file = java.io.File(path)
        if (!file.exists() || !file.isFile) return

        if (com.example.io.AppUpdateInstaller.canRequestPackageInstalls(context)) {
            _appUpdateState.update { it.copy(needsInstallPermission = false) }
            tryLaunchDownloadedUpdateInstaller(file, info)
        } else {
            _appUpdateState.update { it.copy(needsInstallPermission = true) }
        }
    }

    private fun tryLaunchDownloadedUpdateInstaller(
        apkFile: java.io.File,
        info: com.example.io.AppUpdateInfo
    ) {
        if (!com.example.io.AppUpdateInstaller.canRequestPackageInstalls(context)) {
            _appUpdateState.update { it.copy(needsInstallPermission = true) }
            jobQueueManager.log(
                LogSeverity.INFO,
                "UPDATE",
                "Unknown-app-sources install permission required before installing ${apkFile.name}."
            )
            return
        }

        val launched = com.example.io.AppUpdateInstaller.launchApkInstaller(
            context = context,
            apkFile = apkFile,
            updateInfo = info
        )
        if (launched) {
            val launchedMsg = context.getString(
                com.example.R.string.update_installer_launched,
                apkFile.name
            )
            _appUpdateState.update {
                it.copy(
                    needsInstallPermission = false,
                    downloadError = null,
                    statusMessage = launchedMsg,
                    statusIsError = false
                )
            }
            jobQueueManager.log(
                LogSeverity.INFO,
                "UPDATE",
                "Launched FileProvider package installer for ${apkFile.name} (${info.displayVersion})."
            )
        } else {
            val fallbackMsg = context.getString(
                com.example.R.string.update_download_failed_fallback,
                "Installer unavailable"
            )
            _appUpdateState.update { it.copy(downloadError = fallbackMsg) }
            _snackbarMessage.value = fallbackMsg
            com.example.io.AppUpdateChecker.openUrlInBrowser(context, info.htmlUrl)
        }
    }

    fun openUpdateInBrowser() {
        val info = _appUpdateState.value.availableUpdate ?: return
        com.example.io.AppUpdateChecker.openUrlInBrowser(context, info.htmlUrl)
    }

    private fun applyVerificationToBackup(backupId: String, report: DiscVerificationReport) {
        _allBackups.update { list ->
            list.map { item ->
                if (item.id == backupId) libraryRepo.applyVerificationReport(item, report) else item
            }
        }
    }

    private fun filterAndSort(
        backups: List<GameBackup>,
        query: String,
        filterKey: String,
        sortOrder: LibrarySortOrder
    ): List<GameBackup> {
        val q = query.trim().lowercase()
        val filtered = backups.filter { item ->
            val matchesSystem = when {
                filterKey == LibraryFilterOption.KEY_ALL -> true
                filterKey == LibraryFilterOption.KEY_SPLIT_ONLY -> item.isSplit
                filterKey == LibraryFilterOption.KEY_ISSUES_ONLY -> item.issues.isNotEmpty()
                filterKey.startsWith(LibraryFilterOption.CUSTOM_PREFIX) -> {
                    val customId = filterKey.removePrefix(LibraryFilterOption.CUSTOM_PREFIX)
                    item.system == ConsoleSystem.CUSTOM_EMU && item.customEmulatorId == customId
                }
                else -> item.system.name == filterKey
            }
            val matchesQuery = q.isEmpty() ||
                item.displayTitle.lowercase().contains(q) ||
                item.gameId.lowercase().contains(q) ||
                item.systemDisplayLabel.lowercase().contains(q) ||
                item.region.shortCode.lowercase().contains(q) ||
                item.primaryFileName.lowercase().contains(q)
            matchesSystem && matchesQuery
        }

        return when (sortOrder) {
            LibrarySortOrder.TITLE_ASC -> filtered.sortedBy { it.displayTitle.lowercase() }
            LibrarySortOrder.TITLE_DESC -> filtered.sortedByDescending { it.displayTitle.lowercase() }
            LibrarySortOrder.GAME_ID_ASC -> filtered.sortedBy { it.gameId }
            LibrarySortOrder.SIZE_DESC -> filtered.sortedByDescending { it.totalSizeBytes }
            LibrarySortOrder.SIZE_ASC -> filtered.sortedBy { it.totalSizeBytes }
            LibrarySortOrder.FORMAT -> filtered.sortedBy { it.format.name }
        }
    }

    companion object {
        internal fun cleanupOrphanedRootCacheTempFiles(context: android.content.Context): Int {
            val cacheDir = context.cacheDir ?: return 0
            if (!cacheDir.exists() || !cacheDir.isDirectory) return 0
            var removed = 0
            cacheDir.listFiles()?.forEach { entry ->
                val name = entry.name
                val isOrphanedTemp = when {
                    entry.isDirectory -> name.startsWith("wmm_selftest")
                    entry.isFile -> name.startsWith("wmm_selftest") ||
                        (name.endsWith(".part", ignoreCase = true) &&
                            (name.startsWith("osc_") || name.startsWith("wiiload_")))
                    else -> false
                }
                if (isOrphanedTemp && runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                    removed++
                }
            }
            return removed
        }
    }
}
