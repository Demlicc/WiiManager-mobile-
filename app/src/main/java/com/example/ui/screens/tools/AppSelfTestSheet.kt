package com.example.ui.screens.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.io.BinaryUtils
import com.example.io.SafTreeHelper
import com.example.model.AppSettings
import com.example.tools.AppSelfTestEngine
import com.example.tools.AppSelfTestEntry
import com.example.tools.AppSelfTestReport
import com.example.tools.AppSelfTestStatus
import com.example.ui.theme.WiiTheme
import kotlinx.coroutines.launch

private val SelfTestPassColor = Color(0xFF22C55E)
private val SelfTestWarnColor = Color(0xFFF59E0B)
private val SelfTestFailColor = Color(0xFFEF4444)
private val SelfTestSkipColor = Color(0xFF94A3B8)

private class OpenWritableSelfTestTree : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        return super.createIntent(context, input).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppSelfTestSheet(
    settings: AppSettings,
    onLogReport: (AppSelfTestReport) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wii = WiiTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedFileUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileLabel by remember { mutableStateOf<String?>(null) }
    var selectedTargetUri by remember { mutableStateOf<Uri?>(null) }
    var selectedTargetLabel by remember { mutableStateOf<String?>(null) }

    var isRunning by remember { mutableStateOf(false) }
    var currentStepLabel by remember { mutableStateOf("") }
    var completedSteps by remember { mutableIntStateOf(0) }
    var totalSteps by remember { mutableIntStateOf(8) }
    var entries by remember { mutableStateOf<List<AppSelfTestEntry>>(emptyList()) }
    var lastReport by remember { mutableStateOf<AppSelfTestReport?>(null) }
    var copiedNotice by remember { mutableStateOf(false) }

    val pickTestFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val meta = AppSelfTestEngine.resolveDocumentMeta(context, uri)
            selectedFileUri = uri
            selectedFileLabel = "${meta.displayName} (${BinaryUtils.formatByteSize(meta.sizeBytes)})"
        }
    }

    val pickTargetFolderLauncher = rememberLauncherForActivityResult(
        contract = OpenWritableSelfTestTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SafTreeHelper.takePersistablePermission(context, uri)
            selectedTargetUri = uri
            selectedTargetLabel = SafTreeHelper.getTreeDisplayName(context, uri)
        }
    }

    val passCount = entries.count { it.status == AppSelfTestStatus.PASS }
    val warnCount = entries.count { it.status == AppSelfTestStatus.WARN }
    val failCount = entries.count { it.status == AppSelfTestStatus.FAIL }
    val skipCount = entries.count { it.status == AppSelfTestStatus.SKIP }

    val runAllTests: () -> Unit = {
        if (!isRunning) {
            isRunning = true
            copiedNotice = false
            completedSteps = 0
            entries = emptyList()
            lastReport = null
            currentStepLabel = ""
            scope.launch {
                val collected = mutableListOf<AppSelfTestEntry>()
                try {
                    val report = AppSelfTestEngine.runAll(
                        context = context,
                        settings = settings,
                        selectedTestFileUri = selectedFileUri,
                        selectedTargetDirUri = selectedTargetUri,
                        onStepStart = { _, total, label ->
                            totalSteps = total
                            currentStepLabel = label
                        },
                        onStepResult = { completed, total, entry ->
                            collected.add(entry)
                            completedSteps = completed
                            totalSteps = total
                            entries = collected.toList()
                        }
                    )
                    entries = report.entries
                    lastReport = report
                    onLogReport(report)
                } finally {
                    isRunning = false
                    currentStepLabel = ""
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isRunning) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .testTag("app_selftest_sheet")
        ) {
            // Fixed Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, bottom = 10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(wii.cyanGlowSubtle)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Verified,
                        contentDescription = null,
                        tint = wii.accentCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_selftest_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.app_selftest_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isRunning) {
                    CircularProgressIndicator(
                        color = wii.accentCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(20.dp)
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = !isRunning,
                    modifier = Modifier.testTag("app_selftest_close_icon")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = wii.tileBorder.copy(alpha = 0.7f))

            // Optional SAF Pickers + Progress + Summary + Monospace Log Console
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // Optional SAF File & Target Folder Pickers
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (wii.isDark) wii.tileSurfaceElevated.copy(alpha = 0.65f) else wii.searchBarFill,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { pickTestFileLauncher.launch(arrayOf("*/*")) },
                                enabled = !isRunning,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selectedFileUri != null) wii.accentCyan else wii.tileBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("app_selftest_pick_file_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.app_selftest_pick_file),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = { pickTargetFolderLauncher.launch(null) },
                                enabled = !isRunning,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selectedTargetUri != null) wii.accentCyan else wii.tileBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("app_selftest_pick_target_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CreateNewFolder,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.app_selftest_pick_target),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (selectedFileLabel != null || selectedTargetLabel != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                selectedFileLabel?.let { label ->
                                    SelectedSafRow(
                                        prefix = stringResource(R.string.app_selftest_selected_file_prefix),
                                        value = label,
                                        enabled = !isRunning,
                                        onClear = {
                                            selectedFileUri = null
                                            selectedFileLabel = null
                                        }
                                    )
                                }
                                selectedTargetLabel?.let { label ->
                                    SelectedSafRow(
                                        prefix = stringResource(R.string.app_selftest_selected_target_prefix),
                                        value = label,
                                        enabled = !isRunning,
                                        onClear = {
                                            selectedTargetUri = null
                                            selectedTargetLabel = null
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Live Progress Bar
                if (isRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = {
                                if (totalSteps > 0) completedSteps.toFloat() / totalSteps.toFloat() else 0f
                            },
                            color = wii.accentCyan,
                            trackColor = wii.tileBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Text(
                            text = if (currentStepLabel.isNotBlank()) {
                                "$completedSteps/$totalSteps • $currentStepLabel"
                            } else {
                                stringResource(R.string.app_selftest_running_status)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = wii.accentCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Real Summary Row: X PASS • Y WARN • Z FAIL • W SKIP
                if (entries.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("app_selftest_summary_row")
                    ) {
                        SummaryStatusPill("$passCount PASS", SelfTestPassColor)
                        SummaryStatusPill("$warnCount WARN", SelfTestWarnColor)
                        SummaryStatusPill("$failCount FAIL", SelfTestFailColor)
                        SummaryStatusPill("$skipCount SKIP", SelfTestSkipColor)
                    }
                }

                // Scrollable Monospace Protocol Console
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (wii.isDark) Color(0xFF0A0E16) else Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 380.dp)
                ) {
                    if (entries.isEmpty() && !isRunning) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_selftest_empty_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                                .testTag("app_selftest_results_list")
                        ) {
                            items(entries, key = { it.id }) { entry ->
                                SelfTestProtocolRow(entry = entry)
                            }
                        }
                    }
                }
            }

            // Fixed Footer
            HorizontalDivider(thickness = 1.dp, color = wii.tileBorder.copy(alpha = 0.7f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Button(
                    onClick = runAllTests,
                    enabled = !isRunning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = wii.accentCyan,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("app_selftest_run_all_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isRunning) R.string.app_selftest_running_status else R.string.app_selftest_run_all
                        ),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = {
                        val text = lastReport?.buildPlainTextReport()
                            ?: entries.joinToString("\n") { it.formatLine() }
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("WiiManagerAppSelfTest", text))
                        copiedNotice = true
                    },
                    enabled = entries.isNotEmpty() && !isRunning,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("app_selftest_copy_report_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (copiedNotice) R.string.selftest_report_copied else R.string.selftest_copy_report
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedSafRow(
    prefix: String,
    value: String,
    enabled: Boolean,
    onClear: () -> Unit
) {
    val wii = WiiTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(wii.cyanGlowSubtle)
            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
    ) {
        Text(
            text = "$prefix: $value",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onClear,
            enabled = enabled
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.action_close),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SummaryStatusPill(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SelfTestProtocolRow(entry: AppSelfTestEntry) {
    val (statusColor, statusIcon) = statusVisuals(entry.status)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = statusColor.copy(alpha = 0.07f),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_selftest_row_${entry.id}")
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = statusIcon,
                contentDescription = entry.status.name,
                tint = statusColor,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(16.dp)
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = entry.formatLine(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    ),
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${entry.durationMs} ms",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontFamily = FontFamily.Monospace,
                    color = statusColor
                )
            }
        }
    }
}

private fun statusVisuals(status: AppSelfTestStatus): Pair<Color, ImageVector> = when (status) {
    AppSelfTestStatus.PASS -> SelfTestPassColor to Icons.Filled.CheckCircle
    AppSelfTestStatus.WARN -> SelfTestWarnColor to Icons.Filled.Warning
    AppSelfTestStatus.FAIL -> SelfTestFailColor to Icons.Filled.Cancel
    AppSelfTestStatus.SKIP -> SelfTestSkipColor to Icons.Filled.RemoveCircleOutline
}
