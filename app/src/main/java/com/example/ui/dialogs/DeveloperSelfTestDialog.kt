package com.example.ui.dialogs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.AppSettings
import com.example.tools.DeveloperSelfTestRunner
import com.example.tools.SelfTestResult
import com.example.tools.SelfTestStatus
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import kotlinx.coroutines.launch

@Composable
fun DeveloperSelfTestDialog(
    settings: AppSettings,
    onLogSummary: (passCount: Int, warnCount: Int, failCount: Int, detail: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wii = WiiTheme.colors

    var isRunning by remember { mutableStateOf(false) }
    var progressCompleted by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(15) }
    var results by remember { mutableStateOf<List<SelfTestResult>>(emptyList()) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var copiedNotice by remember { mutableStateOf(false) }

    val passCount = results.count { it.status == SelfTestStatus.PASS }
    val warnCount = results.count { it.status == SelfTestStatus.WARN }
    val failCount = results.count { it.status == SelfTestStatus.FAIL }

    val runTests = {
        if (!isRunning) {
            isRunning = true
            copiedNotice = false
            progressCompleted = 0
            results = emptyList()
            expandedIds = emptySet()
            scope.launch {
                val collected = mutableListOf<SelfTestResult>()
                try {
                    val finalResults = DeveloperSelfTestRunner.runAll(
                        context = context,
                        settings = settings,
                        onProgress = { completed, total, latest ->
                            collected.add(latest)
                            progressCompleted = completed
                            progressTotal = total
                            results = collected.toList()
                            if (latest.status != SelfTestStatus.PASS) {
                                expandedIds = expandedIds + latest.id
                            }
                        }
                    )
                    results = finalResults
                    val p = finalResults.count { it.status == SelfTestStatus.PASS }
                    val w = finalResults.count { it.status == SelfTestStatus.WARN }
                    val f = finalResults.count { it.status == SelfTestStatus.FAIL }
                    onLogSummary(p, w, f, DeveloperSelfTestRunner.buildReportText(finalResults))
                } finally {
                    isRunning = false
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isRunning) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, wii.tileBorder),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .widthIn(max = 580.dp)
                .fillMaxHeight(0.88f)
                .testTag("developer_selftest_dialog")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Fixed Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Filled.Science,
                        contentDescription = null,
                        tint = wii.accentCyan,
                        modifier = Modifier.size(26.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.selftest_dialog_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (results.isNotEmpty()) {
                                stringResource(R.string.selftest_summary_format, passCount, warnCount, failCount)
                            } else {
                                stringResource(R.string.selftest_dialog_subtitle)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                failCount > 0 -> MaterialTheme.colorScheme.error
                                warnCount > 0 -> StatusWarning
                                passCount > 0 -> StatusSuccess
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (results.isNotEmpty()) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.testTag("selftest_summary_text")
                        )
                    }
                    if (isRunning) {
                        CircularProgressIndicator(
                            color = wii.accentCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (isRunning) {
                    LinearProgressIndicator(
                        progress = {
                            if (progressTotal > 0) progressCompleted.toFloat() / progressTotal.toFloat() else 0f
                        },
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                }

                // Scrollable Results List
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (results.isEmpty() && !isRunning) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = wii.tileSurfaceElevated,
                                border = BorderStroke(1.dp, wii.tileBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.selftest_empty_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }

                    items(results, key = { it.id }) { item ->
                        val isExpanded = item.id in expandedIds
                        val (statusIcon, statusColor) = when (item.status) {
                            SelfTestStatus.PASS -> Icons.Filled.CheckCircle to StatusSuccess
                            SelfTestStatus.WARN -> Icons.Filled.Warning to StatusWarning
                            SelfTestStatus.FAIL -> Icons.Filled.Cancel to MaterialTheme.colorScheme.error
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (item.status == SelfTestStatus.FAIL) {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                } else {
                                    wii.tileBorder
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    expandedIds = if (isExpanded) expandedIds - item.id else expandedIds + item.id
                                }
                                .testTag("selftest_item_${item.id}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = item.status.name,
                                        tint = statusColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.category.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = wii.accentCyan
                                        )
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "${item.durationMs} ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                AnimatedVisibility(visible = isExpanded) {
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp, start = 28.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = wii.tileBorder)

                // Fixed Footer Actions
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = runTests,
                        enabled = !isRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = wii.accentCyan,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("selftest_run_all_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isRunning) {
                                stringResource(R.string.selftest_running_label)
                            } else {
                                stringResource(R.string.selftest_run_all)
                            },
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val text = DeveloperSelfTestRunner.buildReportText(results)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("WiiManagerSelfTest", text))
                            copiedNotice = true
                        },
                        enabled = results.isNotEmpty() && !isRunning,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("selftest_copy_report_button")
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (copiedNotice) R.string.selftest_report_copied else R.string.selftest_copy_report
                            ),
                            maxLines = 1
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isRunning,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }
}
