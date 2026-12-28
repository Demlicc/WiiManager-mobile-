package com.example.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.HomebrewRepoDetector
import com.example.io.RepoDetectionErrorKind
import com.example.io.RepoDetectionResult
import com.example.model.CustomHomebrewRepo
import com.example.model.HomebrewPresetId
import com.example.model.HomebrewRepoType
import com.example.model.HomebrewSourceToggles
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme
import java.util.UUID
import kotlinx.coroutines.launch

@Composable
internal fun homebrewRepoTypeLabel(type: HomebrewRepoType): String = when (type) {
    HomebrewRepoType.OSC_JSON -> stringResource(R.string.homebrew_repo_type_osc_json)
    HomebrewRepoType.LIBGET_JSON -> stringResource(R.string.homebrew_repo_type_libget_json)
    HomebrewRepoType.GITHUB_RELEASES,
    HomebrewRepoType.GITHUB_SEARCH -> stringResource(R.string.homebrew_repo_type_github_api)
    HomebrewRepoType.GITLAB_RELEASES -> stringResource(R.string.homebrew_repo_type_gitlab_api)
    HomebrewRepoType.CODEBERG_RELEASES -> stringResource(R.string.homebrew_repo_type_codeberg_api)
    HomebrewRepoType.MEDIAWIKI -> stringResource(R.string.homebrew_repo_type_mediawiki)
    HomebrewRepoType.DIRECT_FILE -> stringResource(R.string.homebrew_repo_type_direct_file)
    HomebrewRepoType.UNSUPPORTED -> stringResource(R.string.homebrew_repo_type_unsupported)
}

@Composable
internal fun homebrewRepoTypeBadgeColors(type: HomebrewRepoType): Pair<Color, Color> {
    val wii = WiiTheme.colors
    return when (type) {
        HomebrewRepoType.OSC_JSON -> wii.homebrewBadgeContainer to wii.homebrewBadgeAccent
        HomebrewRepoType.LIBGET_JSON -> StatusWarning.copy(alpha = 0.16f) to StatusWarning
        HomebrewRepoType.GITHUB_RELEASES,
        HomebrewRepoType.GITHUB_SEARCH,
        HomebrewRepoType.GITLAB_RELEASES,
        HomebrewRepoType.CODEBERG_RELEASES -> wii.cyanGlowSubtle to wii.accentCyan
        HomebrewRepoType.MEDIAWIKI -> wii.retroBadgeContainer to wii.retroBadgeAccent
        HomebrewRepoType.DIRECT_FILE -> wii.cyanGlowSubtle to wii.accentCyan
        HomebrewRepoType.UNSUPPORTED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.error
    }
}

@Composable
private fun detectionErrorMessage(result: RepoDetectionResult.Unsupported): String = when (result.errorKind) {
    RepoDetectionErrorKind.HTTP_NOT_ALLOWED -> stringResource(R.string.homebrew_repos_error_http_not_allowed)
    RepoDetectionErrorKind.INVALID_URL -> stringResource(R.string.homebrew_repos_error_https)
    RepoDetectionErrorKind.PLAIN_WEBSITE_HTML -> stringResource(R.string.homebrew_repos_error_plain_website)
    RepoDetectionErrorKind.HTTP_STATUS -> stringResource(
        R.string.homebrew_repos_error_http_status,
        result.httpCode ?: 0
    )
    RepoDetectionErrorKind.TIMEOUT_OR_OFFLINE -> stringResource(R.string.homebrew_repos_error_timeout_offline)
    RepoDetectionErrorKind.INVALID_JSON -> stringResource(R.string.homebrew_repos_error_invalid_json)
    RepoDetectionErrorKind.PRIVATE_OR_UNSUPPORTED_FORGE -> stringResource(
        R.string.homebrew_repos_error_forge_private,
        result.httpCode ?: 0
    )
}

/**
 * Modern ModalBottomSheet for managing custom Homebrew sources with:
 * - Live HTTPS Smart Link & API Auto-Detector (OSC/libget JSON, GitHub, GitLab/Codeberg, MediaWiki, direct ZIP/DOL, plain HTML error)
 * - Expandable optional Presets (WiiBrew MediaWiki, GitHub Wii-Homebrew Search, ForTheUsers Wii U Store)
 * - Transparent per-repo type badges, enable switches, and error indicators
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManageCustomReposDialog(
    repos: List<CustomHomebrewRepo>,
    repoErrors: Map<String, String> = emptyMap(),
    sourceToggles: HomebrewSourceToggles = HomebrewSourceToggles(),
    onTogglePreset: (HomebrewPresetId, Boolean) -> Unit = { _, _ -> },
    onAddRepo: (CustomHomebrewRepo) -> Unit,
    onToggleRepoEnabled: (String, Boolean) -> Unit,
    onDeleteRepo: (String) -> Unit,
    onOpenDirectZipImport: ((url: String, suggestedSlug: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var isProbing by remember { mutableStateOf(false) }
    var probedUrl by remember { mutableStateOf<String?>(null) }
    var detectionResult by remember { mutableStateOf<RepoDetectionResult?>(null) }
    var presetsExpanded by remember { mutableStateOf(false) }

    fun saveDetectedRepo(supported: RepoDetectionResult.SupportedRepo) {
        val cleanName = nameInput.trim().ifBlank { supported.suggestedName }
        onAddRepo(
            CustomHomebrewRepo(
                id = "repo_${UUID.randomUUID().toString().take(8)}",
                name = cleanName,
                url = supported.originalUrl,
                enabled = true,
                repoType = supported.detectedType,
                resolvedApiUrl = supported.resolvedApiUrl,
                isWiiUOnly = supported.isWiiUOnly
            )
        )
        nameInput = ""
        urlInput = ""
        probedUrl = null
        detectionResult = null
    }

    fun runProbe(addImmediatelyOnSuccess: Boolean) {
        val cleanUrl = urlInput.trim()
        if (cleanUrl.isEmpty() || isProbing) return
        val existing = detectionResult
        if (addImmediatelyOnSuccess && probedUrl == cleanUrl && existing is RepoDetectionResult.SupportedRepo) {
            saveDetectedRepo(existing)
            return
        }
        scope.launch {
            isProbing = true
            detectionResult = null
            val result = HomebrewRepoDetector.detect(cleanUrl)
            isProbing = false
            probedUrl = cleanUrl
            detectionResult = result
            if (result is RepoDetectionResult.SupportedRepo) {
                if (nameInput.isBlank()) {
                    nameInput = result.suggestedName
                }
                if (addImmediatelyOnSuccess) {
                    saveDetectedRepo(result)
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = wii.tileBorder) },
        modifier = Modifier.testTag("manage_custom_repos_sheet")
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
                Text(
                    text = stringResource(R.string.homebrew_repos_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("custom_repos_close_x")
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

            // Scrollable Body
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.homebrew_repos_smart_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // URL & optional Name inputs
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        if (it.trim() != probedUrl) {
                            detectionResult = null
                        }
                    },
                    label = { Text(stringResource(R.string.homebrew_repos_url_label)) },
                    placeholder = {
                        Text(
                            "https://github.com/owner/repo",
                            fontFamily = MonoFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_repo_url_input")
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text(stringResource(R.string.homebrew_repos_name_optional_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_repo_name_input")
                )

                // Live Detection Status Banner
                if (isProbing) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_repo_probing_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = wii.accentCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.homebrew_repos_probing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else {
                    when (val res = detectionResult) {
                        is RepoDetectionResult.SupportedRepo -> {
                            val typeLabel = homebrewRepoTypeLabel(res.detectedType)
                            val (badgeBg, badgeFg) = homebrewRepoTypeBadgeColors(res.detectedType)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StatusSuccess.copy(alpha = if (wii.isDark) 0.14f else 0.10f),
                                border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_repo_detected_banner")
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = StatusSuccess,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.homebrew_repos_detected_as, typeLabel),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        MonoTagChip(
                                            text = typeLabel,
                                            containerColor = badgeBg,
                                            contentColor = badgeFg
                                        )
                                    }
                                    if (res.previewCount > 0) {
                                        Text(
                                            text = stringResource(
                                                R.string.homebrew_repos_detected_entries,
                                                res.previewCount
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        is RepoDetectionResult.DirectDownloadFile -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = wii.cyanGlowSubtle,
                                border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_repo_direct_file_banner")
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = null,
                                            tint = wii.accentCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.homebrew_repos_detected_direct_file,
                                                res.fileExtension.uppercase()
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (onOpenDirectZipImport != null) {
                                        WiiChannelButton(
                                            onClick = {
                                                onDismiss()
                                                onOpenDirectZipImport(res.url, res.suggestedSlug)
                                            },
                                            accented = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("custom_repo_open_zip_import_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Download,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.homebrew_repos_btn_import_direct_zip))
                                        }
                                    }
                                }
                            }
                        }

                        is RepoDetectionResult.Unsupported -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_repo_error_banner")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .size(18.dp)
                                    )
                                    Text(
                                        text = detectionErrorMessage(res),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        null -> Unit
                    }
                }

                // Action Row: Check Link | Check & Add
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    WiiChannelOutlinedButton(
                        onClick = { runProbe(addImmediatelyOnSuccess = false) },
                        enabled = urlInput.isNotBlank() && !isProbing,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(0.9f)
                            .testTag("custom_repo_probe_button")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.homebrew_repos_btn_check),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    WiiChannelButton(
                        onClick = { runProbe(addImmediatelyOnSuccess = true) },
                        enabled = urlInput.isNotBlank() && !isProbing,
                        accented = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1.1f)
                            .testTag("custom_repo_add_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.homebrew_repos_add_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Expandable Known Sources / Presets Card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = wii.tileSurfaceElevated,
                    border = BorderStroke(1.dp, wii.tileBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { presetsExpanded = !presetsExpanded }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("custom_repos_presets_header")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = wii.accentCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.homebrew_presets_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (presetsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        AnimatedVisibility(visible = presetsExpanded) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            ) {
                                HorizontalDivider(color = wii.tileBorder)
                                PresetSourceRow(
                                    title = stringResource(R.string.homebrew_preset_wiibrew_title),
                                    subtitle = HomebrewPresetId.WIIBREW_WIKI.url,
                                    repoType = HomebrewPresetId.WIIBREW_WIKI.repoType,
                                    isWiiUOnly = false,
                                    checked = sourceToggles.wiibrewEnabled,
                                    onCheckedChange = { onTogglePreset(HomebrewPresetId.WIIBREW_WIKI, it) },
                                    testTagName = "preset_switch_wiibrew"
                                )
                                PresetSourceRow(
                                    title = stringResource(R.string.homebrew_preset_github_search_title),
                                    subtitle = HomebrewPresetId.GITHUB_WII_SEARCH.url,
                                    repoType = HomebrewPresetId.GITHUB_WII_SEARCH.repoType,
                                    isWiiUOnly = false,
                                    checked = sourceToggles.githubSearchEnabled,
                                    onCheckedChange = { onTogglePreset(HomebrewPresetId.GITHUB_WII_SEARCH, it) },
                                    testTagName = "preset_switch_github_search"
                                )
                                PresetSourceRow(
                                    title = stringResource(R.string.homebrew_preset_fortheusers_wiiu_title),
                                    subtitle = HomebrewPresetId.FORTHEUSERS_WIIU.url,
                                    repoType = HomebrewPresetId.FORTHEUSERS_WIIU.repoType,
                                    isWiiUOnly = true,
                                    checked = sourceToggles.forTheUsersWiiUEnabled,
                                    onCheckedChange = { onTogglePreset(HomebrewPresetId.FORTHEUSERS_WIIU, it) },
                                    testTagName = "preset_switch_fortheusers_wiiu"
                                )
                            }
                        }
                    }
                }

                // Saved User Custom Repos List
                Text(
                    text = stringResource(R.string.homebrew_repos_saved_section_title, repos.size),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (repos.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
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
                    repos.forEach { repo ->
                        val repoError = repoErrors[repo.id]
                        val typeLabel = homebrewRepoTypeLabel(repo.repoType)
                        val (badgeBg, badgeFg) = homebrewRepoTypeBadgeColors(repo.repoType)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (repoError != null) {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                                } else {
                                    wii.tileBorder
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = repo.name,
                                            style = MaterialTheme.typography.bodyMedium,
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
                                    Spacer(Modifier.width(6.dp))
                                    Switch(
                                        checked = repo.enabled,
                                        onCheckedChange = { onToggleRepoEnabled(repo.id, it) }
                                    )
                                    IconButton(
                                        onClick = { onDeleteRepo(repo.id) },
                                        modifier = Modifier.testTag("delete_custom_repo_${repo.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                if (repoError != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.homebrew_custom_repo_error,
                                            repo.name,
                                            repoError
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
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
                    modifier = Modifier.testTag("custom_repos_close_button")
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetSourceRow(
    title: String,
    subtitle: String,
    repoType: HomebrewRepoType,
    isWiiUOnly: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTagName: String
) {
    val (badgeBg, badgeFg) = homebrewRepoTypeBadgeColors(repoType)
    val typeLabel = homebrewRepoTypeLabel(repoType)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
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
                if (isWiiUOnly) {
                    MonoTagChip(
                        text = stringResource(R.string.homebrew_badge_wiiu_only),
                        containerColor = StatusWarning.copy(alpha = 0.18f),
                        contentColor = StatusWarning
                    )
                }
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTagName)
        )
    }
}
