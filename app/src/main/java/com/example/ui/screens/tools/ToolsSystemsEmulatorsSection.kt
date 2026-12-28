package com.example.ui.screens.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppSettings
import com.example.model.ConsoleSystem
import com.example.model.CustomEmulatorConfig
import com.example.model.EmulatorPathRules
import com.example.tools.EmulatorRomSupport
import com.example.ui.components.MonoTagChip
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsSystemsEmulatorsSection(
    settings: AppSettings,
    onToggleSystemEnabled: (ConsoleSystem, Boolean) -> Unit,
    onUpdateEnabledSystems: (Set<String>) -> Unit,
    onSelectOnlyWii: () -> Unit,
    onUpdateEmulatorOverride: (ConsoleSystem, targetPath: String, autoExtractZip: Boolean) -> Unit,
    onUpsertCustomEmulator: (CustomEmulatorConfig) -> Unit,
    onToggleCustomEmulatorEnabled: (String, Boolean) -> Unit,
    onDeleteCustomEmulator: (String) -> Unit,
    onUpdateHomebrewFeatureEnabled: (Boolean) -> Unit = {}
) {
    var expandedSystemName by remember { mutableStateOf<String?>(null) }
    var editingCustomEmulator by remember { mutableStateOf<CustomEmulatorConfig?>(null) }
    var showAddCustomDialog by remember { mutableStateOf(false) }
    var disableHomebrewStep by remember { mutableStateOf(0) } // 0 = closed, 1 = confirm1, 2 = confirm2

    // Dedicated Homebrew-Funktion card (always ON by default, double confirm to turn OFF)
    ToolsSectionCard(title = stringResource(R.string.homebrew_feature_card_title)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (settings.homebrewFeatureEnabled) {
                        stringResource(R.string.homebrew_feature_status_on)
                    } else {
                        stringResource(R.string.homebrew_feature_status_off)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.homebrew_feature_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.homebrewFeatureEnabled,
                onCheckedChange = { enable ->
                    if (enable) {
                        onUpdateHomebrewFeatureEnabled(true)
                    } else {
                        disableHomebrewStep = 1
                    }
                },
                modifier = Modifier.testTag("homebrew_feature_toggle")
            )
        }
    }

    // 1. Built-in Systems & Emulators
    ToolsSectionCard(title = "Systeme & Emulatoren") {
        Text(
            text = "Aktiviere nur die Systeme, die du nutzt – nur aktive Systeme erscheinen als Filter in der Bibliothek. Pro Emulator kannst du Zielordner und ZIP-Auto-Unzip individuell einstellen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = { onUpdateEnabledSystems(EmulatorPathRules.DEFAULT_ENABLED_SYSTEMS) },
                modifier = Modifier.testTag("systems_enable_all_button")
            ) {
                Text("Alle aktivieren")
            }
            OutlinedButton(
                onClick = {
                    onUpdateEnabledSystems(setOf(ConsoleSystem.WII.name, ConsoleSystem.GAMECUBE.name))
                },
                modifier = Modifier.testTag("systems_only_wii_gc_button")
            ) {
                Text("Nur Wii & GameCube")
            }
            FilledTonalButton(
                onClick = onSelectOnlyWii,
                modifier = Modifier.testTag("systems_only_wii_button")
            ) {
                Text("Nur Wii")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ConsoleSystem.BUILT_IN_SELECTABLE.forEach { system ->
                val isEnabled = settings.isSystemEnabled(system)
                val profile = EmulatorRomSupport.profileFor(system)
                val effectivePath = EmulatorRomSupport.effectiveTargetPathDisplay(system, settings)
                val effectiveAutoExtract = EmulatorRomSupport.effectiveAutoExtractZip(system, settings)
                val isExpanded = expandedSystemName == system.name

                val subtitle = when (system) {
                    ConsoleSystem.WII -> "USB Loader GX / WiiFlow • .rvz, .wia, .wbfs, .iso, .ciso • $effectivePath"
                    ConsoleSystem.GAMECUBE -> "Nintendont • .rvz, .wia, .gcm, .ciso, .iso → game.iso • $effectivePath"
                    else -> {
                        val exts = profile?.extensions
                            ?.sorted()
                            ?.joinToString(", ") { ".$it" }
                            .orEmpty()
                        val emuName = profile?.emulatorName ?: system.label
                        "$emuName • $exts"
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isEnabled) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isEnabled) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = system.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isEnabled) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    if (system.isRetroEmulator) {
                                        MonoTagChip(
                                            text = effectivePath,
                                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (system.isRetroEmulator) {
                                IconButton(
                                    onClick = {
                                        expandedSystemName = if (isExpanded) null else system.name
                                    },
                                    modifier = Modifier.testTag("expand_emulator_${system.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = "${system.label} anpassen"
                                    )
                                }
                            }

                            Switch(
                                checked = isEnabled,
                                onCheckedChange = { onToggleSystemEnabled(system, it) },
                                modifier = Modifier.testTag("system_toggle_${system.name.lowercase()}")
                            )
                        }

                        if (system.isRetroEmulator) {
                            AnimatedVisibility(visible = isExpanded) {
                                BuiltInEmulatorOverrideEditor(
                                    system = system,
                                    currentPath = effectivePath,
                                    autoExtractZip = effectiveAutoExtract,
                                    onSave = { newPath, newAutoExtract ->
                                        onUpdateEmulatorOverride(system, newPath, newAutoExtract)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Custom Emulators Card
    ToolsSectionCard(title = "Eigene Emulatoren") {
        Text(
            text = "Lege eigene Emulatoren mit beliebigen Dateiendungen (z. B. .ws, .wsc), eigenem Zielordner auf USB/SD und ZIP-Option an. Sie erscheinen automatisch beim Scannen, Übertragen, im Path Checker und als Filter in der Bibliothek.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (settings.customEmulators.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.VideogameAsset,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Noch keine eigenen Emulatoren angelegt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.customEmulators.forEach { custom ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(
                            alpha = if (custom.enabled) 0.5f else 0.24f
                        ),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = if (custom.enabled) 0.32f else 0.12f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_emulator_card_${custom.id}")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = custom.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Endungen: ${custom.normalizedExtensions.sorted().joinToString(", ") { ".$it" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = custom.enabled,
                                    onCheckedChange = { onToggleCustomEmulatorEnabled(custom.id, it) },
                                    modifier = Modifier.testTag("custom_emulator_toggle_${custom.id}")
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                MonoTagChip(
                                    text = custom.displayTargetPath,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                MonoTagChip(
                                    text = if (custom.autoExtractZip) "ZIP: Entpacken" else "ZIP: Behalten",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                TextButton(
                                    onClick = { editingCustomEmulator = custom },
                                    modifier = Modifier.testTag("edit_custom_emulator_${custom.id}")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Bearbeiten")
                                }
                                TextButton(
                                    onClick = { onDeleteCustomEmulator(custom.id) },
                                    modifier = Modifier.testTag("delete_custom_emulator_${custom.id}")
                                ) {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Entfernen", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = { showAddCustomDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("add_custom_emulator_button")
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Eigenen Emulator hinzufügen")
        }
    }

    if (showAddCustomDialog) {
        CustomEmulatorEditDialog(
            existing = null,
            onDismiss = { showAddCustomDialog = false },
            onConfirm = { created ->
                onUpsertCustomEmulator(created)
                showAddCustomDialog = false
            }
        )
    }

    editingCustomEmulator?.let { existing ->
        CustomEmulatorEditDialog(
            existing = existing,
            onDismiss = { editingCustomEmulator = null },
            onConfirm = { updated ->
                onUpsertCustomEmulator(updated)
                editingCustomEmulator = null
            }
        )
    }

    if (disableHomebrewStep == 1) {
        AlertDialog(
            onDismissRequest = { disableHomebrewStep = 0 },
            title = { Text(stringResource(R.string.homebrew_disable_step1_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.homebrew_disable_step1_message)) },
            confirmButton = {
                Button(
                    onClick = { disableHomebrewStep = 2 },
                    modifier = Modifier.testTag("homebrew_disable_step1_continue")
                ) {
                    Text(stringResource(R.string.action_next))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { disableHomebrewStep = 0 },
                    modifier = Modifier.testTag("homebrew_disable_step1_cancel")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (disableHomebrewStep == 2) {
        AlertDialog(
            onDismissRequest = { disableHomebrewStep = 0 },
            title = { Text(stringResource(R.string.homebrew_disable_step2_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.homebrew_disable_step2_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        disableHomebrewStep = 0
                        onUpdateHomebrewFeatureEnabled(false)
                    },
                    modifier = Modifier.testTag("homebrew_disable_step2_confirm")
                ) {
                    Text(stringResource(R.string.homebrew_disable_step2_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { disableHomebrewStep = 0 },
                    modifier = Modifier.testTag("homebrew_disable_step2_cancel")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuiltInEmulatorOverrideEditor(
    system: ConsoleSystem,
    currentPath: String,
    autoExtractZip: Boolean,
    onSave: (targetPath: String, autoExtractZip: Boolean) -> Unit
) {
    var pathText by remember(system.name, currentPath) { mutableStateOf(currentPath) }
    val defaultPath = remember(system.name) {
        "/${EmulatorRomSupport.builtInDefaultSegments(system, useWii64Folder = false).joinToString("/")}/"
    }
    val defaultExtract = remember(system.name) {
        system != ConsoleSystem.ARCADE && system != ConsoleSystem.WAD && system != ConsoleSystem.HOMEBREW
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        HorizontalDivider()

        if (system == ConsoleSystem.N64) {
            Text(
                text = "N64 Schnellauswahl",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = EmulatorPathRules.normalizeTargetPath(pathText).equals("/not64/roms/", ignoreCase = true),
                    onClick = {
                        pathText = "/not64/roms/"
                        onSave("/not64/roms/", autoExtractZip)
                    },
                    label = { Text("/not64/roms/ (Not64)") },
                    modifier = Modifier.testTag("n64_folder_not64_chip")
                )
                FilterChip(
                    selected = EmulatorPathRules.normalizeTargetPath(pathText).equals("/wii64/roms/", ignoreCase = true),
                    onClick = {
                        pathText = "/wii64/roms/"
                        onSave("/wii64/roms/", autoExtractZip)
                    },
                    label = { Text("/wii64/roms/ (Wii64)") },
                    modifier = Modifier.testTag("n64_folder_wii64_chip")
                )
            }
        }

        OutlinedTextField(
            value = pathText,
            onValueChange = { pathText = it },
            label = { Text("Zielordner auf USB / SD") },
            placeholder = { Text(defaultPath) },
            leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("emulator_path_input_${system.name.lowercase()}")
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    androidx.compose.ui.res.stringResource(com.example.R.string.settings_auto_extract_zip),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = if (system == ConsoleSystem.ARCADE || system == ConsoleSystem.WAD || system == ConsoleSystem.HOMEBREW) {
                        androidx.compose.ui.res.stringResource(com.example.R.string.settings_keep_arcade_zip)
                    } else {
                        androidx.compose.ui.res.stringResource(com.example.R.string.settings_systems_subtitle)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = autoExtractZip,
                onCheckedChange = { newExtract ->
                    onSave(pathText.ifBlank { defaultPath }, newExtract)
                },
                modifier = Modifier.testTag("emulator_unzip_switch_${system.name.lowercase()}")
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilledTonalButton(
                onClick = { onSave(pathText.ifBlank { defaultPath }, autoExtractZip) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("emulator_save_path_${system.name.lowercase()}")
            ) {
                Icon(Icons.Filled.Save, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Pfad speichern")
            }
            OutlinedButton(
                onClick = {
                    pathText = defaultPath
                    onSave(defaultPath, defaultExtract)
                },
                modifier = Modifier.testTag("emulator_reset_path_${system.name.lowercase()}")
            ) {
                Icon(Icons.Filled.Restore, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Standard")
            }
        }
    }
}

@Composable
private fun CustomEmulatorEditDialog(
    existing: CustomEmulatorConfig?,
    onDismiss: () -> Unit,
    onConfirm: (CustomEmulatorConfig) -> Unit
) {
    var nameText by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var extensionsText by remember(existing?.id) {
        mutableStateOf(
            existing?.normalizedExtensions?.sorted()?.joinToString(", ") { ".$it" }.orEmpty()
        )
    }
    var targetPathText by remember(existing?.id) {
        mutableStateOf(existing?.displayTargetPath ?: "/roms/custom/")
    }
    var autoExtractZip by remember(existing?.id) {
        mutableStateOf(existing?.autoExtractZip ?: true)
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("custom_emulator_dialog"),
        title = {
            Text(
                if (existing == null) "Eigenen Emulator hinzufügen" else "Emulator bearbeiten"
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        errorText = null
                    },
                    label = { Text("Name") },
                    placeholder = { Text("z. B. WonderSwan") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_emu_name_input")
                )
                OutlinedTextField(
                    value = extensionsText,
                    onValueChange = {
                        extensionsText = it
                        errorText = null
                    },
                    label = { Text("Dateiendungen (kommagetrennt)") },
                    placeholder = { Text("z. B. .ws, .wsc") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_emu_extensions_input")
                )
                OutlinedTextField(
                    value = targetPathText,
                    onValueChange = {
                        targetPathText = it
                        errorText = null
                    },
                    label = { Text("Zielordner auf USB / SD") },
                    placeholder = { Text("z. B. /roms/wonderswan/") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_emu_path_input")
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(".zip-Archive automatisch entpacken", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "Entpackt passende .zip-ROMs beim Übertragen direkt in den Zielordner",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoExtractZip,
                        onCheckedChange = { autoExtractZip = it },
                        modifier = Modifier.testTag("custom_emu_unzip_switch")
                    )
                }

                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = nameText.trim()
                    val parsedExts = EmulatorPathRules.parseExtensionsInput(extensionsText)
                    val cleanPath = EmulatorPathRules.normalizeTargetPath(targetPathText)
                    when {
                        cleanName.isEmpty() -> {
                            errorText = "Bitte einen Namen angeben (z. B. WonderSwan)."
                        }
                        parsedExts.isEmpty() -> {
                            errorText = "Bitte mindestens eine gültige Dateiendung angeben (z. B. .ws, .wsc)."
                        }
                        else -> {
                            val config = CustomEmulatorConfig(
                                id = existing?.id ?: "emu_${UUID.randomUUID().toString().take(8)}",
                                name = cleanName,
                                extensions = parsedExts,
                                targetPath = cleanPath,
                                autoExtractZip = autoExtractZip,
                                enabled = existing?.enabled ?: true
                            )
                            onConfirm(config)
                        }
                    }
                },
                modifier = Modifier.testTag("custom_emu_save_button")
            ) {
                Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_cancel))
            }
        }
    )
}
