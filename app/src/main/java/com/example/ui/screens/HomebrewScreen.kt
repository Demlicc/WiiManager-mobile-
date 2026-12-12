package com.example.ui.screens

import android.net.Uri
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.io.BinaryUtils
import com.example.model.BackupJob
import com.example.model.HomebrewApp
import com.example.model.HomebrewCatalogState
import com.example.model.HomebrewCategory
import com.example.model.JobStatus
import com.example.ui.components.MonoTagChip
import com.example.ui.theme.StatusSuccess
import com.example.viewmodel.HomebrewUiState

@Composable
fun HomebrewScreen(
    uiState: HomebrewUiState,
    targetDriveUri: String?,
    targetDriveName: String?,
    onEnsureLoaded: () -> Unit,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onCategoryChange: (HomebrewCategory) -> Unit,
    onPickTargetDrive: () -> Unit,
    onInstallApp: (HomebrewApp, Uri, String) -> Unit,
    onInstallCustomZip: (String, String, Uri, String) -> Unit,
    onPickCustomDestAndInstall: ((Uri, String) -> Unit) -> Unit,
    onCancelJob: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onEnsureLoaded()
    }

    var showCustomZipDialog by remember { mutableStateOf(false) }

    val activeOrFailedJobs = remember(uiState.homebrewJobsBySlug) {
        uiState.homebrewJobsBySlug.values.filter {
            it.status == JobStatus.RUNNING || it.status == JobStatus.QUEUED || it.status == JobStatus.FAILED
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))

        // Top Bar: Target Drive + Custom URL + Refresh
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onPickTargetDrive,
                modifier = Modifier
                    .weight(1f)
                    .testTag("homebrew_target_drive_button")
            ) {
                Icon(Icons.Filled.Usb, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = targetDriveName?.let { "$it/apps/" } ?: "Ziel-Ordner wählen (SD/USB)",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalButton(
                onClick = { showCustomZipDialog = true },
                modifier = Modifier.testTag("homebrew_custom_zip_button")
            ) {
                Icon(Icons.Filled.Link, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(".ZIP / .WII")
            }

            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("homebrew_refresh_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Open Shop Channel aktualisieren")
            }
        }

        // Live Homebrew Download / Error Status Banner directly visible inside HomebrewScreen
        if (activeOrFailedJobs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            activeOrFailedJobs.take(2).forEach { job ->
                HomebrewJobBanner(
                    job = job,
                    onCancel = { onCancelJob(job.id) }
                )
                Spacer(Modifier.height(6.dp))
            }
        }

        // Search Bar
        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Open Shop Channel durchsuchen (USB Loader, Nintendont…)") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (uiState.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Suche leeren")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .testTag("homebrew_search_input")
        )

        // Category Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(HomebrewCategory.entries) { cat ->
                FilterChip(
                    selected = uiState.selectedCategory == cat,
                    onClick = { onCategoryChange(cat) },
                    label = { Text(cat.label) }
                )
            }
        }

        when (val catalog = uiState.catalogState) {
            is HomebrewCatalogState.Loading -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Lade Open Shop Channel v3 Katalog…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is HomebrewCatalogState.Error -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = "Katalog nicht erreichbar",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = catalog.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = onRefresh) {
                            Text("Erneut verbinden")
                        }
                    }
                }
            }

            is HomebrewCatalogState.Success -> {
                Text(
                    text = "${uiState.visibleApps.size} Homebrew-App(s) • Ziel: ${targetDriveName ?: "bei Download wählen"}/apps/<slug>/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(uiState.visibleApps, key = { it.slug }) { app ->
                        val job = uiState.homebrewJobsBySlug[app.slug]
                        HomebrewAppCard(
                            app = app,
                            job = job,
                            onInstall = {
                                if (targetDriveUri != null) {
                                    onInstallApp(
                                        app,
                                        Uri.parse(targetDriveUri),
                                        targetDriveName ?: "Target Drive"
                                    )
                                } else {
                                    onPickCustomDestAndInstall { uri, name ->
                                        onInstallApp(app, uri, name)
                                    }
                                }
                            },
                            onCancel = {
                                job?.let { onCancelJob(it.id) }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showCustomZipDialog) {
        CustomHomebrewZipDialog(
            targetDriveUri = targetDriveUri,
            targetDriveName = targetDriveName,
            onDismiss = { showCustomZipDialog = false },
            onPickDest = onPickCustomDestAndInstall,
            onConfirm = { slug, url, uri, name ->
                onInstallCustomZip(slug, url, uri, name)
                showCustomZipDialog = false
            }
        )
    }
}

@Composable
private fun HomebrewJobBanner(
    job: BackupJob,
    onCancel: () -> Unit
) {
    val isError = job.status == JobStatus.FAILED
    Surface(
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isError) {
                        "Fehler bei ${job.title}"
                    } else {
                        "${job.title}: ${job.currentFileName.ifBlank { job.stageDescription }}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!job.status.isTerminal) {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Filled.Cancel,
                            contentDescription = "Abbrechen",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (isError) {
                Text(
                    text = job.errorMessage ?: "Download oder Entpacken fehlgeschlagen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            } else {
                LinearProgressIndicator(
                    progress = { job.progressFraction },
                    modifier = Modifier.fillMaxWidth()
                )
                val pct = (job.progressFraction * 100f).toInt()
                Text(
                    text = "$pct% • ${BinaryUtils.formatByteSize(job.bytesProcessed)} / ${BinaryUtils.formatByteSize(job.totalBytes)} • ${BinaryUtils.formatSpeed(job.speedBytesPerSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun HomebrewAppCard(
    app: HomebrewApp,
    job: BackupJob?,
    onInstall: () -> Unit,
    onCancel: () -> Unit
) {
    val isActive = job != null && !job.status.isTerminal
    val isFailed = job?.status == JobStatus.FAILED
    val isCompleted = job?.status == JobStatus.COMPLETED

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                isCompleted -> StatusSuccess.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("homebrew_card_${app.slug}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = 88.dp, height = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Extension,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(22.dp)
                    )
                    if (app.iconUrl != null) {
                        AsyncImage(
                            model = app.iconUrl,
                            contentDescription = "${app.name} icon",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${app.author} • v${app.version}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.shortDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MonoTagChip(
                            text = app.category.label.uppercase(),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        if (app.archiveSizeBytes > 0L) {
                            MonoTagChip(
                                text = BinaryUtils.formatByteSize(app.archiveSizeBytes),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))

                if (isActive) {
                    OutlinedButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("cancel_homebrew_${app.slug}")
                    ) {
                        Icon(Icons.Filled.Cancel, contentDescription = "Abbrechen ${app.name}")
                    }
                } else {
                    FilledTonalButton(
                        onClick = onInstall,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("install_homebrew_${app.slug}")
                    ) {
                        Icon(
                            imageVector = if (isFailed) Icons.Filled.Refresh else Icons.Filled.Download,
                            contentDescription = "Install ${app.name}"
                        )
                    }
                }
            }

            if (isActive && job != null) {
                LinearProgressIndicator(
                    progress = { job.progressFraction },
                    modifier = Modifier.fillMaxWidth()
                )
                val pct = (job.progressFraction * 100f).toInt()
                Text(
                    text = "${job.currentFileName.ifBlank { job.stageDescription }} • $pct% (${BinaryUtils.formatSpeed(job.speedBytesPerSec)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (isFailed && job != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = job.errorMessage ?: "Download fehlgeschlagen",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (isCompleted && job != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = job.resultSummary ?: "Installiert in /apps/${app.slug}/",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusSuccess,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomHomebrewZipDialog(
    targetDriveUri: String?,
    targetDriveName: String?,
    onDismiss: () -> Unit,
    onPickDest: ((Uri, String) -> Unit) -> Unit,
    onConfirm: (String, String, Uri, String) -> Unit
) {
    var slugText by remember { mutableStateOf("") }
    var urlText by remember { mutableStateOf("") }
    var destUri by remember { mutableStateOf(targetDriveUri?.let { Uri.parse(it) }) }
    var destName by remember { mutableStateOf(targetDriveName ?: "Kein Ordner gewählt") }

    val canSubmit = urlText.trim().let { it.startsWith("http://") || it.startsWith("https://") } && destUri != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Homebrew / .wii / .wad Download") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Unterstützt direkte .zip-, .wii-, .wad- und .dol-Links inklusive Retry, Range-Resume & atomarem Schreiben.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = slugText,
                    onValueChange = { slugText = it },
                    label = { Text("App- / Paketname (z. B. usbloader_gx)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Direkte HTTPS/HTTP-URL (.zip / .wii / .wad)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Ziel: $destName (${slugText.ifBlank { "Dateiname aus URL" }})",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        onPickDest { uri, name ->
                            destUri = uri
                            destName = name
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Ziel-Laufwerk wählen (SAF)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(slugText, urlText, destUri!!, destName) },
                enabled = canSubmit
            ) {
                Text("Herunterladen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        }
    )
}
