package com.example.ui.screens.tools

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.BinaryUtils
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.GameBackup
import com.example.model.GameCheatSet
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSourceType
import com.example.model.StorageSpaceInfo
import com.example.model.WadFileInfo
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.WiiloadTestState

@Composable
fun WiiloadToolDialog(
    wiiIpAddress: String,
    wiiPort: Int,
    testState: WiiloadTestState,
    onOpenConfigDialog: () -> Unit,
    onTestConnection: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.wiiload_section_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                ToolsWiiloadSection(
                    wiiIpAddress = wiiIpAddress,
                    wiiPort = wiiPort,
                    testState = testState,
                    onOpenConfigDialog = {
                        onDismiss()
                        onOpenConfigDialog()
                    },
                    onTestConnection = onTestConnection
                )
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
fun StorageMountsDialog(
    settings: AppSettings,
    targetStorageSpace: StorageSpaceInfo?,
    onMountFolder: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onSetMountAsTarget: (MountedFolder) -> Unit,
    onToggleMountSourceType: (MountedFolder) -> Unit,
    onRemoveMount: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.tools_row_storage_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onMountFolder,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Mount", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onPickTargetDrive,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Usb, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Ziel", maxLines = 1)
                    }
                }

                Text(
                    text = "${settings.targetDriveName ?: "—"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = wii.accentCyan
                )

                if (targetStorageSpace != null && targetStorageSpace.totalBytes > 0L) {
                    val usedFraction = (targetStorageSpace.usedBytes.toFloat() / targetStorageSpace.totalBytes.toFloat())
                        .coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { usedFraction },
                            color = wii.accentCyan,
                            trackColor = wii.tileBorder,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "${BinaryUtils.formatByteSize(targetStorageSpace.availableBytes)} / ${BinaryUtils.formatByteSize(targetStorageSpace.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (settings.mountedFolders.isNotEmpty()) {
                    HorizontalDivider()
                    settings.mountedFolders.forEach { folder ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = wii.accentCyan
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = folder.uriString,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilterChip(
                                selected = folder.sourceType == StorageSourceType.USB_SD,
                                onClick = { onToggleMountSourceType(folder) },
                                label = { Text(folder.sourceType.shortBadge) }
                            )
                            if (settings.targetDriveUri != folder.uriString) {
                                TextButton(onClick = { onSetMountAsTarget(folder) }) {
                                    Text("Ziel")
                                }
                            }
                            IconButton(onClick = { onRemoveMount(folder.uriString) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Unmount ${folder.displayName}")
                            }
                        }
                    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitOptionsDialog(
    settings: AppSettings,
    onUpdateSplitPreset: (SplitPreset, Int?) -> Unit,
    onUpdateConversionOptions: (Boolean, Boolean, Int, Int) -> Unit,
    onUpdateTransferDefaults: (Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var customMbText by remember(settings.customSplitSizeMb) {
        mutableStateOf(settings.customSplitSizeMb.toString())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.tools_row_split_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wii ISO / RVZ / CISO → WBFS", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "USB Loader GX / WiiFlow",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.defaultConvertWiiIsoToWbfs,
                        enabled = settings.autoConvertAndFormat,
                        onCheckedChange = {
                            onUpdateTransferDefaults(it, settings.defaultVerifyAfterTransfer)
                        }
                    )
                }

                HorizontalDivider()
                Text("FAT32 & Custom Split Boundary", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SplitPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.defaultSplitPreset == preset,
                            onClick = { onUpdateSplitPreset(preset, null) },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Text(
                    text = settings.defaultSplitPreset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (settings.defaultSplitPreset == SplitPreset.CUSTOM) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customMbText,
                            onValueChange = { customMbText = it.filter(Char::isDigit) },
                            label = { Text("Custom Split (MiB)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val mb = customMbText.toIntOrNull() ?: 2048
                                onUpdateSplitPreset(SplitPreset.CUSTOM, mb)
                            }
                        ) {
                            Text(stringResource(R.string.action_save))
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scrub Empty WBFS Sectors", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "WLBA",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.scrubEmptyBlocksOnWbfs,
                        onCheckedChange = {
                            onUpdateConversionOptions(
                                it,
                                settings.scrubUpdatePartitions,
                                settings.wbfsSectorShift,
                                settings.ioBufferSizeKb
                            )
                        },
                        modifier = Modifier.testTag("switch_scrub_empty")
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Remove Wii Update Partition", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = settings.scrubUpdatePartitions,
                        onCheckedChange = {
                            onUpdateConversionOptions(
                                settings.scrubEmptyBlocksOnWbfs,
                                it,
                                settings.wbfsSectorShift,
                                settings.ioBufferSizeKb
                            )
                        },
                        modifier = Modifier.testTag("switch_scrub_update")
                    )
                }

                Text("WBFS Sector Size", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(21 to "2 MiB (SL)", 22 to "4 MiB (DL/Std)", 23 to "8 MiB").forEach { (shift, label) ->
                        FilterChip(
                            selected = settings.wbfsSectorShift == shift,
                            onClick = {
                                onUpdateConversionOptions(
                                    settings.scrubEmptyBlocksOnWbfs,
                                    settings.scrubUpdatePartitions,
                                    shift,
                                    settings.ioBufferSizeKb
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Text("Stream-I/O-Puffer (USB/SD)", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        1024 to "1 MiB",
                        2048 to "2 MiB",
                        4096 to "4 MiB",
                        8192 to "8 MiB"
                    ).forEach { (kb, label) ->
                        FilterChip(
                            selected = settings.ioBufferSizeKb == kb,
                            onClick = {
                                onUpdateConversionOptions(
                                    settings.scrubEmptyBlocksOnWbfs,
                                    settings.scrubUpdatePartitions,
                                    settings.wbfsSectorShift,
                                    kb
                                )
                            },
                            label = { Text(label) }
                        )
                    }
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
fun EmulatorsManagerDialog(
    settings: AppSettings,
    onToggleSystemEnabled: (ConsoleSystem, Boolean) -> Unit,
    onUpdateEnabledSystems: (Set<String>) -> Unit,
    onSelectOnlyWii: () -> Unit,
    onUpdateEmulatorOverride: (ConsoleSystem, String, Boolean) -> Unit,
    onUpsertCustomEmulator: (CustomEmulatorConfig) -> Unit,
    onToggleCustomEmulatorEnabled: (String, Boolean) -> Unit,
    onDeleteCustomEmulator: (String) -> Unit,
    onUpdateHomebrewFeatureEnabled: (Boolean) -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.tools_row_emulators_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ToolsSystemsEmulatorsSection(
                    settings = settings,
                    onToggleSystemEnabled = onToggleSystemEnabled,
                    onUpdateEnabledSystems = onUpdateEnabledSystems,
                    onSelectOnlyWii = onSelectOnlyWii,
                    onUpdateEmulatorOverride = onUpdateEmulatorOverride,
                    onUpsertCustomEmulator = onUpsertCustomEmulator,
                    onToggleCustomEmulatorEnabled = onToggleCustomEmulatorEnabled,
                    onDeleteCustomEmulator = onDeleteCustomEmulator,
                    onUpdateHomebrewFeatureEnabled = onUpdateHomebrewFeatureEnabled
                )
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
fun WadManagerDialog(
    scannedWads: List<WadFileInfo>,
    activeWad: WadFileInfo?,
    settings: AppSettings,
    onPickWadFile: () -> Unit,
    onPickWadPartsForMerge: () -> Unit,
    onSelectWad: (WadFileInfo) -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onSplitWadChunks: (WadFileInfo, Uri, String, Int) -> Unit,
    onUnpackWad: (WadFileInfo, Uri, String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.tools_row_wad_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ToolsWadSection(
                    scannedWads = scannedWads,
                    activeWad = activeWad,
                    settings = settings,
                    onPickWadFile = onPickWadFile,
                    onPickWadPartsForMerge = onPickWadPartsForMerge,
                    onSelectWad = onSelectWad,
                    onPickTargetDest = onPickTargetDest,
                    onSplitWadChunks = onSplitWadChunks,
                    onUnpackWad = onUnpackWad
                )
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
fun CheatManagerPickerDialog(
    backups: List<GameBackup>,
    savedCheatSets: List<GameCheatSet>,
    onOpenCheatManager: (String, String) -> Unit,
    onToggleCheatMaster: (gameId: String, title: String, enabled: Boolean) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.tools_row_cheats_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ToolsCheatsSection(
                    backups = backups,
                    savedCheatSets = savedCheatSets,
                    onOpenCheatManager = { gameId, title ->
                        onDismiss()
                        onOpenCheatManager(gameId, title)
                    },
                    onToggleMasterEnabled = onToggleCheatMaster
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}
