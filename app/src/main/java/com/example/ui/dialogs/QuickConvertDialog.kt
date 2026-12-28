package com.example.ui.dialogs

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.BinaryUtils
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.DiscFormat
import com.example.model.GameBackup
import com.example.model.Mq1Naming
import com.example.tools.EmulatorRomSupport
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.systemAccentColor
import com.example.ui.components.systemBadgeColors
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme

enum class CardConvertActionKind {
    CONVERT_TO_TARGET,
    PREPARE_FOR_SYSTEM,
    EXTRACT_FOR_SYSTEM,
    CONVERT_GENERIC
}

data class CardConvertActionSpec(
    val kind: CardConvertActionKind,
    val targetLabel: String?
)

/**
 * Extracts the inner format token from archive `compressionLabel` (e.g. "ZIP → .v64" -> "V64",
 * "ZIP → BIN/CUE" -> "BIN/CUE", "ZIP → .bin (+ Auto-CUE)" -> "BIN").
 */
private fun GameBackup.archiveInnerFormatToken(): String? {
    val label = compressionLabel ?: return null
    if (!label.contains("→")) return null
    val raw = label.substringAfter("→").substringBefore("(").trim().trimStart('.')
    return raw.takeIf { it.isNotBlank() && it.length <= 10 }?.uppercase()
}

/**
 * True if this N64 backup is in .v64 / .n64 format (standalone or inside an archive) and will be
 * byte-swapped into native Big-Endian .z64.
 */
fun GameBackup.needsN64ByteSwap(): Boolean {
    if (system != ConsoleSystem.N64) return false
    val ext = primaryFileName.substringAfterLast('.', "").lowercase()
    if (ext == "v64" || ext == "n64") return true
    if (format == DiscFormat.ZIP_ROM) {
        val inner = archiveInnerFormatToken()?.lowercase()
        return inner == "v64" || inner == "n64"
    }
    return false
}

/**
 * True if this PS1 backup has a standalone .bin without a .cue sheet (standalone or inside a ZIP),
 * so our Auto-CUE generator will create the matching .cue file next to it.
 */
fun GameBackup.needsPs1AutoCue(): Boolean {
    if (system != ConsoleSystem.PS1) return false
    if (format == DiscFormat.ZIP_ROM) {
        val label = compressionLabel.orEmpty()
        return label.contains("Auto-CUE", ignoreCase = true) ||
            (archiveInnerFormatToken() == "BIN" && !label.contains("CUE", ignoreCase = true))
    }
    if (format == DiscFormat.CUE_BIN) {
        val hasCue = parts.any { it.fileName.endsWith(".cue", ignoreCase = true) }
        val hasBin = parts.any { it.fileName.endsWith(".bin", ignoreCase = true) }
        return hasBin && !hasCue
    }
    return false
}

/**
 * Returns true if the backup can be directly converted, extracted, byte-swapped, or prepared for
 * USB/SD from its library card button.
 */
fun GameBackup.isDirectConvertible(): Boolean = when {
    format == DiscFormat.RVZ ||
        format == DiscFormat.WIA ||
        format == DiscFormat.GCZ ||
        format == DiscFormat.NKIT -> true
    format == DiscFormat.ZIP_ROM && system != ConsoleSystem.ARCADE -> true
    system == ConsoleSystem.WII && (format == DiscFormat.ISO || format == DiscFormat.CISO) -> true
    system == ConsoleSystem.GAMECUBE && (format == DiscFormat.GCM || format == DiscFormat.CISO || format == DiscFormat.ISO) -> true
    system == ConsoleSystem.N64 && needsN64ByteSwap() -> true
    system == ConsoleSystem.PS1 && format in setOf(DiscFormat.CUE_BIN, DiscFormat.ISO, DiscFormat.IMG, DiscFormat.PBP, DiscFormat.CHD) -> true
    else -> false
}

fun GameBackup.usesDirectArchiveStreaming(): Boolean {
    if (format != DiscFormat.ZIP_ROM) return false
    return EmulatorRomSupport.canDirectStreamArchiveEntry(system, archiveInnerFormatToken())
}

/**
 * Concise source format badge shown on every library card (e.g. ".7Z → RVZ", ".ZIP → BIN+CUE", ".7Z → V64").
 */
fun GameBackup.cardFormatBadgeText(): String {
    val fileExt = primaryFileName.substringAfterLast('.', "").lowercase()
    return when {
        primaryFileName.lowercase().endsWith(".nkit.iso") -> ".NKIT"
        format == DiscFormat.ZIP_ROM -> {
            val container = if (fileExt in setOf("zip", "7z", "gz")) ".${fileExt.uppercase()}" else ".ZIP"
            val inner = archiveInnerFormatToken()?.replace("/", "+")
            when {
                system == ConsoleSystem.ARCADE -> "ARCADE $container"
                inner != null -> "$container → $inner"
                else -> container
            }
        }
        format == DiscFormat.CUE_BIN -> {
            val hasCue = parts.any { it.fileName.endsWith(".cue", ignoreCase = true) }
            if (hasCue) "BIN+CUE" else ".BIN"
        }
        format == DiscFormat.RVZ -> ".RVZ"
        format == DiscFormat.WIA -> ".WIA"
        format == DiscFormat.GCZ -> ".GCZ"
        format == DiscFormat.NKIT -> ".NKIT"
        format == DiscFormat.WBFS -> ".WBFS"
        format == DiscFormat.CISO -> ".CISO"
        format == DiscFormat.GCM -> ".GCM"
        format == DiscFormat.ISO -> ".ISO"
        format == DiscFormat.WAD -> ".WAD"
        format == DiscFormat.HOMEBREW -> if (fileExt.isNotBlank()) ".${fileExt.uppercase()}" else ".DOL"
        fileExt.isNotBlank() && fileExt.length <= 5 -> ".${fileExt.uppercase()}"
        else -> format.name
    }
}

/**
 * Dynamic action label specification for the primary button on each game card.
 */
fun GameBackup.plannedCardAction(): CardConvertActionSpec = when {
    system == ConsoleSystem.WII -> CardConvertActionSpec(CardConvertActionKind.CONVERT_TO_TARGET, "WBFS")
    system == ConsoleSystem.GAMECUBE -> CardConvertActionSpec(CardConvertActionKind.CONVERT_TO_TARGET, "ISO")
    system == ConsoleSystem.N64 && needsN64ByteSwap() ->
        CardConvertActionSpec(CardConvertActionKind.CONVERT_TO_TARGET, ".z64")
    system == ConsoleSystem.PS1 ->
        CardConvertActionSpec(CardConvertActionKind.PREPARE_FOR_SYSTEM, "PS1")
    format == DiscFormat.ZIP_ROM && system.isRetroEmulator && system != ConsoleSystem.ARCADE ->
        CardConvertActionSpec(CardConvertActionKind.EXTRACT_FOR_SYSTEM, systemDisplayLabel)
    else -> CardConvertActionSpec(CardConvertActionKind.CONVERT_GENERIC, null)
}

/**
 * Human-readable preview of the USB/SD output path when converting/preparing this game.
 */
fun GameBackup.plannedTargetPathPreview(settings: AppSettings): String {
    val folderName = Mq1Naming.formatGameFolderName(displayTitle, gameId)
    val fileBase = Mq1Naming.formatGameFileBaseName(gameId, displayTitle)
    return when (system) {
        ConsoleSystem.WII -> "/wbfs/$folderName/$fileBase.wbfs"
        ConsoleSystem.GAMECUBE -> {
            val fileName = if (discNumber == 0) "game.iso" else "disc${discNumber + 1}.iso"
            "/games/$folderName/$fileName"
        }
        ConsoleSystem.WAD -> "/wad/${primaryFileName.ifBlank { "$fileBase.wad" }}"
        ConsoleSystem.HOMEBREW -> "/apps/$fileBase/"
        else -> EmulatorRomSupport.effectiveTargetPathDisplay(system, settings, customEmulatorId)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickConvertDialog(
    backup: GameBackup,
    settings: AppSettings,
    onPickTargetDrive: () -> Unit,
    onStartConversion: (destUri: Uri, destName: String) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val sysAccent = systemAccentColor(backup.system)
    val (sysBg, sysFg) = systemBadgeColors(backup.system)
    val sourceFormatText = backup.cardFormatBadgeText()
    val targetFormatText = when {
        backup.system == ConsoleSystem.WII -> stringResource(R.string.convert_target_format_wbfs)
        backup.system == ConsoleSystem.GAMECUBE -> stringResource(R.string.convert_target_format_gc_iso)
        backup.system == ConsoleSystem.N64 && backup.needsN64ByteSwap() ->
            stringResource(R.string.convert_target_format_n64_z64)
        backup.system == ConsoleSystem.PS1 && backup.needsPs1AutoCue() ->
            stringResource(R.string.convert_target_format_ps1_autocue)
        backup.system == ConsoleSystem.PS1 ->
            stringResource(R.string.convert_target_format_ps1_ready)
        else -> stringResource(R.string.convert_target_format_extract)
    }
    val targetPath = backup.plannedTargetPathPreview(settings)
    val hasTargetDrive = !settings.targetDriveUri.isNullOrBlank()
    val isDemo = com.example.model.DemoLibraryFixtures.isDemoBackup(backup)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = wii.tileSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.SwapHoriz,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = stringResource(R.string.convert_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = backup.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MonoTagChip(
                        text = backup.systemDisplayLabel,
                        containerColor = sysBg,
                        contentColor = sysFg,
                        borderColor = sysAccent.copy(alpha = 0.35f)
                    )
                    MonoTagChip(
                        text = sourceFormatText,
                        containerColor = wii.tileSurfaceElevated,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    MonoTagChip(
                        text = BinaryUtils.formatByteSize(backup.totalSizeBytes),
                        containerColor = wii.tileSurfaceElevated,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        ConvertSummaryRow(
                            label = stringResource(R.string.convert_dialog_source_label),
                            value = backup.primaryFileName.ifBlank { backup.format.displayName },
                            mono = true
                        )
                        ConvertSummaryRow(
                            label = stringResource(R.string.convert_dialog_console_label),
                            value = backup.systemDisplayLabel
                        )
                        ConvertSummaryRow(
                            label = stringResource(R.string.convert_dialog_target_format_label),
                            value = "$sourceFormatText → $targetFormatText",
                            highlight = true
                        )
                        ConvertSummaryRow(
                            label = stringResource(R.string.convert_dialog_target_path_label),
                            value = targetPath,
                            mono = true
                        )
                        ConvertSummaryRow(
                            label = stringResource(R.string.convert_dialog_target_drive_label),
                            value = settings.targetDriveName ?: stringResource(R.string.convert_dialog_no_drive)
                        )
                    }
                }

                if (backup.format == DiscFormat.ZIP_ROM && backup.system != ConsoleSystem.ARCADE) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (backup.usesDirectArchiveStreaming()) {
                                        R.string.convert_note_direct_streaming
                                    } else {
                                        R.string.convert_note_smart_temp
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (backup.needsPs1AutoCue() || backup.needsN64ByteSwap()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (backup.needsPs1AutoCue()) {
                                        R.string.convert_note_ps1_autocue
                                    } else {
                                        R.string.convert_note_n64_byteswap
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (backup.format == DiscFormat.NKIT || backup.format == DiscFormat.GCZ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = StatusWarning,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (backup.format == DiscFormat.NKIT) {
                                        R.string.demo_action_warning_nkit
                                    } else {
                                        R.string.demo_action_warning_gcz
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (!hasTargetDrive && !isDemo) {
                    WiiChannelOutlinedButton(
                        onClick = onPickTargetDrive,
                        highlighted = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_convert_pick_drive_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_set_target))
                    }
                }
            }
        },
        confirmButton = {
            WiiChannelButton(
                onClick = {
                    if (isDemo) {
                        onStartConversion(Uri.EMPTY, "DEMO")
                    } else {
                        val rawUri = settings.targetDriveUri
                        if (rawUri.isNullOrBlank()) {
                            onPickTargetDrive()
                        } else {
                            onStartConversion(
                                Uri.parse(rawUri),
                                settings.targetDriveName ?: "USB/SD"
                            )
                        }
                    }
                },
                enabled = isDemo || hasTargetDrive,
                accented = true,
                modifier = Modifier.testTag("quick_convert_start_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.SwapHoriz,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isDemo) {
                        stringResource(R.string.demo_btn_simulate)
                    } else {
                        stringResource(R.string.convert_dialog_start_btn)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun ConvertSummaryRow(
    label: String,
    value: String,
    mono: Boolean = false,
    highlight: Boolean = false
) {
    val wii = WiiTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (mono) MonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium,
            color = if (highlight) wii.accentCyan else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun ConversionTutorialDialog(
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = wii.tileSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.convert_tutorial_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                TutorialStepItem(
                    number = "1",
                    title = stringResource(R.string.convert_tutorial_step_1_title),
                    description = stringResource(R.string.convert_tutorial_step_1_desc)
                )
                TutorialStepItem(
                    number = "2",
                    title = stringResource(R.string.convert_tutorial_step_2_title),
                    description = stringResource(R.string.convert_tutorial_step_2_desc)
                )
                TutorialStepItem(
                    number = "3",
                    title = stringResource(R.string.convert_tutorial_step_3_title),
                    description = stringResource(R.string.convert_tutorial_step_3_desc)
                )

                HorizontalDivider(color = wii.tileBorder)

                Text(
                    text = stringResource(R.string.convert_tutorial_matrix_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = wii.accentCyan
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        FormatMatrixRow("Wii", stringResource(R.string.convert_matrix_wii))
                        FormatMatrixRow("GameCube", stringResource(R.string.convert_matrix_gc))
                        FormatMatrixRow("PS1", stringResource(R.string.convert_matrix_ps1))
                        FormatMatrixRow("N64", stringResource(R.string.convert_matrix_n64))
                        FormatMatrixRow("SNES", stringResource(R.string.convert_matrix_snes))
                        FormatMatrixRow("NES", stringResource(R.string.convert_matrix_nes))
                        FormatMatrixRow("GBA / GB", stringResource(R.string.convert_matrix_gba))
                        FormatMatrixRow("Sega", stringResource(R.string.convert_matrix_sega))
                    }
                }
            }
        },
        confirmButton = {
            WiiChannelButton(
                onClick = onDismiss,
                accented = true,
                modifier = Modifier.testTag("conversion_tutorial_close_button")
            ) {
                Text(stringResource(R.string.convert_tutorial_got_it))
            }
        }
    )
}

@Composable
private fun FormatMatrixRow(console: String, detail: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = console,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(68.dp)
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MonoFontFamily,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TutorialStepItem(
    number: String,
    title: String,
    description: String
) {
    val wii = WiiTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(wii.cyanGlowSubtle)
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = wii.accentCyan
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
