package com.example.ui.screens.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.NativeDiscCodec
import com.example.model.DiscFormat
import com.example.muzei.TinyWiiCoverArtProvider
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
            text = "Pure Kotlin Stream Engine: ISO ↔ WBFS (Single/Split), ISO ↔ CISO, CISO → WBFS, WAD Header/TMD/Chunk Split & Unpack, Ocarina .gct Compiler, Byte Split/Merge, CRC32/SHA-1, OSC Homebrew & .wii Stream Downloader.",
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
}
