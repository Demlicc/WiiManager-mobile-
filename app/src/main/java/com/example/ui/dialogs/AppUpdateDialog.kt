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
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.example.ui.theme.WiiTheme

@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    onOpenInBrowser: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    val wii = WiiTheme.colors
    val releaseDate = AppUpdateChecker.formatReleaseDateShort(updateInfo.publishedAtEpochMs)
    val canDirectDownload = updateInfo.apkDownloadUrl != null

    AlertDialog(
        onDismissRequest = onLater,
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
                // Version / size badges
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

                Text(
                    text = stringResource(R.string.update_dialog_question),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // Secondary actions row (Later / Skip)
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
            }
        },
        confirmButton = {
            WiiChannelButton(
                onClick = onOpenInBrowser,
                accented = true,
                modifier = Modifier.testTag("update_download_button")
            ) {
                Icon(
                    imageVector = if (canDirectDownload) {
                        Icons.Filled.Download
                    } else {
                        Icons.AutoMirrored.Filled.OpenInNew
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (canDirectDownload) {
                        stringResource(R.string.update_btn_download)
                    } else {
                        stringResource(R.string.update_btn_open_browser)
                    }
                )
            }
        }
    )
}
