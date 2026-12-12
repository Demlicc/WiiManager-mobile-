package com.example.ui.dialogs

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BuildCircle
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.io.BinaryUtils
import com.example.io.NativeDiscCodec
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Qm1Naming
import com.example.model.SplitPreset
import com.example.ui.theme.StatusWarning
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BackupDetailBottomSheet(
    backup: GameBackup,
    coverFilePath: String?,
    discArtFilePath: String?,
    onDismiss: () -> Unit,
    onRefreshArtwork: () -> Unit,
    onOpenMuzei: () -> Unit,
    onTransferToTarget: () -> Unit,
    onOpenConvert: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenMerge: () -> Unit,
    onVerifyHeader: () -> Unit,
    onVerifyFullHash: () -> Unit,
    onNormalizeRename: () -> Unit,
    onRequestDelete: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            // Cover & Disc Artwork Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = 86.dp, height = 116.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    if (!coverFilePath.isNullOrBlank()) {
                        AsyncImage(
                            model = File(coverFilePath),
                            contentDescription = "${backup.displayTitle} cover",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(width = 82.dp, height = 112.dp)
                        )
                    } else {
                        Icon(
                            Icons.Filled.Image,
                            contentDescription = "No cover cached",
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                if (!discArtFilePath.isNullOrBlank()) {
                    AsyncImage(
                        model = File(discArtFilePath),
                        contentDescription = "${backup.displayTitle} disc art",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(36.dp))
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = backup.displayTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${backup.gameId} • ${backup.system.label} • ${backup.region.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onRefreshArtwork) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh cover art")
                        }
                        TextButton(onClick = onOpenMuzei) {
                            Icon(Icons.Filled.Wallpaper, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Muzei")
                        }
                    }
                }
            }

            HorizontalDivider()

            DetailMetricRow("Format", backup.format.displayName + (backup.compressionLabel?.let { " ($it)" } ?: ""))
            DetailMetricRow("Container Size", BinaryUtils.formatByteSize(backup.totalSizeBytes))
            DetailMetricRow("Virtual Disc Size", BinaryUtils.formatByteSize(backup.virtualDiscSizeBytes))
            DetailMetricRow("Disc / Rev", "${backup.discLabel} • Rev ${backup.discVersion} • Maker ${backup.makerCode.ifBlank { "—" }}")
            DetailMetricRow("Location", backup.relativeFolderLabel)
            if (backup.wbfsTotalBlocks > 0) {
                DetailMetricRow(
                    "Block Map",
                    "${backup.wbfsAllocatedBlocks} / ${backup.wbfsTotalBlocks} sectors (${BinaryUtils.formatByteSize(backup.wbfsSectorSizeBytes.toLong())})"
                )
            }
            if (backup.partitionCount > 0) {
                DetailMetricRow("Wii Partitions", "${backup.partitionCount} partition(s)")
            }
            backup.lastCrc32Hex?.let { DetailMetricRow("CRC32", it) }
            backup.lastSha1Hex?.let { DetailMetricRow("SHA-1", it) }

            if (backup.issues.isNotEmpty()) {
                Text(
                    text = "Diagnostics: ${backup.issues.joinToString(" | ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusWarning
                )
            }

            if (backup.parts.isNotEmpty()) {
                Text(
                    text = "Files in Set (${backup.parts.size})",
                    style = MaterialTheme.typography.titleSmall
                )
                backup.parts.forEach { part ->
                    Text(
                        text = "#${part.partIndex}  ${part.fileName}  (${BinaryUtils.formatByteSize(part.sizeBytes)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onTransferToTarget,
                    modifier = Modifier.testTag("detail_transfer_button")
                ) {
                    Icon(Icons.Filled.DriveFileMove, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Transfer to USB/SD")
                }
                Button(
                    onClick = onOpenConvert,
                    modifier = Modifier.testTag("detail_convert_button")
                ) {
                    Icon(Icons.Filled.BuildCircle, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Create")
                }
                OutlinedButton(
                    onClick = onOpenSplit,
                    modifier = Modifier.testTag("detail_split_button")
                ) {
                    Icon(Icons.Filled.ContentCut, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Split")
                }
                if (backup.isSplit) {
                    OutlinedButton(
                        onClick = onOpenMerge,
                        modifier = Modifier.testTag("detail_merge_button")
                    ) {
                        Icon(Icons.Filled.CallMerge, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Merge")
                    }
                }
                OutlinedButton(
                    onClick = onVerifyFullHash,
                    modifier = Modifier.testTag("detail_verify_hash_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Verify CRC32/SHA1")
                }
                OutlinedButton(onClick = onVerifyHeader) {
                    Text("Quick Header Check")
                }
                OutlinedButton(onClick = onNormalizeRename) {
                    Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Normalize QM1")
                }
                OutlinedButton(
                    onClick = onRequestDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun DetailMetricRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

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
        customMb: Int
    ) -> Unit
) {
    var destUri by remember { mutableStateOf(settings.targetDriveUri?.let { Uri.parse(it) }) }
    var destName by remember { mutableStateOf(settings.targetDriveName ?: "No USB / SD Drive selected") }
    var convertToWbfs by remember { mutableStateOf(true) }
    var scrubEmpty by remember { mutableStateOf(settings.scrubEmptyBlocksOnWbfs) }
    var scrubUpdate by remember { mutableStateOf(settings.scrubUpdatePartitions) }
    var wbfsShift by remember { mutableIntStateOf(settings.wbfsSectorShift) }
    var splitPreset by remember { mutableStateOf(settings.defaultSplitPreset) }
    var customMbText by remember { mutableStateOf(settings.customSplitSizeMb.toString()) }

    val totalBytes = backups.sumOf { it.totalSizeBytes }
    val hasWiiIso = backups.any { it.system == ConsoleSystem.WII && it.format == DiscFormat.ISO }
    val first = backups.firstOrNull()
    val previewPath = if (first != null) {
        val folder = Qm1Naming.formatGameFolderName(first.displayTitle, first.gameId)
        val fileBase = Qm1Naming.formatGameFileBaseName(first.gameId, first.displayTitle)
        if (first.system == ConsoleSystem.GAMECUBE) {
            "$destName/games/$folder/game.${first.format.extension}"
        } else {
            val outExt = if (convertToWbfs && first.format == DiscFormat.ISO) "wbfs" else first.format.extension
            "$destName/wbfs/$folder/$fileBase.$outExt"
        }
    } else ""

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isImportFromPicker) {
                    "Import ${backups.size} Game(s) to Drive"
                } else {
                    "Transfer ${backups.size} Game(s) to Drive"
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
                        text = "• ${b.displayTitle} [${b.gameId}] (${b.format.name}, ${BinaryUtils.formatByteSize(b.totalSizeBytes)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (backups.size > 4) {
                    Text(
                        text = "+ ${backups.size - 4} more (${BinaryUtils.formatByteSize(totalBytes)} total)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (previewPath.isNotBlank()) {
                    Text(
                        text = "QM1 Target: $previewPath",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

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
                    Text("Target USB / SD / Folder: $destName")
                }

                HorizontalDivider()
                Text("Scrubbing & Format Options", style = MaterialTheme.typography.titleSmall)

                if (hasWiiIso) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Convert Wii ISO → WBFS", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Recommended for USB Loader GX / WiiFlow",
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
                        Text("Scrub Empty Sectors", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = scrubEmpty, onCheckedChange = { scrubEmpty = it })
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Remove Update Partition", style = MaterialTheme.typography.bodySmall)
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

                Text("FAT32 / Split Limit", style = MaterialTheme.typography.titleSmall)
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
                        label = { Text("Split Size (MiB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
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
                        mb
                    )
                },
                enabled = destUri != null,
                modifier = Modifier.testTag("confirm_import_transfer_button")
            ) {
                Text(if (isImportFromPicker) "Start Import" else "Start Transfer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertBackupDialog(
    backup: GameBackup,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onPickCustomDest: ((Uri, String) -> Unit) -> Unit,
    onConfirmConvert: (
        targetFormat: DiscFormat,
        destUri: Uri,
        destName: String,
        splitPreset: SplitPreset,
        customMb: Int,
        scrubEmpty: Boolean,
        scrubUpdate: Boolean,
        wbfsSectorShift: Int
    ) -> Unit
) {
    val availableTargets = remember(backup.format, backup.system) {
        buildList {
            when (backup.format) {
                DiscFormat.ISO -> {
                    if (backup.system != ConsoleSystem.GAMECUBE) add(DiscFormat.WBFS)
                    add(DiscFormat.CISO)
                    add(DiscFormat.RVZ)
                }
                DiscFormat.WBFS -> {
                    add(DiscFormat.ISO)
                }
                DiscFormat.CISO -> {
                    add(DiscFormat.ISO)
                    if (backup.system != ConsoleSystem.GAMECUBE) add(DiscFormat.WBFS)
                }
                DiscFormat.RVZ, DiscFormat.WIA, DiscFormat.GCZ, DiscFormat.NKIT -> {
                    add(DiscFormat.ISO)
                }
                DiscFormat.UNKNOWN -> add(DiscFormat.ISO)
            }
        }
    }

    var selectedFormat by remember { mutableStateOf(availableTargets.first()) }
    var splitPreset by remember { mutableStateOf(settings.defaultSplitPreset) }
    var customMbText by remember { mutableStateOf(settings.customSplitSizeMb.toString()) }
    var scrubEmpty by remember { mutableStateOf(settings.scrubEmptyBlocksOnWbfs) }
    var scrubUpdate by remember { mutableStateOf(settings.scrubUpdatePartitions) }
    var wbfsShift by remember { mutableIntStateOf(settings.wbfsSectorShift) }

    var destUri by remember { mutableStateOf(Uri.parse(settings.targetDriveUri ?: backup.rootMountUriString)) }
    var destName by remember {
        mutableStateOf(settings.targetDriveName ?: "Same Mounted Root")
    }

    val needsNative = (!backup.format.supportsPureKotlinConversion || !selectedFormat.supportsPureKotlinConversion) &&
        !NativeDiscCodec.isAvailable

    val folderPreview = Qm1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
    val filePreview = "${Qm1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)}.${selectedFormat.extension}"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create: ${backup.displayTitle}") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Auto QM1 Output: $destName/$folderPreview/$filePreview",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )

                Text("Target Format", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableTargets.forEach { fmt ->
                        FilterChip(
                            selected = selectedFormat == fmt,
                            onClick = { selectedFormat = fmt },
                            label = { Text(fmt.name) }
                        )
                    }
                }

                if (selectedFormat == DiscFormat.WBFS || selectedFormat == DiscFormat.CISO) {
                    HorizontalDivider()
                    Text("Scrubbing Quick-Options", style = MaterialTheme.typography.titleSmall)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Scrub Empty Sectors", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Omit all-zero blocks for smaller backups",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = scrubEmpty,
                            onCheckedChange = { scrubEmpty = it },
                            modifier = Modifier.testTag("create_scrub_empty_switch")
                        )
                    }

                    if (selectedFormat == DiscFormat.WBFS && backup.system == ConsoleSystem.WII) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Remove Update Partition", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Skip Wii system update partition blocks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = scrubUpdate,
                                onCheckedChange = { scrubUpdate = it },
                                modifier = Modifier.testTag("create_scrub_update_switch")
                            )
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
                }

                if (needsNative) {
                    Text(
                        text = NativeDiscCodec.describeMissingNativeRequirement(
                            if (!backup.format.supportsPureKotlinConversion) backup.format else selectedFormat
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusWarning
                    )
                }

                HorizontalDivider()
                Text("Output Splitting", style = MaterialTheme.typography.titleSmall)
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
                        label = { Text("Split Size (MiB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedButton(
                    onClick = {
                        onPickCustomDest { uri, name ->
                            destUri = uri
                            destName = name
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Change Output Folder ($destName)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mb = customMbText.toIntOrNull() ?: 2048
                    onConfirmConvert(
                        selectedFormat,
                        destUri,
                        destName,
                        splitPreset,
                        mb,
                        scrubEmpty,
                        scrubUpdate,
                        wbfsShift
                    )
                },
                enabled = !needsNative,
                modifier = Modifier.testTag("confirm_convert_button")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitBackupDialog(
    backup: GameBackup,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onPickCustomDest: ((Uri, String) -> Unit) -> Unit,
    onConfirmSplit: (Uri, String, SplitPreset, Int) -> Unit
) {
    var splitPreset by remember { mutableStateOf(SplitPreset.FAT32_4GB) }
    var customMbText by remember { mutableStateOf(settings.customSplitSizeMb.toString()) }
    var destUri by remember { mutableStateOf(Uri.parse(settings.targetDriveUri ?: backup.rootMountUriString)) }
    var destName by remember { mutableStateOf(settings.targetDriveName ?: "Mounted Root") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split ${backup.displayTitle}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Total source size: ${BinaryUtils.formatByteSize(backup.totalSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(SplitPreset.FAT32_4GB, SplitPreset.TWO_GB, SplitPreset.ONE_GB, SplitPreset.CUSTOM).forEach { preset ->
                        FilterChip(
                            selected = splitPreset == preset,
                            onClick = { splitPreset = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }
                if (splitPreset == SplitPreset.CUSTOM) {
                    OutlinedTextField(
                        value = customMbText,
                        onValueChange = { customMbText = it.filter(Char::isDigit) },
                        label = { Text("Split Size (MiB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text("Destination: $destName", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = {
                        onPickCustomDest { uri, name ->
                            destUri = uri
                            destName = name
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Choose Destination Folder")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mb = customMbText.toIntOrNull() ?: 2048
                    onConfirmSplit(destUri, destName, splitPreset, mb)
                },
                modifier = Modifier.testTag("confirm_split_button")
            ) {
                Text("Split Image")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun MergeBackupDialog(
    backup: GameBackup,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onPickCustomDest: ((Uri, String) -> Unit) -> Unit,
    onConfirmMerge: (Uri, String) -> Unit
) {
    var destUri by remember { mutableStateOf(Uri.parse(settings.targetDriveUri ?: backup.rootMountUriString)) }
    var destName by remember { mutableStateOf(settings.targetDriveName ?: "Mounted Root") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge ${backup.parts.size} Split Parts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Losslessly merges ${backup.parts.size} parts into one contiguous file (${BinaryUtils.formatByteSize(backup.totalSizeBytes)}). Requires exFAT/NTFS/internal storage if > 4 GiB.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(4.dp))
                Text("Destination: $destName", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = {
                        onPickCustomDest { uri, name ->
                            destUri = uri
                            destName = name
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Choose Destination Folder")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmMerge(destUri, destName) },
                modifier = Modifier.testTag("confirm_merge_button")
            ) {
                Text("Merge Parts")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ConfirmDeleteDialog(
    backups: List<GameBackup>,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${backups.size} Backup(s)?") },
        text = {
            Text(
                text = "This permanently removes ${backups.sumOf { it.parts.size }} file(s) (${BinaryUtils.formatByteSize(backups.sumOf { it.totalSizeBytes })}) from your storage.",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Delete Permanently")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
