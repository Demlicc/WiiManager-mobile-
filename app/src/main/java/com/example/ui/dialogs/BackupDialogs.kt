package com.example.ui.dialogs

import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.BuildCircle
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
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
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Mq1Naming
import com.example.model.SplitPreset
import com.example.model.VerificationState
import com.example.tools.Mq1PathCheckReport
import com.example.tools.SelectionTransferToolkit
import com.example.ui.components.MonoTagChip
import com.example.ui.components.VerificationStatusBadge
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BackupDetailBottomSheet(
    backup: GameBackup,
    settings: AppSettings,
    coverFilePath: String?,
    discArtFilePath: String?,
    onDismiss: () -> Unit,
    onRefreshArtwork: () -> Unit,
    onTransferToTarget: () -> Unit,
    onOpenConvert: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenMerge: () -> Unit,
    onOpenCheats: () -> Unit,
    onVerifyHeader: () -> Unit,
    onVerifyFullHash: () -> Unit,
    onCheckMq1Path: () -> Unit,
    onSendToWii: (() -> Unit)? = null,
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
                val wii = WiiTheme.colors
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = 86.dp, height = 116.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(wii.iconContainerBg)
                        .border(1.dp, wii.iconContainerBorder, RoundedCornerShape(12.dp))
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
                        text = if (backup.system.isRetroEmulator) {
                            "${backup.systemDisplayLabel} • ${backup.format.displayName}"
                        } else {
                            "${backup.gameId} • ${backup.systemDisplayLabel} • ${backup.region.label}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        VerificationStatusBadge(state = backup.verificationState)
                        IconButton(onClick = onRefreshArtwork) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Cover aktualisieren")
                        }
                    }
                }
            }

            // Quick-glance summary chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MonoTagChip(
                    text = backup.format.displayName,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                MonoTagChip(
                    text = BinaryUtils.formatByteSize(backup.totalSizeBytes),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
                if (backup.isSplit) {
                    MonoTagChip(
                        text = "${backup.parts.size} Split-Teile",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                if (backup.isDualLayer) {
                    MonoTagChip(
                        text = "Dual-Layer",
                        containerColor = StatusWarning.copy(alpha = 0.2f),
                        contentColor = StatusWarning
                    )
                }
                backup.compressionLabel?.let { comp ->
                    MonoTagChip(
                        text = comp,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            if (backup.issues.isNotEmpty() || backup.verificationState == VerificationState.VERIFIED_FULL) {
                val isOk = backup.issues.isEmpty() && backup.verificationState == VerificationState.VERIFIED_FULL
                androidx.compose.material3.Surface(
                    color = if (isOk) StatusSuccess.copy(alpha = 0.14f) else StatusWarning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isOk) {
                            "Vollständig verifiziert (Header & Hash erfolgreich geprüft)."
                        } else {
                            "Diagnose: ${backup.issues.joinToString(" | ")}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isOk) StatusSuccess else StatusWarning,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            HorizontalDivider()

            val targetPreviewPath = remember(
                backup,
                settings.targetDriveUri,
                settings.targetDriveName,
                settings.defaultConvertWiiIsoToWbfs,
                settings.useWii64Folder,
                settings.autoExtractRetroZipOnTransfer,
                settings.emulatorOverrides,
                settings.customEmulators
            ) {
                val targetName = settings.targetDriveName ?: "Ziel-Laufwerk"
                if (backup.system.isRetroEmulator) {
                    SelectionTransferToolkit.buildMq1TargetPathPreview(
                        backup = backup,
                        targetDriveName = targetName,
                        convertWiiIsoToWbfs = settings.defaultConvertWiiIsoToWbfs,
                        settings = settings
                    )
                } else {
                    val targetTreeDocId = settings.targetDriveUri?.let {
                        runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(it)) }.getOrNull()
                    }
                    val isGc = backup.system == ConsoleSystem.GAMECUBE
                    val subDir = SafTreeHelper.resolveGameBaseSubdir(targetTreeDocId, targetName, isGc)
                    val subPrefix = if (subDir.isEmpty()) "" else "${subDir.joinToString("/")}/"
                    val folderName = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
                    val targetExt = when {
                        isGc -> "iso"
                        backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA -> "wbfs"
                        backup.format == DiscFormat.ISO && settings.defaultConvertWiiIsoToWbfs -> "wbfs"
                        else -> backup.format.extension.ifBlank { "wbfs" }
                    }
                    val fileBase = if (isGc) {
                        if (backup.discNumber == 0) "game" else "disc${backup.discNumber + 1}"
                    } else {
                        Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
                    }
                    "$targetName/$subPrefix$folderName/$fileBase.$targetExt"
                }
            }

            DetailMetricRow("Format", backup.format.displayName + (backup.compressionLabel?.let { " ($it)" } ?: ""))
            DetailMetricRow("Dateigröße", BinaryUtils.formatByteSize(backup.totalSizeBytes))
            DetailMetricRow("Virtuelle Disc-Größe", BinaryUtils.formatByteSize(backup.virtualDiscSizeBytes))
            DetailMetricRow("Disc / Rev / Maker", "${backup.discLabel} • Rev ${backup.discVersion} • ${backup.makerCode.ifBlank { "—" }}")
            DetailMetricRow("Quelle", "${backup.sourceType.label} (${backup.mountDisplayName.ifBlank { backup.relativeFolderLabel }})")
            DetailMetricRow("Quellordner", backup.relativeFolderLabel)
            DetailMetricRow("Zielpfad-Vorschau", targetPreviewPath)
            if (backup.wbfsTotalBlocks > 0) {
                DetailMetricRow(
                    "WBFS Block-Map",
                    "${backup.wbfsAllocatedBlocks} / ${backup.wbfsTotalBlocks} Blöcke (${BinaryUtils.formatByteSize(backup.wbfsSectorSizeBytes.toLong())})"
                )
            }
            if (backup.partitionCount > 0) {
                DetailMetricRow("Wii-Partitionen", "${backup.partitionCount} Partition(en)")
            }
            backup.lastCrc32Hex?.let { DetailMetricRow("CRC32", it) }
            backup.lastSha1Hex?.let { DetailMetricRow("SHA-1", it) }

            if (backup.parts.isNotEmpty()) {
                Text(
                    text = "Dateien im Set (${backup.parts.size})",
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
                val isHomebrewBinary = backup.format == DiscFormat.HOMEBREW ||
                    backup.system == ConsoleSystem.HOMEBREW ||
                    backup.primaryFileName.endsWith(".dol", ignoreCase = true) ||
                    backup.primaryFileName.endsWith(".elf", ignoreCase = true)
                if (isHomebrewBinary && onSendToWii != null) {
                    Button(
                        onClick = onSendToWii,
                        modifier = Modifier.testTag("detail_wiiload_button")
                    ) {
                        Icon(Icons.Filled.Cast, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text(androidx.compose.ui.res.stringResource(com.example.R.string.wiiload_btn_send_to_wii))
                    }
                }
                if (!backup.system.isRetroEmulator) {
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
                }
                OutlinedButton(
                    onClick = onVerifyFullHash,
                    modifier = Modifier.testTag("detail_verify_hash_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Verify CRC32/SHA1")
                }
                if (!backup.system.isRetroEmulator) {
                    OutlinedButton(onClick = onVerifyHeader) {
                        Text("Quick Header Check")
                    }
                    OutlinedButton(
                        onClick = onOpenCheats,
                        modifier = Modifier.testTag("detail_cheats_button")
                    ) {
                        Icon(Icons.Filled.Code, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Cheats (.gct)")
                    }
                }
                OutlinedButton(
                    onClick = onCheckMq1Path,
                    modifier = Modifier.testTag("detail_check_mq1_path_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Path Checker")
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
                DiscFormat.GCM -> {
                    add(DiscFormat.ISO)
                }
                DiscFormat.WBFS -> {
                    add(DiscFormat.ISO)
                }
                DiscFormat.CISO -> {
                    add(DiscFormat.ISO)
                    if (backup.system != ConsoleSystem.GAMECUBE) add(DiscFormat.WBFS)
                }
                DiscFormat.RVZ, DiscFormat.WIA -> {
                    if (backup.system != ConsoleSystem.GAMECUBE) add(DiscFormat.WBFS)
                    add(DiscFormat.ISO)
                }
                DiscFormat.GCZ, DiscFormat.NKIT -> {
                    add(DiscFormat.ISO)
                }
                else -> add(DiscFormat.ISO)
            }
        }
    }

    var selectedFormat by remember(backup.id, availableTargets) { mutableStateOf(availableTargets.first()) }
    var splitPreset by remember(backup.id, settings.defaultSplitPreset) { mutableStateOf(settings.defaultSplitPreset) }
    var customMbText by remember(backup.id, settings.customSplitSizeMb) { mutableStateOf(settings.customSplitSizeMb.toString()) }
    var scrubEmpty by remember(backup.id, settings.scrubEmptyBlocksOnWbfs) { mutableStateOf(settings.scrubEmptyBlocksOnWbfs) }
    var scrubUpdate by remember(backup.id, settings.scrubUpdatePartitions) { mutableStateOf(settings.scrubUpdatePartitions) }
    var wbfsShift by remember(backup.id, settings.wbfsSectorShift) { mutableIntStateOf(settings.wbfsSectorShift) }

    var destUri by remember(backup.id, settings.targetDriveUri) {
        mutableStateOf(Uri.parse(settings.targetDriveUri ?: backup.rootMountUriString))
    }
    var destName by remember(backup.id, settings.targetDriveName) {
        mutableStateOf(settings.targetDriveName ?: "Same Mounted Root")
    }

    val isSupportedPureKotlin = when {
        backup.format == DiscFormat.ISO && (selectedFormat == DiscFormat.WBFS || selectedFormat == DiscFormat.CISO) -> true
        backup.format == DiscFormat.GCM && selectedFormat == DiscFormat.ISO -> true
        backup.format == DiscFormat.WBFS && selectedFormat == DiscFormat.ISO -> true
        backup.format == DiscFormat.CISO && (selectedFormat == DiscFormat.ISO || selectedFormat == DiscFormat.WBFS) -> true
        (backup.format == DiscFormat.RVZ || backup.format == DiscFormat.WIA) &&
            (selectedFormat == DiscFormat.ISO || selectedFormat == DiscFormat.WBFS) -> true
        else -> false
    }
    val needsNative = !isSupportedPureKotlin && !NativeDiscCodec.isAvailable

    val folderPreview = Mq1Naming.formatGameFolderName(backup.displayTitle, backup.gameId)
    val fileBasePreview = if (backup.system == ConsoleSystem.GAMECUBE) {
        if (backup.discNumber == 0) "game" else "disc${backup.discNumber + 1}"
    } else {
        Mq1Naming.formatGameFileBaseName(backup.gameId, backup.displayTitle)
    }
    val filePreview = "$fileBasePreview.${selectedFormat.extension}"
    val destTreeDocId = remember(destUri) {
        runCatching { DocumentsContract.getTreeDocumentId(destUri) }.getOrNull()
    }
    val subDirSegments = SafTreeHelper.resolveGameBaseSubdir(
        treeDocId = destTreeDocId,
        targetRootName = destName,
        isGameCube = backup.system == ConsoleSystem.GAMECUBE
    )
    val subDirPreview = if (subDirSegments.isEmpty()) "" else "${subDirSegments.joinToString("/")}/"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create: ${backup.displayTitle}") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Auto mq1 Output: $destName/$subDirPreview$folderPreview/$filePreview",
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
                    val noticeRes = when (backup.format) {
                        DiscFormat.NKIT -> com.example.R.string.format_notice_nkit_unsupported
                        DiscFormat.GCZ -> com.example.R.string.format_notice_gcz_unsupported
                        else -> null
                    }
                    Text(
                        text = if (noticeRes != null) {
                            androidx.compose.ui.res.stringResource(noticeRes)
                        } else {
                            NativeDiscCodec.describeMissingNativeRequirement(
                                if (!backup.format.supportsPureKotlinConversion) backup.format else selectedFormat
                            )
                        },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Mq1PathCheckDialog(
    report: Mq1PathCheckReport,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("mq1_path_check_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = when {
                        report.totalChecked == 0 -> Icons.AutoMirrored.Filled.FactCheck
                        report.allValid -> Icons.Filled.CheckCircle
                        else -> Icons.Filled.WarningAmber
                    },
                    contentDescription = null,
                    tint = when {
                        report.totalChecked == 0 -> MaterialTheme.colorScheme.primary
                        report.allValid -> StatusSuccess
                        else -> StatusWarning
                    }
                )
                Text("Path Checker")
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Ziel: ${report.targetLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Nur lesende Prüfung – es wurden keine Dateien oder Ordner umbenannt, verschoben oder neu erstellt.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MonoTagChip(
                        text = "Geprüft: ${report.totalChecked}",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    MonoTagChip(
                        text = "Korrekt: ${report.validCount}",
                        containerColor = StatusSuccess.copy(alpha = 0.18f),
                        contentColor = StatusSuccess
                    )
                    MonoTagChip(
                        text = "Abweichend: ${report.invalidCount}",
                        containerColor = if (report.invalidCount > 0) {
                            StatusWarning.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (report.invalidCount > 0) {
                            StatusWarning
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                when {
                    report.totalChecked == 0 -> {
                        androidx.compose.material3.Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Auf dem geprüften Laufwerk wurden keine Dateien für aktive Systeme (Wii, GameCube oder Emulatoren) gefunden.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    report.allValid -> {
                        androidx.compose.material3.Surface(
                            color = StatusSuccess.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Alle ${report.validCount} geprüften Dateien liegen exakt in der erwarteten Ordnerstruktur (Wii /wbfs/, GameCube /games/ sowie konfigurierte Emulator-Ordner).",
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusSuccess,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    else -> {
                        HorizontalDivider()
                        Text(
                            text = "Abweichende Pfade / Dateinamen (${report.issues.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = StatusWarning
                        )
                        report.issues.forEach { issue ->
                            androidx.compose.material3.Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Text(
                                        text = "${issue.title} [${issue.gameId}] (${issue.systemLabel})",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Aktuell: ${issue.currentPath}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Soll: ${issue.expectedPath}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = issue.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusWarning
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("mq1_path_check_close_button")
            ) {
                Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_close))
            }
        }
    )
}
