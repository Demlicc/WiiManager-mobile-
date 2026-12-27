package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.example.model.DemoLibraryFixtures
import com.example.model.DemoPlannedAction
import com.example.model.GameBackup
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.WiiTheme

/**
 * Interactive, fully localized format & target-path preview dialog shown when tapping
 * a Demo Library card. Never touches USB/SD or internal storage.
 */
@Composable
fun DemoFormatDetailDialog(
    backup: GameBackup,
    settings: AppSettings,
    onSimulateTransfer: () -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val plannedAction = DemoLibraryFixtures.resolveDemoPlannedAction(backup, settings)
    val targetPath = DemoLibraryFixtures.resolveDemoTargetPath(backup, settings)
    val sourceFormat = DemoLibraryFixtures.resolveDemoSourceFormatLabel(backup)
    val consoleLabel = backup.systemDisplayLabel

    val actionText = when (plannedAction) {
        DemoPlannedAction.CONVERT_TO_WBFS -> stringResource(R.string.demo_action_convert_wbfs)
        DemoPlannedAction.COPY_WBFS_SPLIT -> stringResource(R.string.demo_action_convert_wbfs_split)
        DemoPlannedAction.CONVERT_TO_GC_ISO -> stringResource(R.string.demo_action_convert_gc_iso)
        DemoPlannedAction.EXTRACT_ARCHIVE -> stringResource(R.string.demo_action_extract_zip)
        DemoPlannedAction.KEEP_ARCHIVE_COPY -> stringResource(R.string.demo_action_keep_zip)
        DemoPlannedAction.ROUTE_WAD -> stringResource(R.string.demo_action_route_wad)
        DemoPlannedAction.ROUTE_HOMEBREW -> stringResource(R.string.demo_action_route_homebrew)
        DemoPlannedAction.DIRECT_COPY -> stringResource(R.string.demo_action_direct_copy)
        DemoPlannedAction.WARNING_NKIT -> stringResource(R.string.demo_action_warning_nkit)
        DemoPlannedAction.WARNING_GCZ -> stringResource(R.string.demo_action_warning_gcz)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = wii.tileSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonoTagChip(
                        text = stringResource(R.string.demo_dialog_badge),
                        containerColor = wii.retroBadgeContainer,
                        contentColor = wii.retroBadgeAccent,
                        borderColor = wii.retroBadgeAccent.copy(alpha = 0.45f)
                    )
                    Text(
                        text = stringResource(R.string.demo_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = backup.displayTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = wii.accentCyan,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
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
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.demo_dialog_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                DemoDetailRow(
                    label = stringResource(R.string.demo_label_console),
                    value = consoleLabel
                )
                DemoDetailRow(
                    label = stringResource(R.string.demo_label_source_format),
                    value = "$sourceFormat • ${BinaryUtils.formatByteSize(backup.totalSizeBytes)}",
                    monospace = true
                )
                DemoDetailRow(
                    label = stringResource(R.string.demo_label_source_file),
                    value = backup.primaryFileName,
                    monospace = true
                )

                // Planned action card (amber highlight for NKit/GCZ notices)
                val actionBg = if (plannedAction.isWarning) wii.retroBadgeContainer else wii.cyanGlowSubtle
                val actionBorder = if (plannedAction.isWarning) {
                    wii.retroBadgeAccent.copy(alpha = 0.55f)
                } else {
                    wii.accentCyan.copy(alpha = 0.35f)
                }
                val actionFg = if (plannedAction.isWarning) wii.retroBadgeAccent else MaterialTheme.colorScheme.onSurface
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(actionBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (plannedAction.isWarning) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = wii.retroBadgeAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.demo_label_planned_action),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (plannedAction.isWarning) wii.retroBadgeAccent else wii.accentCyan
                        )
                    }
                    Text(
                        text = actionText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = actionFg
                    )
                }

                // Exact target path preview box
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, actionBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.demo_label_target_path),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = targetPath,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = wii.accentCyan
                        )
                    }
                }
            }
        },
        confirmButton = {
            WiiChannelButton(
                onClick = {
                    onSimulateTransfer()
                    onDismiss()
                },
                accented = true,
                modifier = Modifier.testTag("demo_simulate_transfer_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.DriveFileMove,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.demo_btn_simulate))
            }
        },
        dismissButton = {
            WiiChannelOutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("demo_close_dialog_button")
            ) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun DemoDetailRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (monospace) MonoFontFamily else null,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
