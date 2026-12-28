package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.BinaryUtils
import com.example.model.BackupJob
import com.example.model.JobStatus
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiTheme

@Composable
fun QueueScreen(
    jobs: List<BackupJob>,
    onCancelJob: (String) -> Unit,
    onClearFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.queue_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    val activeCount = jobs.count { !it.status.isTerminal }
                    Text(
                        text = "$activeCount • ${jobs.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (jobs.any { it.status.isTerminal }) {
                    TextButton(
                        onClick = onClearFinished,
                        modifier = Modifier.testTag("clear_finished_jobs_button")
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.queue_clear_finished))
                    }
                }
            }

            if (jobs.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 32.dp)
                ) {
                    Card(
                        shape = WiiChannelShape,
                        colors = CardDefaults.cardColors(containerColor = wii.tileSurface),
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier
                            .widthIn(max = 380.dp)
                            .fillMaxWidth()
                            .testTag("queue_empty_card")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.HourglassTop,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = stringResource(R.string.queue_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(jobs, key = { it.id }) { job ->
                        JobCard(job = job, onCancel = { onCancelJob(job.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun JobCard(
    job: BackupJob,
    onCancel: () -> Unit
) {
    val wii = WiiTheme.colors
    val borderColor = when (job.status) {
        JobStatus.RUNNING -> wii.accentCyan.copy(alpha = 0.65f)
        JobStatus.COMPLETED -> StatusSuccess.copy(alpha = 0.45f)
        JobStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        else -> wii.tileBorder
    }

    Card(
        shape = WiiChannelShape,
        colors = CardDefaults.cardColors(containerColor = wii.tileSurface.copy(alpha = if (wii.isDark) 0.94f else 0.92f)),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("job_card_${job.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${job.title} [${job.gameId}]",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val opText = when {
                        job.id.startsWith("demo_sim_") -> stringResource(R.string.demo_sim_op_label)
                        job.operation == com.example.model.JobOperationType.COPY_RAW_UNMODIFIED ->
                            stringResource(R.string.queue_op_copy_raw)
                        job.operation == com.example.model.JobOperationType.EXTRACT_RETRO_ZIP ->
                            stringResource(R.string.queue_op_extract_zip)
                        job.operation == com.example.model.JobOperationType.TRANSFER_ORGANIZED ->
                            stringResource(R.string.queue_op_transfer)
                        job.operation == com.example.model.JobOperationType.WIILOAD_SEND ->
                            stringResource(R.string.wiiload_op_label)
                        else -> job.operation.label
                    }
                    Text(
                        text = "$opText • ${job.sourceSummary} → ${job.targetSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                JobStatusBadge(job.status)
            }

            if (job.status == JobStatus.RUNNING) {
                val hasKnownTotal = job.totalBytes > 0L
                if (hasKnownTotal) {
                    LinearProgressIndicator(
                        progress = { job.progressFraction },
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val leftText = if (hasKnownTotal) {
                        val pct = (job.progressFraction * 100f).toInt()
                        "$pct% • ${BinaryUtils.formatByteSize(job.bytesProcessed)} / ${BinaryUtils.formatByteSize(job.totalBytes)}"
                    } else {
                        stringResource(
                            R.string.homebrew_progress_downloaded_only,
                            BinaryUtils.formatByteSize(job.bytesProcessed)
                        )
                    }
                    val rightText = if (hasKnownTotal) {
                        "${BinaryUtils.formatSpeed(job.speedBytesPerSec)} • ETA ${BinaryUtils.formatEta(job.etaSeconds)}"
                    } else {
                        BinaryUtils.formatSpeed(job.speedBytesPerSec)
                    }
                    Text(
                        text = leftText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = rightText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (job.stageDescription.isNotBlank()) {
                Text(
                    text = job.stageDescription,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            job.resultSummary?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusSuccess
                )
            }

            job.errorMessage?.let { err ->
                Text(
                    text = stringResource(R.string.queue_error_prefix, err),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (!job.status.isTerminal) {
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    WiiChannelOutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("cancel_job_${job.id}")
                    ) {
                        Icon(Icons.Filled.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.queue_cancel_cleanup))
                    }
                }
            }
        }
    }
}

@Composable
private fun JobStatusBadge(status: JobStatus) {
    val wii = WiiTheme.colors
    when (status) {
        JobStatus.RUNNING -> MonoTagChip(
            text = stringResource(R.string.queue_status_running).uppercase(),
            containerColor = wii.wiiBadgeContainer,
            contentColor = wii.wiiBadgeAccent
        )
        JobStatus.QUEUED -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.HourglassTop, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(4.dp))
            MonoTagChip(
                text = stringResource(R.string.queue_status_pending).uppercase(),
                containerColor = wii.tileSurfaceElevated,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        JobStatus.COMPLETED -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = StatusSuccess)
            Spacer(Modifier.width(4.dp))
            MonoTagChip(
                text = stringResource(R.string.queue_status_completed).uppercase(),
                containerColor = wii.homebrewBadgeContainer,
                contentColor = wii.homebrewBadgeAccent
            )
        }
        JobStatus.CANCELLED -> MonoTagChip(
            text = stringResource(R.string.queue_status_cancelled).uppercase(),
            containerColor = wii.retroBadgeContainer,
            contentColor = wii.retroBadgeAccent
        )
        JobStatus.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(4.dp))
            MonoTagChip(
                text = stringResource(R.string.queue_status_failed).uppercase(),
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
