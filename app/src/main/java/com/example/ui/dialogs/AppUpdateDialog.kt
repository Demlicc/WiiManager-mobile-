package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.AppUpdateChecker
import com.example.io.AppUpdateInfo
import com.example.io.BinaryUtils
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.AppUpdateUiState

@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    updateState: AppUpdateUiState,
    onDownloadAndInstall: () -> Unit,
    onInstallDownloadedApk: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    val wii = WiiTheme.colors
    val releaseDate = AppUpdateChecker.formatReleaseDateShort(updateInfo.publishedAtEpochMs)
    val hasDownloadedApk = !updateState.downloadedApkPath.isNullOrBlank()
    val canDirectDownload = updateInfo.apkDownloadUrl != null

    AlertDialog(
        onDismissRequest = {
            if (!updateState.isDownloading) onLater()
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
                    text = stringResource(R.string.update_dialog_title),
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
                // Version / date / size badges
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

                if (releaseDate.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.update_dialog_date_label, releaseDate),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (updateInfo.releaseNotes.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.update_dialog_notes_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(1.dp, wii.tileBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                        ) {
                            Text(
                                text = updateInfo.releaseNotes.trim(),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }
                }

                if (updateState.isDownloading) {
                    val pct = (updateState.downloadProgress * 100f).toInt().coerceIn(0, 100)
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress },
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(
                            R.string.update_downloading_progress,
                            pct,
                            BinaryUtils.formatByteSize(updateState.downloadedBytes),
                            BinaryUtils.formatByteSize(maxOf(updateState.totalBytes, updateInfo.apkSizeBytes))
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = wii.accentCyan
                    )
                } else if (updateState.needsInstallPermission) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = StatusWarning,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.update_install_permission_needed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else if (!updateState.errorMessage.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.update_download_failed, updateState.errorMessage),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        text = stringResource(R.string.update_dialog_question),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Secondary actions row (Later / Skip / Browser fallback)
                if (!updateState.isDownloading) {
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
                            Text(stringResource(R.string.update_btn_later), maxLines = 1)
                        }
                        WiiChannelOutlinedButton(
                            onClick = onSkip,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("update_skip_button")
                        ) {
                            Text(stringResource(R.string.update_btn_skip), maxLines = 1)
                        }
                    }
                    if (!updateState.errorMessage.isNullOrBlank() || !canDirectDownload) {
                        TextButton(
                            onClick = onOpenInBrowser,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_open_browser_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.update_btn_open_browser))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!updateState.isDownloading) {
                WiiChannelButton(
                    onClick = {
                        when {
                            hasDownloadedApk -> onInstallDownloadedApk()
                            canDirectDownload -> onDownloadAndInstall()
                            else -> onOpenInBrowser()
                        }
                    },
                    accented = true,
                    modifier = Modifier.testTag("update_download_button")
                ) {
                    Icon(
                        imageVector = when {
                            hasDownloadedApk -> Icons.Filled.InstallMobile
                            canDirectDownload -> Icons.Filled.Download
                            else -> Icons.AutoMirrored.Filled.OpenInNew
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            hasDownloadedApk -> stringResource(R.string.update_btn_install_now)
                            canDirectDownload -> stringResource(R.string.update_btn_download)
                            else -> stringResource(R.string.update_btn_open_browser)
                        }
                    )
                }
            }
        }
    )
}
