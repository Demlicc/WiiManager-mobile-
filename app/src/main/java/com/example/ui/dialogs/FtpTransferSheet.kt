package com.example.ui.dialogs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.cloud.CloudNasClient
import com.example.cloud.CloudNasUploadClient
import com.example.cloud.CloudStorageCheckResult
import com.example.cloud.CloudSupportedExtensions
import com.example.cloud.CloudUploadKind
import com.example.cloud.CloudUploadSource
import com.example.ftp.FtpConnectionStatus
import com.example.ftp.FtpErrorKind
import com.example.ftp.FtpPreferences
import com.example.ftp.FtpRemoteEntry
import com.example.ftp.FtpTransferDirection
import com.example.ftp.FtpTransferProgress
import com.example.ftp.PendingFtpUpload
import com.example.ftp.WiiFtpManager
import com.example.io.BinaryUtils
import com.example.model.LogSeverity
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FtpTransferSheet(
    fallbackWiiIp: String,
    targetDriveName: String? = null,
    onDownloadAndConvert: ((java.io.File, String, String) -> Unit)? = null,
    onLogFtpEvent: (LogSeverity, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val wii = WiiTheme.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val ftpManager = remember(context, fallbackWiiIp) {
        WiiFtpManager(
            preferences = FtpPreferences(context),
            onLog = onLogFtpEvent,
            initialFallbackHost = fallbackWiiIp
        )
    }

    DisposableEffect(ftpManager) {
        onDispose {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                ftpManager.disconnect()
            }
        }
    }

    val state by ftpManager.state.collectAsStateWithLifecycle()
    var hostInput by remember { mutableStateOf(state.config.host) }
    var portInput by remember { mutableStateOf(state.config.port.toString()) }
    var userInput by remember { mutableStateOf(state.config.username) }
    var passInput by remember { mutableStateOf(state.config.password) }
    var passiveMode by remember { mutableStateOf(state.config.passiveMode) }
    var showPassword by remember { mutableStateOf(false) }
    var connectionExpanded by remember { mutableStateOf(true) }

    var pendingLargeUpload by remember { mutableStateOf<PendingFtpUpload?>(null) }
    var pendingDeleteEntry by remember { mutableStateOf<FtpRemoteEntry?>(null) }
    var pendingDownloadEntry by remember { mutableStateOf<FtpRemoteEntry?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var localFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var showUploadChooser by remember { mutableStateOf(false) }
    var pendingStructuredUpload by remember { mutableStateOf<PendingCloudUploadRequest?>(null) }
    var isPackagingSaveFolder by remember { mutableStateOf(false) }

    fun cleanupStructuredTemp(req: PendingCloudUploadRequest?) {
        val local = req?.source as? CloudUploadSource.LocalTempFile ?: return
        CloudNasClient.deleteTempFileQuietly(local.file)
    }

    DisposableEffect(Unit) {
        onDispose {
            cleanupStructuredTemp(pendingStructuredUpload)
        }
    }

    // Automatically collapse connection inputs when connected so the remote browser has space
    LaunchedEffect(state.isConnected) {
        if (state.isConnected) {
            connectionExpanded = false
        } else {
            connectionExpanded = true
        }
    }

    fun startUpload(upload: PendingFtpUpload) {
        scope.launch {
            localFeedback = null
            val res = ftpManager.uploadFile(
                context = context,
                sourceUri = upload.uri,
                fileName = upload.fileName,
                totalBytes = upload.sizeBytes
            )
            res.onSuccess { bytes ->
                localFeedback = context.getString(
                    R.string.ftp_upload_success,
                    upload.fileName,
                    BinaryUtils.formatByteSize(bytes)
                ) to false
            }.onFailure { err ->
                localFeedback = if (err is WiiFtpManager.TransferCancelledException) {
                    context.getString(R.string.ftp_transfer_cancelled) to false
                } else {
                    context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                }
            }
        }
    }

    fun startStructuredUpload(request: PendingCloudUploadRequest, targetFolder: String) {
        scope.launch {
            localFeedback = null
            try {
                val res = when (val src = request.source) {
                    is CloudUploadSource.SafDocument -> {
                        ftpManager.uploadFile(
                            context = context,
                            sourceUri = Uri.parse(src.uriString),
                            fileName = src.fileName,
                            totalBytes = src.sizeBytes,
                            targetRemoteDir = targetFolder
                        )
                    }
                    is CloudUploadSource.LocalTempFile -> {
                        ftpManager.uploadLocalFile(
                            localFile = src.file,
                            fileName = src.fileName,
                            targetRemoteDir = targetFolder
                        )
                    }
                }
                res.onSuccess { bytes ->
                    localFeedback = context.getString(
                        R.string.cloud_upload_success,
                        request.source.fileName,
                        BinaryUtils.formatByteSize(bytes),
                        targetFolder
                    ) to false
                }.onFailure { err ->
                    localFeedback = if (err is WiiFtpManager.TransferCancelledException) {
                        context.getString(R.string.ftp_transfer_cancelled) to false
                    } else {
                        context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                    }
                }
            } finally {
                cleanupStructuredTemp(request)
            }
        }
    }

    val ftpSaveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val meta = WiiFtpManager.querySafFileMeta(context, uri)
        pendingStructuredUpload = PendingCloudUploadRequest(
            source = CloudUploadSource.SafDocument(
                uriString = uri.toString(),
                fileName = meta.fileName,
                sizeBytes = meta.sizeBytes
            ),
            kind = CloudUploadKind.GAME_SAVE,
            suggestedTargetFolder = CloudUploadKind.GAME_SAVE.defaultFolderPath
        )
    }

    val ftpSaveFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        isPackagingSaveFolder = true
        localFeedback = null
        scope.launch {
            val handle = CloudNasClient.DownloadHandle()
            val packaged = CloudNasUploadClient.packageSafFolderToTempZip(
                context = context,
                folderTreeUri = treeUri,
                handle = handle,
                onLog = onLogFtpEvent
            )
            isPackagingSaveFolder = false
            packaged.onSuccess { tempZip ->
                pendingStructuredUpload = PendingCloudUploadRequest(
                    source = tempZip,
                    kind = CloudUploadKind.GAME_SAVE,
                    suggestedTargetFolder = CloudUploadKind.GAME_SAVE.defaultFolderPath
                )
            }.onFailure { err ->
                localFeedback = context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
            }
        }
    }

    val ftpGameFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val meta = WiiFtpManager.querySafFileMeta(context, uri)
        if (!CloudSupportedExtensions.isSupported(meta.fileName)) {
            val msg = context.getString(R.string.cloud_upload_unsupported_game, meta.fileName)
            localFeedback = msg to true
            onLogFtpEvent(LogSeverity.WARNING, msg)
            return@rememberLauncherForActivityResult
        }
        val suggestedDir = if (state.currentPath != "/") {
            state.currentPath
        } else {
            CloudUploadKind.GAME_BACKUP.defaultFolderPath
        }
        pendingStructuredUpload = PendingCloudUploadRequest(
            source = CloudUploadSource.SafDocument(
                uriString = uri.toString(),
                fileName = meta.fileName,
                sizeBytes = meta.sizeBytes
            ),
            kind = CloudUploadKind.GAME_BACKUP,
            suggestedTargetFolder = suggestedDir
        )
    }

    val downloadSaverLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri: Uri? ->
        val entry = pendingDownloadEntry
        pendingDownloadEntry = null
        if (destUri == null || entry == null) return@rememberLauncherForActivityResult
        scope.launch {
            localFeedback = null
            val res = ftpManager.downloadFile(context, entry, destUri)
            res.onSuccess { bytes ->
                localFeedback = context.getString(
                    R.string.ftp_download_success,
                    entry.name,
                    BinaryUtils.formatByteSize(bytes)
                ) to false
            }.onFailure { err ->
                localFeedback = if (err is WiiFtpManager.TransferCancelledException) {
                    context.getString(R.string.ftp_transfer_cancelled) to false
                } else {
                    context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                }
            }
        }
    }

    val statusText = when (val st = state.status) {
        FtpConnectionStatus.Disconnected -> stringResource(R.string.ftp_status_disconnected)
        FtpConnectionStatus.Connecting -> stringResource(R.string.ftp_status_connecting)
        is FtpConnectionStatus.Connected -> stringResource(R.string.ftp_status_connected)
        is FtpConnectionStatus.Error -> ftpErrorMessage(st.kind, st.detail)
    }
    val (statusBg, statusFg) = when (state.status) {
        FtpConnectionStatus.Disconnected -> wii.tileSurfaceElevated to MaterialTheme.colorScheme.onSurfaceVariant
        FtpConnectionStatus.Connecting -> wii.cyanGlowSubtle to wii.accentCyan
        is FtpConnectionStatus.Connected -> StatusSuccess.copy(alpha = 0.16f) to StatusSuccess
        is FtpConnectionStatus.Error -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.error
    }

    ModalBottomSheet(
        onDismissRequest = {
            scope.launch {
                ftpManager.disconnect()
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = wii.tileBorder) },
        modifier = Modifier.testTag("ftp_transfer_sheet")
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
                            imageVector = Icons.Filled.Wifi,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ftp_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.ftp_sheet_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MonoTagChip(
                    text = when (state.status) {
                        is FtpConnectionStatus.Connected -> stringResource(R.string.ftp_badge_online)
                        FtpConnectionStatus.Connecting -> "…"
                        is FtpConnectionStatus.Error -> stringResource(R.string.ftp_badge_error)
                        FtpConnectionStatus.Disconnected -> stringResource(R.string.ftp_badge_offline)
                    },
                    containerColor = statusBg,
                    contentColor = statusFg,
                    modifier = Modifier.testTag("ftp_status_badge")
                )
                IconButton(
                    onClick = {
                        scope.launch {
                            ftpManager.disconnect()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.testTag("ftp_close_button")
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

            // Scrollable Body
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 490.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // 1. Connection Settings Card (collapsible once connected)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (state.isConnected) StatusSuccess.copy(alpha = 0.45f) else wii.tileBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { connectionExpanded = !connectionExpanded }
                                .padding(vertical = 2.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.ftp_section_connection),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (state.isConnected) {
                                        val conn = state.status as FtpConnectionStatus.Connected
                                        "${conn.host}:${conn.port} • ${conn.username} • ${if (conn.passiveMode) "PASV" else "ACTIVE"}"
                                    } else {
                                        statusText
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.status is FtpConnectionStatus.Error) {
                                        MaterialTheme.colorScheme.error
                                    } else if (state.isConnected) {
                                        StatusSuccess
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("ftp_status_text")
                                )
                            }
                            Icon(
                                imageVector = if (connectionExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        AnimatedVisibility(visible = connectionExpanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = hostInput,
                                        onValueChange = { hostInput = it },
                                        label = { Text(stringResource(R.string.ftp_field_host)) },
                                        placeholder = { Text("192.168.178.42") },
                                        singleLine = true,
                                        enabled = !state.isBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ftp_host_input")
                                    )
                                    OutlinedTextField(
                                        value = portInput,
                                        onValueChange = { value ->
                                            if (value.length <= 5 && value.all { it.isDigit() }) {
                                                portInput = value
                                            }
                                        },
                                        label = { Text(stringResource(R.string.ftp_field_port)) },
                                        singleLine = true,
                                        enabled = !state.isBusy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier
                                            .width(92.dp)
                                            .testTag("ftp_port_input")
                                    )
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = userInput,
                                        onValueChange = { userInput = it },
                                        label = { Text(stringResource(R.string.ftp_field_username)) },
                                        placeholder = { Text("anonymous") },
                                        singleLine = true,
                                        enabled = !state.isBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ftp_user_input")
                                    )
                                    OutlinedTextField(
                                        value = passInput,
                                        onValueChange = { passInput = it },
                                        label = { Text(stringResource(R.string.ftp_field_password)) },
                                        singleLine = true,
                                        enabled = !state.isBusy,
                                        visualTransformation = if (showPassword) {
                                            VisualTransformation.None
                                        } else {
                                            PasswordVisualTransformation()
                                        },
                                        trailingIcon = {
                                            IconButton(onClick = { showPassword = !showPassword }) {
                                                Icon(
                                                    imageVector = if (showPassword) {
                                                        Icons.Filled.VisibilityOff
                                                    } else {
                                                        Icons.Filled.Visibility
                                                    },
                                                    contentDescription = stringResource(R.string.ftp_toggle_password),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ftp_password_input")
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.ftp_passive_mode_title),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(R.string.ftp_passive_mode_subtitle),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = passiveMode,
                                        enabled = !state.isBusy,
                                        onCheckedChange = { checked ->
                                            passiveMode = checked
                                            ftpManager.updateConfig { it.copy(passiveMode = checked) }
                                        },
                                        modifier = Modifier.testTag("ftp_passive_switch")
                                    )
                                }
                            }
                        }

                        // Connect / Disconnect button
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (state.isConnected) {
                                WiiChannelOutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            localFeedback = null
                                            ftpManager.disconnect()
                                        }
                                    },
                                    enabled = state.transfer == null,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ftp_disconnect_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.LinkOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.ftp_btn_disconnect),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            } else {
                                WiiChannelButton(
                                    onClick = {
                                        val parsedPort = portInput.trim().toIntOrNull() ?: 0
                                        val cfg = state.config.copy(
                                            host = hostInput.trim(),
                                            port = parsedPort,
                                            username = userInput.trim(),
                                            password = passInput,
                                            passiveMode = passiveMode
                                        )
                                        scope.launch {
                                            localFeedback = null
                                            ftpManager.connect(cfg)
                                        }
                                    },
                                    accented = true,
                                    enabled = state.status !is FtpConnectionStatus.Connecting,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ftp_connect_button")
                                ) {
                                    if (state.status is FtpConnectionStatus.Connecting) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.ftp_status_connecting),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Link,
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.ftp_btn_connect),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Active Transfer Progress Card
                state.transfer?.let { progress ->
                    FtpTransferProgressCard(
                        progress = progress,
                        onCancel = { ftpManager.cancelCurrentTransfer() }
                    )
                }

                // 3. Feedback Banner (Upload/Download/Folder/Delete result or error)
                val bannerText = localFeedback?.first ?: state.statusBannerMessage
                val bannerIsErr = localFeedback?.second ?: state.statusBannerIsError
                if (!bannerText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (bannerIsErr) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                        } else {
                            StatusSuccess.copy(alpha = 0.14f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (bannerIsErr) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else StatusSuccess.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (bannerIsErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // 4. Compact Remote File Browser
                if (state.isConnected) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ftp_remote_browser")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Toolbar: Up (..), Path, Refresh, New Folder
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                IconButton(
                                    onClick = { scope.launch { ftpManager.navigateUp() } },
                                    enabled = state.currentPath != "/" && !state.isBusy,
                                    modifier = Modifier.testTag("ftp_nav_up_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.ftp_btn_parent_folder),
                                        tint = if (state.currentPath != "/") wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Text(
                                    text = state.currentPath,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("ftp_current_path_text")
                                )

                                IconButton(
                                    onClick = { scope.launch { ftpManager.refreshDirectory() } },
                                    enabled = !state.isBusy,
                                    modifier = Modifier.testTag("ftp_refresh_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.action_rescan),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        newFolderName = ""
                                        showCreateFolderDialog = true
                                    },
                                    enabled = !state.isBusy,
                                    modifier = Modifier.testTag("ftp_new_folder_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CreateNewFolder,
                                        contentDescription = stringResource(R.string.ftp_btn_new_folder),
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = wii.tileBorder)

                            if (state.isLoadingDirectory) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(120.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = wii.accentCyan,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            } else if (state.entries.isEmpty()) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 26.dp, horizontal = 16.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.ftp_empty_folder),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                ) {
                                    items(
                                        items = state.entries,
                                        key = { "${it.isDirectory}_${it.fullPath}" }
                                    ) { entry ->
                                        val canConvert = !entry.isDirectory &&
                                            onDownloadAndConvert != null &&
                                            CloudSupportedExtensions.isSupported(entry.name)
                                        FtpRemoteEntryRow(
                                            entry = entry,
                                            enabled = !state.isBusy,
                                            showConvertAction = canConvert,
                                            onOpenFolder = {
                                                scope.launch { ftpManager.openFolder(entry) }
                                            },
                                            onDownloadAndConvert = {
                                                if (targetDriveName.isNullOrBlank()) {
                                                    val msg = context.getString(R.string.cloud_error_no_target_drive)
                                                    localFeedback = msg to true
                                                    onLogFtpEvent(LogSeverity.WARNING, msg)
                                                } else {
                                                    when (val check = CloudNasClient.checkCacheSpace(context, entry.sizeBytes)) {
                                                        is CloudStorageCheckResult.InsufficientSpace -> {
                                                            val msg = context.getString(
                                                                R.string.cloud_error_insufficient_space,
                                                                BinaryUtils.formatByteSize(check.requiredBytes),
                                                                BinaryUtils.formatByteSize(check.availableBytes)
                                                            )
                                                            localFeedback = msg to true
                                                            onLogFtpEvent(LogSeverity.WARNING, "FTP cache check failed: $msg")
                                                        }
                                                        is CloudStorageCheckResult.EnoughSpace -> {
                                                            scope.launch {
                                                                localFeedback = null
                                                                val res = ftpManager.downloadFileToTemp(context, entry)
                                                                res.onSuccess { tempFile ->
                                                                    onDownloadAndConvert?.invoke(tempFile, entry.name, "FTP")
                                                                    localFeedback = context.getString(
                                                                        R.string.cloud_convert_queued,
                                                                        entry.name,
                                                                        targetDriveName
                                                                    ) to false
                                                                }.onFailure { err ->
                                                                    localFeedback = if (err is WiiFtpManager.TransferCancelledException) {
                                                                        context.getString(R.string.ftp_transfer_cancelled) to false
                                                                    } else {
                                                                        context.getString(R.string.ftp_transfer_failed, err.message ?: "I/O") to true
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            onDownloadFile = {
                                                pendingDownloadEntry = entry
                                                downloadSaverLauncher.launch(entry.name)
                                            },
                                            onDeleteFile = {
                                                pendingDeleteEntry = entry
                                            }
                                        )
                                        HorizontalDivider(color = wii.tileBorder.copy(alpha = 0.55f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Fixed Footer with Upload actions (when connected) or Close (when disconnected)
            HorizontalDivider(color = wii.tileBorder)
            if (state.isConnected) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    WiiChannelButton(
                        onClick = { showUploadChooser = true },
                        accented = true,
                        enabled = !state.isBusy && !isPackagingSaveFolder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .testTag("ftp_upload_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Upload,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.cloud_btn_upload_save_or_game),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    WiiChannelOutlinedButton(
                        onClick = { ftpGameFileLauncher.launch(arrayOf("*/*")) },
                        enabled = !state.isBusy && !isPackagingSaveFolder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .testTag("ftp_upload_game_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VideogameAsset,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.ftp_btn_send_game),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    WiiChannelOutlinedButton(
                        onClick = {
                            scope.launch {
                                ftpManager.disconnect()
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }

    // Large File Warning Dialog (> 100 MB)
    pendingLargeUpload?.let { largeFile ->
        AlertDialog(
            onDismissRequest = { pendingLargeUpload = null },
            icon = {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = StatusWarning
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.ftp_large_file_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.ftp_large_file_message,
                        BinaryUtils.formatByteSize(largeFile.sizeBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toSend = largeFile
                        pendingLargeUpload = null
                        startUpload(toSend)
                    },
                    modifier = Modifier.testTag("ftp_large_file_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.ftp_btn_send_anyway),
                        color = wii.accentCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingLargeUpload = null },
                    modifier = Modifier.testTag("ftp_large_file_cancel_button")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showUploadChooser) {
        val conn = state.status as? FtpConnectionStatus.Connected
        val targetLabel = if (conn != null) "FTP (${conn.host}:${conn.port})" else "FTP"
        UploadKindChooserDialog(
            targetLabel = targetLabel,
            onPickSaveFile = {
                showUploadChooser = false
                ftpSaveFileLauncher.launch(arrayOf("*/*"))
            },
            onPickSaveFolder = {
                showUploadChooser = false
                ftpSaveFolderLauncher.launch(null)
            },
            onPickGameFile = {
                showUploadChooser = false
                ftpGameFileLauncher.launch(arrayOf("*/*"))
            },
            onDismiss = { showUploadChooser = false }
        )
    }

    pendingStructuredUpload?.let { req ->
        ConfirmCloudUploadDialog(
            request = req,
            onConfirm = { targetFolder ->
                pendingStructuredUpload = null
                startStructuredUpload(req, targetFolder)
            },
            onDismiss = {
                cleanupStructuredTemp(req)
                pendingStructuredUpload = null
            }
        )
    }

    // Create Folder Dialog
    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.ftp_new_folder_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text(stringResource(R.string.ftp_new_folder_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ftp_new_folder_input")
                )
            },
            confirmButton = {
                TextButton(
                    enabled = WiiFtpManager.isValidRemoteName(newFolderName.trim()),
                    onClick = {
                        val folder = newFolderName.trim()
                        showCreateFolderDialog = false
                        scope.launch {
                            localFeedback = null
                            val ok = ftpManager.createFolder(folder)
                            if (ok) {
                                localFeedback = context.getString(R.string.ftp_folder_created, folder) to false
                            }
                        }
                    },
                    modifier = Modifier.testTag("ftp_new_folder_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.ftp_btn_create),
                        color = wii.accentCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Delete Remote File Confirmation Dialog
    pendingDeleteEntry?.let { fileToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteEntry = null },
            title = {
                Text(
                    text = stringResource(R.string.ftp_delete_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.ftp_delete_message, fileToDelete.name)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = fileToDelete
                        pendingDeleteEntry = null
                        scope.launch {
                            localFeedback = null
                            val ok = ftpManager.deleteRemoteFile(target)
                            if (ok) {
                                localFeedback = context.getString(R.string.ftp_delete_success, target.name) to false
                            }
                        }
                    },
                    modifier = Modifier.testTag("ftp_delete_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.ftp_btn_delete),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEntry = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun FtpTransferProgressCard(
    progress: FtpTransferProgress,
    onCancel: () -> Unit
) {
    val wii = WiiTheme.colors
    val directionLabel = if (progress.direction == FtpTransferDirection.UPLOAD) {
        stringResource(R.string.ftp_transfer_uploading)
    } else {
        stringResource(R.string.ftp_transfer_downloading)
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = wii.cyanGlowSubtle,
        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ftp_transfer_progress_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MonoTagChip(
                    text = directionLabel,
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                val transferredStr = BinaryUtils.formatByteSize(progress.bytesTransferred)
                val totalStr = if (progress.totalBytes > 0L) {
                    BinaryUtils.formatByteSize(progress.totalBytes)
                } else {
                    "?"
                }
                Text(
                    text = "$transferredStr / $totalStr",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurface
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
                onClick = onCancel,
                enabled = !progress.isCancelling,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ftp_cancel_transfer_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Cancel,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun FtpRemoteEntryRow(
    entry: FtpRemoteEntry,
    enabled: Boolean,
    showConvertAction: Boolean,
    onOpenFolder: () -> Unit,
    onDownloadAndConvert: () -> Unit,
    onDownloadFile: () -> Unit,
    onDeleteFile: () -> Unit
) {
    val wii = WiiTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (entry.isDirectory && enabled) {
                    Modifier.clickable(onClick = onOpenFolder)
                } else {
                    Modifier
                }
            )
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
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
                    text = BinaryUtils.formatByteSize(entry.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!entry.isDirectory) {
            if (showConvertAction) {
                IconButton(
                    onClick = onDownloadAndConvert,
                    enabled = enabled,
                    modifier = Modifier.testTag("ftp_convert_file_${entry.name}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SwapHoriz,
                        contentDescription = stringResource(R.string.cloud_btn_download_and_convert),
                        tint = StatusSuccess,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onDownloadFile,
                enabled = enabled,
                modifier = Modifier.testTag("ftp_download_file_${entry.name}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = stringResource(R.string.ftp_btn_download),
                    tint = wii.accentCyan,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onDeleteFile,
                enabled = enabled,
                modifier = Modifier.testTag("ftp_delete_file_${entry.name}")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.ftp_btn_delete),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun ftpErrorMessage(kind: FtpErrorKind, detail: String?): String {
    val base = when (kind) {
        FtpErrorKind.INVALID_HOST -> stringResource(R.string.ftp_error_invalid_host)
        FtpErrorKind.INVALID_PORT -> stringResource(R.string.ftp_error_invalid_port)
        FtpErrorKind.TIMEOUT -> stringResource(R.string.ftp_error_timeout)
        FtpErrorKind.CONNECTION_REFUSED -> stringResource(R.string.ftp_error_refused)
        FtpErrorKind.UNKNOWN_HOST -> stringResource(R.string.ftp_error_unknown_host)
        FtpErrorKind.LOGIN_FAILED -> stringResource(R.string.ftp_error_login_failed)
        FtpErrorKind.IO_ERROR -> stringResource(R.string.ftp_error_io)
    }
    return if (!detail.isNullOrBlank() && kind == FtpErrorKind.IO_ERROR) {
        "$base ($detail)"
    } else {
        base
    }
}
