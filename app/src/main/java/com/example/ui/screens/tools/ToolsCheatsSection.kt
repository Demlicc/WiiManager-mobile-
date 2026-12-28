package com.example.ui.screens.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ConsoleSystem
import com.example.model.GameBackup
import com.example.model.GameCheatSet
import com.example.ui.theme.WiiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsCheatsSection(
    backups: List<GameBackup>,
    savedCheatSets: List<GameCheatSet>,
    onOpenCheatManager: (gameId: String, title: String) -> Unit,
    onToggleMasterEnabled: (gameId: String, title: String, enabled: Boolean) -> Unit = { _, _, _ -> }
) {
    val wii = WiiTheme.colors
    var showCreatePicker by remember { mutableStateOf(savedCheatSets.isEmpty()) }
    var manualGameId by remember { mutableStateOf("") }

    val wiiGcBackups = remember(backups) {
        backups
            .filter { it.system == ConsoleSystem.WII || it.system == ConsoleSystem.GAMECUBE }
            .distinctBy { it.gameId.uppercase() }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // Prominent "+ Create new cheat" button
        Button(
            onClick = { showCreatePicker = !showCreatePicker },
            colors = ButtonDefaults.buttonColors(
                containerColor = wii.accentCyan,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tools_create_new_cheat_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.cheats_tools_create_new_button),
                fontWeight = FontWeight.Bold
            )
        }

        // Expandable game picker / manual Game-ID card
        AnimatedVisibility(visible = showCreatePicker) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = wii.tileSurfaceElevated,
                border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = manualGameId,
                            onValueChange = {
                                manualGameId = it.uppercase().filter(Char::isLetterOrDigit).take(6)
                            },
                            label = { Text(stringResource(R.string.cheats_tools_game_id_label)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = wii.accentCyan,
                                focusedLabelColor = wii.accentCyan,
                                cursorColor = wii.accentCyan,
                                unfocusedBorderColor = wii.tileBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tools_cheat_gameid_input")
                        )
                        Button(
                            onClick = {
                                val matchedTitle = backups.firstOrNull {
                                    it.gameId.equals(manualGameId, ignoreCase = true)
                                }?.displayTitle ?: manualGameId
                                onOpenCheatManager(manualGameId, matchedTitle)
                            },
                            enabled = manualGameId.length >= 4,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = wii.accentCyan,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("tools_open_cheat_manager_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Code,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.cheats_tools_open_button),
                                maxLines = 1
                            )
                        }
                    }

                    if (wiiGcBackups.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.cheats_tools_quick_pick_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            wiiGcBackups.take(10).forEach { game ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onOpenCheatManager(game.gameId, game.displayTitle) },
                                    label = {
                                        Text(
                                            text = "${game.gameId} • ${game.displayTitle.take(18)}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = wii.tileSurface,
                                        labelColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = wii.tileBorder
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // Saved cheat sets overview
        HorizontalDivider(color = wii.tileBorder)
        Text(
            text = stringResource(R.string.cheats_tools_saved_title, savedCheatSets.size),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = wii.accentCyan
        )

        if (savedCheatSets.isEmpty()) {
            Text(
                text = stringResource(R.string.cheats_tools_empty_list),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            savedCheatSets.forEach { set ->
                val isActive = set.hasActiveCheats
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (isActive) wii.accentCyan.copy(alpha = 0.5f) else wii.tileBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_cheat_set_${set.gameId}")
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
                                Text(
                                    text = set.gameTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = set.gameId,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isActive) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isActive) wii.cyanGlowSubtle else wii.tileSurface
                                            )
                                            .border(
                                                1.dp,
                                                if (isActive) wii.accentCyan.copy(alpha = 0.45f) else wii.tileBorder,
                                                RoundedCornerShape(6.dp)
                                            )
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.cheats_tools_entry_summary,
                                            set.enabledCount,
                                            set.entries.size
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Switch(
                                checked = set.masterEnabled,
                                onCheckedChange = { enabled ->
                                    onToggleMasterEnabled(set.gameId, set.gameTitle, enabled)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                    checkedTrackColor = wii.accentCyan,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    uncheckedTrackColor = wii.tileSurface,
                                    uncheckedBorderColor = wii.tileBorder
                                ),
                                modifier = Modifier.testTag("tools_cheat_toggle_${set.gameId}")
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    if (set.masterEnabled) R.string.cheats_state_on else R.string.cheats_state_off
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (set.masterEnabled) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { onOpenCheatManager(set.gameId, set.gameTitle) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = wii.cyanGlowSubtle,
                                    contentColor = wii.accentCyan
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("tools_cheat_edit_${set.gameId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.cheats_tools_edit_button),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // Info note at bottom for USB Loader GX, WiiFlow & Nintendont
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = wii.cyanGlowSubtle,
            border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.cheats_loader_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
