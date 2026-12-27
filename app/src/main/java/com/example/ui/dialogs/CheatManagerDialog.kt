package com.example.ui.dialogs

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.model.AppSettings
import com.example.model.GameCheatSet
import com.example.tools.CheatCodeManager

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheatManagerDialog(
    cheatSet: GameCheatSet,
    isFetchingOnline: Boolean,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onToggleEntry: (String) -> Unit,
    onAddCustomEntry: (name: String, rawHex: String, note: String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onImportCheatFile: () -> Unit,
    onFetchOnline: () -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onExportGct: (Uri, String) -> Unit
) {
    var showAddForm by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newHex by remember { mutableStateOf("") }
    var newNote by remember { mutableStateOf("") }

    val parsedPreviewLines = remember(newHex) { CheatCodeManager.normalizeCodeLines(newHex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Ocarina / Gecko Cheats")
                Text(
                    text = "${cheatSet.gameTitle} [${cheatSet.gameId}] • ${cheatSet.enabledCount}/${cheatSet.entries.size} aktiv",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onFetchOnline,
                        enabled = !isFetchingOnline,
                        modifier = Modifier.testTag("cheat_fetch_online_button")
                    ) {
                        if (isFetchingOnline) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(2.dp))
                        } else {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Online laden")
                    }

                    OutlinedButton(
                        onClick = onImportCheatFile,
                        modifier = Modifier.testTag("cheat_import_file_button")
                    ) {
                        Icon(Icons.Filled.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(".txt / .gct")
                    }

                    OutlinedButton(
                        onClick = { showAddForm = !showAddForm },
                        modifier = Modifier.testTag("cheat_toggle_add_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Neuer Code")
                    }
                }

                AnimatedVisibility(visible = showAddForm) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            OutlinedTextField(
                                value = newName,
                                onValueChange = { newName = it },
                                label = { Text("Cheat-Name (z. B. 99 Lives)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = newHex,
                                onValueChange = { newHex = it },
                                label = { Text("Gecko Hex (XXXXXXXX YYYYYYYY)") },
                                placeholder = { Text("04123456 00000063") },
                                minLines = 3,
                                maxLines = 6,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = newNote,
                                onValueChange = { newNote = it },
                                label = { Text("Notiz / Hinweis (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "${parsedPreviewLines.size} gültige Gecko-Zeile(n)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (parsedPreviewLines.isNotEmpty()) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                                Button(
                                    onClick = {
                                        onAddCustomEntry(newName, newHex, newNote)
                                        newName = ""
                                        newHex = ""
                                        newNote = ""
                                        showAddForm = false
                                    },
                                    enabled = parsedPreviewLines.isNotEmpty()
                                ) {
                                    Text("Hinzufügen")
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                if (cheatSet.entries.isEmpty()) {
                    Text(
                        text = "Noch keine Cheat-Codes für ${cheatSet.gameId}. Lade Gecko-Codes online, importiere eine .txt/.gct-Datei oder füge eigene Hex-Codes hinzu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    cheatSet.entries.forEach { entry ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (entry.enabled) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Switch(
                                    checked = entry.enabled,
                                    onCheckedChange = { onToggleEntry(entry.id) }
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = "${entry.lineCount} Zeile(n): ${entry.codeLines.firstOrNull().orEmpty()}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (entry.note.isNotBlank()) {
                                        Text(
                                            text = entry.note,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteEntry(entry.id) }) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Cheat löschen")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val uriStr = settings.targetDriveUri
                    if (uriStr != null) {
                        onExportGct(Uri.parse(uriStr), settings.targetDriveName ?: "Target Drive")
                    } else {
                        onPickTargetDest { uri, name ->
                            onExportGct(uri, name)
                        }
                    }
                },
                enabled = cheatSet.enabledCount > 0,
                modifier = Modifier.testTag("export_gct_button")
            ) {
                Icon(Icons.Filled.Save, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("${cheatSet.gameId}.gct speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_close)) }
        }
    )
}
