package com.example.ui.dialogs

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.io.BinaryUtils
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Mq1Naming
import com.example.model.SplitPreset
import com.example.tools.SelectionTransferToolkit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportTransferDialog(
    backups: List<GameBackup>,
    isImportFromPicker: Boolean,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onConfirmTransfer: (
        destRootUri: Uri,
        destRootName: String,
        convertWiiIsoToWbfs: Boolean,
        scrubEmpty: Boolean,
        scrubUpdate: Boolean,
        wbfsShift: Int,
        splitPreset: SplitPreset,
        customMb: Int,
        customFolderName: String?,
        customFileBaseName: String?,
        extractRetroZip: Boolean,
        autoConvertAndFormat: Boolean
    ) -> Unit
) {
    var reviewMode by remember { mutableStateOf(false) }

    var destUri by remember { mutableStateOf(settings.targetDriveUri?.let { Uri.parse(it) }) }
    var destName by remember { mutableStateOf(settings.targetDriveName ?: "Kein Ziel-Laufwerk gewählt") }
    var autoConvertAndFormat by remember(settings.autoConvertAndFormat) {
        mutableStateOf(settings.autoConvertAndFormat)
    }
    var convertToWbfs by remember { mutableStateOf(settings.defaultConvertWiiIsoToWbfs) }
    var scrubEmpty by remember { mutableStateOf(settings.scrubEmptyBlocksOnWbfs) }
    var scrubUpdate by remember { mutableStateOf(settings.scrubUpdatePartitions) }
    var wbfsShift by remember { mutableIntStateOf(settings.wbfsSectorShift) }
    var splitPreset by remember { mutableStateOf(settings.defaultSplitPreset) }
    var customMbText by remember { mutableStateOf(settings.customSplitSizeMb.toString()) }
    val singleBackup = backups.singleOrNull()
    var extractRetroZip by remember(singleBackup?.id, settings.emulatorOverrides, settings.customEmulators) {
        val initial = if (singleBackup != null && singleBackup.system.isRetroEmulator) {
            com.example.tools.EmulatorRomSupport.effectiveAutoExtractZip(
                singleBackup.system,
                settings,
                singleBackup.customEmulatorId
            )
        } else {
            settings.autoExtractRetroZipOnTransfer
        }
        mutableStateOf(initial)
    }
    val defaultFolder = remember(singleBackup) {
        singleBackup?.let { Mq1Naming.formatGameFolderName(it.displayTitle, it.gameId) } ?: ""
    }
    val defaultFileBase = remember(singleBackup) {
        singleBackup?.let {
            if (it.system == ConsoleSystem.GAMECUBE) {
                if (it.discNumber == 0) "game" else "disc${it.discNumber + 1}"
            } else {
                Mq1Naming.formatGameFileBaseName(it.gameId, it.displayTitle)
            }
        } ?: ""
    }

    var customFolderText by remember(defaultFolder) { mutableStateOf(defaultFolder) }
    var customFileBaseText by remember(defaultFileBase) { mutableStateOf(defaultFileBase) }

    val totalBytes = backups.sumOf { it.totalSizeBytes }
    val hasWiiIso = backups.any {
        it.system == ConsoleSystem.WII && (
            it.format == DiscFormat.ISO ||
                it.format == DiscFormat.CISO ||
                it.format == DiscFormat.RVZ ||
                it.format == DiscFormat.WIA
            )
    }
    val hasGameCube = backups.any { it.system == ConsoleSystem.GAMECUBE }
    val hasExtractableRetroZip = backups.any {
        it.system.isRetroEmulator && it.format == DiscFormat.ZIP_ROM
    }
    val allRetroEmulators = backups.isNotEmpty() && backups.all { it.system.isRetroEmulator }

    val triggerStandardTransfer: () -> Unit = {
        val currentTarget = destUri
        if (currentTarget != null) {
            onConfirmTransfer(
                currentTarget,
                destName,
                settings.defaultConvertWiiIsoToWbfs,
                settings.scrubEmptyBlocksOnWbfs,
                settings.scrubUpdatePartitions,
                settings.wbfsSectorShift,
                settings.defaultSplitPreset,
                settings.customSplitSizeMb,
                null,
                null,
                settings.autoExtractRetroZipOnTransfer,
                autoConvertAndFormat
            )
        } else {
            onPickTargetDest { pickedUri, pickedName ->
                onConfirmTransfer(
                    pickedUri,
                    pickedName,
                    settings.defaultConvertWiiIsoToWbfs,
                    settings.scrubEmptyBlocksOnWbfs,
                    settings.scrubUpdatePartitions,
                    settings.wbfsSectorShift,
                    settings.defaultSplitPreset,
                    settings.customSplitSizeMb,
                    null,
                    null,
                    settings.autoExtractRetroZipOnTransfer,
                    autoConvertAndFormat
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    reviewMode && isImportFromPicker -> "Import prüfen & anpassen"
                    reviewMode -> "Übertragung prüfen & anpassen"
                    isImportFromPicker -> "${backups.size} Spiel(e) importieren"
                    else -> "${backups.size} Spiel(e) übertragen"
                }
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                backups.take(4).forEach { b ->
                    Text(
                        text = "• ${b.displayTitle} [${b.gameId}] (${b.systemDisplayLabel} • ${b.format.name}, ${BinaryUtils.formatByteSize(b.totalSizeBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (backups.size > 4) {
                    Text(
                        text = "+ ${backups.size - 4} weitere (${BinaryUtils.formatByteSize(totalBytes)} gesamt)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Clear Auto-Convert / Format switch always visible on Import & Transfer
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (autoConvertAndFormat) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Konvertieren / Formatieren",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (autoConvertAndFormat) {
                                    "AN: Automatisch erkennen, konvertieren/entpacken/splitten & in Zielordner sortieren"
                                } else {
                                    "AUS: Dateien werden 1:1 unverändert kopiert"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoConvertAndFormat,
                            onCheckedChange = { autoConvertAndFormat = it },
                            modifier = Modifier.testTag("import_auto_convert_switch")
                        )
                    }
                }

                if (!reviewMode) {
                    // MODE SELECTION: Standard-Übertragung vs. Vorher selbst prüfen / anpassen
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Filled.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    "1. Standard-Übertragung verwenden",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = SelectionTransferToolkit.summarizeStandardDefaults(
                                    settings.copy(autoConvertAndFormat = autoConvertAndFormat)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            singleBackup?.let { b ->
                                val stdPreview = SelectionTransferToolkit.buildMq1TargetPathPreview(
                                    backup = b,
                                    targetDriveName = destName,
                                    convertWiiIsoToWbfs = settings.defaultConvertWiiIsoToWbfs,
                                    settings = settings,
                                    autoConvertAndFormat = autoConvertAndFormat
                                )
                                Text(
                                    text = "Pfad: $stdPreview",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Button(
                                onClick = triggerStandardTransfer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("import_standard_start_button")
                            ) {
                                Text(
                                    if (destUri != null) {
                                        if (autoConvertAndFormat) "Direkt mit Standard starten" else "Direkt 1:1 kopieren"
                                    } else {
                                        "Ziel wählen & starten"
                                    }
                                )
                            }
                        }
                    }

                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Text(
                                    "2. Vorher selbst prüfen / anpassen",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = "Zielordner, Format/Splitting, Scrubbing-Optionen und den Ziel-Ordnernamen/Dateinamen vor dem Start einsehen und bearbeiten.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = { reviewMode = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("import_review_mode_button")
                            ) {
                                Text("Prüfen & anpassen…")
                            }
                        }
                    }
                } else {
                    // REVIEW & CUSTOMIZE VIEW
                    OutlinedButton(
                        onClick = {
                            onPickTargetDest { uri, name ->
                                destUri = uri
                                destName = name
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_pick_target_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Zielordner: $destName")
                    }

                    if (!autoConvertAndFormat) {
                        Text(
                            text = "1:1 Kopiermodus aktiv – alle Dateien werden unverändert direkt in „$destName“ kopiert (ohne Umwandlung, Entpacken oder Split).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (singleBackup != null && !singleBackup.system.isRetroEmulator) {
                        HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Ordner- & Dateiname (mq1)", style = MaterialTheme.typography.titleSmall)
                            TextButton(
                                onClick = {
                                    customFolderText = defaultFolder
                                    customFileBaseText = defaultFileBase
                                }
                            ) {
                                Text("mq1 Reset")
                            }
                        }
                        OutlinedTextField(
                            value = customFolderText,
                            onValueChange = { customFolderText = it },
                            label = { Text("Spiel-Ordnername") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_custom_folder_input")
                        )
                        OutlinedTextField(
                            value = customFileBaseText,
                            onValueChange = { customFileBaseText = it },
                            label = { Text("Dateiname (ohne Endung)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_custom_file_input")
                        )
                        val customPreview = SelectionTransferToolkit.buildMq1TargetPathPreview(
                            backup = singleBackup,
                            targetDriveName = destName,
                            convertWiiIsoToWbfs = convertToWbfs,
                            customFolderName = customFolderText,
                            customFileBaseName = customFileBaseText,
                            settings = settings,
                            extractRetroZip = extractRetroZip,
                            autoConvertAndFormat = autoConvertAndFormat
                        )
                        Text(
                            text = "Zielpfad: $customPreview",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (singleBackup != null) {
                        val retroPreview = SelectionTransferToolkit.buildMq1TargetPathPreview(
                            backup = singleBackup,
                            targetDriveName = destName,
                            convertWiiIsoToWbfs = convertToWbfs,
                            settings = settings,
                            extractRetroZip = extractRetroZip,
                            autoConvertAndFormat = autoConvertAndFormat
                        )
                        Text(
                            text = "Emulator-Zielpfad: $retroPreview",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = "Zielstruktur: automatisch nach System (Wii /wbfs/, GC /games/, Emulatoren)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (autoConvertAndFormat && hasGameCube) {
                        Text(
                            text = "GameCube (RVZ/WIA/GCM/CISO/ISO) wird automatisch als unkomprimierte game.iso (Disc 2: disc2.iso) für Nintendont bereitgestellt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (autoConvertAndFormat && hasExtractableRetroZip) {
                        HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Retro-ROM Archiv (ZIP/7z/GZ) automatisch entpacken", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Entpackt Konsolen-ROMs direkt in den Emulator-Ordner (Arcade-ZIPs bleiben gepackt)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = extractRetroZip,
                                onCheckedChange = { extractRetroZip = it }
                            )
                        }
                    }

                    if (autoConvertAndFormat && !allRetroEmulators) {
                        HorizontalDivider()
                        Text("Format & Scrubbing", style = MaterialTheme.typography.titleSmall)

                        if (hasWiiIso) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Wii ISO/RVZ/CISO → WBFS konvertieren", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "Empfohlen für USB Loader GX / WiiFlow",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = convertToWbfs,
                                    onCheckedChange = { convertToWbfs = it }
                                )
                            }
                        }

                        if (convertToWbfs && hasWiiIso) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Leere Sektoren scrubben", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = scrubEmpty, onCheckedChange = { scrubEmpty = it })
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Update-Partition entfernen", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = scrubUpdate, onCheckedChange = { scrubUpdate = it })
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(21 to "2 MiB", 22 to "4 MiB", 23 to "8 MiB").forEach { (shift, lbl) ->
                                    FilterChip(
                                        selected = wbfsShift == shift,
                                        onClick = { wbfsShift = shift },
                                        label = { Text(lbl) }
                                    )
                                }
                            }
                        }

                        Text("FAT32 / Split-Grenze", style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(SplitPreset.FAT32_4GB, SplitPreset.TWO_GB, SplitPreset.NONE, SplitPreset.CUSTOM).forEach { preset ->
                                FilterChip(
                                    selected = splitPreset == preset,
                                    onClick = { splitPreset = preset },
                                    label = { Text(preset.label.substringBefore(" (")) }
                                )
                            }
                        }
                        if (splitPreset == SplitPreset.CUSTOM) {
                            OutlinedTextField(
                                value = customMbText,
                                onValueChange = { customMbText = it.filter(Char::isDigit) },
                                label = { Text("Split-Größe (MiB)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (reviewMode) {
                Button(
                    onClick = {
                        val uri = destUri ?: return@Button
                        val mb = customMbText.toIntOrNull() ?: 2048
                        onConfirmTransfer(
                            uri,
                            destName,
                            convertToWbfs,
                            scrubEmpty,
                            scrubUpdate,
                            wbfsShift,
                            splitPreset,
                            mb,
                            customFolderText.takeIf { it.isNotBlank() && !allRetroEmulators && autoConvertAndFormat },
                            customFileBaseText.takeIf { it.isNotBlank() && !allRetroEmulators && autoConvertAndFormat },
                            extractRetroZip,
                            autoConvertAndFormat
                        )
                    },
                    enabled = destUri != null,
                    modifier = Modifier.testTag("confirm_import_transfer_button")
                ) {
                    Text(if (isImportFromPicker) "Import starten" else "Übertragung starten")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (reviewMode) {
                    TextButton(onClick = { reviewMode = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_back))
                    }
                }
                TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_cancel)) }
            }
        }
    )
}
