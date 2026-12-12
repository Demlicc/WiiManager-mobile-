package com.example.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.GameBackup
import com.example.model.GameCheatSet

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsCheatsSection(
    backups: List<GameBackup>,
    savedCheatSets: List<GameCheatSet>,
    onOpenCheatManager: (gameId: String, title: String) -> Unit
) {
    var manualGameId by remember { mutableStateOf("") }

    ToolsSectionCard(title = "Ocarina / Gecko Cheat-Codes (.gct)") {
        Text(
            text = "Verwalte Gecko-Cheats pro Spiel (Game ID), lade Codes online oder aus .txt/.gct-Dateien, aktiviere gewünschte Cheats und kompiliere gültige .gct-Dateien direkt nach /codes/<GAMEID>.gct.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = manualGameId,
                onValueChange = { manualGameId = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                label = { Text("Game ID (z. B. RMCE01)") },
                singleLine = true,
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
                modifier = Modifier.testTag("tools_open_cheat_manager_button")
            ) {
                Icon(Icons.Filled.Code, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Öffnen")
            }
        }

        if (backups.isNotEmpty()) {
            Text("Schnellauswahl aus Bibliothek", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                backups.distinctBy { it.gameId }.take(8).forEach { b ->
                    FilterChip(
                        selected = false,
                        onClick = { onOpenCheatManager(b.gameId, b.displayTitle) },
                        label = { Text("${b.gameId} • ${b.displayTitle.take(18)}") }
                    )
                }
            }
        }

        if (savedCheatSets.isNotEmpty()) {
            HorizontalDivider()
            Text(
                text = "Gespeicherte Cheat-Sets (${savedCheatSets.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            savedCheatSets.forEach { set ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${set.gameTitle} [${set.gameId}]", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "${set.enabledCount} von ${set.entries.size} Cheats aktiv",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { onOpenCheatManager(set.gameId, set.gameTitle) }) {
                        Text("Bearbeiten")
                    }
                }
            }
        }
    }
}
