package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.io.BinaryUtils
import com.example.model.ConsoleSystem
import com.example.model.GameBackup
import com.example.model.StorageSourceType
import com.example.model.VerificationState
import com.example.ui.theme.StatusGameCube
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWii
import java.io.File

@Composable
fun MonoTagChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun SystemMonogramTile(
    gameId: String,
    system: ConsoleSystem,
    isSelected: Boolean,
    coverFilePath: String? = null,
    systemDisplayLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val labelText = systemDisplayLabel?.takeIf { it.isNotBlank() } ?: system.label
    val accent = when (system) {
        ConsoleSystem.WII -> StatusWii
        ConsoleSystem.GAMECUBE -> StatusGameCube
        ConsoleSystem.N64,
        ConsoleSystem.SNES,
        ConsoleSystem.NES,
        ConsoleSystem.GBA_GB -> MaterialTheme.colorScheme.tertiary
        ConsoleSystem.SEGA,
        ConsoleSystem.PS1 -> MaterialTheme.colorScheme.secondary
        ConsoleSystem.PCE,
        ConsoleSystem.ATARI,
        ConsoleSystem.ARCADE -> StatusWarning
        ConsoleSystem.CUSTOM_EMU -> MaterialTheme.colorScheme.primary
        ConsoleSystem.UNKNOWN -> MaterialTheme.colorScheme.outline
    }
    val gradient = Brush.linearGradient(
        colors = listOf(
            accent.copy(alpha = if (isSelected) 0.35f else 0.18f),
            accent.copy(alpha = if (isSelected) 0.16f else 0.06f)
        )
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 68.dp, height = 88.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(gradient)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (system.isRetroEmulator) Icons.Outlined.VideogameAsset else Icons.Outlined.Album,
                contentDescription = labelText,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = if (system.isRetroEmulator) labelText.take(6).uppercase() else gameId.take(6),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        if (!coverFilePath.isNullOrBlank()) {
            AsyncImage(
                model = File(coverFilePath),
                contentDescription = "$gameId cover art",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(2.dp)
            )
        }

        if (isSelected) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun GameBackupCard(
    backup: GameBackup,
    coverFilePath: String?,
    isSelected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else if (backup.issues.isNotEmpty()) {
        StatusWarning.copy(alpha = 0.5f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("game_backup_card_${backup.gameId}")
            .combinedClickable(
                onClick = {
                    if (selectionMode) onLongClick() else onClick()
                },
                onLongClick = onLongClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            SystemMonogramTile(
                gameId = backup.gameId,
                system = backup.system,
                isSelected = isSelected,
                coverFilePath = coverFilePath,
                systemDisplayLabel = backup.systemDisplayLabel
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = backup.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    VerificationStatusBadge(state = backup.verificationState)
                }

                val originLabel = backup.mountDisplayName.ifBlank { backup.sourceType.shortBadge }
                val locationSnippet = backup.relativeFolderLabel
                    .takeIf { it.isNotBlank() && it != "/" && it != originLabel }
                    ?.let { "$originLabel/$it" }
                    ?: "$originLabel • ${backup.primaryFileName}"
                Text(
                    text = if (backup.system.isRetroEmulator) {
                        "${backup.systemDisplayLabel} • $locationSnippet"
                    } else {
                        "${backup.gameId} • ${backup.region.shortCode} • $locationSnippet"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MonoTagChip(
                        text = backup.sourceType.shortBadge,
                        containerColor = if (backup.sourceType == StorageSourceType.USB_SD) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (backup.sourceType == StorageSourceType.USB_SD) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    )
                    MonoTagChip(
                        text = backup.systemDisplayLabel.uppercase(),
                        containerColor = when {
                            backup.system == ConsoleSystem.WII -> MaterialTheme.colorScheme.primaryContainer
                            backup.system.isRetroEmulator -> MaterialTheme.colorScheme.tertiaryContainer
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = when {
                            backup.system == ConsoleSystem.WII -> MaterialTheme.colorScheme.onPrimaryContainer
                            backup.system.isRetroEmulator -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    )
                    val formatTag = when {
                        backup.system.isRetroEmulator && !backup.compressionLabel.isNullOrBlank() -> {
                            backup.compressionLabel.substringBefore(" (").take(16)
                        }
                        else -> backup.compressionLabel
                            ?.substringAfter('(', "")
                            ?.substringBefore(')')
                            ?.takeIf { it.isNotBlank() && it.length <= 10 }
                            ?.let { "${backup.format.name} • $it" }
                            ?: backup.format.name
                    }
                    MonoTagChip(
                        text = formatTag,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    MonoTagChip(
                        text = BinaryUtils.formatByteSize(backup.totalSizeBytes),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    if (backup.isSplit) {
                        MonoTagChip(
                            text = "${backup.parts.size} TEILE",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    if (backup.isDualLayer) {
                        MonoTagChip(
                            text = "DL",
                            containerColor = StatusWarning.copy(alpha = 0.2f),
                            contentColor = StatusWarning
                        )
                    }
                    if (backup.discNumber > 0) {
                        MonoTagChip(
                            text = backup.discLabel,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (backup.issues.isNotEmpty()) {
                    Text(
                        text = backup.issues.first(),
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusWarning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun VerificationStatusBadge(state: VerificationState) {
    val (label, icon, tint, container) = when (state) {
        VerificationState.VERIFIED_FULL -> QuadStatus(
            "Geprüft",
            Icons.Filled.VerifiedUser,
            StatusSuccess,
            StatusSuccess.copy(alpha = 0.16f)
        )
        VerificationState.HEADER_OK -> QuadStatus(
            "Bereit",
            Icons.Outlined.Shield,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        )
        VerificationState.WARNING -> QuadStatus(
            "Prüfen",
            Icons.Filled.ErrorOutline,
            StatusWarning,
            StatusWarning.copy(alpha = 0.18f)
        )
        VerificationState.CORRUPT -> QuadStatus(
            "Defekt",
            Icons.Filled.ErrorOutline,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        )
        VerificationState.UNVERIFIED -> QuadStatus(
            "Neu",
            Icons.Filled.Layers,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceVariant
        )
    }

    Surface(
        color = container,
        contentColor = tint,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

private data class QuadStatus(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tint: Color,
    val container: Color
)

@Composable
fun VerificationMiniIcon(state: VerificationState) {
    when (state) {
        VerificationState.VERIFIED_FULL -> Icon(
            imageVector = Icons.Filled.VerifiedUser,
            contentDescription = "Verified hash and structure",
            tint = StatusSuccess,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.HEADER_OK -> Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = "Header valid",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.WARNING, VerificationState.CORRUPT -> Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = "Warning or corrupt",
            tint = StatusWarning,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.UNVERIFIED -> Icon(
            imageVector = Icons.Filled.Layers,
            contentDescription = "Unverified",
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(16.dp)
        )
    }
}
