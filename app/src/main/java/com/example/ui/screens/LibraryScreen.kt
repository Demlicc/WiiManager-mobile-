package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.BinaryUtils
import com.example.model.GameBackup
import com.example.model.LibrarySortOrder
import com.example.model.StorageSourceType
import com.example.ui.components.GameBackupCard
import com.example.ui.theme.BackdropDeepNavy
import com.example.viewmodel.LibraryUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onMountFolder: () -> Unit,
    onImportGames: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onRescan: () -> Unit,
    onSourceTabChange: (StorageSourceType) -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (String) -> Unit,
    onSortChange: (LibrarySortOrder) -> Unit,
    onCardClick: (GameBackup) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onTransferSelected: () -> Unit,
    onVerifySelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectionMode = state.selectedIds.isNotEmpty()
    if (selectionMode) {
        BackHandler { onClearSelection() }
    }

    var showSortMenu by remember { mutableStateOf(false) }
    val isEmptyStart = state.settings.mountedFolders.isEmpty()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BackdropDeepNavy)
    ) {
        // Uncropped centered artwork with seamless edge fade into BackdropDeepNavy
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
        ) {
            Image(
                painter = painterResource(id = R.drawable.bg_start_onboarding),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth()
            )
            // Soft top & bottom fade so image edges melt invisibly into the dark backdrop
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to BackdropDeepNavy,
                            0.22f to Color.Transparent,
                            0.78f to Color.Transparent,
                            1.0f to BackdropDeepNavy
                        )
                    )
            )
            // Subtle side fade to remove any hard left/right border seam
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to BackdropDeepNavy,
                            0.07f to Color.Transparent,
                            0.93f to Color.Transparent,
                            1.0f to BackdropDeepNavy
                        )
                    )
            )
        }

        // Readability scrim over the full screen
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (isEmptyStart) {
                            listOf(
                                BackdropDeepNavy.copy(alpha = 0.45f),
                                BackdropDeepNavy.copy(alpha = 0.28f),
                                BackdropDeepNavy.copy(alpha = 0.62f)
                            )
                        } else {
                            listOf(
                                BackdropDeepNavy.copy(alpha = 0.78f),
                                BackdropDeepNavy.copy(alpha = 0.85f),
                                BackdropDeepNavy.copy(alpha = 0.93f)
                            )
                        }
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

        // Top Action Bar: Mount | Import | Target Drive (top-right next to Import) | Rescan
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilledTonalButton(
                onClick = onMountFolder,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("mount_folder_button")
            ) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text("Mount")
            }

            FilledTonalButton(
                onClick = onImportGames,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("import_games_button")
            ) {
                Icon(Icons.Filled.FileOpen, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.action_import_games))
            }

            OutlinedButton(
                onClick = onPickTargetDrive,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("set_target_drive_button")
            ) {
                Icon(Icons.Filled.Usb, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = state.settings.targetDriveName ?: stringResource(R.string.action_set_target),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onRescan,
                enabled = !state.isScanning && state.settings.mountedFolders.isNotEmpty(),
                modifier = Modifier.testTag("rescan_library_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.action_rescan)
                )
            }
        }

        // Strict Source Separation Tabs: Interner Speicher vs. USB / SD-Karte
        val selectedIndex = if (state.selectedSourceTab == StorageSourceType.INTERNAL) 0 else 1
        PrimaryTabRow(
            selectedTabIndex = selectedIndex,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        ) {
            Tab(
                selected = selectedIndex == 0,
                onClick = { onSourceTabChange(StorageSourceType.INTERNAL) },
                modifier = Modifier.testTag("source_tab_internal"),
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PhoneAndroid,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Interner Speicher (${state.internalBackupCount})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
            Tab(
                selected = selectedIndex == 1,
                onClick = { onSourceTabChange(StorageSourceType.USB_SD) },
                modifier = Modifier.testTag("source_tab_usb_sd"),
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "USB / SD-Karte (${state.externalBackupCount})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
        }

        // Clear Quelle -> Ziel status strip
        val activeSourceMounts = state.settings.mountedFolders.filter { it.sourceType == state.selectedSourceTab }
        val mountSummary = if (activeSourceMounts.isEmpty()) {
            "Kein Ordner verknüpft"
        } else {
            activeSourceMounts.joinToString(", ") { it.displayName }
        }
        val targetFree = state.targetStorageSpace?.let {
            " (${BinaryUtils.formatByteSize(it.availableBytes)} frei)"
        } ?: ""
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Quelle (${state.selectedSourceTab.shortBadge}): $mountSummary",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Ziel: ${state.settings.targetDriveName ?: "—"} $targetFree".trim(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AnimatedVisibility(visible = state.isScanning) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = state.scanStatusText.ifBlank { "Scanning SAF storage…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AnimatedVisibility(visible = selectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onClearSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                        Text(
                            text = "${state.selectedIds.size} selected",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onSelectAll) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(
                            onClick = onTransferSelected,
                            modifier = Modifier.testTag("batch_transfer_button")
                        ) {
                            Icon(Icons.Filled.DriveFileMove, contentDescription = "Transfer selected")
                        }
                        IconButton(
                            onClick = onVerifySelected,
                            modifier = Modifier.testTag("batch_verify_button")
                        ) {
                            Icon(Icons.Filled.VerifiedUser, contentDescription = "Verify selected")
                        }
                        IconButton(
                            onClick = onDeleteSelected,
                            modifier = Modifier.testTag("batch_delete_button")
                        ) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = "Delete selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        if (state.settings.mountedFolders.isEmpty()) {
            EmptyVaultState(
                onMountFolder = onMountFolder,
                onImportGames = onImportGames,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {

        // Search & Sort Row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_search_input")
            )

            Box {
                AssistChip(
                    onClick = { showSortMenu = true },
                    label = { Text(state.sortOrder.label.substringBefore(" ")) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort") },
                    modifier = Modifier.testTag("library_sort_button")
                )
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    LibrarySortOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            text = { Text(order.label) },
                            onClick = {
                                onSortChange(order)
                                showSortMenu = false
                            }
                        )
                    }
                }
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(state.availableFilters, key = { it.key }) { filter ->
                FilterChip(
                    selected = state.activeFilterKey == filter.key,
                    onClick = { onFilterChange(filter.key) },
                    label = { Text(filter.label) },
                    modifier = Modifier.testTag("library_filter_${filter.key.lowercase()}")
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
        ) {
            val totalSize = state.visibleBackups.sumOf { it.totalSizeBytes }
            val dupNote = if (state.duplicateGameIds.isNotEmpty()) {
                " • ${state.duplicateGameIds.size} Dup."
            } else {
                ""
            }
            Text(
                text = "${state.visibleBackups.size} in ${state.selectedSourceTab.shortBadge} • ${BinaryUtils.formatByteSize(totalSize)}$dupNote",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${activeSourceMounts.size} Ordner",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (state.visibleBackups.isEmpty() && !state.isScanning) {
            val otherSource = if (state.selectedSourceTab == StorageSourceType.INTERNAL) {
                StorageSourceType.USB_SD
            } else {
                StorageSourceType.INTERNAL
            }
            val otherCount = if (otherSource == StorageSourceType.INTERNAL) {
                state.internalBackupCount
            } else {
                state.externalBackupCount
            }
            val currentSourceCount = if (state.selectedSourceTab == StorageSourceType.INTERNAL) {
                state.internalBackupCount
            } else {
                state.externalBackupCount
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = when {
                            currentSourceCount == 0 && activeSourceMounts.isEmpty() ->
                                "Für „${state.selectedSourceTab.label}“ ist noch kein Ordner gemountet. Beide Quellen werden strikt getrennt angezeigt."
                            currentSourceCount == 0 ->
                                "Keine Wii/GameCube-Backups auf „${state.selectedSourceTab.label}“ gefunden."
                            else ->
                                "Keine Backups in „${state.selectedSourceTab.label}“ passen zur aktuellen Suche/Filterung."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (otherCount > 0) {
                        FilledTonalButton(onClick = { onSourceTabChange(otherSource) }) {
                            Text("Zu ${otherSource.label} wechseln ($otherCount)")
                        }
                    }
                    if (activeSourceMounts.isEmpty()) {
                        TextButton(onClick = onMountFolder) {
                            Text("Ordner für ${state.selectedSourceTab.label} mounten")
                        }
                    }
                }
            }
        } else {
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val useTwoColumns = maxWidth >= 680.dp
                if (useTwoColumns) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.visibleBackups, key = { it.id }) { backup ->
                            GameBackupCard(
                                backup = backup,
                                coverFilePath = state.coverPaths[backup.gameId],
                                isSelected = backup.id in state.selectedIds,
                                selectionMode = selectionMode,
                                onClick = { onCardClick(backup) },
                                onLongClick = { onToggleSelect(backup.id) }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.visibleBackups, key = { it.id }) { backup ->
                            GameBackupCard(
                                backup = backup,
                                coverFilePath = state.coverPaths[backup.gameId],
                                isSelected = backup.id in state.selectedIds,
                                selectionMode = selectionMode,
                                onClick = { onCardClick(backup) },
                                onLongClick = { onToggleSelect(backup.id) }
                            )
                        }
                    }
                }
            }
        }
        }
        }
    }
}

@Composable
private fun EmptyVaultState(
    onMountFolder: () -> Unit,
    onImportGames: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(22.dp)
            ) {
                Text(
                    text = stringResource(R.string.empty_library_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.empty_library_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onMountFolder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("empty_mount_button")
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Mount SD / USB / Backup Folder")
                }
                OutlinedButton(
                    onClick = onImportGames,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("empty_import_button")
                ) {
                    Icon(Icons.Filled.FileOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Import Games from Internal Storage")
                }
            }
        }
    }
}
