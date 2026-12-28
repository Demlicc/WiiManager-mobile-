package com.example.ui.dialogs

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.AppUpdateChecker
import com.example.io.BinaryUtils
import com.example.io.HomebrewSizeResolver
import com.example.model.BackupJob
import com.example.model.CustomHomebrewRepo
import com.example.model.HomebrewApp
import com.example.model.HomebrewSource
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.homebrewBadgeColors
import com.example.ui.screens.HomebrewAppIcon
import com.example.ui.screens.HomebrewSizeBadge
import com.example.ui.screens.homebrewCategoryLabel
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiTheme

data class HomebrewQuickGuide(
    @StringRes val purposeRes: Int,
    @StringRes val featuresRes: Int,
    @StringRes val safetyNoteRes: Int? = null
)

internal object HomebrewAppInfoHelper {

    private val mdImageRegex = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val mdLinkRegex = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val mdBoldStarRegex = Regex("""\*\*([^*]+)\*\*""")
    private val mdBoldUnderRegex = Regex("""__([^_]+)__""")
    private val mdItalicStarRegex = Regex("""(?<!\*)\*([^*\n]+)\*(?!\*)""")
    private val mdInlineCodeRegex = Regex("""`([^`]+)`""")
    private val mdHeadingPrefixRegex = Regex("""^\s{0,3}#{1,6}\s+""", RegexOption.MULTILINE)
    private val multiBlankLinesRegex = Regex("""\n{3,}""")

    /**
     * Returns a curated localized quick-guide for well-known standard Wii Homebrew apps,
     * or null for all other apps (which rely strictly on real API/source descriptions).
     */
    fun findQuickGuide(app: HomebrewApp): HomebrewQuickGuide? {
        val slugNorm = app.slug.lowercase().replace(Regex("[^a-z0-9]"), "")
        val nameNorm = app.name.lowercase().replace(Regex("[^a-z0-9]"), "")
        val key = "$slugNorm|$nameNorm"

        return when {
            slugNorm == "usbloadergx" || nameNorm.contains("usbloadergx") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_usbloadergx_purpose,
                featuresRes = R.string.homebrew_guide_usbloadergx_features
            )
            slugNorm == "priiloader" || nameNorm.contains("priiloader") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_priiloader_purpose,
                featuresRes = R.string.homebrew_guide_priiloader_features,
                safetyNoteRes = R.string.homebrew_guide_priiloader_safety
            )
            slugNorm.startsWith("wiiflow") || nameNorm.contains("wiiflow") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_wiiflow_purpose,
                featuresRes = R.string.homebrew_guide_wiiflow_features
            )
            slugNorm == "nintendont" || nameNorm.contains("nintendont") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_nintendont_purpose,
                featuresRes = R.string.homebrew_guide_nintendont_features
            )
            slugNorm in setOf("homebrewbrowser", "oscdl", "osc", "openshopchannel") ||
                nameNorm.contains("homebrewbrowser") || nameNorm.contains("openshopchannel") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_hbb_purpose,
                featuresRes = R.string.homebrew_guide_hbb_features
            )
            slugNorm == "cleanrip" || nameNorm.contains("cleanrip") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_cleanrip_purpose,
                featuresRes = R.string.homebrew_guide_cleanrip_features
            )
            slugNorm in setOf("not64", "wii64") || nameNorm.contains("not64") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_not64_purpose,
                featuresRes = R.string.homebrew_guide_not64_features
            )
            slugNorm in setOf("snes9xgx", "snes9xrx") ||
                key.contains("snes9xgx") || key.contains("snes9xrx") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_snes9xgx_purpose,
                featuresRes = R.string.homebrew_guide_snes9xgx_features
            )
            slugNorm.contains("d2x") || nameNorm.contains("d2x") && nameNorm.contains("cios") -> HomebrewQuickGuide(
                purposeRes = R.string.homebrew_guide_d2x_purpose,
                featuresRes = R.string.homebrew_guide_d2x_features,
                safetyNoteRes = R.string.homebrew_guide_d2x_safety
            )
            else -> null
        }
    }

    /**
     * Resolves a safe HTTPS project/source webpage for the Homebrew app, or null if none exists.
     */
    fun resolveProjectUrl(app: HomebrewApp, customRepos: List<CustomHomebrewRepo>): String? {
        app.pageUrl?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }?.let { return it }
        val candidate = when (app.source) {
            HomebrewSource.GITHUB -> {
                val repoId = app.sourceRepoId?.trim().orEmpty()
                if (repoId.contains('/') && !repoId.contains(' ')) {
                    "https://github.com/$repoId"
                } else {
                    extractGitHubRepoFromArchiveUrl(app.archiveUrl)
                }
            }
            HomebrewSource.OSC -> {
                val cleanSlug = app.slug.trim()
                if (cleanSlug.isNotEmpty() && !cleanSlug.contains(' ')) {
                    "https://oscwii.org/library/app/$cleanSlug"
                } else {
                    null
                }
            }
            HomebrewSource.WIKI -> {
                val matchingRepo = customRepos.firstOrNull { it.id == app.sourceRepoId }
                matchingRepo?.url?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }
            }
            HomebrewSource.CUSTOM -> {
                val matchingRepo = customRepos.firstOrNull { it.id == app.sourceRepoId }
                matchingRepo?.url?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }
                    ?: app.metaUrl?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }
            }
        }
        return candidate?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }
    }

    private fun extractGitHubRepoFromArchiveUrl(url: String): String? {
        val match = Regex("""^https://(?:github\.com|raw\.githubusercontent\.com)/([^/\s]+)/([^/\s]+)""")
            .find(url.trim()) ?: return null
        val owner = match.groupValues.getOrNull(1).orEmpty()
        val repo = match.groupValues.getOrNull(2).orEmpty()
        return if (owner.isNotBlank() && repo.isNotBlank()) "https://github.com/$owner/$repo" else null
    }

    /**
     * Cleans simple Markdown formatting while preserving paragraph and line breaks for the full
     * description / release-notes view inside the info sheet.
     */
    fun formatFullDescription(raw: String, cleanMarkdown: Boolean): String {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isBlank()) return ""
        if (!cleanMarkdown) return normalized.replace(multiBlankLinesRegex, "\n\n")
        return normalized
            .replace(mdImageRegex, "")
            .replace(mdLinkRegex, "$1")
            .replace(mdBoldStarRegex, "$1")
            .replace(mdBoldUnderRegex, "$1")
            .replace(mdItalicStarRegex, "$1")
            .replace(mdInlineCodeRegex, "$1")
            .replace(mdHeadingPrefixRegex, "")
            .replace(multiBlankLinesRegex, "\n\n")
            .trim()
    }

    fun inferPackageExtension(app: HomebrewApp): String {
        if (app.assetIsDirectDol) return ".DOL"
        val cleanPath = app.archiveUrl.substringBefore('?').substringBefore('#')
        val ext = cleanPath.substringAfterLast('.', "").uppercase()
        return when (ext) {
            "ZIP", "DOL", "ELF", "WAD", "WII", "7Z" -> ".$ext"
            else -> ".ZIP"
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomebrewAppInfoSheet(
    app: HomebrewApp,
    job: BackupJob?,
    customRepos: List<CustomHomebrewRepo>,
    onLaunchOnWii: (HomebrewApp) -> Unit,
    onInstall: (HomebrewApp) -> Unit,
    onCancelJob: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val wii = WiiTheme.colors
    val (hbBg, hbFg) = homebrewBadgeColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val sizeKey = "${app.archiveUrl.trim()}|${app.version.trim()}"
    var resolvedSizeBytes by remember(sizeKey, app.archiveSizeBytes) {
        mutableStateOf(
            when {
                app.archiveSizeBytes > 0L -> app.archiveSizeBytes
                else -> HomebrewSizeResolver.getCachedSize(context, app.archiveUrl, app.version)
            }
        )
    }
    LaunchedEffect(sizeKey, app.archiveSizeBytes, app.isDirectDownloadable) {
        if (app.isDirectDownloadable && app.archiveSizeBytes <= 0L && resolvedSizeBytes == null) {
            resolvedSizeBytes = HomebrewSizeResolver.resolveSizeBytes(
                context = context,
                downloadUrl = app.archiveUrl,
                version = app.version
            )
        }
    }
    val effectiveApp = remember(app, resolvedSizeBytes) {
        val known = resolvedSizeBytes ?: 0L
        if (app.archiveSizeBytes <= 0L && known > 0L) app.copy(archiveSizeBytes = known) else app
    }

    val isActive = job != null && !job.status.isTerminal
    val quickGuide = remember(app.slug, app.name) { HomebrewAppInfoHelper.findQuickGuide(app) }
    val projectUrl = remember(app, customRepos) { HomebrewAppInfoHelper.resolveProjectUrl(app, customRepos) }
    val packageExt = remember(app) { HomebrewAppInfoHelper.inferPackageExtension(app) }

    val sourceLabel = when (app.source) {
        HomebrewSource.OSC -> stringResource(R.string.homebrew_source_osc)
        HomebrewSource.GITHUB -> stringResource(R.string.homebrew_source_github)
        HomebrewSource.WIKI -> stringResource(R.string.homebrew_badge_wiki)
        HomebrewSource.CUSTOM -> stringResource(R.string.homebrew_source_custom)
    }
    val (sourceBg, sourceFg) = when (app.source) {
        HomebrewSource.OSC -> wii.homebrewBadgeContainer to wii.homebrewBadgeAccent
        HomebrewSource.GITHUB -> wii.cyanGlowSubtle to wii.accentCyan
        HomebrewSource.WIKI -> wii.retroBadgeContainer to wii.retroBadgeAccent
        HomebrewSource.CUSTOM -> StatusWarning.copy(alpha = 0.16f) to StatusWarning
    }

    val fullDescription = remember(app.source, app.longDescription, app.shortDescription) {
        val isGitHub = app.source == HomebrewSource.GITHUB
        val longClean = HomebrewAppInfoHelper.formatFullDescription(app.longDescription, cleanMarkdown = isGitHub)
        val shortClean = HomebrewAppInfoHelper.formatFullDescription(app.shortDescription, cleanMarkdown = isGitHub)
        when {
            longClean.isNotBlank() && shortClean.isNotBlank() &&
                !longClean.contains(shortClean, ignoreCase = true) &&
                shortClean.length < longClean.length -> "$shortClean\n\n$longClean"
            longClean.isNotBlank() -> longClean
            shortClean.isNotBlank() -> shortClean
            else -> ""
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = wii.tileSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = wii.tileBorder)
        },
        modifier = Modifier.testTag("homebrew_app_info_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Header: Icon, Name, Author, Source/Category/Version/Size badges + Close X
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, bottom = 12.dp)
            ) {
                HomebrewAppIcon(app = app)

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("homebrew_info_title")
                    )
                    Text(
                        text = stringResource(R.string.homebrew_info_by_author, app.author.ifBlank { "—" }),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MonoTagChip(
                            text = sourceLabel,
                            containerColor = sourceBg,
                            contentColor = sourceFg
                        )
                        MonoTagChip(
                            text = homebrewCategoryLabel(app.category).uppercase(),
                            containerColor = hbBg,
                            contentColor = hbFg
                        )
                        if (app.isWiiUOnly) {
                            MonoTagChip(
                                text = stringResource(R.string.homebrew_badge_wiiu_only),
                                containerColor = StatusWarning.copy(alpha = 0.18f),
                                contentColor = StatusWarning
                            )
                        }
                        if (app.version.isNotBlank() && !app.isWikiEntry) {
                            val cleanVer = app.version.removePrefix("v").removePrefix("V")
                            val displayVer = if (cleanVer.startsWith("★")) cleanVer else "v$cleanVer"
                            MonoTagChip(
                                text = displayVer,
                                containerColor = wii.cyanGlowSubtle,
                                contentColor = wii.accentCyan
                            )
                        }
                        if (app.isDirectDownloadable) {
                            HomebrewSizeBadge(
                                sizeBytes = resolvedSizeBytes,
                                containerColor = wii.tileSurfaceElevated,
                                contentColor = if ((resolvedSizeBytes ?: 0L) > 0L) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("homebrew_info_close_button")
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

            // Scrollable Content
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // Curated Quick-Guide block for known standard Wii Homebrew apps
                if (quickGuide != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = wii.cyanGlowSubtle,
                        border = BorderStroke(1.dp, wii.accentCyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("homebrew_info_quick_guide_card")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lightbulb,
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.homebrew_info_quick_guide_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = wii.accentCyan
                                )
                            }
                            Text(
                                text = stringResource(quickGuide.purposeRes),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(quickGuide.featuresRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (quickGuide.safetyNoteRes != null) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = StatusWarning.copy(alpha = if (wii.isDark) 0.16f else 0.13f),
                                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.WarningAmber,
                                            contentDescription = null,
                                            tint = StatusWarning,
                                            modifier = Modifier
                                                .padding(top = 1.dp)
                                                .size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(quickGuide.safetyNoteRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Full untruncated API description / GitHub release notes
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (app.source == HomebrewSource.GITHUB) {
                            stringResource(R.string.homebrew_info_description_github_title)
                        } else {
                            stringResource(R.string.homebrew_info_description_title)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = fullDescription.ifBlank {
                                stringResource(R.string.homebrew_info_no_description)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (fullDescription.isNotBlank()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .padding(12.dp)
                                .testTag("homebrew_info_description_text")
                        )
                    }
                }

                // Compact Technical Details card (hide install-only rows for Wiki/discovery entries)
                if (app.isDirectDownloadable || projectUrl != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.homebrew_info_tech_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (app.isDirectDownloadable) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Folder,
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.homebrew_info_target_path_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = "/apps/${app.slug}/",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("homebrew_info_target_path")
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Inventory2,
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.homebrew_info_package_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.weight(1f))
                                    val sizePart = when {
                                        (resolvedSizeBytes ?: 0L) > 0L -> BinaryUtils.formatByteSize(resolvedSizeBytes!!)
                                        else -> stringResource(R.string.homebrew_size_unknown)
                                    }
                                    Text(
                                        text = "$packageExt • $sizePart",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (projectUrl != null) {
                                Spacer(Modifier.height(2.dp))
                                WiiChannelOutlinedButton(
                                    onClick = { AppUpdateChecker.openUrlInBrowser(context, projectUrl) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("homebrew_info_open_source_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        tint = wii.accentCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.homebrew_info_open_source),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Fixed Footer with HorizontalDivider + Launch on Wii & Install (or Open Page for Wiki/Discovery entries)
            HorizontalDivider(color = wii.tileBorder)
            if (isActive) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    WiiChannelOutlinedButton(
                        onClick = {
                            onCancelJob()
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("homebrew_info_cancel_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cancel,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_cancel),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    }
                }
            } else if (!app.isDirectDownloadable) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    if (projectUrl != null) {
                        WiiChannelButton(
                            onClick = {
                                AppUpdateChecker.openUrlInBrowser(context, projectUrl)
                                onDismiss()
                            },
                            accented = true,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("homebrew_info_open_wiki_page_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.homebrew_btn_open_page),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        WiiChannelOutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.action_close))
                        }
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    WiiChannelOutlinedButton(
                        onClick = {
                            onDismiss()
                            onLaunchOnWii(effectiveApp)
                        },
                        highlighted = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("homebrew_info_wiiload_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cast,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.wiiload_btn_launch_on_wii),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    WiiChannelButton(
                        onClick = {
                            onDismiss()
                            onInstall(effectiveApp)
                        },
                        accented = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("homebrew_info_install_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.homebrew_btn_install),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
