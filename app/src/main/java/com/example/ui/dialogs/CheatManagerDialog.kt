package com.example.ui.dialogs

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.AppSettings
import com.example.model.CheatEntry
import com.example.model.GameCheatSet
import com.example.tools.CheatCodeManager
import com.example.ui.theme.WiiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheatManagerDialog(
    cheatSet: GameCheatSet,
    isFetchingOnline: Boolean,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onToggleMasterEnabled: (Boolean) -> Unit = {},
    onToggleEntry: (String) -> Unit,
    onAddCustomEntry: (name: String, rawHex: String, note: String) -> Unit,
    onUpdateEntry: (entryId: String, name: String, rawHex: String, note: String) -> Unit = { _, _, _, _ -> },
    onDeleteEntry: (String) -> Unit,
    onDeleteAllCheats: () -> Unit = {},
    onImportCheatFile: () -> Unit,
    onFetchOnline: () -> Unit,
    onPickTargetDest: ((Uri, String) -> Unit) -> Unit,
    onExportGct: (Uri, String) -> Unit
) {
    val wii = WiiTheme.colors
    var showForm by remember { mutableStateOf(false) }
    var editingEntryId by remember { mutableStateOf<String?>(null) }
    var formName by remember { mutableStateOf("") }
    var formHex by remember { mutableStateOf("") }
    var formNote by remember { mutableStateOf("") }
    var confirmDeleteAll by remember { mutableStateOf(false) }

    val (validLines, invalidLines) = remember(formHex) { CheatCodeManager.validateHexInput(formHex) }
    val formCanSave = validLines.isNotEmpty() && invalidLines.isEmpty()

    fun openAddForm() {
        editingEntryId = null
        formName = ""
        formHex = ""
        formNote = ""
        showForm = true
    }

    fun openEditForm(entry: CheatEntry) {
        editingEntryId = entry.id
        formName = entry.name
        formHex = entry.codeLines.joinToString("\n")
        formNote = entry.note
        showForm = true
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, wii.tileBorder),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .widthIn(max = 560.dp)
                .fillMaxHeight(0.88f)
                .testTag("cheat_manager_dialog")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.cheats_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${cheatSet.gameTitle} [${cheatSet.gameId}] • ${cheatSet.enabledCount}/${cheatSet.entries.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = wii.accentCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Master Toggle Card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (cheatSet.hasActiveCheats) wii.cyanGlowSubtle else wii.tileSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (cheatSet.hasActiveCheats) wii.accentCyan.copy(alpha = 0.55f) else wii.tileBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.cheats_master_toggle_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (cheatSet.hasActiveCheats) {
                                    stringResource(R.string.cheats_master_status_active, cheatSet.gameId)
                                } else {
                                    stringResource(R.string.cheats_master_status_inactive)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (cheatSet.hasActiveCheats) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cheatSet.masterEnabled,
                            onCheckedChange = onToggleMasterEnabled,
                            enabled = cheatSet.entries.isNotEmpty(),
                            modifier = Modifier.testTag("cheat_master_switch")
                        )
                    }
                }

                // Action buttons
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = { if (showForm && editingEntryId == null) showForm = false else openAddForm() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = wii.accentCyan,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.testTag("cheat_toggle_add_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.cheats_add_button))
                    }

                    OutlinedButton(
                        onClick = onImportCheatFile,
                        modifier = Modifier.testTag("cheat_import_file_button")
                    ) {
                        Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.cheats_import_button))
                    }

                    OutlinedButton(
                        onClick = onFetchOnline,
                        enabled = !isFetchingOnline,
                        modifier = Modifier.testTag("cheat_fetch_online_button")
                    ) {
                        if (isFetchingOnline) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.cheats_online_button))
                    }
                }

                // Scrollable middle area
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    AnimatedVisibility(visible = showForm) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (editingEntryId != null) R.string.cheats_edit_title else R.string.cheats_add_button
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = wii.accentCyan
                                )
                                OutlinedTextField(
                                    value = formName,
                                    onValueChange = { formName = it },
                                    label = { Text(stringResource(R.string.cheats_name_label)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cheat_name_input")
                                )
                                OutlinedTextField(
                                    value = formHex,
                                    onValueChange = { formHex = it },
                                    label = { Text(stringResource(R.string.cheats_hex_label)) },
                                    placeholder = { Text("04123456 00000063") },
                                    minLines = 3,
                                    maxLines = 6,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cheat_hex_input")
                                )
                                OutlinedTextField(
                                    value = formNote,
                                    onValueChange = { formNote = it },
                                    label = { Text(stringResource(R.string.cheats_note_label)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cheat_note_input")
                                )
                                Text(
                                    text = if (invalidLines.isNotEmpty()) {
                                        stringResource(R.string.cheats_hex_invalid_count, invalidLines.size, validLines.size)
                                    } else {
                                        stringResource(R.string.cheats_hex_valid_count, validLines.size)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (formCanSave) wii.accentCyan else MaterialTheme.colorScheme.error
                                )
                                Row(
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TextButton(onClick = { showForm = false }) {
                                        Text(stringResource(R.string.action_cancel))
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Button(
                                        onClick = {
                                            val editId = editingEntryId
                                            if (editId != null) {
                                                onUpdateEntry(editId, formName, formHex, formNote)
                                            } else {
                                                onAddCustomEntry(formName, formHex, formNote)
                                            }
                                            showForm = false
                                            editingEntryId = null
                                            formName = ""
                                            formHex = ""
                                            formNote = ""
                                        },
                                        enabled = formCanSave,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = wii.accentCyan,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.testTag("cheat_save_entry_button")
                                    ) {
                                        Text(stringResource(R.string.action_save))
                                    }
                                }
                            }
                        }
                    }

                    if (cheatSet.entries.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(1.dp, wii.tileBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.cheats_empty_game_hint, cheatSet.gameId),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    } else {
                        cheatSet.entries.forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (entry.enabled) wii.cyanGlowSubtle else wii.tileSurfaceElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (entry.enabled) wii.accentCyan.copy(alpha = 0.45f) else wii.tileBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Switch(
                                        checked = entry.enabled,
                                        onCheckedChange = { onToggleEntry(entry.id) },
                                        modifier = Modifier.testTag("cheat_entry_toggle_${entry.id}")
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${entry.lineCount}x: ${entry.codeLines.firstOrNull().orEmpty()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (entry.note.isNotBlank()) {
                                            Text(
                                                text = entry.note,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = wii.accentCyan
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { openEditForm(entry) },
                                        modifier = Modifier.testTag("cheat_entry_edit_${entry.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = stringResource(R.string.cheats_edit_title),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteEntry(entry.id) },
                                        modifier = Modifier.testTag("cheat_entry_delete_${entry.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.cheats_loader_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                HorizontalDivider(color = wii.tileBorder)

                // Footer
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (cheatSet.entries.isNotEmpty()) {
                        TextButton(
                            onClick = { confirmDeleteAll = true },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("cheat_delete_all_button")
                        ) {
                            Icon(
                                Icons.Filled.DeleteForever,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.cheats_delete_all_button),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(stringResource(R.string.action_close))
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (cheatSet.entries.isNotEmpty()) {
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.action_close))
                            }
                        }
                        Button(
                            onClick = {
                                val uriStr = settings.targetDriveUri
                                if (uriStr != null) {
                                    onExportGct(Uri.parse(uriStr), settings.targetDriveName ?: "Target Drive")
                                } else {
                                    onPickTargetDest { uri, name -> onExportGct(uri, name) }
                                }
                            },
                            enabled = cheatSet.enabledCount > 0,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = wii.accentCyan,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("export_gct_button")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("${cheatSet.gameId}.gct")
                        }
                    }
                }
            }
        }
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.cheats_delete_all_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.cheats_delete_all_message, cheatSet.gameId)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteAll = false
                        onDeleteAllCheats()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("cheat_delete_all_confirm")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
