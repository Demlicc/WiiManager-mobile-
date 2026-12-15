package com.example.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.io.BinaryUtils
import com.example.model.AppSettings
import com.example.model.GameBackup
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.model.StorageSpaceInfo
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsTransferSection(
    settings: AppSettings,
    targetStorageSpace: StorageSpaceInfo?,
    duplicateGameIds: Map<String, List<GameBackup>>,
    backupCount: Int,
    onMountFolder: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onSetMountAsTarget: (MountedFolder) -> Unit,
    onToggleMountSourceType: (MountedFolder) -> Unit,
    onRemoveMount: (String) -> Unit,
    onUpdateSplitPreset: (SplitPreset, Int?) -> Unit,
    onUpdateConversionOptions: (Boolean, Boolean, Int, Int) -> Unit,
    onUpdateTransferDefaults: (Boolean, Boolean) -> Unit,
    onUpdateAutoConvertAndFormat: (Boolean) -> Unit,
    onExportGameList: (asCsv: Boolean) -> Unit,
    onCheckMq1Paths: () -> Unit
) {
    var customMbText by remember(settings.customSplitSizeMb) {
        mutableStateOf(settings.customSplitSizeMb.toString())
    }

    // 1. SAF Storage Mounts & Target Drive
    ToolsSectionCard(title = "Auswahl & Speicherorte (SAF)") {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onMountFolder,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Mount Folder")
            }
            OutlinedButton(
                onClick = onPickTargetDrive,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Filled.Usb, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Set Target Drive")
            }
        }

        Text(
            text = "Aktives Ziel-Laufwerk: ${settings.targetDriveName ?: "Keines gewählt"}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )

        if (targetStorageSpace != null && targetStorageSpace.totalBytes > 0L) {
            val usedFraction = (targetStorageSpace.usedBytes.toFloat() / targetStorageSpace.totalBytes.toFloat())
                .coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { usedFraction },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Frei: ${BinaryUtils.formatByteSize(targetStorageSpace.availableBytes)} / ${BinaryUtils.formatByteSize(targetStorageSpace.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (settings.mountedFolders.isEmpty()) {
            Text(
                text = "Noch keine SAF-Ordner gemountet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            HorizontalDivider()
            settings.mountedFolders.forEach { folder ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Filled.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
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
                        selected = folder.sourceType == com.example.model.StorageSourceType.USB_SD,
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

    // 2. Standard-Übertragungs- & Split-Werkzeuge
    ToolsSectionCard(title = "Standard-Übertragung & FAT32 Split") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Auto-Konvertieren / Formatieren", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (settings.autoConvertAndFormat) {
                        "AN: Erkennt alle Konsolen & Formate (komprimiert & unkomprimiert), konvertiert/entpackt/splittet (Wii→WBFS, GC→game.iso, N64→.z64, ZIP/7z/GZ) und sortiert automatisch ein."
                    } else {
                        "AUS: Dateien werden 1:1 unverändert ohne Konvertierung, Split oder Umbenennung kopiert."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.autoConvertAndFormat) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Switch(
                checked = settings.autoConvertAndFormat,
                onCheckedChange = onUpdateAutoConvertAndFormat,
                modifier = Modifier.testTag("switch_auto_convert_and_format")
            )
        }

        HorizontalDivider()

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Standard: Wii ISO / RVZ / CISO → WBFS", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Gilt bei aktiviertem Auto-Konvertieren für USB Loader GX / WiiFlow",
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
                    Text("Übernehmen")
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
                    "Leere 2/4 MiB Blöcke über WLBA überspringen",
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
                Text(
                    "System-Update-Partition beim WBFS-Erstellen auslassen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
        Text(
            text = "Empfohlen: 4–8 MiB für konstanten Durchsatz ohne USB/SAF-Einbrüche",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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

    // 3. Bibliotheks- & Batch-Werkzeuge (Path Checker, Spieleliste Export, Duplikate)
    ToolsSectionCard(title = "Bibliotheks- & Batch-Werkzeuge") {
        Text(
            text = "Erfasste Backups: $backupCount • Erkannte Duplikate (gleiche Game ID & Disc): ${duplicateGameIds.size}",
            style = MaterialTheme.typography.labelMedium,
            color = if (duplicateGameIds.isNotEmpty()) StatusWarning else MaterialTheme.colorScheme.primary
        )
        Text(
            text = "Path Checker prüft nur lesend die Ordnerstruktur für Wii (/wbfs/), GameCube (/games/) und alle aktiven Emulatoren – ohne Dateien umzubenennen oder zu verändern.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (duplicateGameIds.isNotEmpty()) {
            val dupList = duplicateGameIds.values.take(3).joinToString(" | ") { list ->
                val first = list.first()
                "${first.displayTitle} [${first.gameId}] (${list.size}x)"
            }
            Text(
                text = "Doppelt vorhanden: $dupList",
                style = MaterialTheme.typography.bodySmall,
                color = StatusWarning
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onCheckMq1Paths,
                enabled = backupCount > 0 || !settings.targetDriveUri.isNullOrBlank(),
                modifier = Modifier.testTag("check_mq1_paths_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Path Checker")
            }
            OutlinedButton(
                onClick = { onExportGameList(false) },
                enabled = backupCount > 0,
                modifier = Modifier.testTag("export_gamelist_txt_button")
            ) {
                Icon(Icons.Filled.Description, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("games_list.txt")
            }
            OutlinedButton(
                onClick = { onExportGameList(true) },
                enabled = backupCount > 0,
                modifier = Modifier.testTag("export_gamelist_csv_button")
            ) {
                Icon(Icons.Filled.Description, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("games_list.csv")
            }
        }
    }
}
