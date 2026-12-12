package com.example.ui.screens.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.NativeDiscCodec
import com.example.model.DiscFormat
import com.example.muzei.TinyWiiCoverArtProvider
import com.example.ui.components.MonoTagChip
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsCoversCreditsSection(
    cachedCoversCount: Int,
    onFetchAllCovers: () -> Unit,
    onSyncMuzei: () -> Unit,
    onOpenMuzei: () -> Unit
) {
    val context = LocalContext.current
    val originalRepoUrl = stringResource(R.string.credits_original_url)
    val licenseUrl = stringResource(R.string.credits_license_url)
    val licenseNotice = stringResource(R.string.credits_license_notice)

    var showLicenseDialog by remember { mutableStateOf(false) }

    // GameTDB Covers & Muzei Live Wallpaper Integration
    ToolsSectionCard(title = "Game-Cover & Muzei Live Wallpaper") {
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

    // Format Codec Matrix & Native JNI Bridge
    ToolsSectionCard(title = "Format Codec Matrix & Native JNI Bridge") {
        val nativeReady = NativeDiscCodec.isAvailable
        Text(
            text = "Pure Kotlin Stream Engine: ISO ↔ WBFS (Single/Split), ISO ↔ CISO, CISO → WBFS, RVZ / WIA → ISO (Zstandard, LZMA, LZMA2, Bzip2, Purge), WAD Header/TMD/Chunk Split & Unpack, Ocarina .gct Compiler, Byte Split/Merge, CRC32/SHA-1, OSC Homebrew & .wii Stream Downloader.",
            style = MaterialTheme.typography.bodySmall,
            color = StatusSuccess
        )
        Text(
            text = if (nativeReady) {
                "Native JNI Codec (libtinywii_nod.so): LOADED (${NativeDiscCodec.nativeGetCodecVersion()})"
            } else {
                "Native JNI Codec (libtinywii_nod.so): OPTIONAL (nicht erforderlich für RVZ → ISO; RVZ/WIA Decompression läuft 100% in reinem Kotlin)"
            },
            style = MaterialTheme.typography.bodySmall,
            color = StatusSuccess
        )
    }

    // Lizenz & Open Source (GPL-3.0) Card
    ToolsSectionCard(title = "Lizenz & Open Source (GPL-3.0)") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Policy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "GNU General Public License v3.0",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            MonoTagChip(
                text = "GPL-3.0",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Text(
            text = "TinyWiiAndroid ist Freie Software und steht unter der GNU General Public License v3.0 (GPL-3.0). Der vollständige Lizenztext liegt in der Datei LICENSE im Repository-Root.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = { showLicenseDialog = true },
                modifier = Modifier.testTag("open_license_dialog_button")
            ) {
                Icon(Icons.Filled.Description, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("GPL-3.0 Lizenzhinweis & Info")
            }
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(licenseUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier.testTag("open_license_web_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("GPL-3.0 online (gnu.org)")
            }
        }
    }

    // Credits & Original-Projekt Card
    ToolsSectionCard(title = "Credits & Original-Projekt") {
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
            text = "Diese Android-App portiert die Kernkonzepte des ursprünglichen Desktop-Tools TinyWii Backup Manager von QM1 (KiumOne) auf Android (Storage Access Framework, automatische QM1-Ordnerstruktur, WAD-Splitting, Ocarina-Cheats, Homebrew-Download via Open Shop Channel & GameTDB-Cover).",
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

    // Dialog for full compact GPL-3.0 notice and details
    if (showLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Policy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("Lizenz: GNU General Public License v3.0")
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "TinyWiiAndroid - Android Port des TinyWii Backup Manager",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Copyright (C) 2026 TinyWiiAndroid Mitwirkende\nBasierend auf TinyWii Backup Manager von QM1 / KiumOne (mq1)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = licenseNotice,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Vollständiger Lizenztext: LICENSE im Root-Verzeichnis des Repositories oder unter $licenseUrl.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(licenseUrl)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(intent) }
                        showLicenseDialog = false
                    }
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Auf gnu.org ansehen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLicenseDialog = false }) {
                    Text("Schließen")
                }
            }
        )
    }
}
