package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.AppUpdateChecker
import com.example.io.AppUpdateInfo
import com.example.io.BinaryUtils
import com.example.io.FormattedReleaseNoteLine
import com.example.io.ReleaseNoteLineKind
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.AppUpdateUiState

@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    updateState: AppUpdateUiState,
    onDownloadAndInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    val wii = WiiTheme.colors
    val releaseDate = AppUpdateChecker.formatReleaseDateShort(updateInfo.publishedAtEpochMs)
    val formattedNotes = remember(updateInfo.releaseNotes) {
        AppUpdateChecker.formatReleaseNotes(updateInfo.releaseNotes)
    }
    val canDirectDownload = !updateInfo.apkDownloadUrl.isNullOrBlank() && updateInfo.apkFileName.isNotBlank()
    val hasDownloadedApk = !updateState.downloadedApkPath.isNullOrBlank()

    AlertDialog(
        onDismissRequest = {
            if (!updateState.isDownloading) {
                onLater()
            }
        },
        containerColor = wii.tileSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.SystemUpdate,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = if (updateState.isDownloading) {
                        stringResource(R.string.update_dialog_downloading_title, updateInfo.displayVersion)
                    } else {
                        stringResource(R.string.update_dialog_title)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Version & size badges
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MonoTagChip(
                        text = updateInfo.displayVersion,
                        containerColor = wii.cyanGlowSubtle,
                        contentColor = wii.accentCyan
                    )
                    if (updateInfo.apkSizeBytes > 0L) {
                        MonoTagChip(
                            text = BinaryUtils.formatByteSize(updateInfo.apkSizeBytes),
                            containerColor = wii.tileSurfaceElevated,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Real dynamic APK asset filename
                if (updateInfo.apkFileName.isNotBlank()) {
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
                                imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                contentDescription = stringResource(R.string.update_dialog_file_label),
                                tint = wii.accentCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = updateInfo.apkFileName,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("update_apk_filename_text")
                            )
                        }
                    }
                }

                if (releaseDate.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.update_dialog_date_label, releaseDate),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Compact, scrollable "What's new in vX.X.X?" changelog panel
                // Always shown before and during download so users immediately see what changed.
                WhatsNewNotesPanel(
                    displayVersion = updateInfo.displayVersion,
                    lines = formattedNotes,
                    isCompactForDownload = updateState.isDownloading
                )

                // Live download progress bar
                if (updateState.isDownloading) {
                    val total = updateState.totalBytes
                    val read = updateState.downloadedBytes
                    val fraction = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val progressLabel = if (total > 0L) {
                        val pct = ((read.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                        stringResource(
                            R.string.update_downloading_progress,
                            BinaryUtils.formatByteSize(read),
                            BinaryUtils.formatByteSize(total),
                            pct
                        )
                    } else {
                        stringResource(
                            R.string.update_downloading_unknown_size,
                            BinaryUtils.formatByteSize(read)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_download_progress_box")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = progressLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = wii.accentCyan
                            )
                            if (fraction != null) {
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    color = wii.accentCyan,
                                    trackColor = wii.tileBorder,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            } else {
                                LinearProgressIndicator(
                                    color = wii.accentCyan,
                                    trackColor = wii.tileBorder,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }
                        }
                    }
                }

                // Android 8+ unknown app sources permission prompt
                if (updateState.needsInstallPermission) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.accentCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_install_permission_notice")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Security,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(18.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = stringResource(R.string.update_permission_needed_title),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.update_permission_needed_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Error fallback notice
                if (!updateState.downloadError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = updateState.downloadError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (!updateState.isDownloading && !updateState.needsInstallPermission) {
                    Text(
                        text = stringResource(R.string.update_dialog_question),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Secondary actions row (Later / Skip or Cancel)
                if (updateState.isDownloading) {
                    WiiChannelOutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_cancel_download_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.update_btn_cancel_download), maxLines = 1)
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        WiiChannelOutlinedButton(
                            onClick = onLater,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("update_later_button")
                        ) {
                            Text(
                                text = stringResource(R.string.update_btn_later),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        WiiChannelOutlinedButton(
                            onClick = onSkip,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("update_skip_button")
                        ) {
                            Text(
                                text = stringResource(R.string.update_btn_skip),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (!updateState.downloadError.isNullOrBlank()) {
                        WiiChannelOutlinedButton(
                            onClick = onOpenInBrowser,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_open_release_fallback_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.update_btn_open_release_page),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                updateState.isDownloading -> Unit
                updateState.needsInstallPermission -> {
                    WiiChannelButton(
                        onClick = onOpenInstallSettings,
                        accented = true,
                        modifier = Modifier.testTag("update_grant_permission_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.update_btn_grant_install_permission),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                canDirectDownload -> {
                    WiiChannelButton(
                        onClick = onDownloadAndInstall,
                        accented = true,
                        modifier = Modifier.testTag("update_download_button")
                    ) {
                        Icon(
                            imageVector = if (hasDownloadedApk) {
                                Icons.Filled.InstallMobile
                            } else {
                                Icons.Filled.Download
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (hasDownloadedApk) {
                                stringResource(R.string.update_btn_install_now)
                            } else {
                                stringResource(R.string.update_btn_download_install)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                else -> {
                    WiiChannelButton(
                        onClick = onOpenInBrowser,
                        accented = true,
                        modifier = Modifier.testTag("update_download_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.update_btn_open_browser),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun WhatsNewNotesPanel(
    displayVersion: String,
    lines: List<FormattedReleaseNoteLine>,
    isCompactForDownload: Boolean
) {
    val wii = WiiTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("update_whats_new_section")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.NewReleases,
                contentDescription = null,
                tint = wii.accentCyan,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.update_dialog_whats_new_title, displayVersion),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = wii.accentCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("update_whats_new_title")
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = wii.tileSurfaceElevated,
            border = BorderStroke(
                width = 1.dp,
                color = if (lines.isNotEmpty()) {
                    wii.accentCyan.copy(alpha = if (wii.isDark) 0.28f else 0.35f)
                } else {
                    wii.tileBorder
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = if (isCompactForDownload) 116.dp else 156.dp)
                .testTag("update_whats_new_box")
        ) {
            if (lines.isEmpty()) {
                Text(
                    text = stringResource(R.string.update_dialog_no_notes_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("update_whats_new_empty_text")
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    lines.forEachIndexed { index, line ->
                        when (line.kind) {
                            ReleaseNoteLineKind.HEADING -> {
                                if (index > 0) {
                                    Spacer(Modifier.height(2.dp))
                                }
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = wii.accentCyan
                                )
                            }
                            ReleaseNoteLineKind.BULLET -> {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "•",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = wii.accentCyan
                                    )
                                    Text(
                                        text = line.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            ReleaseNoteLineKind.PARAGRAPH -> {
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
