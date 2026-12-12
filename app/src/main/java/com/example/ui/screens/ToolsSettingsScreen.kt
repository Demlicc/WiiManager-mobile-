package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.NativeDiscCodec
import com.example.model.AppSettings
import com.example.model.DiscFormat
import com.example.model.MountedFolder
import com.example.model.SplitPreset
import com.example.muzei.TinyWiiCoverArtProvider
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsSettingsScreen(
    settings: AppSettings,
    cachedCoversCount: Int,
    onMountFolder: () -> Unit,
    onPickTargetDrive: () -> Unit,
    onSetMountAsTarget: (MountedFolder) -> Unit,
    onRemoveMount: (String) -> Unit,
    onUpdateSplitPreset: (SplitPreset, Int?) -> Unit,
    onUpdateConversionOptions: (Boolean, Boolean, Int, Int) -> Unit,
    onFetchAllCovers: () -> Unit,
    onSyncMuzei: () -> Unit,
    onOpenMuzei: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val originalRepoUrl = stringResource(R.string.credits_original_url)
    var customMbText by remember(settings.customSplitSizeMb) {
        mutableStateOf(settings.customSplitSizeMb.toString())
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Tools & Einstellungen", style = MaterialTheme.typography.titleLarge)

        // Mounted SAF Locations & Target Drive
        SectionCard(title = "SAF Storage Mounts & Target Drive") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onMountFolder,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Mount Folder")
                }
                OutlinedButton(
                    onClick = onPickTargetDrive,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Usb, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Set Target Drive")
                }
            }

            Text(
                text = "Active Target Drive: ${settings.targetDriveName ?: "None selected"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )

            if (settings.mountedFolders.isEmpty()) {
                Text(
                    text = "No SAF folders mounted yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                HorizontalDivider()
                settings.mountedFolders.forEach { folder ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folder.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = folder.uriString,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (settings.targetDriveUri != folder.uriString) {
                            TextButton(onClick = { onSetMountAsTarget(folder) }) {
                                Text("Use as Target")
                            }
                        }
                        IconButton(onClick = { onRemoveMount(folder.uriString) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Unmount ${folder.displayName}")
                        }
                    }
                }
            }
        }

        // GameTDB Covers & Muzei Live Wallpaper Integration
        SectionCard(title = "Game-Cover & Muzei Live Wallpaper") {
            Text(
                text = "Lokal gecachte GameTDB-Cover: $cachedCoversCount Spiel(e)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Cover werden automatisch anhand der GAMEID und Region von GameTDB geladen und stehen offline sowie über den integrierten MuzeiArtProvider (${TinyWiiCoverArtProvider.authority(context)}) als Live-Wallpaper-Quelle bereit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onFetchAllCovers,
                    modifier = Modifier.testTag("fetch_all_covers_button")
                ) {
                    Icon(Icons.Filled.ImageSearch, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Cover laden")
                }
                OutlinedButton(
                    onClick = onSyncMuzei,
                    modifier = Modifier.testTag("sync_muzei_button")
                ) {
                    Icon(Icons.Filled.Sync, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Mit Muzei syncen")
                }
                OutlinedButton(
                    onClick = onOpenMuzei,
                    modifier = Modifier.testTag("open_muzei_button")
                ) {
                    Icon(Icons.Filled.Wallpaper, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (TinyWiiCoverArtProvider.isMuzeiInstalled(context)) {
                            "Muzei öffnen"
                        } else {
                            "Muzei installieren"
                        }
                    )
                }
            }
        }

        // Split Boundary Configuration
        SectionCard(title = "FAT32 & Custom Split Boundary") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SplitPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.defaultSplitPreset == preset,
                        onClick = { onUpdateSplitPreset(preset, null) },
                        label = { Text(preset.label) }
                    )
                }
            }
            Text(
                text = settings.defaultSplitPreset.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (settings.defaultSplitPreset == SplitPreset.CUSTOM) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customMbText,
                        onValueChange = { customMbText = it.filter(Char::isDigit) },
                        label = { Text("Custom Split (MiB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            val mb = customMbText.toIntOrNull() ?: 2048
                            onUpdateSplitPreset(SplitPreset.CUSTOM, mb)
                        }
                    ) {
                        Text("Apply")
                    }
                }
            }
        }

        // Default WBFS & Streaming Buffer Settings
        SectionCard(title = "Default Scrubbing & Stream Buffer") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Scrub Empty WBFS Sectors", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Omit all-zero 2/4 MiB blocks via WLBA sparse mapping",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.scrubEmptyBlocksOnWbfs,
                    onCheckedChange = {
                        onUpdateConversionOptions(
                            it,
                            settings.scrubUpdatePartitions,
                            settings.wbfsSectorShift,
                            settings.ioBufferSizeKb
                        )
                    },
                    modifier = Modifier.testTag("switch_scrub_empty")
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Remove Wii Update Partition", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Skip system update partition blocks when creating WBFS",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.scrubUpdatePartitions,
                    onCheckedChange = {
                        onUpdateConversionOptions(
                            settings.scrubEmptyBlocksOnWbfs,
                            it,
                            settings.wbfsSectorShift,
                            settings.ioBufferSizeKb
                        )
                    },
                    modifier = Modifier.testTag("switch_scrub_update")
                )
            }

            Text("Default WBFS Sector Size", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(21 to "2 MiB (SL)", 22 to "4 MiB (DL/Std)", 23 to "8 MiB").forEach { (shift, label) ->
                    FilterChip(
                        selected = settings.wbfsSectorShift == shift,
                        onClick = {
                            onUpdateConversionOptions(
                                settings.scrubEmptyBlocksOnWbfs,
                                settings.scrubUpdatePartitions,
                                shift,
                                settings.ioBufferSizeKb
                            )
                        },
                        label = { Text(label) }
                    )
                }
            }

            Text("Fixed Stream I/O Buffer", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(128, 256, 512, 1024).forEach { kb ->
                    FilterChip(
                        selected = settings.ioBufferSizeKb == kb,
                        onClick = {
                            onUpdateConversionOptions(
                                settings.scrubEmptyBlocksOnWbfs,
                                settings.scrubUpdatePartitions,
                                settings.wbfsSectorShift,
                                kb
                            )
                        },
                        label = { Text("$kb KiB") }
                    )
                }
            }
        }

        // Native JNI Codec Status Card
        SectionCard(title = "Format Codec Matrix & Native JNI Bridge") {
            val nativeReady = NativeDiscCodec.isAvailable
            Text(
                text = "Pure Kotlin Stream Engine: ISO ↔ WBFS (Single/Split), ISO ↔ CISO, CISO → WBFS, GCZ Header Inflate, Byte Split/Merge, CRC32/SHA-1, OSC Homebrew ZIP Installer.",
                style = MaterialTheme.typography.bodySmall,
                color = StatusSuccess
            )
            Text(
                text = if (nativeReady) {
                    "Native JNI Codec (libtinywii_nod.so): LOADED (${NativeDiscCodec.nativeGetCodecVersion()})"
                } else {
                    "Native JNI Codec (libtinywii_nod.so): NOT BUNDLED\n${NativeDiscCodec.describeMissingNativeRequirement(DiscFormat.RVZ)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (nativeReady) StatusSuccess else StatusWarning
            )
        }

        // Credits & Original-Projekt Card
        SectionCard(title = "Credits & Original-Projekt") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Basierend auf TinyWii Backup Manager von QM1 (KiumOne / mq1)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = "Diese Android-App portiert die Kernkonzepte des ursprünglichen Desktop-Tools TinyWii Backup Manager von QM1 (KiumOne) auf Android (Storage Access Framework, automatische QM1-Ordnerstruktur, Homebrew-Download via Open Shop Channel & GameTDB-Cover).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = originalRepoUrl,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(originalRepoUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("credits_open_original_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Original-Projekt von QM1 (KiumOne) öffnen")
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
