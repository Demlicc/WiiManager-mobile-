package com.example.ui.screens.tools

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.io.BinaryUtils
import com.example.model.AppSettings
import com.example.model.WadFileInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsWadSection(
    scannedWads: List<WadFileInfo>,
    activeWad: WadFileInfo?,
    settings: AppSettings,
    onPickWadFile: () -> Unit,
    onPickWadPartsForMerge: () -> Unit,
    onSelectWad: (WadFileInfo) -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onSplitWadChunks: (WadFileInfo, Uri, String, Int) -> Unit,
    onUnpackWad: (WadFileInfo, Uri, String) -> Unit
) {
    var wadChunkMb by remember { mutableIntStateOf(4) }

    ToolsSectionCard(title = "WAD-Manager & WAD-Splitting") {
        Text(
            text = "Erkennt Wii-.wad-Container (Channels, WiiWare, Virtual Console, IOS), prüft Ticket/TMD/Zertifikate und teilt WADs verlustfrei in Chunks oder in ihre Wii-Komponenten (.app / .tmd / .tik).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onPickWadFile,
                modifier = Modifier.testTag("wad_pick_file_button")
            ) {
                Icon(Icons.Filled.FileOpen, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(".WAD laden / prüfen")
            }

            OutlinedButton(
                onClick = onPickWadPartsForMerge,
                modifier = Modifier.testTag("wad_merge_parts_button")
            ) {
                Icon(Icons.Filled.CallMerge, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(".wad.0/.wad.1 mergen")
            }
        }

        if (scannedWads.isNotEmpty()) {
            HorizontalDivider()
            Text(
                text = "Gefundene WAD-Dateien (${scannedWads.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            scannedWads.take(8).forEach { wad ->
                val isSelected = activeWad?.uriString == wad.uriString
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        }
                    ),
                    border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectWad(wad) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(wad.fileName, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "TitleID ${wad.titleIdHex} (${wad.shortTitleCode}) • ${wad.category.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = BinaryUtils.formatByteSize(wad.fileSizeBytes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        if (activeWad != null) {
            HorizontalDivider()
            Text(
                text = "Aktives WAD: ${activeWad.fileName}",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = buildString {
                    appendLine("Typ: ${activeWad.wadType.label} | Region: ${activeWad.region.shortCode}")
                    appendLine("Title ID: ${activeWad.titleIdHex} [${activeWad.shortTitleCode}] | v${activeWad.titleVersion} | IOS${activeWad.requiredIosNumber}")
                    append("Cert ${BinaryUtils.formatByteSize(activeWad.certSize)} • Ticket ${BinaryUtils.formatByteSize(activeWad.ticketSize)} • TMD ${BinaryUtils.formatByteSize(activeWad.tmdSize)} • ${activeWad.contents.size} Content(s)")
                },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = if (activeWad.isValid) {
                    "Header & 64-Byte-Ausrichtung gültig"
                } else {
                    "Hinweise: ${activeWad.diagnostics.joinToString("; ")}"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (activeWad.isValid) StatusSuccess else StatusWarning
            )

            Text("WAD Chunk-Größe (.wad.0 / .wad.1)", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 4, 16, 64).forEach { mb ->
                    FilterChip(
                        selected = wadChunkMb == mb,
                        onClick = { wadChunkMb = mb },
                        label = { Text("$mb MiB") }
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        val tUri = settings.targetDriveUri
                        if (tUri != null) {
                            onSplitWadChunks(activeWad, Uri.parse(tUri), settings.targetDriveName ?: "Target", wadChunkMb)
                        } else {
                            onPickTargetDest { uri, name ->
                                onSplitWadChunks(activeWad, uri, name, wadChunkMb)
                            }
                        }
                    },
                    modifier = Modifier.testTag("wad_split_chunks_button")
                ) {
                    Icon(Icons.Filled.ContentCut, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("WAD splitten (.wad.0)")
                }

                FilledTonalButton(
                    onClick = {
                        val tUri = settings.targetDriveUri
                        if (tUri != null) {
                            onUnpackWad(activeWad, Uri.parse(tUri), settings.targetDriveName ?: "Target")
                        } else {
                            onPickTargetDest { uri, name ->
                                onUnpackWad(activeWad, uri, name)
                            }
                        }
                    },
                    enabled = activeWad.isValid,
                    modifier = Modifier.testTag("wad_unpack_components_button")
                ) {
                    Icon(Icons.Filled.FolderZip, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("In .app/.tmd/.tik teilen")
                }
            }
        }
    }
}
