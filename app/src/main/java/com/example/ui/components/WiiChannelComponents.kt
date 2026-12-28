package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ConsoleSystem
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiChipShape
import com.example.ui.theme.WiiTheme

/**
 * Unified Modern Wii system badge colors:
 * - Wii: Cyan (#00B4FF)
 * - GameCube: Indigo (#5B4BFF)
 * - Retro / Custom Emulators: Warm Amber (#F59E0B)
 */
@Composable
fun systemBadgeColors(system: ConsoleSystem): Pair<Color, Color> {
    val wii = WiiTheme.colors
    return when {
        system == ConsoleSystem.WII -> wii.wiiBadgeContainer to wii.wiiBadgeAccent
        system == ConsoleSystem.GAMECUBE -> wii.gameCubeBadgeContainer to wii.gameCubeBadgeAccent
        system == ConsoleSystem.WAD || system == ConsoleSystem.HOMEBREW -> wii.homebrewBadgeContainer to wii.homebrewBadgeAccent
        system.isRetroEmulator -> wii.retroBadgeContainer to wii.retroBadgeAccent
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
fun systemAccentColor(system: ConsoleSystem): Color {
    val wii = WiiTheme.colors
    return when {
        system == ConsoleSystem.WII -> wii.wiiBadgeAccent
        system == ConsoleSystem.GAMECUBE -> wii.gameCubeBadgeAccent
        system == ConsoleSystem.WAD || system == ConsoleSystem.HOMEBREW -> wii.homebrewBadgeAccent
        system.isRetroEmulator -> wii.retroBadgeAccent
        else -> MaterialTheme.colorScheme.outline
    }
}

@Composable
fun homebrewBadgeColors(): Pair<Color, Color> {
    val wii = WiiTheme.colors
    return wii.homebrewBadgeContainer to wii.homebrewBadgeAccent
}

/**
 * Glowing stylized optical disc emblem used in the TopAppBar and Empty State.
 */
@Composable
fun WiiDiscLogoMark(
    size: Dp = 34.dp,
    accentColor: Color = WiiTheme.colors.accentCyan,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = this.size.minDimension / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)

            // Outer ambient glow halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = if (wii.isDark) 0.40f else 0.25f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )

            // Metallic disc body
            val discRadius = radius * 0.84f
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.92f),
                        if (wii.isDark) Color(0xFF1F364D) else Color(0xFFDCEBF7),
                        accentColor.copy(alpha = 0.45f),
                        if (wii.isDark) Color(0xFF132030) else Color(0xFFFFFFFF),
                        accentColor.copy(alpha = 0.92f)
                    ),
                    center = center
                ),
                radius = discRadius,
                center = center
            )

            // Fine reflective disc rim
            drawCircle(
                color = Color.White.copy(alpha = if (wii.isDark) 0.28f else 0.72f),
                radius = discRadius,
                center = center,
                style = Stroke(width = 1.2.dp.toPx())
            )

            // Inner ring
            drawCircle(
                color = Color.White.copy(alpha = 0.35f),
                radius = discRadius * 0.46f,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Center spindle hole
            drawCircle(
                color = if (wii.isDark) Color(0xFF0B0E14) else Color(0xFFEEF2F6),
                radius = discRadius * 0.26f,
                center = center
            )
        }
    }
}

/**
 * Compact header status pill showing drive readiness with a live colored dot.
 * Tapping opens drive selection / mount options.
 */
@Composable
fun WiiDriveStatusChip(
    label: String,
    isConnected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    val dotColor = if (isConnected) StatusSuccess else wii.accentCyan
    val bgColor = if (isConnected) {
        StatusSuccess.copy(alpha = if (wii.isDark) 0.14f else 0.12f)
    } else {
        wii.cyanGlowSubtle
    }
    val borderColor = if (isConnected) {
        StatusSuccess.copy(alpha = 0.42f)
    } else {
        wii.accentCyan.copy(alpha = 0.42f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(bgColor)
                .border(1.dp, borderColor, CircleShape)
                .padding(horizontal = 11.dp, vertical = 7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isConnected) {
                    if (wii.isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                } else {
                    wii.accentCyan
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Atmospheric Disc + SD + USB console backdrop.
 * When games/content are displayed (emphasizeArtwork = false), the image is strongly dimmed
 * and faded into the background so cards stay razor-sharp and calm to read.
 */
@Composable
fun WiiConsoleBackdrop(
    emphasizeArtwork: Boolean = false,
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background
    val isDark = WiiTheme.colors.isDark
    val imageAlpha = when {
        isDark && emphasizeArtwork -> 0.56f
        isDark -> 0.10f
        emphasizeArtwork -> 0.78f
        else -> 0.55f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        // Subtle ambient Wii-Cyan glow near top edge for console depth
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            WiiTheme.colors.accentCyan.copy(alpha = if (isDark) 0.09f else 0.08f),
                            Color.Transparent
                        )
                    )
                )
        )

        Box(
            contentAlignment = if (emphasizeArtwork) Alignment.Center else Alignment.TopCenter,
            modifier = Modifier
                .fillMaxWidth()
                .align(if (emphasizeArtwork) Alignment.Center else Alignment.TopCenter)
        ) {
            Image(
                painter = painterResource(id = R.drawable.bg_start_onboarding),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(imageAlpha)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to bgColor.copy(
                                alpha = when {
                                    isDark && emphasizeArtwork -> 0.72f
                                    isDark -> 0.35f
                                    emphasizeArtwork -> 0.42f
                                    else -> 0.25f
                                }
                            ),
                            0.22f to Color.Transparent,
                            0.74f to Color.Transparent,
                            1.0f to bgColor.copy(alpha = if (isDark) 1.0f else 0.58f)
                        )
                    )
            )
        }

        // Calm readability scrim over populated screens (light translucent veil in Wii White)
        if (!emphasizeArtwork) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (isDark) {
                                listOf(
                                    bgColor.copy(alpha = 0.55f),
                                    bgColor.copy(alpha = 0.90f),
                                    bgColor
                                )
                            } else {
                                listOf(
                                    bgColor.copy(alpha = 0.45f),
                                    bgColor.copy(alpha = 0.55f),
                                    bgColor.copy(alpha = 0.62f)
                                )
                            }
                        )
                    )
            )
        }
    }
}

/**
 * Animated console-style segmented switch for Intern / USB-SD storage separation.
 */
@Composable
fun WiiSegmentedSwitch(
    firstLabel: String,
    firstIcon: ImageVector,
    secondLabel: String,
    secondIcon: ImageVector,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    firstTestTag: String,
    secondTestTag: String,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(wii.segmentedTrack)
            .border(
                width = 1.dp,
                color = if (wii.isDark) Color.White.copy(alpha = 0.06f) else wii.tileBorder,
                shape = RoundedCornerShape(14.dp)
            )
            .padding(4.dp)
    ) {
        val segmentWidth = maxWidth / 2
        val indicatorOffset by animateDpAsState(
            targetValue = if (selectedIndex == 0) 0.dp else segmentWidth,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "segmented_offset"
        )

        // Sliding pill indicator
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .fillMaxHeight()
                .then(
                    if (!wii.isDark) {
                        Modifier.shadow(2.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black.copy(alpha = 0.08f))
                    } else {
                        Modifier
                    }
                )
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.verticalGradient(
                        colors = if (wii.isDark) {
                            listOf(wii.segmentedPill, wii.tileSurface)
                        } else {
                            listOf(Color.White, Color(0xFFF6F9FC))
                        }
                    )
                )
                .border(
                    width = 1.dp,
                    color = if (wii.isDark) wii.accentCyan.copy(alpha = 0.42f) else wii.accentCyan.copy(alpha = 0.30f),
                    shape = RoundedCornerShape(10.dp)
                )
        )

        Row(modifier = Modifier.fillMaxSize()) {
            SegmentedOption(
                label = firstLabel,
                icon = firstIcon,
                selected = selectedIndex == 0,
                onClick = { onSelect(0) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(firstTestTag)
            )
            SegmentedOption(
                label = secondLabel,
                icon = secondIcon,
                selected = selectedIndex == 1,
                onClick = { onSelect(1) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(secondTestTag)
            )
        }
    }
}

@Composable
private fun SegmentedOption(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    val contentColor by animateColorAsState(
        targetValue = if (selected) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(160),
        label = "seg_color"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = wii.accentCyan),
                onClick = onClick
            )
            .padding(horizontal = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact flat filled search bar (height 46dp, rounded 14dp, zero harsh OutlinedTextField box).
 */
@Composable
fun WiiSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    accentColor: Color = WiiTheme.colors.accentCyan,
    testTagName: String = "library_search_input"
) {
    val wii = WiiTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(wii.searchBarFill)
            .border(
                width = 1.dp,
                color = if (wii.isDark) Color.White.copy(alpha = 0.06f) else wii.tileBorder.copy(alpha = 0.7f),
                shape = RoundedCornerShape(14.dp)
            )
            .padding(start = 14.dp, end = if (query.isNotEmpty()) 2.dp else 14.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = if (query.isNotEmpty()) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.weight(1f)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(accentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTagName)
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Suche leeren",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Distinct Wii-Channel-style button (14dp rounded corners, crisp 1dp border, subtle top highlight).
 */
@Composable
fun WiiChannelButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accented: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val wii = WiiTheme.colors
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        accented -> wii.accentCyan
        else -> wii.tileSurfaceElevated
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        accented -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        !enabled -> wii.tileBorder.copy(alpha = 0.4f)
        accented -> if (wii.isDark) Color.White.copy(alpha = 0.22f) else wii.accentCyan
        else -> if (wii.isDark) wii.cardTopHighlight else wii.tileBorder
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = WiiChannelShape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (!wii.isDark && enabled) 1.dp else 0.dp,
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun WiiChannelOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val wii = WiiTheme.colors
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = WiiChannelShape,
        border = BorderStroke(
            width = if (highlighted) 1.5.dp else 1.dp,
            color = when {
                !enabled -> wii.tileBorder.copy(alpha = 0.4f)
                highlighted -> wii.accentCyan
                else -> wii.tileBorder
            }
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (highlighted) wii.cyanGlowSubtle else wii.tileSurface.copy(alpha = 0.85f),
            contentColor = if (highlighted) wii.accentCyan else MaterialTheme.colorScheme.onSurface
        ),
        contentPadding = contentPadding,
        modifier = modifier.heightIn(min = 48.dp),
        content = content
    )
}

/**
 * Sleek custom filter chip without clunky Material checkmarks.
 * Uses crisp subtle fill, color dot when active, and 48dp minimum touch target.
 */
@Composable
fun WiiChannelChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = WiiTheme.colors.accentCyan,
    leadingIcon: ImageVector? = null
) {
    val wii = WiiTheme.colors
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = if (wii.isDark) 0.18f else 0.14f)
        } else {
            wii.searchBarFill
        },
        animationSpec = tween(160),
        label = "chip_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = 0.72f)
        } else if (wii.isDark) {
            Color.White.copy(alpha = 0.06f)
        } else {
            wii.tileBorder.copy(alpha = 0.75f)
        },
        animationSpec = tween(160),
        label = "chip_border"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) {
            if (wii.isDark) Color.White else accentColor
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(160),
        label = "chip_text"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(bgColor)
                .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                .padding(horizontal = 13.dp, vertical = 8.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            } else if (selected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

data class WiiNavBarItem(
    val id: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * Sleek custom console bottom navigation bar with a clean top divider,
 * sharp icons, compact label, and a glowing 24dp Wii-Cyan bar UNDER the active tab.
 * Explicitly respects WindowInsets.navigationBars.
 */
@Composable
fun WiiBottomNavBar(
    items: List<WiiNavBarItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(wii.navBarContainer)
    ) {
        HorizontalDivider(thickness = 1.dp, color = wii.navBarBorder)
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(64.dp)
                .padding(horizontal = 4.dp)
        ) {
            items.forEach { item ->
                val isSelected = item.id == selectedId
                val tintColor by animateColorAsState(
                    targetValue = if (isSelected) wii.accentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(160),
                    label = "nav_tint"
                )
                val indicatorWidth by animateDpAsState(
                    targetValue = if (isSelected) 24.dp else 0.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "nav_indicator_w"
                )
                val interactionSource = remember { MutableInteractionSource() }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(WiiChipShape)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(color = wii.accentCyan),
                            onClick = { onSelect(item.id) }
                        )
                        .testTag("nav_tab_${item.id.lowercase()}")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(top = 4.dp, bottom = 3.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
                                contentDescription = item.label,
                                tint = tintColor,
                                modifier = Modifier.size(22.dp)
                            )
                            if (item.badgeCount > 0) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-5).dp)
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(wii.accentCyan)
                                        .border(1.dp, wii.navBarContainer, CircleShape)
                                ) {
                                    Text(
                                        text = if (item.badgeCount > 9) "9+" else item.badgeCount.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = tintColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        // Glowing 24dp Wii-Cyan bar indicator underneath the active tab
                        Box(
                            modifier = Modifier
                                .width(indicatorWidth)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            wii.accentCyan.copy(alpha = 0.72f),
                                            wii.accentCyan,
                                            wii.accentCyan.copy(alpha = 0.72f)
                                        )
                                    )
                                )
                        )
                    }
                }
            }
        }
    }
}
