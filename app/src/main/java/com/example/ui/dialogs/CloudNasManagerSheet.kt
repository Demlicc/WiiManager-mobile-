package com.example.ui.dialogs

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.cloud.CloudDownloadProgress
import com.example.cloud.CloudNasClient
import com.example.cloud.CloudNasPreferences
import com.example.cloud.CloudNasUploadClient
import com.example.cloud.CloudServerProtocol
import com.example.cloud.CloudStorageCheckResult
import com.example.cloud.CloudSupportedExtensions
import com.example.cloud.CloudTransferDirection
import com.example.cloud.CloudUploadKind
import com.example.cloud.CloudUploadSource
import com.example.cloud.LinkedCloudSafFolder
import com.example.cloud.RemoteBrowserFile
import com.example.cloud.SavedCloudServer
import com.example.ftp.WiiFtpManager
import com.example.io.BinaryUtils
import com.example.model.LogSeverity
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch

private sealed interface ActiveCloudBrowserTarget {
    data class SafFolder(
        val folder: LinkedCloudSafFolder,
        val uriStack: List<Pair<Uri, String>>
    ) : ActiveCloudBrowserTarget

    data class NasServer(
        val server: SavedCloudServer,
        val currentPath: String
    ) : ActiveCloudBrowserTarget
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudNasManagerSheet(
    targetDriveName: String?,
    onPickTargetDrive: () -> Unit,
    onHandoffDownloadedFile: (tempFile: File, fileName: String, sourceLabel: String) -> Unit,
    onLogCloudEvent: (LogSeverity, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val wii = WiiTheme.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val preferences = remember(context) { CloudNasPreferences(context) }
    val savedServers by preferences.serversFlow.collectAsStateWithLifecycle()
    val safFolders by preferences.safFoldersFlow.collectAsStateWithLifecycle()

    var activeBrowser by remember { mutableStateOf<ActiveCloudBrowserTarget?>(null) }
    var browserEntries by remember { mutableStateOf<List<RemoteBrowserFile>>(emptyList()) }
    var isLoadingBrowser by remember { mutableStateOf(false) }
    var serverErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var feedbackBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var downloadProgress by remember { mutableStateOf<CloudDownloadProgress?>(null) }
    var activeDownloadHandle by remember { mutableStateOf<CloudNasClient.DownloadHandle?>(null) }
    var showAddServerDialog by remember { mutableStateOf(false) }
    var showUploadChooser by remember { mutableStateOf(false) }
    var pendingUploadRequest by remember { mutableStateOf<PendingCloudUploadRequest?>(null) }
    var isPackagingSaveFolder by remember { mutableStateOf(false) }

    fun cleanupPendingUploadTemp(req: PendingCloudUploadRequest?) {
        val local = req?.source as? CloudUploadSource.LocalTempFile ?: return
        CloudNasClient.deleteTempFileQuietly(local.file)
    }

    DisposableEffect(Unit) {
        onDispose {
            activeDownloadHandle?.cancel()
            cleanupPendingUploadTemp(pendingUploadRequest)
        }
    }

    fun openSafTarget(folder: LinkedCloudSafFolder, stack: List<Pair<Uri, String>>) {
        val currentUri = stack.last().first
        activeBrowser = ActiveCloudBrowserTarget.SafFolder(folder, stack)
        isLoadingBrowser = true
        feedbackBanner = null
        scope.launch {
            val res = CloudNasClient.listSafFolder(context, currentUri, onLogCloudEvent)
            res.onSuccess { items ->
                browserEntries = items
                serverErrors = serverErrors - folder.id
            }.onFailure { err ->
                browserEntries = emptyList()
                val msg = err.message ?: "Error"
                serverErrors = serverErrors + (folder.id to msg)
                feedbackBanner = msg to true
            }
            isLoadingBrowser = false
        }
    }

    fun openNasServer(server: SavedCloudServer, path: String) {
        val normalized = WiiFtpManager.normalizeDirPath(path)
        activeBrowser = ActiveCloudBrowserTarget.NasServer(server, normalized)
        isLoadingBrowser = true
        feedbackBanner = null
        scope.launch {
            val res = CloudNasClient.listServerDirectory(server, normalized, onLogCloudEvent)
            res.onSuccess { items ->
                browserEntries = items
                serverErrors = serverErrors - server.id
            }.onFailure { err ->
                browserEntries = emptyList()
                val msg = err.message ?: "Error"
                serverErrors = serverErrors + (server.id to msg)
                feedbackBanner = msg to true
            }
            isLoadingBrowser = false
        }
    }

    fun startDownloadAndConvert(file: RemoteBrowserFile) {
        val browser = activeBrowser ?: return
        if (targetDriveName.isNullOrBlank()) {
            val msg = context.getString(R.string.cloud_error_no_target_drive)
            feedbackBanner = msg to true
            onLogCloudEvent(LogSeverity.WARNING, msg)
            return
        }
        when (val spaceCheck = CloudNasClient.checkCacheSpace(context, file.sizeBytes)) {
            is CloudStorageCheckResult.InsufficientSpace -> {
                val msg = context.getString(
                    R.string.cloud_error_insufficient_space,
                    BinaryUtils.formatByteSize(spaceCheck.requiredBytes),
                    BinaryUtils.formatByteSize(spaceCheck.availableBytes)
                )
                feedbackBanner = msg to true
                onLogCloudEvent(LogSeverity.WARNING, "Storage check blocked download (${file.name}): $msg")
                return
            }
            is CloudStorageCheckResult.EnoughSpace -> Unit
        }

        val handle = CloudNasClient.DownloadHandle()
        activeDownloadHandle = handle
        feedbackBanner = null
        downloadProgress = CloudDownloadProgress(
            fileName = file.name,
            bytesDownloaded = 0L,
            totalBytes = file.sizeBytes,
            bytesPerSecond = 0L
        )

        scope.launch {
            val result = when (browser) {
                is ActiveCloudBrowserTarget.SafFolder -> {
                    CloudNasClient.downloadSafFileToTemp(
                        context = context,
                        file = file,
                        handle = handle,
                        onProgress = { p -> downloadProgress = p },
                        onLog = onLogCloudEvent
                    )
                }
                is ActiveCloudBrowserTarget.NasServer -> {
                    CloudNasClient.downloadServerFileToTemp(
                        context = context,
                        server = browser.server,
                        file = file,
                        handle = handle,
                        onProgress = { p -> downloadProgress = p },
                        onLog = onLogCloudEvent
                    )
                }
            }
            activeDownloadHandle = null
            downloadProgress = null

            result.onSuccess { tempFile ->
                val sourceName = when (browser) {
                    is ActiveCloudBrowserTarget.SafFolder -> browser.folder.displayName
                    is ActiveCloudBrowserTarget.NasServer -> browser.server.name
                }
                onHandoffDownloadedFile(tempFile, file.name, sourceName)
                feedbackBanner = context.getString(
                    R.string.cloud_convert_queued,
                    file.name,
                    targetDriveName
                ) to false
            }.onFailure { err ->
                feedbackBanner = if (err is CloudNasClient.DownloadCancelledException) {
                    context.getString(R.string.ftp_transfer_cancelled) to false
                } else {
                    context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                }
            }
        }
    }

    fun suggestedUploadFolder(kind: CloudUploadKind): String {
        val browser = activeBrowser
        return when (kind) {
            CloudUploadKind.GAME_SAVE -> CloudUploadKind.GAME_SAVE.defaultFolderPath
            CloudUploadKind.GAME_BACKUP -> when (browser) {
                is ActiveCloudBrowserTarget.NasServer -> {
                    if (browser.currentPath != "/") browser.currentPath else CloudUploadKind.GAME_BACKUP.defaultFolderPath
                }
                is ActiveCloudBrowserTarget.SafFolder -> {
                    if (browser.uriStack.size > 1) "/" else CloudUploadKind.GAME_BACKUP.defaultFolderPath
                }
                null -> CloudUploadKind.GAME_BACKUP.defaultFolderPath
            }
        }
    }

    fun startUpload(request: PendingCloudUploadRequest, targetFolderPath: String) {
        val browser = activeBrowser ?: run {
            cleanupPendingUploadTemp(request)
            return
        }
        val handle = CloudNasClient.DownloadHandle()
        activeDownloadHandle = handle
        feedbackBanner = null
        downloadProgress = CloudDownloadProgress(
            fileName = request.source.fileName,
            bytesDownloaded = 0L,
            totalBytes = request.source.sizeBytes,
            bytesPerSecond = 0L,
            direction = CloudTransferDirection.UPLOAD
        )

        scope.launch {
            try {
                val result = when (browser) {
                    is ActiveCloudBrowserTarget.SafFolder -> {
                        val baseUri = if (targetFolderPath == "/" || targetFolderPath.isBlank()) {
                            browser.uriStack.last().first
                        } else {
                            Uri.parse(browser.folder.treeUriString)
                        }
                        val relativeTarget = if (targetFolderPath == "/" || targetFolderPath.isBlank()) {
                            "/"
                        } else {
                            targetFolderPath
                        }
                        CloudNasUploadClient.uploadToSafFolder(
                            context = context,
                            baseFolderUri = baseUri,
                            targetFolderPath = relativeTarget,
                            source = request.source,
                            handle = handle,
                            onProgress = { p -> downloadProgress = p },
                            onLog = onLogCloudEvent
                        )
                    }
                    is ActiveCloudBrowserTarget.NasServer -> {
                        CloudNasUploadClient.uploadToServer(
                            context = context,
                            server = browser.server,
                            targetFolderPath = targetFolderPath,
                            source = request.source,
                            handle = handle,
                            onProgress = { p -> downloadProgress = p },
                            onLog = onLogCloudEvent
                        )
                    }
                }
                activeDownloadHandle = null
                downloadProgress = null

                result.onSuccess { uploadedBytes ->
                    feedbackBanner = context.getString(
                        R.string.cloud_upload_success,
                        request.source.fileName,
                        BinaryUtils.formatByteSize(uploadedBytes),
                        targetFolderPath
                    ) to false
                    // Refresh directory view so newly uploaded file / folder is visible right away
                    when (browser) {
                        is ActiveCloudBrowserTarget.SafFolder -> openSafTarget(browser.folder, browser.uriStack)
                        is ActiveCloudBrowserTarget.NasServer -> openNasServer(browser.server, targetFolderPath)
                    }
                }.onFailure { err ->
                    feedbackBanner = if (err is CloudNasClient.DownloadCancelledException) {
                        context.getString(R.string.ftp_transfer_cancelled) to false
                    } else {
                        context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                    }
                }
            } finally {
                cleanupPendingUploadTemp(request)
            }
        }
    }

    val uploadSaveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val meta = WiiFtpManager.querySafFileMeta(context, uri)
        pendingUploadRequest = PendingCloudUploadRequest(
            source = CloudUploadSource.SafDocument(
                uriString = uri.toString(),
                fileName = meta.fileName,
                sizeBytes = meta.sizeBytes
            ),
            kind = CloudUploadKind.GAME_SAVE,
            suggestedTargetFolder = suggestedUploadFolder(CloudUploadKind.GAME_SAVE)
        )
    }

    val uploadSaveFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        val handle = CloudNasClient.DownloadHandle()
        activeDownloadHandle = handle
        isPackagingSaveFolder = true
        feedbackBanner = null
        scope.launch {
            val packaged = CloudNasUploadClient.packageSafFolderToTempZip(
                context = context,
                folderTreeUri = treeUri,
                handle = handle,
                onLog = onLogCloudEvent
            )
            activeDownloadHandle = null
            isPackagingSaveFolder = false
            packaged.onSuccess { tempZipSource ->
                pendingUploadRequest = PendingCloudUploadRequest(
                    source = tempZipSource,
                    kind = CloudUploadKind.GAME_SAVE,
                    suggestedTargetFolder = suggestedUploadFolder(CloudUploadKind.GAME_SAVE)
                )
            }.onFailure { err ->
                feedbackBanner = if (err is CloudNasClient.DownloadCancelledException) {
                    context.getString(R.string.ftp_transfer_cancelled) to false
                } else {
                    context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                }
            }
        }
    }

    val uploadGameFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val meta = WiiFtpManager.querySafFileMeta(context, uri)
        if (!CloudSupportedExtensions.isSupported(meta.fileName)) {
            val msg = context.getString(R.string.cloud_upload_unsupported_game, meta.fileName)
            feedbackBanner = msg to true
            onLogCloudEvent(LogSeverity.WARNING, msg)
            return@rememberLauncherForActivityResult
        }
        pendingUploadRequest = PendingCloudUploadRequest(
            source = CloudUploadSource.SafDocument(
                uriString = uri.toString(),
                fileName = meta.fileName,
                sizeBytes = meta.sizeBytes
            ),
            kind = CloudUploadKind.GAME_BACKUP,
            suggestedTargetFolder = suggestedUploadFolder(CloudUploadKind.GAME_BACKUP)
        )
    }

    val linkCloudFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        val rwGranted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            true
        }.getOrDefault(false)
        if (!rwGranted) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val docName = DocumentFile.fromTreeUri(context, treeUri)?.name?.takeIf { it.isNotBlank() }
            ?: treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
            ?: "Cloud Folder"
        val linked = LinkedCloudSafFolder(
            id = "saf_${UUID.randomUUID().toString().take(8)}",
            displayName = docName,
            treeUriString = treeUri.toString()
        )
        preferences.upsertSafFolder(linked)
        onLogCloudEvent(LogSeverity.SUCCESS, "Linked Cloud SAF folder: $docName (write=$rwGranted)")
        feedbackBanner = context.getString(R.string.cloud_saf_linked_success, docName) to false
    }

    ModalBottomSheet(
        onDismissRequest = {
            activeDownloadHandle?.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = wii.tileBorder) },
        modifier = Modifier.testTag("cloud_nas_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, bottom = 12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = wii.cyanGlowSubtle,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Cloud,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.cloud_nas_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.cloud_nas_sheet_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        activeDownloadHandle?.cancel()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("cloud_nas_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            HorizontalDivider(color = wii.tileBorder)

            // Scrollable Content
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // Active USB/SD Target Drive Strip
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (targetDriveName != null) {
                        StatusSuccess.copy(alpha = 0.12f)
                    } else {
                        StatusWarning.copy(alpha = 0.14f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (targetDriveName != null) StatusSuccess.copy(alpha = 0.45f) else StatusWarning.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Usb,
                            contentDescription = null,
                            tint = if (targetDriveName != null) StatusSuccess else StatusWarning,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (targetDriveName != null) {
                                    stringResource(R.string.cloud_target_usb_label, targetDriveName)
                                } else {
                                    stringResource(R.string.cloud_target_usb_missing)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = onPickTargetDrive,
                            modifier = Modifier.testTag("cloud_pick_target_button")
                        ) {
                            Text(
                                text = stringResource(R.string.action_change_target),
                                color = wii.accentCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (isPackagingSaveFolder) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = wii.accentCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.cloud_upload_packaging_save_folder),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Active Download / Upload Progress Card
                downloadProgress?.let { progress ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_download_progress_card")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MonoTagChip(
                                    text = if (progress.direction == CloudTransferDirection.UPLOAD) {
                                        stringResource(R.string.ftp_transfer_uploading)
                                    } else {
                                        stringResource(R.string.ftp_transfer_downloading)
                                    },
                                    containerColor = wii.accentCyan.copy(alpha = 0.2f),
                                    contentColor = wii.accentCyan
                                )
                                Text(
                                    text = progress.fileName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            val frac = progress.fraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac },
                                    color = wii.accentCyan,
                                    trackColor = wii.tileBorder,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                )
                            } else {
                                LinearProgressIndicator(
                                    color = wii.accentCyan,
                                    trackColor = wii.tileBorder,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val doneStr = BinaryUtils.formatByteSize(progress.bytesDownloaded)
                                val totStr = if (progress.totalBytes > 0L) BinaryUtils.formatByteSize(progress.totalBytes) else "?"
                                Text(
                                    text = "$doneStr / $totStr",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily
                                )
                                Text(
                                    text = WiiFtpManager.formatSpeed(progress.bytesPerSecond),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = wii.accentCyan
                                )
                            }
                            WiiChannelOutlinedButton(
                                onClick = { activeDownloadHandle?.cancel() },
                                enabled = !progress.isCancelling,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_cancel_download_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Cancel,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_cancel), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // Feedback / Error Banner
                feedbackBanner?.let { (text, isErr) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isErr) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f) else StatusSuccess.copy(alpha = 0.14f),
                        border = BorderStroke(
                            1.dp,
                            if (isErr) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else StatusSuccess.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                val currentBrowser = activeBrowser
                if (currentBrowser == null) {
                    // --- OVERVIEW MODE: A) Cloud SAF Folders & B) Home NAS / WebDAV / FTP ---
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CloudQueue,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(19.dp)
                                )
                                Text(
                                    text = stringResource(R.string.cloud_section_saf_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = stringResource(R.string.cloud_section_saf_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            WiiChannelButton(
                                onClick = { linkCloudFolderLauncher.launch(null) },
                                accented = true,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_link_saf_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.cloud_btn_link_saf_folder),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            if (safFolders.isNotEmpty()) {
                                HorizontalDivider(color = wii.tileBorder.copy(alpha = 0.7f))
                                safFolders.forEach { folder ->
                                    val err = serverErrors[folder.id]
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                openSafTarget(
                                                    folder = folder,
                                                    stack = listOf(Uri.parse(folder.treeUriString) to folder.displayName)
                                                )
                                            }
                                            .padding(vertical = 4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Folder,
                                            contentDescription = null,
                                            tint = wii.accentCyan,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = folder.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = err ?: stringResource(R.string.cloud_badge_saf_tap_to_browse),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (err != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { preferences.deleteSafFolder(folder.id) },
                                            modifier = Modifier.testTag("cloud_delete_saf_${folder.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = stringResource(R.string.ftp_btn_delete),
                                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Section B: Home NAS / Direct Server (WebDAV HTTPS & FTP)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Dns,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(19.dp)
                                )
                                Text(
                                    text = stringResource(R.string.cloud_section_nas_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = stringResource(R.string.cloud_section_nas_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            WiiChannelOutlinedButton(
                                onClick = { showAddServerDialog = true },
                                highlighted = true,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_add_server_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.cloud_btn_add_server),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            if (savedServers.isNotEmpty()) {
                                HorizontalDivider(color = wii.tileBorder.copy(alpha = 0.7f))
                                savedServers.forEach { server ->
                                    val err = serverErrors[server.id]
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { openNasServer(server, server.startPath) }
                                            .padding(vertical = 4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Dns,
                                            contentDescription = null,
                                            tint = wii.accentCyan,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = server.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                MonoTagChip(
                                                    text = server.protocol.label,
                                                    containerColor = wii.cyanGlowSubtle,
                                                    contentColor = wii.accentCyan
                                                )
                                            }
                                            Text(
                                                text = err ?: "${server.hostOrUrl}:${server.port} • ${server.startPath}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = MonoFontFamily,
                                                color = if (err != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { preferences.deleteServer(server.id) },
                                            modifier = Modifier.testTag("cloud_delete_server_${server.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = stringResource(R.string.ftp_btn_delete),
                                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // --- REMOTE BROWSER VIEW ---
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_remote_browser")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val titleText = when (currentBrowser) {
                                is ActiveCloudBrowserTarget.SafFolder -> currentBrowser.uriStack.joinToString("/") { it.second }
                                is ActiveCloudBrowserTarget.NasServer -> "${currentBrowser.server.name}: ${currentBrowser.currentPath}"
                            }
                            val canGoUp = when (currentBrowser) {
                                is ActiveCloudBrowserTarget.SafFolder -> currentBrowser.uriStack.size > 1
                                is ActiveCloudBrowserTarget.NasServer -> currentBrowser.currentPath != "/"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        if (canGoUp) {
                                            when (currentBrowser) {
                                                is ActiveCloudBrowserTarget.SafFolder -> {
                                                    openSafTarget(
                                                        currentBrowser.folder,
                                                        currentBrowser.uriStack.dropLast(1)
                                                    )
                                                }
                                                is ActiveCloudBrowserTarget.NasServer -> {
                                                    openNasServer(
                                                        currentBrowser.server,
                                                        WiiFtpManager.parentRemotePath(currentBrowser.currentPath)
                                                    )
                                                }
                                            }
                                        } else {
                                            activeBrowser = null
                                            browserEntries = emptyList()
                                            feedbackBanner = null
                                        }
                                    },
                                    enabled = downloadProgress == null,
                                    modifier = Modifier.testTag("cloud_browser_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.ftp_btn_parent_folder),
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Text(
                                    text = titleText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                IconButton(
                                    onClick = {
                                        when (currentBrowser) {
                                            is ActiveCloudBrowserTarget.SafFolder -> openSafTarget(currentBrowser.folder, currentBrowser.uriStack)
                                            is ActiveCloudBrowserTarget.NasServer -> openNasServer(currentBrowser.server, currentBrowser.currentPath)
                                        }
                                    },
                                    enabled = !isLoadingBrowser && downloadProgress == null
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.action_rescan),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = wii.tileBorder)

                            // Prominent Upload Action Bar inside Remote Browser (Game Saves & Games)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                WiiChannelButton(
                                    onClick = { showUploadChooser = true },
                                    accented = true,
                                    enabled = downloadProgress == null && !isPackagingSaveFolder,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cloud_upload_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CloudUpload,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.cloud_btn_upload_save_or_game),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            HorizontalDivider(color = wii.tileBorder)

                            if (isLoadingBrowser) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(130.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = wii.accentCyan,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            } else if (browserEntries.isEmpty()) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 26.dp, horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.cloud_browser_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                ) {
                                    items(
                                        items = browserEntries,
                                        key = { "${it.isDirectory}_${it.id}" }
                                    ) { entry ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (entry.isDirectory && downloadProgress == null) {
                                                        Modifier.clickable {
                                                            when (currentBrowser) {
                                                                is ActiveCloudBrowserTarget.SafFolder -> {
                                                                    val childUri = entry.safUriString?.let { Uri.parse(it) } ?: return@clickable
                                                                    openSafTarget(
                                                                        currentBrowser.folder,
                                                                        currentBrowser.uriStack + (childUri to entry.name)
                                                                    )
                                                                }
                                                                is ActiveCloudBrowserTarget.NasServer -> {
                                                                    openNasServer(currentBrowser.server, entry.fullPath)
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (entry.isDirectory) Icons.Filled.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                                                contentDescription = null,
                                                tint = if (entry.isDirectory) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (!entry.isDirectory) {
                                                    Text(
                                                        text = if (entry.sizeBytes > 0L) BinaryUtils.formatByteSize(entry.sizeBytes) else "—",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontFamily = MonoFontFamily,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            if (entry.isSupportedGameOrRom) {
                                                WiiChannelButton(
                                                    onClick = { startDownloadAndConvert(entry) },
                                                    accented = true,
                                                    enabled = downloadProgress == null,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("cloud_convert_${entry.name}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.SwapHoriz,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text = stringResource(R.string.cloud_btn_convert_short),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                        HorizontalDivider(color = wii.tileBorder.copy(alpha = 0.5f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Fixed Footer
            HorizontalDivider(color = wii.tileBorder)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                if (activeBrowser != null) {
                    WiiChannelOutlinedButton(
                        onClick = {
                            activeBrowser = null
                            browserEntries = emptyList()
                            feedbackBanner = null
                        },
                        enabled = downloadProgress == null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.cloud_btn_all_sources))
                    }
                }
                WiiChannelOutlinedButton(
                    onClick = {
                        activeDownloadHandle?.cancel()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }

    if (showAddServerDialog) {
        AddCloudNasServerDialog(
            onSave = { newServer ->
                preferences.upsertServer(newServer)
                onLogCloudEvent(
                    LogSeverity.SUCCESS,
                    "Saved ${newServer.protocol.label} server '${newServer.name}' (${newServer.hostOrUrl}:${newServer.port}, start=${newServer.startPath})"
                )
                showAddServerDialog = false
            },
            onDismiss = { showAddServerDialog = false }
        )
    }

    if (showUploadChooser) {
        val targetLabel = when (val b = activeBrowser) {
            is ActiveCloudBrowserTarget.SafFolder -> b.folder.displayName
            is ActiveCloudBrowserTarget.NasServer -> "${b.server.name} (${b.server.protocol.label})"
            null -> ""
        }
        UploadKindChooserDialog(
            targetLabel = targetLabel,
            onPickSaveFile = {
                showUploadChooser = false
                uploadSaveFileLauncher.launch(arrayOf("*/*"))
            },
            onPickSaveFolder = {
                showUploadChooser = false
                uploadSaveFolderLauncher.launch(null)
            },
            onPickGameFile = {
                showUploadChooser = false
                uploadGameFileLauncher.launch(arrayOf("*/*"))
            },
            onDismiss = { showUploadChooser = false }
        )
    }

    pendingUploadRequest?.let { req ->
        ConfirmCloudUploadDialog(
            request = req,
            onConfirm = { targetFolder ->
                pendingUploadRequest = null
                startUpload(req, targetFolder)
            },
            onDismiss = {
                cleanupPendingUploadTemp(req)
                pendingUploadRequest = null
            }
        )
    }
}

@Composable
private fun AddCloudNasServerDialog(
    onSave: (SavedCloudServer) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    var protocol by remember { mutableStateOf(CloudServerProtocol.WEBDAV_HTTPS) }
    var name by remember { mutableStateOf("") }
    var hostOrUrl by remember { mutableStateOf("") }
    var portInput by remember { mutableStateOf(CloudServerProtocol.WEBDAV_HTTPS.defaultPort.toString()) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var startPath by remember { mutableStateOf("/WiiGames/") }
    var passiveMode by remember { mutableStateOf(true) }
    var showPassword by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.cloud_add_server_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CloudServerProtocol.entries.forEach { proto ->
                        WiiChannelChip(
                            label = proto.label,
                            selected = protocol == proto,
                            onClick = {
                                protocol = proto
                                portInput = proto.defaultPort.toString()
                                errorText = null
                            },
                            accentColor = wii.accentCyan,
                            modifier = Modifier.testTag("cloud_proto_${proto.name.lowercase()}")
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.cloud_field_server_name)) },
                    placeholder = { Text("Home NAS") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostOrUrl,
                        onValueChange = { hostOrUrl = it; errorText = null },
                        label = {
                            Text(
                                if (protocol == CloudServerProtocol.WEBDAV_HTTPS) {
                                    stringResource(R.string.cloud_field_webdav_url)
                                } else {
                                    stringResource(R.string.ftp_field_host)
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                if (protocol == CloudServerProtocol.WEBDAV_HTTPS) {
                                    "https://nas.local/remote.php/dav/files/user"
                                } else {
                                    "192.168.178.20"
                                }
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cloud_server_host_input")
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { v -> if (v.length <= 5 && v.all { it.isDigit() }) portInput = v },
                        label = { Text(stringResource(R.string.ftp_field_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(82.dp)
                    )
                }

                OutlinedTextField(
                    value = startPath,
                    onValueChange = { startPath = it },
                    label = { Text(stringResource(R.string.cloud_field_start_folder)) },
                    placeholder = { Text("/WiiGames/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.ftp_field_username)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.ftp_field_password)) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(R.string.ftp_toggle_password),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (protocol == CloudServerProtocol.FTP) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.ftp_passive_mode_title),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Switch(checked = passiveMode, onCheckedChange = { passiveMode = it })
                    }
                }

                Text(
                    text = stringResource(R.string.cloud_smb_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val server = SavedCloudServer(
                        id = "srv_${UUID.randomUUID().toString().take(8)}",
                        name = name.trim().ifBlank { hostOrUrl.trim() },
                        protocol = protocol,
                        hostOrUrl = hostOrUrl.trim(),
                        port = portInput.toIntOrNull() ?: protocol.defaultPort,
                        username = username.trim(),
                        password = password,
                        startPath = WiiFtpManager.normalizeDirPath(startPath.ifBlank { "/" }),
                        passiveMode = passiveMode
                    )
                    val validationError = CloudNasClient.validateServerConfig(server)
                    if (validationError != null) {
                        errorText = validationError
                    } else {
                        onSave(server)
                    }
                },
                modifier = Modifier.testTag("cloud_save_server_button")
            ) {
                Text(
                    text = stringResource(R.string.action_save),
                    color = wii.accentCyan,
                    fontWeight = FontWeight.Bold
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
