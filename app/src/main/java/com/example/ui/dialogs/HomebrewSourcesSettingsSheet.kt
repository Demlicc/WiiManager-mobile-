package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CustomHomebrewRepo
import com.example.model.HomebrewPresetId
import com.example.model.HomebrewRepoType
import com.example.model.HomebrewSourceToggles
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme

/**
 * Tools -> "Homebrew-Quellen & Browser" ModalBottomSheet allowing every single built-in,
 * preset, and user-added Homebrew source to be toggled independently (persisted via SharedPreferences).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomebrewSourcesSettingsSheet(
    sourceToggles: HomebrewSourceToggles,
    customRepos: List<CustomHomebrewRepo>,
    onToggleOsc: (Boolean) -> Unit,
    onToggleGitHubCurated: (Boolean) -> Unit,
    onTogglePreset: (HomebrewPresetId, Boolean) -> Unit,
    onToggleCustomRepo: (String, Boolean) -> Unit,
    onOpenManageCustomRepos: () -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeCount = sourceToggles.enabledCount(customRepos)
    val totalCount = sourceToggles.totalCount(customRepos)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = wii.tileBorder) },
        modifier = Modifier.testTag("homebrew_sources_settings_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, bottom = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Public,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.tools_homebrew_sources_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.tools_homebrew_sources_count, activeCount, totalCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = wii.accentCyan
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("homebrew_sources_close_x")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            HorizontalDivider(color = wii.tileBorder)

            // Scrollable Sources List
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.tools_homebrew_sources_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Built-in standard sources
                Text(
                    text = stringResource(R.string.tools_homebrew_sources_section_builtin),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        PresetSourceRow(
                            title = stringResource(R.string.homebrew_source_osc_full),
                            subtitle = "https://hbb1.oscwii.org/api/v3/contents",
                            repoType = HomebrewRepoType.OSC_JSON,
                            isWiiUOnly = false,
                            checked = sourceToggles.oscEnabled,
                            onCheckedChange = onToggleOsc,
                            testTagName = "source_switch_osc"
                        )
                        HorizontalDivider(color = wii.tileBorder)
                        PresetSourceRow(
                            title = stringResource(R.string.homebrew_source_github_builtin_full),
                            subtitle = stringResource(R.string.homebrew_source_github_builtin_subtitle),
                            repoType = HomebrewRepoType.GITHUB_RELEASES,
                            isWiiUOnly = false,
                            checked = sourceToggles.githubCuratedEnabled,
                            onCheckedChange = onToggleGitHubCurated,
                            testTagName = "source_switch_github_curated"
                        )
                    }
                }

                // Optional Known Presets
                Text(
                    text = stringResource(R.string.tools_homebrew_sources_section_presets),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        PresetSourceRow(
                            title = stringResource(R.string.homebrew_preset_wiibrew_title),
                            subtitle = HomebrewPresetId.WIIBREW_WIKI.url,
                            repoType = HomebrewPresetId.WIIBREW_WIKI.repoType,
                            isWiiUOnly = false,
                            checked = sourceToggles.wiibrewEnabled,
                            onCheckedChange = { onTogglePreset(HomebrewPresetId.WIIBREW_WIKI, it) },
                            testTagName = "source_switch_wiibrew"
                        )
                        HorizontalDivider(color = wii.tileBorder)
                        PresetSourceRow(
                            title = stringResource(R.string.homebrew_preset_github_search_title),
                            subtitle = HomebrewPresetId.GITHUB_WII_SEARCH.url,
                            repoType = HomebrewPresetId.GITHUB_WII_SEARCH.repoType,
                            isWiiUOnly = false,
                            checked = sourceToggles.githubSearchEnabled,
                            onCheckedChange = { onTogglePreset(HomebrewPresetId.GITHUB_WII_SEARCH, it) },
                            testTagName = "source_switch_github_search"
                        )
                        HorizontalDivider(color = wii.tileBorder)
                        PresetSourceRow(
                            title = stringResource(R.string.homebrew_preset_fortheusers_wiiu_title),
                            subtitle = HomebrewPresetId.FORTHEUSERS_WIIU.url,
                            repoType = HomebrewPresetId.FORTHEUSERS_WIIU.repoType,
                            isWiiUOnly = true,
                            checked = sourceToggles.forTheUsersWiiUEnabled,
                            onCheckedChange = { onTogglePreset(HomebrewPresetId.FORTHEUSERS_WIIU, it) },
                            testTagName = "source_switch_fortheusers_wiiu"
                        )
                    }
                }

                // User-added Custom Repos
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.tools_homebrew_sources_section_custom, customRepos.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (customRepos.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.homebrew_repos_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            customRepos.forEachIndexed { index, repo ->
                                if (index > 0) {
                                    HorizontalDivider(color = wii.tileBorder)
                                }
                                val typeLabel = homebrewRepoTypeLabel(repo.repoType)
                                val (badgeBg, badgeFg) = homebrewRepoTypeBadgeColors(repo.repoType)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = repo.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = repo.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = MonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            MonoTagChip(
                                                text = typeLabel,
                                                containerColor = badgeBg,
                                                contentColor = badgeFg
                                            )
                                            if (repo.isWiiUOnly) {
                                                MonoTagChip(
                                                    text = stringResource(R.string.homebrew_badge_wiiu_only),
                                                    containerColor = StatusWarning.copy(alpha = 0.18f),
                                                    contentColor = StatusWarning
                                                )
                                            }
                                        }
                                    }
                                    Switch(
                                        checked = repo.enabled,
                                        onCheckedChange = { onToggleCustomRepo(repo.id, it) },
                                        modifier = Modifier.testTag("source_switch_custom_${repo.id}")
                                    )
                                }
                            }
                        }
                    }
                }

                WiiChannelOutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenManageCustomRepos()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("homebrew_sources_open_manage_repos")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.homebrew_repos_dialog_title))
                }
            }

            // Fixed Footer
            HorizontalDivider(color = wii.tileBorder)
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                WiiChannelOutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("homebrew_sources_close_button")
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}
