package com.example.ui.screens.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSettings
import com.example.model.SplitPreset
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.WiiTheme
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SplitOptionsDialog(
    settings: AppSettings,
    onUpdateSplitPreset: (SplitPreset, Int?) -> Unit,
    onUpdateConversionOptions: (Boolean, Boolean, Int, Int) -> Unit,
    onUpdateTransferDefaults: (Boolean, Boolean) -> Unit,
    onUpdateAutoConvertAndFormat: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customMbText by remember(settings.customSplitSizeMb) {
        mutableStateOf(settings.customSplitSizeMb.toString())
    }
    var otherSystemsExpanded by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (otherSystemsExpanded) 180f else 0f,
        animationSpec = tween(200),
        label = "other_fs_chevron"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Fixed Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, bottom = 10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(wii.cyanGlowSubtle)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = wii.accentCyan,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.tools_row_split_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("split_options_close_icon")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = wii.tileBorder.copy(alpha = 0.7f)
            )

            // Scrollable Body
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Section 1 Header: Wii / WBFS & Split Boundary
                SheetSectionLabel(text = stringResource(R.string.split_sheet_section_wii))

                // Card 1A: Wii Conversion & Split Boundary
                SheetOptionCard {
                    SheetToggleRow(
                        title = stringResource(R.string.split_sheet_wii_convert_title),
                        subtitle = stringResource(R.string.split_sheet_wii_convert_subtitle),
                        checked = settings.defaultConvertWiiIsoToWbfs,
                        enabled = settings.autoConvertAndFormat,
                        onCheckedChange = {
                            onUpdateTransferDefaults(it, settings.defaultVerifyAfterTransfer)
                        },
                        switchTag = "switch_default_wii_to_wbfs"
                    )

                    SheetCardDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.split_sheet_boundary_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SplitPreset.entries.forEach { preset ->
                                SheetSelectableChip(
                                    label = localizedSplitPresetLabel(preset),
                                    selected = settings.defaultSplitPreset == preset,
                                    onClick = { onUpdateSplitPreset(preset, null) },
                                    modifier = Modifier.testTag("split_preset_${preset.name.lowercase()}")
                                )
                            }
                        }

                        // Compact byte-limit info strip
                        val byteLimitText = localizedSplitPresetInfo(settings)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(wii.cyanGlowSubtle)
                                .border(1.dp, wii.accentCyan.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = byteLimitText,
                                style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (settings.defaultSplitPreset == SplitPreset.CUSTOM) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = customMbText,
                                    onValueChange = { customMbText = it.filter(Char::isDigit) },
                                    label = { Text(stringResource(R.string.split_sheet_custom_mib_label)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                WiiChannelButton(
                                    onClick = {
                                        val mb = customMbText.toIntOrNull() ?: 2048
                                        onUpdateSplitPreset(SplitPreset.CUSTOM, mb)
                                    },
                                    accented = true
                                ) {
                                    Text(stringResource(R.string.action_save))
                                }
                            }
                        }
                    }
                }

                // Card 1B: WBFS Scrubbing, Sector Size & I/O Buffer
                SheetOptionCard {
                    SheetToggleRow(
                        title = stringResource(R.string.split_sheet_scrub_empty_title),
                        subtitle = stringResource(R.string.split_sheet_scrub_empty_subtitle),
                        checked = settings.scrubEmptyBlocksOnWbfs,
                        onCheckedChange = {
                            onUpdateConversionOptions(
                                it,
                                settings.scrubUpdatePartitions,
                                settings.wbfsSectorShift,
                                settings.ioBufferSizeKb
                            )
                        },
                        switchTag = "switch_scrub_empty"
                    )

                    SheetCardDivider()

                    SheetToggleRow(
                        title = stringResource(R.string.split_sheet_remove_update_title),
                        subtitle = stringResource(R.string.split_sheet_remove_update_subtitle),
                        checked = settings.scrubUpdatePartitions,
                        onCheckedChange = {
                            onUpdateConversionOptions(
                                settings.scrubEmptyBlocksOnWbfs,
                                it,
                                settings.wbfsSectorShift,
                                settings.ioBufferSizeKb
                            )
                        },
                        switchTag = "switch_scrub_update"
                    )

                    SheetCardDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.split_sheet_sector_size_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                21 to stringResource(R.string.split_sheet_sector_2m),
                                22 to stringResource(R.string.split_sheet_sector_4m),
                                23 to stringResource(R.string.split_sheet_sector_8m)
                            ).forEach { (shift, label) ->
                                SheetSelectableChip(
                                    label = label,
                                    selected = settings.wbfsSectorShift == shift,
                                    onClick = {
                                        onUpdateConversionOptions(
                                            settings.scrubEmptyBlocksOnWbfs,
                                            settings.scrubUpdatePartitions,
                                            shift,
                                            settings.ioBufferSizeKb
                                        )
                                    },
                                    modifier = Modifier.testTag("wbfs_sector_shift_$shift")
                                )
                            }
                        }
                    }

                    SheetCardDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.split_sheet_io_buffer_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.split_sheet_io_buffer_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                1024 to "1 MiB",
                                2048 to "2 MiB",
                                4096 to "4 MiB",
                                8192 to "8 MiB"
                            ).forEach { (kb, label) ->
                                SheetSelectableChip(
                                    label = label,
                                    selected = settings.ioBufferSizeKb == kb,
                                    onClick = {
                                        onUpdateConversionOptions(
                                            settings.scrubEmptyBlocksOnWbfs,
                                            settings.scrubUpdatePartitions,
                                            settings.wbfsSectorShift,
                                            kb
                                        )
                                    },
                                    modifier = Modifier.testTag("io_buffer_${kb}kb")
                                )
                            }
                        }
                    }
                }

                // Section 2: Collapsible Card for Other Filesystems & Consoles
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (wii.isDark) wii.tileSurfaceElevated.copy(alpha = 0.62f) else wii.searchBarFill,
                    border = BorderStroke(
                        1.dp,
                        if (otherSystemsExpanded) wii.accentCyan.copy(alpha = 0.45f) else wii.tileBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { otherSystemsExpanded = !otherSystemsExpanded }
                                .padding(horizontal = 14.dp, vertical = 14.dp)
                                .testTag("split_sheet_other_systems_toggle")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(wii.cyanGlowSubtle)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Storage,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = stringResource(R.string.split_sheet_section_other_fs),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.split_sheet_section_other_fs_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.ExpandMore,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier
                                    .size(22.dp)
                                    .rotate(chevronRotation)
                            )
                        }

                        AnimatedVisibility(visible = otherSystemsExpanded) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                            ) {
                                SheetCardDivider()

                                // exFAT / NTFS quick toggle (directly maps to existing SplitPreset.NONE / FAT32_4GB)
                                SheetToggleRow(
                                    title = stringResource(R.string.split_sheet_exfat_ntfs_title),
                                    subtitle = stringResource(R.string.split_sheet_exfat_ntfs_subtitle),
                                    checked = settings.defaultSplitPreset == SplitPreset.NONE,
                                    onCheckedChange = { singleFile ->
                                        onUpdateSplitPreset(
                                            if (singleFile) SplitPreset.NONE else SplitPreset.FAT32_4GB,
                                            null
                                        )
                                    },
                                    switchTag = "switch_exfat_no_split"
                                )

                                if (onUpdateAutoConvertAndFormat != null) {
                                    SheetCardDivider()
                                    SheetToggleRow(
                                        title = stringResource(R.string.split_sheet_auto_format_title),
                                        subtitle = stringResource(R.string.split_sheet_auto_format_subtitle),
                                        checked = settings.autoConvertAndFormat,
                                        onCheckedChange = onUpdateAutoConvertAndFormat,
                                        switchTag = "switch_sheet_auto_format"
                                    )
                                }

                                SheetCardDivider()

                                SheetToggleRow(
                                    title = stringResource(R.string.split_sheet_verify_after_title),
                                    subtitle = stringResource(R.string.split_sheet_verify_after_subtitle),
                                    checked = settings.defaultVerifyAfterTransfer,
                                    onCheckedChange = { verify ->
                                        onUpdateTransferDefaults(settings.defaultConvertWiiIsoToWbfs, verify)
                                    },
                                    switchTag = "switch_sheet_verify_after"
                                )

                                SheetCardDivider()

                                // Console paths & streaming pipeline summary
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FolderCopy,
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.split_sheet_paths_heading),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                ConsolePipelineRow(
                                    badge = "WII",
                                    badgeBg = wii.wiiBadgeContainer,
                                    badgeFg = wii.wiiBadgeAccent,
                                    path = "/wbfs/",
                                    detail = stringResource(R.string.split_sheet_console_wii_desc)
                                )
                                ConsolePipelineRow(
                                    badge = "GC",
                                    badgeBg = wii.gameCubeBadgeContainer,
                                    badgeFg = wii.gameCubeBadgeAccent,
                                    path = "/games/",
                                    detail = stringResource(R.string.split_sheet_console_gc_desc)
                                )
                                ConsolePipelineRow(
                                    badge = "N64",
                                    badgeBg = wii.retroBadgeContainer,
                                    badgeFg = wii.retroBadgeAccent,
                                    path = "/roms/n64/",
                                    detail = stringResource(R.string.split_sheet_console_n64_desc)
                                )
                                ConsolePipelineRow(
                                    badge = "RETRO",
                                    badgeBg = wii.homebrewBadgeContainer,
                                    badgeFg = wii.homebrewBadgeAccent,
                                    path = "/roms/<system>/",
                                    detail = stringResource(R.string.split_sheet_console_retro_desc)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
            }

            // Fixed Footer separated cleanly by hairline divider
            HorizontalDivider(
                thickness = 1.dp,
                color = wii.tileBorder.copy(alpha = 0.7f)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                WiiChannelOutlinedButton(
                    onClick = onDismiss,
                    highlighted = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("split_options_close_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_close),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetSectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            letterSpacing = 0.8.sp
        ),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun SheetOptionCard(
    content: @Composable ColumnScope.() -> Unit
) {
    val wii = WiiTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (wii.isDark) wii.tileSurfaceElevated.copy(alpha = 0.62f) else wii.searchBarFill,
        border = BorderStroke(1.dp, wii.tileBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            content = content
        )
    }
}

@Composable
private fun SheetCardDivider() {
    val wii = WiiTheme.colors
    HorizontalDivider(
        thickness = 1.dp,
        color = if (wii.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    )
}

@Composable
private fun SheetToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTag: String,
    enabled: Boolean = true
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                }
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTag)
        )
    }
}

@Composable
private fun SheetSelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    val bgColor by animateColorAsState(
        targetValue = if (selected) wii.cyanGlowSubtle else wii.tileSurface,
        animationSpec = tween(150),
        label = "split_chip_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) wii.accentCyan else wii.tileBorder,
        animationSpec = tween(150),
        label = "split_chip_border"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) {
            if (wii.isDark) Color.White else wii.accentCyan
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(150),
        label = "split_chip_text"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(bgColor)
                .border(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConsolePipelineRow(
    badge: String,
    badgeBg: Color,
    badgeFg: Color,
    path: String,
    detail: String
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(WiiTheme.colors.tileSurface.copy(alpha = 0.7f))
            .border(1.dp, WiiTheme.colors.tileBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MonoTagChip(
                text = badge,
                containerColor = badgeBg,
                contentColor = badgeFg
            )
            Text(
                text = path,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                color = WiiTheme.colors.accentCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun localizedSplitPresetLabel(preset: SplitPreset): String = when (preset) {
    SplitPreset.FAT32_4GB -> stringResource(R.string.split_preset_fat32_4gb)
    SplitPreset.FAT32_EXACT -> stringResource(R.string.split_preset_fat32_exact)
    SplitPreset.TWO_GB -> stringResource(R.string.split_preset_2gb)
    SplitPreset.ONE_GB -> stringResource(R.string.split_preset_1gb)
    SplitPreset.NONE -> stringResource(R.string.split_preset_none)
    SplitPreset.CUSTOM -> stringResource(R.string.split_preset_custom)
}

@Composable
private fun localizedSplitPresetInfo(settings: AppSettings): String {
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    return when (settings.defaultSplitPreset) {
        SplitPreset.FAT32_4GB -> stringResource(
            R.string.split_preset_desc_fat32_4gb,
            formatter.format(SplitPreset.FAT32_4GB.maxBytes)
        )
        SplitPreset.FAT32_EXACT -> stringResource(
            R.string.split_preset_desc_fat32_exact,
            formatter.format(SplitPreset.FAT32_EXACT.maxBytes)
        )
        SplitPreset.TWO_GB -> stringResource(
            R.string.split_preset_desc_2gb,
            formatter.format(SplitPreset.TWO_GB.maxBytes)
        )
        SplitPreset.ONE_GB -> stringResource(
            R.string.split_preset_desc_1gb,
            formatter.format(SplitPreset.ONE_GB.maxBytes)
        )
        SplitPreset.NONE -> stringResource(R.string.split_preset_desc_none)
        SplitPreset.CUSTOM -> stringResource(
            R.string.split_preset_desc_custom,
            formatter.format(settings.resolveMaxSplitBytes())
        )
    }
}
