package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.cloud.CloudNasUploadClient
import com.example.cloud.CloudUploadKind
import com.example.cloud.CloudUploadSource
import com.example.ftp.WiiFtpManager
import com.example.io.BinaryUtils
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme

data class PendingCloudUploadRequest(
    val source: CloudUploadSource,
    val kind: CloudUploadKind,
    val suggestedTargetFolder: String
)

/**
 * Lets the user choose between uploading a Game Save file, backing up a Save folder as ZIP,
 * or uploading a Game backup to Cloud (SAF), WebDAV (HTTPS), or FTP.
 */
@Composable
fun UploadKindChooserDialog(
    targetLabel: String,
    onPickSaveFile: () -> Unit,
    onPickSaveFolder: () -> Unit,
    onPickGameFile: () -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.CloudUpload,
                contentDescription = null,
                tint = wii.accentCyan
            )
        },
        title = {
            Text(
                text = stringResource(R.string.cloud_upload_chooser_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = stringResource(R.string.cloud_upload_target_summary, targetLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                UploadOptionCard(
                    title = stringResource(R.string.cloud_upload_opt_save_file_title),
                    subtitle = stringResource(R.string.cloud_upload_opt_save_file_desc),
                    icon = Icons.Filled.Save,
                    onClick = onPickSaveFile,
                    modifier = Modifier.testTag("cloud_upload_pick_save_file")
                )

                UploadOptionCard(
                    title = stringResource(R.string.cloud_upload_opt_save_folder_title),
                    subtitle = stringResource(R.string.cloud_upload_opt_save_folder_desc),
                    icon = Icons.Filled.FolderZip,
                    onClick = onPickSaveFolder,
                    modifier = Modifier.testTag("cloud_upload_pick_save_folder")
                )

                UploadOptionCard(
                    title = stringResource(R.string.cloud_upload_opt_game_title),
                    subtitle = stringResource(R.string.cloud_upload_opt_game_desc),
                    icon = Icons.Filled.VideogameAsset,
                    onClick = onPickGameFile,
                    modifier = Modifier.testTag("cloud_upload_pick_game_file")
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun UploadOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = wii.tileSurfaceElevated,
        border = BorderStroke(1.dp, wii.tileBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = wii.accentCyan,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Confirmation dialog shown right before streaming an upload.
 * Lets the user review filename + size, customize the target folder (default `/WiiSaves/` or
 * `/WiiGames/`), and displays an explicit warning if the file exceeds 100 MB.
 */
@Composable
fun ConfirmCloudUploadDialog(
    request: PendingCloudUploadRequest,
    onConfirm: (targetFolderPath: String) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    var folderInput by remember(request) { mutableStateOf(request.suggestedTargetFolder) }
    val isLargeFile = WiiFtpManager.isLargeFileWarningRequired(request.source.sizeBytes)
    val sizeText = if (request.source.sizeBytes > 0L) {
        BinaryUtils.formatByteSize(request.source.sizeBytes)
    } else {
        "—"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isLargeFile) Icons.Filled.WarningAmber else Icons.Filled.CloudUpload,
                contentDescription = null,
                tint = if (isLargeFile) StatusWarning else wii.accentCyan
            )
        },
        title = {
            Text(
                text = if (isLargeFile) {
                    stringResource(R.string.cloud_upload_large_title)
                } else {
                    stringResource(R.string.cloud_upload_confirm_title)
                },
                fontWeight = FontWeight.Bold
            )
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
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Text(
                            text = request.source.fileName,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val countNote = (request.source as? CloudUploadSource.LocalTempFile)
                            ?.takeIf { it.bundledFileCount > 1 }
                            ?.let { " • ${stringResource(R.string.cloud_upload_zip_files_count, it.bundledFileCount)}" }
                            .orEmpty()
                        Text(
                            text = "$sizeText$countNote",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = wii.accentCyan
                        )
                    }
                }

                OutlinedTextField(
                    value = folderInput,
                    onValueChange = { folderInput = it },
                    label = { Text(stringResource(R.string.cloud_upload_folder_label)) },
                    placeholder = { Text(request.kind.defaultFolderPath) },
                    supportingText = { Text(stringResource(R.string.cloud_upload_folder_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cloud_upload_target_folder_input")
                )

                if (isLargeFile) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = stringResource(R.string.cloud_upload_large_warning, sizeText),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleanFolder = CloudNasUploadClient.sanitizeTargetFolderPath(
                        rawPath = folderInput,
                        fallback = request.kind.defaultFolderPath
                    )
                    onConfirm(cleanFolder)
                },
                modifier = Modifier.testTag("cloud_upload_confirm_button")
            ) {
                Text(
                    text = if (isLargeFile) {
                        stringResource(R.string.cloud_upload_btn_anyway)
                    } else {
                        stringResource(R.string.cloud_upload_btn_start)
                    },
                    color = wii.accentCyan,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cloud_upload_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
