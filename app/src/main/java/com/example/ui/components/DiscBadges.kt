package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.io.BinaryUtils
import com.example.model.ConsoleSystem
import com.example.model.GameBackup
import com.example.model.GameCheatSet
import com.example.model.StorageSourceType
import com.example.model.VerificationState
import com.example.ui.dialogs.CardConvertActionKind
import com.example.ui.dialogs.cardFormatBadgeText
import com.example.ui.dialogs.isDirectConvertible
import com.example.ui.dialogs.plannedCardAction
import androidx.compose.material.icons.filled.SwapHoriz
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiBadgeShape
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiTheme
import java.io.File

@Composable
fun MonoTagChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color? = null
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(7.dp),
        border = borderColor?.let { BorderStroke(1.dp, it) },
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

/**
 * Console-grade cover/disc artwork tile with stylized optical disc Canvas graphics
 * in the system's signature gradient (Wii Cyan, GameCube Indigo, Retro Warm Amber).
 * Overlays real cover art seamlessly if cached.
 */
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
    val wii = WiiTheme.colors
    val sysAccent = systemAccentColor(system)

    val (topColor, bottomColor) = when {
        system == ConsoleSystem.WII -> Color(0xFF00B4FF) to Color(0xFF006499)
        system == ConsoleSystem.GAMECUBE -> Color(0xFF7B6CFF) to Color(0xFF392B9E)
        system == ConsoleSystem.WAD || system == ConsoleSystem.HOMEBREW -> Color(0xFF10B981) to Color(0xFF047857)
        system.isRetroEmulator -> Color(0xFFFBBF24) to Color(0xFFB45309)
        else -> sysAccent to sysAccent.copy(alpha = 0.6f)
    }

    val tileShape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 68.dp, height = 84.dp)
            .clip(tileShape)
            .background(if (wii.isDark) Color.Transparent else wii.iconContainerBg)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        topColor.copy(alpha = if (wii.isDark) 0.30f else 0.20f),
                        bottomColor.copy(alpha = if (wii.isDark) 0.42f else 0.28f)
                    )
                )
            )
            .border(
                width = 1.dp,
                color = when {
                    isSelected -> wii.accentCyan
                    wii.isDark -> topColor.copy(alpha = 0.42f)
                    else -> wii.iconContainerBorder
                },
                shape = tileShape
            )
    ) {
        // Stylized optical disc background artwork
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp)
        ) {
            val discRadius = size.minDimension * 0.47f
            val center = Offset(size.width / 2f, size.height * 0.44f)

            // Disc sheen
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        topColor.copy(alpha = 0.85f),
                        Color.White.copy(alpha = if (wii.isDark) 0.28f else 0.70f),
                        bottomColor.copy(alpha = 0.80f),
                        topColor.copy(alpha = 0.45f),
                        topColor.copy(alpha = 0.85f)
                    ),
                    center = center
                ),
                radius = discRadius,
                center = center
            )

            // Crisp specular edge
            drawCircle(
                color = Color.White.copy(alpha = if (wii.isDark) 0.34f else 0.72f),
                radius = discRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Inner groove ring
            drawCircle(
                color = Color.White.copy(alpha = 0.26f),
                radius = discRadius * 0.45f,
                center = center,
                style = Stroke(width = 0.9.dp.toPx())
            )

            // Spindle center hole
            drawCircle(
                color = if (wii.isDark) Color(0xFF101620) else Color(0xFFF3F7FA),
                radius = discRadius * 0.23f,
                center = center
            )
        }

        // System micro-badge pill pinned at the bottom of the tile
        Surface(
            color = if (wii.isDark) Color(0xCC0B0E14) else Color(0xE6FFFFFF),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 5.dp)
        ) {
            Text(
                text = when {
                    system == ConsoleSystem.WII -> "WII"
                    system == ConsoleSystem.GAMECUBE -> "GC"
                    else -> labelText.take(6).uppercase()
                },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
                color = if (wii.isDark) topColor else bottomColor,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }

        if (!coverFilePath.isNullOrBlank()) {
            AsyncImage(
                model = File(coverFilePath),
                contentDescription = "$gameId cover art",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(tileShape)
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
                    .background(wii.accentCyan)
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = stringResource(R.string.cd_selected),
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
    onTransferClick: (() -> Unit)? = null,
    cheatSet: GameCheatSet? = null,
    onCheatClick: (() -> Unit)? = null,
    onCheatQuickToggle: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    val sysAccent = systemAccentColor(backup.system)
    val (sysBg, sysFg) = systemBadgeColors(backup.system)

    val borderColor = when {
        isSelected -> wii.accentCyan
        backup.issues.isNotEmpty() -> StatusWarning.copy(alpha = 0.65f)
        else -> wii.tileBorder
    }

    val cardBrush = if (isSelected) {
        Brush.verticalGradient(
            colors = listOf(
                wii.accentCyan.copy(alpha = if (wii.isDark) 0.20f else 0.14f),
                wii.accentCyan.copy(alpha = if (wii.isDark) 0.10f else 0.08f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(wii.cardGradientTop, wii.cardGradientBottom)
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!wii.isDark) {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = WiiChannelShape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.06f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(WiiChannelShape)
            .background(cardBrush)
            .border(if (isSelected) 1.5.dp else 1.dp, borderColor, WiiChannelShape)
            .testTag("game_backup_card_${backup.gameId}")
            .combinedClickable(
                onClick = {
                    if (selectionMode) onLongClick() else onClick()
                },
                onLongClick = onLongClick
            )
    ) {
        // Subtle 1dp top specular light edge for console card depth
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            wii.cardTopHighlight,
                            Color.Transparent
                        )
                    )
                )
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            SystemMonogramTile(
                gameId = backup.gameId,
                system = backup.system,
                isSelected = isSelected,
                coverFilePath = coverFilePath,
                systemDisplayLabel = backup.systemDisplayLabel
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Title (max 2 lines, bold, crisp contrast)
                Text(
                    text = backup.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Calm Metadata Pill Row: System | Format | Monospace Game-ID | Size | Split/DL
                val formatTag = backup.cardFormatBadgeText()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MonoTagChip(
                        text = backup.systemDisplayLabel,
                        containerColor = sysBg,
                        contentColor = sysFg,
                        borderColor = sysAccent.copy(alpha = 0.30f)
                    )
                    MonoTagChip(
                        text = formatTag,
                        containerColor = wii.tileSurfaceElevated,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = wii.tileBorder
                    )
                    if (!backup.system.isRetroEmulator) {
                        MonoTagChip(
                            text = backup.gameId,
                            containerColor = wii.tileSurfaceElevated,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    MonoTagChip(
                        text = BinaryUtils.formatByteSize(backup.totalSizeBytes),
                        containerColor = wii.tileSurfaceElevated,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (backup.isSplit) {
                        MonoTagChip(
                            text = stringResource(R.string.split_parts_short, backup.parts.size),
                            containerColor = wii.retroBadgeContainer,
                            contentColor = wii.retroBadgeAccent
                        )
                    }
                    if (backup.isDualLayer) {
                        MonoTagChip(
                            text = "DL",
                            containerColor = StatusWarning.copy(alpha = 0.18f),
                            contentColor = wii.retroBadgeAccent
                        )
                    }
                }

                // Bottom Status & Direct Action Row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        val isExternal = backup.sourceType == StorageSourceType.USB_SD
                        val dotColor = if (isExternal) wii.homebrewBadgeAccent else MaterialTheme.colorScheme.onSurfaceVariant
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = stringResource(
                                if (isExternal) R.string.source_badge_usb_sd else R.string.source_badge_internal
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isExternal) wii.homebrewBadgeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        VerificationStatusBadge(state = backup.verificationState)
                    }

                    if (onTransferClick != null && !selectionMode) {
                        val isConvertible = backup.isDirectConvertible()
                        val actionSpec = backup.plannedCardAction()
                        val actionLabel = if (isConvertible) {
                            when (actionSpec.kind) {
                                CardConvertActionKind.CONVERT_TO_TARGET ->
                                    stringResource(R.string.action_convert_to_target, actionSpec.targetLabel.orEmpty())
                                CardConvertActionKind.PREPARE_FOR_SYSTEM ->
                                    stringResource(R.string.action_prepare_for_target, actionSpec.targetLabel.orEmpty())
                                CardConvertActionKind.EXTRACT_FOR_SYSTEM ->
                                    stringResource(R.string.action_extract_for_target, actionSpec.targetLabel.orEmpty())
                                CardConvertActionKind.CONVERT_GENERIC ->
                                    stringResource(R.string.action_convert_short)
                            }
                        } else {
                            stringResource(R.string.action_send)
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onTransferClick)
                                .testTag(
                                    if (isConvertible) "card_convert_${backup.gameId}"
                                    else "card_transfer_${backup.gameId}"
                                )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isConvertible) wii.accentCyan else wii.cyanGlowSubtle)
                                    .border(
                                        1.dp,
                                        if (isConvertible) wii.accentCyan else wii.accentCyan.copy(alpha = 0.40f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isConvertible) Icons.Filled.SwapHoriz else Icons.Filled.DriveFileMove,
                                    contentDescription = "$actionLabel ${backup.displayTitle}",
                                    tint = if (isConvertible) MaterialTheme.colorScheme.onPrimary else wii.accentCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = actionLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isConvertible) MaterialTheme.colorScheme.onPrimary else wii.accentCyan,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Compact Cheat Quick-Action & Toggle row (Wii & GameCube only)
                val supportsOcarinaCheats = backup.system == ConsoleSystem.WII || backup.system == ConsoleSystem.GAMECUBE
                if (supportsOcarinaCheats && onCheatClick != null && !selectionMode) {
                    val activeCount = cheatSet?.enabledCount ?: 0
                    val totalCount = cheatSet?.entries?.size ?: 0
                    val masterEnabled = cheatSet?.masterEnabled ?: false
                    val hasSavedCheats = totalCount > 0
                    val isActive = hasSavedCheats && masterEnabled && activeCount > 0
                    val chipText = when {
                        isActive -> stringResource(R.string.cheats_card_badge_active, activeCount)
                        hasSavedCheats -> stringResource(R.string.cheats_card_badge_off, totalCount)
                        else -> stringResource(R.string.cheats_card_badge_short)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onCheatClick)
                                .testTag("card_cheats_${backup.gameId}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isActive) wii.cyanGlowSubtle else wii.tileSurfaceElevated)
                                    .border(
                                        1.dp,
                                        if (isActive) wii.accentCyan.copy(alpha = 0.6f) else wii.tileBorder,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Code,
                                    contentDescription = chipText,
                                    tint = if (isActive) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = chipText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isActive) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }

                        if (hasSavedCheats && onCheatQuickToggle != null) {
                            val nextEnabled = !masterEnabled
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onCheatQuickToggle(nextEnabled) }
                                    .testTag("card_cheats_toggle_${backup.gameId}")
                            ) {
                                Text(
                                    text = stringResource(
                                        if (masterEnabled) R.string.cheats_state_on else R.string.cheats_state_off
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (masterEnabled) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (masterEnabled) wii.cyanGlowSubtle else wii.tileSurfaceElevated
                                        )
                                        .border(
                                            1.dp,
                                            if (masterEnabled) wii.accentCyan.copy(alpha = 0.55f) else wii.tileBorder,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                if (backup.issues.isNotEmpty()) {
                    val issueText = when {
                        com.example.model.DemoLibraryFixtures.isDemoBackup(backup) &&
                            backup.format == com.example.model.DiscFormat.NKIT ->
                            stringResource(R.string.demo_issue_nkit_short)
                        com.example.model.DemoLibraryFixtures.isDemoBackup(backup) &&
                            backup.format == com.example.model.DiscFormat.GCZ ->
                            stringResource(R.string.demo_issue_gcz_short)
                        else -> backup.issues.first()
                    }
                    Text(
                        text = issueText,
                        style = MaterialTheme.typography.labelSmall,
                        color = wii.retroBadgeAccent,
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
    val wii = WiiTheme.colors
    val (label, icon, tint, container) = when (state) {
        VerificationState.VERIFIED_FULL -> QuadStatus(
            stringResource(R.string.status_verified),
            Icons.Filled.VerifiedUser,
            wii.homebrewBadgeAccent,
            wii.homebrewBadgeContainer
        )
        VerificationState.HEADER_OK -> QuadStatus(
            stringResource(R.string.status_header_ok),
            Icons.Outlined.Shield,
            wii.wiiBadgeAccent,
            wii.wiiBadgeContainer
        )
        VerificationState.WARNING -> QuadStatus(
            stringResource(R.string.status_warning),
            Icons.Filled.ErrorOutline,
            wii.retroBadgeAccent,
            wii.retroBadgeContainer
        )
        VerificationState.CORRUPT -> QuadStatus(
            stringResource(R.string.status_corrupt),
            Icons.Filled.ErrorOutline,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer
        )
        VerificationState.UNVERIFIED -> QuadStatus(
            stringResource(R.string.status_unverified),
            Icons.Filled.Layers,
            MaterialTheme.colorScheme.onSurfaceVariant,
            wii.tileSurfaceElevated
        )
    }

    Surface(
        color = container,
        contentColor = tint,
        shape = WiiBadgeShape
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
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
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
            contentDescription = stringResource(R.string.cd_status_verified),
            tint = StatusSuccess,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.HEADER_OK -> Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = stringResource(R.string.cd_status_header_ok),
            tint = WiiTheme.colors.wiiBadgeAccent,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.WARNING, VerificationState.CORRUPT -> Icon(
            imageVector = Icons.Filled.ErrorOutline,
            contentDescription = stringResource(R.string.cd_status_warning),
            tint = StatusWarning,
            modifier = Modifier.size(18.dp)
        )
        VerificationState.UNVERIFIED -> Icon(
            imageVector = Icons.Filled.Layers,
            contentDescription = stringResource(R.string.cd_status_unverified),
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(16.dp)
        )
    }
}
