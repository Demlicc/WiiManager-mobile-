package com.example.ui.screens.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppThemeMode
import com.example.ui.components.MonoTagChip
import com.example.ui.theme.WiiBlackBackground
import com.example.ui.theme.WiiBlackOutline
import com.example.ui.theme.WiiBlackPrimary
import com.example.ui.theme.WiiBlackSurface
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiTheme
import com.example.ui.theme.WiiWhiteBackground
import com.example.ui.theme.WiiWhiteOutline
import com.example.ui.theme.WiiWhitePrimary
import com.example.ui.theme.WiiWhiteSurface

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsThemeSection(
    selectedMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit
) {
    ToolsSectionCard(title = stringResource(R.string.settings_theme_title)) {
        ToolsThemePickerContent(
            selectedMode = selectedMode,
            onSelectThemeMode = onSelectThemeMode
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsThemePickerContent(
    selectedMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit
) {
    val wii = WiiTheme.colors

    Text(
        text = stringResource(R.string.settings_theme_subtitle),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            ThemePreviewTile(
                mode = AppThemeMode.WII_BLACK,
                isSelected = selectedMode == AppThemeMode.WII_BLACK,
                previewBg = WiiBlackBackground,
                previewCard = WiiBlackSurface,
                previewBorder = WiiBlackOutline,
                previewAccent = WiiBlackPrimary,
                onClick = { onSelectThemeMode(AppThemeMode.WII_BLACK) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_option_wii_black")
            )

            ThemePreviewTile(
                mode = AppThemeMode.WII_WHITE,
                isSelected = selectedMode == AppThemeMode.WII_WHITE,
                previewBg = WiiWhiteBackground,
                previewCard = WiiWhiteSurface,
                previewBorder = WiiWhiteOutline,
                previewAccent = WiiWhitePrimary,
                onClick = { onSelectThemeMode(AppThemeMode.WII_WHITE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_option_wii_white")
            )
        }

        // Unified badge legend matching the exact system color identity
        Text(
            text = stringResource(R.string.settings_theme_badges_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MonoTagChip("WII", wii.wiiBadgeContainer, wii.wiiBadgeAccent)
            MonoTagChip("GAMECUBE", wii.gameCubeBadgeContainer, wii.gameCubeBadgeAccent)
            MonoTagChip(stringResource(R.string.badge_legend_retro), wii.retroBadgeContainer, wii.retroBadgeAccent)
            MonoTagChip(stringResource(R.string.badge_legend_homebrew), wii.homebrewBadgeContainer, wii.homebrewBadgeAccent)
        }
}

@Composable
private fun ThemePreviewTile(
    mode: AppThemeMode,
    isSelected: Boolean,
    previewBg: Color,
    previewCard: Color,
    previewBorder: Color,
    previewAccent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Surface(
        onClick = onClick,
        shape = WiiChannelShape,
        color = if (isSelected) wii.cyanGlowSubtle else wii.tileSurfaceElevated.copy(alpha = 0.6f),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) wii.accentCyan else wii.tileBorder
        ),
        modifier = modifier.heightIn(min = 108.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            // Mini Wii Channel screen preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(previewBg)
                    .border(1.dp, previewBorder, RoundedCornerShape(8.dp))
                    .padding(6.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 16.dp, height = 28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(previewCard)
                            .border(1.dp, previewBorder, RoundedCornerShape(4.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(previewAccent)
                        )
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(previewAccent)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(previewCard)
                                .border(0.5.dp, previewBorder, RoundedCornerShape(3.dp))
                        )
                    }
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "${mode.label} aktiv",
                        tint = previewAccent,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(16.dp)
                    )
                }
            }

            val modeTitle = if (mode == AppThemeMode.WII_BLACK) {
                stringResource(R.string.theme_wii_black_title)
            } else {
                stringResource(R.string.theme_wii_white_title)
            }
            val modeSubtitle = if (mode == AppThemeMode.WII_BLACK) {
                stringResource(R.string.theme_wii_black_subtitle)
            } else {
                stringResource(R.string.theme_wii_white_subtitle)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = modeTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) wii.accentCyan else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = modeSubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
