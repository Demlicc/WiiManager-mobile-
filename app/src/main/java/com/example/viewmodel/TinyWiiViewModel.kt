package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.io.HomebrewClient
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.BackupJob
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.DiscVerificationReport
import com.example.model.GameBackup
import com.example.model.HomebrewApp
import com.example.model.HomebrewCatalogState
import com.example.model.HomebrewCategory
import com.example.model.LibrarySortOrder
import com.example.model.LogEntry
import com.example.model.LogSeverity
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.SystemFilter
import com.example.repository.BackupLibraryRepository
import com.example.repository.JobQueueManager
import com.example.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab {
    LIBRARY,
    HOMEBREW,
    QUEUE,
    LOGS,
    TOOLS // Rightmost tab per spec
}

sealed interface ActiveBackupDialog {
    data class Convert(val backup: GameBackup) : ActiveBackupDialog
    data class Split(val backup: GameBackup) : ActiveBackupDialog
    data class Merge(val backup: GameBackup) : ActiveBackupDialog
    data class ConfirmDelete(val backups: List<GameBackup>) : ActiveBackupDialog
}

data class LibraryUiState(
    val settings: AppSettings = AppSettings(),
    val allBackups: List<GameBackup> = emptyList(),
    val visibleBackups: List<GameBackup> = emptyList(),
    val searchQuery: String = "",
    val systemFilter: SystemFilter = SystemFilter.ALL,
    val sortOrder: LibrarySortOrder = LibrarySortOrder.TITLE_ASC,
    val selectedIds: Set<String> = emptySet(),
    val isScanning: Boolean = false,
    val scanStatusText: String = "",
    val detailBackup: GameBackup? = null,
    val activeDialog: ActiveBackupDialog? = null,
    val snackbarMessage: String? = null
)

data class HomebrewUiState(
    val catalogState: HomebrewCatalogState = HomebrewCatalogState.Loading,
    val visibleApps: List<HomebrewApp> = emptyList(),
    val searchQuery: String = "",
    val selectedCategory: HomebrewCategory = HomebrewCategory.ALL
)

class TinyWiiViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val settingsRepo = SettingsRepository(context)
    private val libraryRepo = BackupLibraryRepository(context)

    private lateinit var jobQueueManager: JobQueueManager

    private val _allBackups = MutableStateFlow<List<GameBackup>>(emptyList())
    private val _searchQuery = MutableStateFlow("")
    private val _systemFilter = MutableStateFlow(SystemFilter.ALL)
    private val _sortOrder = MutableStateFlow(LibrarySortOrder.TITLE_ASC)
    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isScanning = MutableStateFlow(false)
    private val _scanStatusText = MutableStateFlow("")
    private val _detailBackupId = MutableStateFlow<String?>(null)
    private val _activeDialog = MutableStateFlow<ActiveBackupDialog?>(null)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private val _homebrewCatalog = MutableStateFlow<HomebrewCatalogState>(HomebrewCatalogState.Loading)
    private val _homebrewSearch = MutableStateFlow("")
    private val _homebrewCategory = MutableStateFlow(HomebrewCategory.ALL)
    private var homebrewLoadedOnce = false

    private var scanJob: Job? = null

    init {
        jobQueueManager = JobQueueManager(
            context = context,
            onVerificationCompleted = { backupId, report ->
                applyVerificationToBackup(backupId, report)
            },
            onLibraryMutated = {
                rescanLibrary()
            }
        )
        viewModelScope.launch {
            val initialSettings = settingsRepo.settingsFlow.first()
            if (initialSettings.mountedFolders.isNotEmpty()) {
                rescanLibrary()
            } else {
                jobQueueManager.log(
                    LogSeverity.INFO,
                    "INIT",
                    "TinyWii Manager ready. Mount a folder or USB/SD drive to begin."
                )
            }
        }
    }

    val jobs: StateFlow<List<BackupJob>> = jobQueueManager.jobs
    val logs: StateFlow<List<LogEntry>> = jobQueueManager.logs

    private val filterParamsFlow = combine(
        _searchQuery,
        _systemFilter,
        _sortOrder,
        _selectedIds
    ) { query, filter, sort, selected ->
        FilterParams(query, filter, sort, selected)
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

    val uiState: StateFlow<LibraryUiState> = combine(
        settingsRepo.settingsFlow,
        _allBackups,
        filterParamsFlow,
        scanStateFlow
    ) { settings, backups, filterParams, scanParams ->
        val filtered = filterAndSort(
            backups = backups,
            query = filterParams.query,
            filter = filterParams.filter,
            sortOrder = filterParams.sort
        )
        val detail = scanParams.detailId?.let { id -> backups.firstOrNull { it.id == id } }
        LibraryUiState(
            settings = settings,
            allBackups = backups,
            visibleBackups = filtered,
            searchQuery = filterParams.query,
            systemFilter = filterParams.filter,
            sortOrder = filterParams.sort,
            selectedIds = filterParams.selected.intersect(backups.map { it.id }.toSet()),
            isScanning = scanParams.isScanning,
            scanStatusText = scanParams.scanStatusText,
            detailBackup = detail,
            activeDialog = scanParams.activeDialog,
            snackbarMessage = scanParams.snackbarMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    val homebrewUiState: StateFlow<HomebrewUiState> = combine(
        _homebrewCatalog,
        _homebrewSearch,
        _homebrewCategory
    ) { catalog, query, category ->
        val visible = if (catalog is HomebrewCatalogState.Success) {
            val q = query.trim().lowercase()
            catalog.apps.filter { app ->
                val catMatch = category == HomebrewCategory.ALL || app.category == category
                val qMatch = q.isEmpty() ||
                    app.name.lowercase().contains(q) ||
                    app.slug.lowercase().contains(q) ||
                    app.author.lowercase().contains(q) ||
                    app.shortDescription.lowercase().contains(q)
                catMatch && qMatch
            }
        } else {
            emptyList()
        }
        HomebrewUiState(
            catalogState = catalog,
            visibleApps = visible,
            searchQuery = query,
            selectedCategory = category
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomebrewUiState()
    )

    private data class FilterParams(
        val query: String,
        val filter: SystemFilter,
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

    fun ensureHomebrewCatalogLoaded() {
        if (!homebrewLoadedOnce) {
            refreshHomebrewCatalog()
        }
    }

    fun refreshHomebrewCatalog() {
        homebrewLoadedOnce = true
        viewModelScope.launch {
            _homebrewCatalog.value = HomebrewCatalogState.Loading
            try {
                val apps = HomebrewClient.fetchCatalog()
                _homebrewCatalog.value = HomebrewCatalogState.Success(apps)
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "HOMEBREW",
                    "Loaded ${apps.size} apps from Open Shop Channel v3"
                )
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to fetch Open Shop Channel catalog"
                _homebrewCatalog.value = HomebrewCatalogState.Error(msg)
                jobQueueManager.log(LogSeverity.ERROR, "HOMEBREW", msg)
            }
        }
    }

    fun setHomebrewSearch(query: String) {
        _homebrewSearch.value = query
    }

    fun setHomebrewCategory(category: HomebrewCategory) {
        _homebrewCategory.value = category
    }

    fun installHomebrewApp(app: HomebrewApp, destUri: Uri, destName: String) {
        jobQueueManager.enqueueHomebrewInstall(
            app = app,
            targetRootUri = destUri,
            targetRootName = destName,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _snackbarMessage.value = "Queued Homebrew install: ${app.name} -> $destName/apps/${app.slug}/"
    }

    fun installCustomHomebrewZip(slug: String, zipUrl: String, destUri: Uri, destName: String) {
        val customApp = HomebrewApp(
            slug = slug.trim(),
            name = slug.trim(),
            author = "Custom URL",
            version = "Direct ZIP",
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

    fun onMountFolderPicked(treeUri: Uri, alsoSetAsTarget: Boolean = false) {
        viewModelScope.launch {
            val granted = SafTreeHelper.takePersistablePermission(context, treeUri)
            val name = SafTreeHelper.getTreeDisplayName(context, treeUri)
            if (!granted) {
                jobQueueManager.log(LogSeverity.WARNING, "SAF", "Limited URI permission for $name")
            }
            if (alsoSetAsTarget) {
                settingsRepo.setTargetDrive(treeUri.toString(), name)
                jobQueueManager.log(LogSeverity.SUCCESS, "TARGET", "Target drive set to '$name'")
                _snackbarMessage.value = "Target drive set: $name"
            } else {
                settingsRepo.addMountedFolder(MountedFolder(treeUri.toString(), name))
                jobQueueManager.log(LogSeverity.SUCCESS, "MOUNT", "Mounted folder '$name'")
                _snackbarMessage.value = "Mounted: $name"
                rescanLibrary()
            }
        }
    }

    fun removeMountedFolder(uriString: String) {
        viewModelScope.launch {
            settingsRepo.removeMountedFolder(uriString)
            _allBackups.update { list -> list.filterNot { it.rootMountUriString == uriString } }
            jobQueueManager.log(LogSeverity.INFO, "MOUNT", "Unmounted folder $uriString")
        }
    }

    fun setExistingMountAsTarget(folder: MountedFolder) {
        viewModelScope.launch {
            settingsRepo.setTargetDrive(folder.uriString, folder.displayName)
            _snackbarMessage.value = "Target drive set: ${folder.displayName}"
        }
    }

    fun rescanLibrary() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val folders = settingsRepo.settingsFlow.first().mountedFolders
            if (folders.isEmpty()) {
                _allBackups.value = emptyList()
                _isScanning.value = false
                return@launch
            }
            _isScanning.value = true
            _scanStatusText.value = "Initializing SAF scan…"
            try {
                val scanned = libraryRepo.scanMountedFolders(folders) { status ->
                    _scanStatusText.value = status
                }
                _allBackups.value = scanned
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "SCAN",
                    "Scan finished: ${scanned.size} backup(s) found across ${folders.size} mount(s)"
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

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSystemFilter(filter: SystemFilter) {
        _systemFilter.value = filter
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

    fun openDetail(backup: GameBackup?) {
        _detailBackupId.value = backup?.id
    }

    fun openDialog(dialog: ActiveBackupDialog?) {
        _activeDialog.value = dialog
    }

    fun dismissSnackbar() {
        _snackbarMessage.value = null
    }

    fun transferSelectedToTarget(convertWiiIsoToWbfs: Boolean = true) {
        val state = uiState.value
        val targetUriStr = state.settings.targetDriveUri
        if (targetUriStr == null) {
            _snackbarMessage.value = "Select a Target Drive first"
            return
        }
        val selected = state.allBackups.filter { it.id in state.selectedIds }
        if (selected.isEmpty()) return

        val targetUri = Uri.parse(targetUriStr)
        val targetName = state.settings.targetDriveName ?: "Target Drive"
        selected.forEach { backup ->
            jobQueueManager.enqueueTransferOrganized(
                backup = backup,
                targetRootUri = targetUri,
                targetRootName = targetName,
                convertToWbfsForWii = convertWiiIsoToWbfs,
                settings = state.settings
            )
        }
        clearSelection()
        _snackbarMessage.value = "Queued ${selected.size} transfer(s) to $targetName"
    }

    fun transferSingleToTarget(backup: GameBackup, convertWiiIsoToWbfs: Boolean = true) {
        val state = uiState.value
        val targetUriStr = state.settings.targetDriveUri
        if (targetUriStr == null) {
            _snackbarMessage.value = "Set a Target Drive first"
            return
        }
        val targetName = state.settings.targetDriveName ?: "Target Drive"
        jobQueueManager.enqueueTransferOrganized(
            backup = backup,
            targetRootUri = Uri.parse(targetUriStr),
            targetRootName = targetName,
            convertToWbfsForWii = convertWiiIsoToWbfs,
            settings = state.settings
        )
        _snackbarMessage.value = "Queued transfer for ${backup.displayTitle}"
    }

    fun verifySelected(fullHash: Boolean) {
        val state = uiState.value
        val selected = state.allBackups.filter { it.id in state.selectedIds }
        selected.forEach { backup ->
            jobQueueManager.enqueueVerify(backup, fullHash, state.settings.ioBufferSizeKb)
        }
        clearSelection()
        _snackbarMessage.value = "Queued verification for ${selected.size} item(s)"
    }

    fun verifySingle(backup: GameBackup, fullHash: Boolean) {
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
        val settings = uiState.value.settings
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

    fun startSplit(
        backup: GameBackup,
        destDirUri: Uri,
        destDirName: String,
        splitPreset: SplitPreset,
        customSplitMb: Int
    ) {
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
        jobQueueManager.enqueueMerge(
            backup = backup,
            targetDirUri = destDirUri,
            targetDirName = destDirName,
            ioBufferKb = uiState.value.settings.ioBufferSizeKb
        )
        _activeDialog.value = null
        _snackbarMessage.value = "Merge job queued"
    }

    fun normalizeRename(backup: GameBackup) {
        viewModelScope.launch {
            val updated = libraryRepo.renameBackupNormalized(backup)
            if (updated != null) {
                _allBackups.update { list -> list.map { if (it.id == backup.id) updated else it } }
                jobQueueManager.log(
                    LogSeverity.SUCCESS,
                    "RENAME",
                    "Normalized ${backup.primaryFileName} -> ${updated.primaryFileName}"
                )
                _snackbarMessage.value = "Normalized to ${updated.primaryFileName}"
            } else {
                jobQueueManager.log(LogSeverity.ERROR, "RENAME", "Failed to rename ${backup.primaryFileName}")
                _snackbarMessage.value = "Rename failed (provider restriction or invalid Game ID)"
            }
        }
    }

    fun confirmDeleteBackups(backups: List<GameBackup>) {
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

    fun updateSplitPreset(preset: SplitPreset, customMb: Int? = null) {
        viewModelScope.launch { settingsRepo.updateSplitPreset(preset, customMb) }
    }

    fun updateConversionOptions(scrubEmpty: Boolean, scrubUpdate: Boolean, wbfsShift: Int, bufferKb: Int) {
        viewModelScope.launch {
            settingsRepo.updateConversionOptions(scrubEmpty, scrubUpdate, wbfsShift, bufferKb)
        }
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
        filter: SystemFilter,
        sortOrder: LibrarySortOrder
    ): List<GameBackup> {
        val q = query.trim().lowercase()
        val filtered = backups.filter { item ->
            val matchesSystem = when (filter) {
                SystemFilter.ALL -> true
                SystemFilter.WII -> item.system == ConsoleSystem.WII
                SystemFilter.GAMECUBE -> item.system == ConsoleSystem.GAMECUBE
                SystemFilter.SPLIT_ONLY -> item.isSplit
                SystemFilter.ISSUES_ONLY -> item.issues.isNotEmpty()
            }
            val matchesQuery = q.isEmpty() ||
                item.displayTitle.lowercase().contains(q) ||
                item.gameId.lowercase().contains(q) ||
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
}
