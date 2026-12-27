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
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Policy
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
import com.example.ui.components.MonoTagChip
import com.example.ui.theme.StatusSuccess

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsCoversCreditsSection(
    cachedCoversCount: Int,
    onFetchAllCovers: () -> Unit,
    onOpenOnboardingGuide: () -> Unit
) {
    val context = LocalContext.current
    val originalRepoUrl = stringResource(R.string.credits_original_url)
    val dolphinUrl = "https://dolphin-emu.org/"
    val licenseUrl = stringResource(R.string.credits_license_url)
    val licenseNotice = stringResource(R.string.credits_license_notice)

    var showLicenseDialog by remember { mutableStateOf(false) }

    // Kurzanleitung & Konvertierungs-Tutorial
    ToolsSectionCard(title = "Kurzanleitung & Konvertierungs-Tutorial") {
        Text(
            text = "Öffnet die 4-Schritte-Anleitung für Ziel-Laufwerk, System-/Emulator-Auswahl, Schritt-für-Schritt-Konvertierung (Wii RVZ/WIA → WBFS, GameCube → Nintendont ISO, Retro-ROMs & eigene Emulatoren) sowie Path Checker & Homebrew.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FilledTonalButton(
            onClick = onOpenOnboardingGuide,
            modifier = Modifier.testTag("reopen_onboarding_guide_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Erstanleitung / Setup erneut öffnen")
        }
    }

    // GameTDB Covers
    ToolsSectionCard(title = "Game-Cover (GameTDB)") {
        Text(
            text = "Lokal gecachte GameTDB-Cover: $cachedCoversCount Spiel(e)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "3D-Boxart, 2D-Cover und Disc-Artwork werden automatisch anhand von Game-ID und Region von GameTDB geladen und offline in der Bibliothek gespeichert.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FilledTonalButton(
            onClick = onFetchAllCovers,
            modifier = Modifier.testTag("fetch_all_covers_button")
        ) {
            Icon(Icons.Filled.ImageSearch, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Fehlende Cover laden")
        }
    }

    // Format Codec Matrix & Engine
    ToolsSectionCard(title = "Format Codec Matrix & Pipeline") {
        val nativeReady = NativeDiscCodec.isAvailable
        Text(
            text = "Pure Kotlin Stream Engine: Wii RVZ / WIA → WBFS & ISO (Zstandard, LZMA, LZMA2, Bzip2, Purge, Multi-Core Cluster-Pipeline & H0/H1/H2/H3-Prüfung), GameCube RVZ / WIA / GCM / CISO → Nintendont ISO (game.iso / disc2.iso), ISO ↔ WBFS, ISO ↔ CISO, 9 eingebaute Wii-Emulatoren + eigene Emulatoren inkl. Auto-Unzip, Path Checker (nur lesend), WAD Split/Unpack, Ocarina .gct & OSC Homebrew.",
            style = MaterialTheme.typography.bodySmall,
            color = StatusSuccess
        )
        Text(
            text = if (nativeReady) {
                "Native JNI Codec (libtinywii_nod.so): LOADED (${NativeDiscCodec.nativeGetCodecVersion()})"
            } else {
                "Native JNI Codec (libtinywii_nod.so): OPTIONAL (nicht erforderlich – Wii & GameCube RVZ/WIA laufen 100% in reinem Kotlin)"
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
            text = "Wii Manager Mobile ist ein eigenständiges Open-Source-Projekt unter der GNU General Public License v3.0 (GPL-3.0). Der vollständige Lizenztext liegt in der Datei LICENSE im Repository-Root.",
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

    // Credits & Shoutouts Card
    ToolsSectionCard(title = "Credits & Shoutouts") {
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
                text = "Wii Manager Mobile – Eigenständiges Open-Source-Projekt",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = "Wii Manager Mobile ist eine eigenständige, freie Android-Entwicklung (GPL-3.0) für Wii-, GameCube- und Retro-Emulator-Backups ohne PC.\n\n" +
                "Besonderer Dank & Shoutouts:\n" +
                "• Dolphin-Team: Für die offenen Spezifikationen und Pionierarbeit rund um RVZ, WIA, GCZ, LFG-PRNG und Wii-/GameCube-Disc-Formate.\n" +
                "• TinyWiiBackupManager / mq1: Für die Inspiration und die bewährten USB-Loader-GX-/Nintendont-Ordnerkonventionen.\n" +
                "• Open Shop Channel (OSC) & GameTDB: Für den freien Wii-Homebrew-Katalog (API v3) und die Cover-Datenbank.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(dolphinUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier.testTag("credits_open_dolphin_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Dolphin-Team")
            }
            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(originalRepoUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                },
                modifier = Modifier.testTag("credits_open_original_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("TinyWiiBackupManager (mq1)")
            }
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
                        text = "Wii Manager Mobile – Eigenständiges Open-Source-Projekt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Copyright (C) 2026 Wii Manager Mobile Mitwirkende\nShoutouts: Dolphin-Team & TinyWiiBackupManager / mq1",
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
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
}
