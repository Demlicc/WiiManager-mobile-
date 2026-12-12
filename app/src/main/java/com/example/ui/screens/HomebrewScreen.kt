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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.io.BinaryUtils
import com.example.model.HomebrewApp
import com.example.model.HomebrewCatalogState
import com.example.model.HomebrewCategory
import com.example.ui.components.MonoTagChip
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
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onEnsureLoaded()
    }

    var showCustomZipDialog by remember { mutableStateOf(false) }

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
                    text = targetDriveName?.let { "$it/apps/" } ?: "Select SD / USB Target",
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
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh Open Shop Channel")
            }
        }

        // Search Bar
        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search Open Shop Channel (USB Loader, Nintendont…)") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (uiState.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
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
                            text = "Fetching Open Shop Channel v3 catalog…",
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
                            text = "Catalog Unavailable",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = catalog.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = onRefresh) {
                            Text("Retry Connection")
                        }
                    }
                }
            }

            is HomebrewCatalogState.Success -> {
                Text(
                    text = "${uiState.visibleApps.size} homebrew app(s) • Extracts to /apps/<slug>/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(uiState.visibleApps, key = { it.slug }) { app ->
                        HomebrewAppCard(
                            app = app,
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
private fun HomebrewAppCard(
    app: HomebrewApp,
    onInstall: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("homebrew_card_${app.slug}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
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

            FilledTonalButton(
                onClick = onInstall,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("install_homebrew_${app.slug}")
            ) {
                Icon(Icons.Filled.Download, contentDescription = "Install ${app.name}")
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
    var destName by remember { mutableStateOf(targetDriveName ?: "No folder selected") }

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
