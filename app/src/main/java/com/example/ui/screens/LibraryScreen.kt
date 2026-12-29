package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.model.ConsoleSystem
import com.example.model.GameBackup
import com.example.model.GameCheatSet
import com.example.model.LibraryFilterOption
import com.example.model.LibrarySortOrder
import com.example.model.MountedFolder
import com.example.model.StorageSourceType
import com.example.ui.components.GameBackupCard
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.WiiDiscLogoMark
import com.example.ui.components.WiiSearchField
import com.example.ui.components.WiiSegmentedSwitch
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.LibraryUiState

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onMountFolder: () -> Unit,
    onRemoveMountedFolder: (String) -> Unit = {},
    onImportGames: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onRescan: () -> Unit,
    onSourceTabChange: (StorageSourceType) -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (String) -> Unit,
    onSortChange: (LibrarySortOrder) -> Unit,
    onCardClick: (GameBackup) -> Unit,
    onTransferSingle: (GameBackup) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onTransferSelected: () -> Unit,
    onVerifySelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenConversionTutorial: () -> Unit = {},
    cheatSetsByGameId: Map<String, GameCheatSet> = emptyMap(),
    onOpenCheats: ((GameBackup) -> Unit)? = null,
    onToggleCheatsMaster: ((gameId: String, title: String, enabled: Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val selectionMode = state.selectedIds.isNotEmpty()
    if (selectionMode) {
        BackHandler { onClearSelection() }
    }

    var showSortMenu by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    val isInternalTab = state.selectedSourceTab == StorageSourceType.INTERNAL
    val activeSourceMounts = remember(state.settings.mountedFolders, state.selectedSourceTab) {
        state.settings.mountedFolders.filter { it.sourceType == state.selectedSourceTab }
    }
    val hasNoMounts = state.settings.mountedFolders.isEmpty() && !state.settings.demoLibraryEnabled
    val wii = WiiTheme.colors

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(10.dp))

            // Clean Console Segmented Switch: Intern / USB-SD (replaces classic underline TabRow)
            val selectedIndex = if (state.selectedSourceTab == StorageSourceType.INTERNAL) 0 else 1
            WiiSegmentedSwitch(
                firstLabel = "${stringResource(R.string.source_internal)} (${state.internalBackupCount})",
                firstIcon = Icons.Filled.PhoneAndroid,
                secondLabel = "${stringResource(R.string.source_usb_sd)} (${state.externalBackupCount})",
                secondIcon = Icons.Filled.Usb,
                selectedIndex = selectedIndex,
                onSelect = { idx ->
                    onSourceTabChange(if (idx == 0) StorageSourceType.INTERNAL else StorageSourceType.USB_SD)
                },
                firstTestTag = "source_tab_internal",
                secondTestTag = "source_tab_usb_sd"
            )

            // Clear header bar separating Intern (Handy-Speicher) vs USB / SD (externes Laufwerk)
            // and displaying linked folder names/paths with quick add/change access.
            ActiveSourceFolderBar(
                sourceType = state.selectedSourceTab,
                folders = activeSourceMounts,
                onAddOrPickDirect = {
                    if (isInternalTab) onMountFolder() else onPickTargetDrive()
                },
                onManageFolders = { showFoldersDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )

            AnimatedVisibility(visible = state.settings.demoLibraryEnabled) {
                Surface(
                    color = wii.retroBadgeContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, wii.retroBadgeAccent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.demo_mode_active_banner),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = wii.retroBadgeAccent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            AnimatedVisibility(visible = state.isScanning) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    LinearProgressIndicator(
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = state.scanStatusText.ifBlank { stringResource(R.string.library_scanning) },
                        style = MaterialTheme.typography.labelSmall,
                        color = wii.accentCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AnimatedVisibility(visible = selectionMode) {
                Surface(
                    color = wii.cyanGlowSubtle,
                    shape = WiiChannelShape,
                    border = BorderStroke(1.dp, wii.accentCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onClearSelection) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.library_clear_selection))
                            }
                            Text(
                                text = stringResource(R.string.library_selected_count, state.selectedIds.size),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onSelectAll) {
                                Icon(Icons.Filled.SelectAll, contentDescription = stringResource(R.string.library_select_all))
                            }
                            IconButton(
                                onClick = onTransferSelected,
                                modifier = Modifier.testTag("batch_transfer_button")
                            ) {
                                Icon(
                                    Icons.Filled.DriveFileMove,
                                    contentDescription = stringResource(R.string.action_transfer_selected),
                                    tint = wii.accentCyan
                                )
                            }
                            IconButton(
                                onClick = onVerifySelected,
                                modifier = Modifier.testTag("batch_verify_button")
                            ) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = stringResource(R.string.action_verify))
                            }
                            IconButton(
                                onClick = onDeleteSelected,
                                modifier = Modifier.testTag("batch_delete_button")
                            ) {
                                Icon(
                                    Icons.Filled.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            if (hasNoMounts) {
                if (isInternalTab) {
                    EmptyVaultState(
                        title = stringResource(R.string.library_internal_empty_title),
                        body = stringResource(R.string.library_internal_helper),
                        primaryLabel = stringResource(R.string.library_internal_pick_folder_btn),
                        onPrimaryClick = onMountFolder,
                        secondaryLabel = stringResource(R.string.action_add_game),
                        onSecondaryClick = onImportGames,
                        primaryTestTag = "empty_mount_button",
                        secondaryTestTag = "empty_import_button",
                        primaryIcon = Icons.Filled.CreateNewFolder,
                        secondaryIcon = Icons.Filled.FileOpen,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    EmptyVaultState(
                        title = stringResource(R.string.library_usb_empty_title),
                        body = stringResource(R.string.library_usb_empty_body),
                        primaryLabel = stringResource(R.string.library_usb_pick_drive_btn),
                        onPrimaryClick = onPickTargetDrive,
                        secondaryLabel = stringResource(R.string.action_add_game),
                        onSecondaryClick = onImportGames,
                        primaryTestTag = "empty_mount_button",
                        secondaryTestTag = "empty_import_button",
                        primaryIcon = Icons.Filled.Usb,
                        secondaryIcon = Icons.Filled.FileOpen,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            } else {
                // Compact flat search bar (46dp) + compact sort icon button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    WiiSearchField(
                        query = state.searchQuery,
                        onQueryChange = onSearchChange,
                        placeholder = stringResource(R.string.search_placeholder),
                        modifier = Modifier.weight(1f),
                        testTagName = "library_search_input"
                    )

                    Box {
                        val sortLabelFor: @Composable (LibrarySortOrder) -> String = { order ->
                            when (order) {
                                LibrarySortOrder.TITLE_ASC -> stringResource(R.string.sort_title_asc)
                                LibrarySortOrder.TITLE_DESC -> stringResource(R.string.sort_title_desc)
                                LibrarySortOrder.GAME_ID_ASC -> stringResource(R.string.sort_game_id)
                                LibrarySortOrder.SIZE_DESC -> stringResource(R.string.sort_size_desc)
                                LibrarySortOrder.SIZE_ASC -> stringResource(R.string.sort_size_asc)
                                LibrarySortOrder.FORMAT -> stringResource(R.string.sort_format)
                            }
                        }
                        Surface(
                            onClick = { showSortMenu = true },
                            shape = RoundedCornerShape(14.dp),
                            color = wii.searchBarFill,
                            border = BorderStroke(
                                1.dp,
                                if (wii.isDark) Color.White.copy(alpha = 0.06f) else wii.tileBorder
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("library_sort_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = stringResource(R.string.library_sort_cd, sortLabelFor(state.sortOrder)),
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            LibrarySortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = sortLabelFor(order),
                                            fontWeight = if (state.sortOrder == order) FontWeight.Bold else FontWeight.Normal,
                                            color = if (state.sortOrder == order) wii.accentCyan else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = {
                                        onSortChange(order)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                // Sleek custom horizontally scrollable filter chips (no clunky checkmarks)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(state.availableFilters, key = { it.key }) { filter ->
                        val chipAccent = when {
                            filter.key == ConsoleSystem.WII.name -> wii.wiiBadgeAccent
                            filter.key == ConsoleSystem.GAMECUBE.name -> wii.gameCubeBadgeAccent
                            filter.key.startsWith(LibraryFilterOption.CUSTOM_PREFIX) -> wii.retroBadgeAccent
                            filter.key == LibraryFilterOption.KEY_ALL ||
                                filter.key == LibraryFilterOption.KEY_SPLIT_ONLY ||
                                filter.key == LibraryFilterOption.KEY_ISSUES_ONLY -> wii.accentCyan
                            else -> wii.retroBadgeAccent
                        }
                        val localizedFilterLabel = when (filter.key) {
                            LibraryFilterOption.KEY_ALL -> stringResource(R.string.filter_all)
                            LibraryFilterOption.KEY_SPLIT_ONLY -> stringResource(R.string.filter_split_only)
                            LibraryFilterOption.KEY_ISSUES_ONLY -> stringResource(R.string.filter_issues_only)
                            else -> filter.label
                        }
                        WiiChannelChip(
                            label = localizedFilterLabel,
                            selected = state.activeFilterKey == filter.key,
                            onClick = { onFilterChange(filter.key) },
                            accentColor = chipAccent,
                            modifier = Modifier.testTag("library_filter_${filter.key.lowercase()}")
                        )
                    }
                }

                // Quiet single-line summary bar
                val totalSize = state.visibleBackups.sumOf { it.totalSizeBytes }
                val showTargetFreeSpace = !isInternalTab ||
                    activeSourceMounts.any { it.uriString == state.settings.targetDriveUri }
                val freeSpaceText = if (showTargetFreeSpace) {
                    state.targetStorageSpace?.let {
                        " • ${stringResource(R.string.library_free_space, BinaryUtils.formatByteSize(it.availableBytes))}"
                    } ?: ""
                } else {
                    ""
                }
                val dupNote = if (state.duplicateGameIds.isNotEmpty()) {
                    " • ${stringResource(R.string.library_duplicate_short, state.duplicateGameIds.size)}"
                } else {
                    ""
                }

                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 8.dp)
                ) {
                    Text(
                        text = "${stringResource(R.string.library_count_summary, state.visibleBackups.size)} • ${BinaryUtils.formatByteSize(totalSize)}$dupNote",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${stringResource(R.string.drive_mounted_count, activeSourceMounts.size)}$freeSpaceText",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = wii.accentCyan,
                        maxLines = 1
                    )
                }

                if (state.visibleBackups.isEmpty() && !state.isScanning) {
                    val otherSource = if (isInternalTab) {
                        StorageSourceType.USB_SD
                    } else {
                        StorageSourceType.INTERNAL
                    }
                    val otherCount = if (otherSource == StorageSourceType.INTERNAL) {
                        state.internalBackupCount
                    } else {
                        state.externalBackupCount
                    }
                    val currentSourceCount = if (isInternalTab) {
                        state.internalBackupCount
                    } else {
                        state.externalBackupCount
                    }

                    val otherSourceFull = if (otherSource == StorageSourceType.INTERNAL) {
                        stringResource(R.string.source_internal_full)
                    } else {
                        stringResource(R.string.source_usb_sd_full)
                    }

                    if (currentSourceCount == 0 && activeSourceMounts.isEmpty()) {
                        EmptyVaultState(
                            title = if (isInternalTab) {
                                stringResource(R.string.library_internal_empty_title)
                            } else {
                                stringResource(R.string.library_usb_empty_title)
                            },
                            body = if (isInternalTab) {
                                stringResource(R.string.library_internal_helper)
                            } else {
                                stringResource(R.string.library_usb_empty_body)
                            },
                            primaryLabel = if (isInternalTab) {
                                stringResource(R.string.library_internal_pick_folder_btn)
                            } else {
                                stringResource(R.string.library_usb_pick_drive_btn)
                            },
                            onPrimaryClick = {
                                if (isInternalTab) onMountFolder() else onPickTargetDrive()
                            },
                            secondaryLabel = if (otherCount > 0) {
                                stringResource(R.string.empty_switch_source_btn, otherSourceFull, otherCount)
                            } else {
                                stringResource(R.string.action_add_game)
                            },
                            onSecondaryClick = {
                                if (otherCount > 0) onSourceTabChange(otherSource) else onImportGames()
                            },
                            primaryTestTag = "empty_mount_button",
                            secondaryTestTag = "empty_import_button",
                            primaryIcon = if (isInternalTab) Icons.Filled.CreateNewFolder else Icons.Filled.Usb,
                            secondaryIcon = if (otherCount > 0) {
                                if (otherSource == StorageSourceType.INTERNAL) Icons.Filled.PhoneAndroid else Icons.Filled.Usb
                            } else {
                                Icons.Filled.FileOpen
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    } else {
                        val emptyTitle = if (currentSourceCount == 0) {
                            stringResource(R.string.empty_source_no_games_title)
                        } else {
                            stringResource(R.string.empty_no_matches_title)
                        }
                        val emptyBody = if (currentSourceCount == 0) {
                            stringResource(R.string.empty_source_no_games_body)
                        } else {
                            stringResource(R.string.empty_no_matches_body)
                        }

                        EmptyVaultState(
                            title = emptyTitle,
                            body = emptyBody,
                            primaryLabel = if (otherCount > 0) {
                                stringResource(R.string.empty_switch_source_btn, otherSourceFull, otherCount)
                            } else {
                                stringResource(R.string.empty_scan_import_btn)
                            },
                            onPrimaryClick = {
                                if (otherCount > 0) onSourceTabChange(otherSource) else onImportGames()
                            },
                            secondaryLabel = if (otherCount > 0) {
                                stringResource(R.string.empty_scan_import_btn)
                            } else {
                                stringResource(R.string.empty_rescan_btn)
                            },
                            onSecondaryClick = {
                                if (otherCount > 0) onImportGames() else onRescan()
                            },
                            primaryTestTag = "empty_import_button",
                            secondaryTestTag = "empty_mount_button",
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.weight(1f)) {
                        val useTwoColumns = maxWidth >= 680.dp
                        if (useTwoColumns) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 96.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(state.visibleBackups, key = { it.id }) { backup ->
                                    val cSet = cheatSetsByGameId[backup.gameId.uppercase()]
                                    GameBackupCard(
                                        backup = backup,
                                        coverFilePath = state.coverPaths[backup.gameId],
                                        isSelected = backup.id in state.selectedIds,
                                        selectionMode = selectionMode,
                                        onClick = { onCardClick(backup) },
                                        onLongClick = { onToggleSelect(backup.id) },
                                        onTransferClick = { onTransferSingle(backup) },
                                        cheatSet = cSet,
                                        onCheatClick = onOpenCheats?.let { cb -> { cb(backup) } },
                                        onCheatQuickToggle = onToggleCheatsMaster?.let { cb ->
                                            { enabled -> cb(backup.gameId, backup.displayTitle, enabled) }
                                        }
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 96.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(state.visibleBackups, key = { it.id }) { backup ->
                                    val cSet = cheatSetsByGameId[backup.gameId.uppercase()]
                                    GameBackupCard(
                                        backup = backup,
                                        coverFilePath = state.coverPaths[backup.gameId],
                                        isSelected = backup.id in state.selectedIds,
                                        selectionMode = selectionMode,
                                        onClick = { onCardClick(backup) },
                                        onLongClick = { onToggleSelect(backup.id) },
                                        onTransferClick = { onTransferSingle(backup) },
                                        cheatSet = cSet,
                                        onCheatClick = onOpenCheats?.let { cb -> { cb(backup) } },
                                        onCheatQuickToggle = onToggleCheatsMaster?.let { cb ->
                                            { enabled -> cb(backup.gameId, backup.displayTitle, enabled) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showFoldersDialog) {
            LibraryStorageFoldersDialog(
                sourceType = state.selectedSourceTab,
                folders = activeSourceMounts,
                onAddFolder = {
                    showFoldersDialog = false
                    if (isInternalTab) onMountFolder() else onPickTargetDrive()
                },
                onRemoveFolder = { uriString ->
                    onRemoveMountedFolder(uriString)
                },
                onDismiss = { showFoldersDialog = false }
            )
        }
    }
}

@Composable
private fun ActiveSourceFolderBar(
    sourceType: StorageSourceType,
    folders: List<MountedFolder>,
    onAddOrPickDirect: () -> Unit,
    onManageFolders: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    val isInternal = sourceType == StorageSourceType.INTERNAL
    val sourceHeaderLabel = if (isInternal) {
        stringResource(R.string.library_header_internal_subtitle)
    } else {
        stringResource(R.string.library_header_usb_sd_subtitle)
    }
    val sourceIcon = if (isInternal) Icons.Filled.PhoneAndroid else Icons.Filled.Usb

    val folderSummary = remember(folders) {
        if (folders.isEmpty()) {
            null
        } else {
            val first = folders.first()
            val readablePath = SafTreeHelper.formatReadableFolderPath(first.uriString, first.displayName)
            if (readablePath.equals("/${first.displayName}", ignoreCase = true) ||
                readablePath.equals(first.displayName, ignoreCase = true)
            ) {
                readablePath
            } else {
                "${first.displayName} • $readablePath"
            }
        }
    }
    val extraCount = (folders.size - 1).coerceAtLeast(0)
    val subtitleText = when {
        folderSummary == null -> if (isInternal) {
            stringResource(R.string.library_internal_no_folder_short)
        } else {
            stringResource(R.string.library_usb_no_folder_short)
        }
        extraCount > 0 -> "$folderSummary (${stringResource(R.string.library_folders_more_count, extraCount)})"
        else -> folderSummary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = wii.searchBarFill,
        border = BorderStroke(
            width = 1.dp,
            color = if (folders.isNotEmpty()) {
                wii.accentCyan.copy(alpha = if (wii.isDark) 0.32f else 0.42f)
            } else {
                if (wii.isDark) Color.White.copy(alpha = 0.08f) else wii.tileBorder
            }
        ),
        modifier = modifier.testTag("library_active_source_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClick = {
                        if (folders.isNotEmpty()) onManageFolders() else onAddOrPickDirect()
                    }
                )
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(wii.cyanGlowSubtle)
                    .border(1.dp, wii.accentCyan.copy(alpha = 0.35f), CircleShape)
            ) {
                Icon(
                    imageVector = sourceIcon,
                    contentDescription = sourceHeaderLabel,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = sourceHeaderLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = wii.accentCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (folders.isNotEmpty()) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val buttonLabel = when {
                folders.isNotEmpty() -> stringResource(R.string.library_folders_change_or_add_btn)
                isInternal -> stringResource(R.string.library_internal_pick_folder_short)
                else -> stringResource(R.string.drive_select_usb_sd_short)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        onClick = {
                            if (folders.isNotEmpty()) onManageFolders() else onAddOrPickDirect()
                        }
                    )
                    .testTag("library_manage_folders_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(wii.cyanGlowSubtle)
                        .border(1.dp, wii.accentCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = if (isInternal) Icons.Filled.CreateNewFolder else Icons.Filled.Usb,
                        contentDescription = null,
                        tint = wii.accentCyan,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = buttonLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = wii.accentCyan,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryStorageFoldersDialog(
    sourceType: StorageSourceType,
    folders: List<MountedFolder>,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val isInternal = sourceType == StorageSourceType.INTERNAL
    val dialogTitle = if (isInternal) {
        stringResource(R.string.library_internal_dialog_title)
    } else {
        stringResource(R.string.library_usb_dialog_title)
    }
    val helperText = if (isInternal) {
        stringResource(R.string.library_internal_helper)
    } else {
        stringResource(R.string.library_usb_empty_body)
    }
    val addButtonLabel = if (isInternal) {
        stringResource(R.string.library_dialog_add_another_internal_btn)
    } else {
        stringResource(R.string.library_dialog_add_another_usb_btn)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("storage_folders_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (isInternal) Icons.Filled.PhoneAndroid else Icons.Filled.Usb,
                    contentDescription = null,
                    tint = wii.accentCyan
                )
                Text(
                    text = dialogTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = helperText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (folders.isNotEmpty()) {
                    HorizontalDivider(color = wii.tileBorder)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        folders.forEach { folder ->
                            val readablePath = remember(folder.uriString, folder.displayName) {
                                SafTreeHelper.formatReadableFolderPath(folder.uriString, folder.displayName)
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = wii.searchBarFill,
                                border = BorderStroke(1.dp, wii.tileBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = folder.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = readablePath,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = wii.accentCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { onRemoveFolder(folder.uriString) }) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.library_dialog_remove_folder_cd),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                WiiChannelButton(
                    onClick = onAddFolder,
                    accented = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("storage_folders_add_button")
                ) {
                    Icon(
                        imageVector = if (isInternal) Icons.Filled.CreateNewFolder else Icons.Filled.Usb,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = addButtonLabel,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun EmptyVaultState(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String,
    onSecondaryClick: () -> Unit,
    primaryTestTag: String,
    secondaryTestTag: String,
    primaryIcon: ImageVector = Icons.Filled.FileOpen,
    secondaryIcon: ImageVector = Icons.Filled.CreateNewFolder,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.padding(bottom = 56.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .then(
                    if (!wii.isDark) {
                        Modifier.shadow(
                            elevation = 6.dp,
                            shape = RoundedCornerShape(20.dp),
                            ambientColor = Color.Black.copy(alpha = 0.08f)
                        )
                    } else {
                        Modifier
                    }
                )
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(wii.cardGradientTop, wii.cardGradientBottom)
                    )
                )
                .border(1.dp, wii.tileBorder, RoundedCornerShape(20.dp))
        ) {
            // Subtle top light edge
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, wii.cardTopHighlight, Color.Transparent)
                        )
                    )
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 26.dp)
            ) {
                WiiDiscLogoMark(size = 64.dp, accentColor = wii.accentCyan)

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(4.dp))

                WiiChannelButton(
                    onClick = onPrimaryClick,
                    accented = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(primaryTestTag)
                ) {
                    Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(primaryLabel, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                WiiChannelOutlinedButton(
                    onClick = onSecondaryClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(secondaryTestTag)
                ) {
                    Icon(secondaryIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
