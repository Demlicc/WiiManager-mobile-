package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.io.AppUpdateChecker
import com.example.io.BinaryUtils
import com.example.io.HomebrewImageLoader
import com.example.io.HomebrewSizeResolver
import com.example.model.BackupJob
import com.example.model.CustomHomebrewRepo
import com.example.model.GitHubFeedStatus
import com.example.model.HomebrewApp
import com.example.model.HomebrewCatalogState
import com.example.model.HomebrewCategory
import com.example.model.HomebrewPresetId
import com.example.model.HomebrewSource
import com.example.model.HomebrewSourceFilter
import com.example.model.JobStatus
import com.example.model.LogSeverity
import com.example.ui.components.MonoTagChip
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelChip
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.components.WiiSearchField
import com.example.ui.components.homebrewBadgeColors
import com.example.ui.dialogs.CloudNasManagerSheet
import com.example.ui.dialogs.FtpTransferSheet
import com.example.ui.dialogs.HomebrewAppInfoSheet
import com.example.ui.dialogs.ManageCustomReposDialog
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WiiChannelShape
import com.example.ui.theme.WiiChipShape
import com.example.ui.theme.WiiTheme
import com.example.viewmodel.HomebrewUiState

@Composable
fun HomebrewScreen(
    uiState: HomebrewUiState,
    targetDriveUri: String?,
    targetDriveName: String?,
    wiiIpAddress: String = "",
    onOpenWiiConnection: () -> Unit = {},
    onLaunchOnWii: (HomebrewApp) -> Unit = {},
    onEnsureLoaded: () -> Unit,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onCategoryChange: (HomebrewCategory) -> Unit,
    onSourceFilterChange: (HomebrewSourceFilter) -> Unit,
    onAddCustomRepo: (CustomHomebrewRepo) -> Unit,
    onToggleCustomRepoEnabled: (String, Boolean) -> Unit,
    onDeleteCustomRepo: (String) -> Unit,
    onTogglePreset: (HomebrewPresetId, Boolean) -> Unit = { _, _ -> },
    onOpenHomebrewSourcesSettings: () -> Unit = {},
    onPickTargetDrive: () -> Unit,
    onRequestInstallApp: (HomebrewApp) -> Unit,
    onInstallCustomZip: (String, String, Uri, String) -> Unit,
    onPickCustomDestAndInstall: ((Uri, String) -> Unit) -> Unit,
    onCancelJob: (String) -> Unit = {},
    onHandoffCloudFile: (java.io.File, String, String) -> Unit = { _, _, _ -> },
    onLogFtpEvent: (LogSeverity, String) -> Unit = { _, _ -> },
    onLogCloudEvent: (LogSeverity, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onEnsureLoaded()
    }

    var showCustomZipDialog by remember { mutableStateOf(false) }
    var prefillZipUrl by remember { mutableStateOf("") }
    var prefillZipSlug by remember { mutableStateOf("") }
    var showManageReposDialog by remember { mutableStateOf(false) }
    var showFtpSheet by remember { mutableStateOf(false) }
    var showCloudNasSheet by remember { mutableStateOf(false) }
    var inspectedApp by remember { mutableStateOf<HomebrewApp?>(null) }

    val activeOrFailedJobs = remember(uiState.homebrewJobsBySlug) {
        uiState.homebrewJobsBySlug.values.filter {
            it.status == JobStatus.RUNNING || it.status == JobStatus.QUEUED || it.status == JobStatus.FAILED
        }
    }

    val wii = WiiTheme.colors
    val showGitHubBanners = uiState.selectedSourceFilter == HomebrewSourceFilter.ALL ||
        uiState.selectedSourceFilter == HomebrewSourceFilter.GITHUB
    val showCustomRepoErrors = uiState.selectedSourceFilter == HomebrewSourceFilter.ALL ||
        uiState.selectedSourceFilter == HomebrewSourceFilter.CUSTOM
    val repoNamesById = remember(uiState.customRepos) {
        uiState.customRepos.associate { it.id to it.name }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // Row 1: Compact action & connection bar (Drive | Wii | .ZIP | Refresh)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 4.dp)
            ) {
                val driveLabel = targetDriveName?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.homebrew_drive_short)
                CompactHeaderPill(
                    icon = Icons.Filled.Usb,
                    label = driveLabel,
                    highlighted = targetDriveName != null,
                    accentColor = wii.accentCyan,
                    showStatusDot = targetDriveName != null,
                    statusDotColor = wii.accentCyan,
                    fillWidth = true,
                    onClick = onPickTargetDrive,
                    modifier = Modifier
                        .weight(1.15f)
                        .testTag("homebrew_target_drive_button")
                )

                val wiiConnected = wiiIpAddress.isNotBlank()
                CompactHeaderPill(
                    icon = Icons.Filled.Cast,
                    label = if (wiiConnected) wiiIpAddress else stringResource(R.string.homebrew_wii_short),
                    highlighted = wiiConnected,
                    accentColor = if (wiiConnected) StatusSuccess else wii.accentCyan,
                    showStatusDot = wiiConnected,
                    statusDotColor = StatusSuccess,
                    fillWidth = true,
                    onClick = onOpenWiiConnection,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("homebrew_wii_ip_chip")
                )

                CompactHeaderPill(
                    icon = Icons.Filled.Link,
                    label = stringResource(R.string.homebrew_zip_short),
                    highlighted = false,
                    filled = true,
                    fillWidth = true,
                    accentColor = wii.accentCyan,
                    onClick = { showCustomZipDialog = true },
                    modifier = Modifier
                        .weight(0.85f)
                        .testTag("homebrew_custom_zip_button")
                )

                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .requiredSize(48.dp)
                        .testTag("homebrew_refresh_button")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(wii.tileSurface.copy(alpha = 0.85f))
                            .border(1.dp, wii.tileBorder, RoundedCornerShape(10.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.homebrew_refresh_desc),
                            tint = wii.accentCyan,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            // Live Homebrew Download / Error Status Banner directly visible inside HomebrewScreen
            if (activeOrFailedJobs.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    activeOrFailedJobs.take(2).forEach { job ->
                        HomebrewJobBanner(
                            job = job,
                            onCancel = { onCancelJob(job.id) }
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
            }

            // Row 2: Full-width horizontally scrollable source filter chips (only enabled sources) + trailing "+ Repo" chip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            ) {
                items(uiState.visibleSourceFilters) { filter ->
                    val chipAccent = when (filter) {
                        HomebrewSourceFilter.OSC -> wii.homebrewBadgeAccent
                        HomebrewSourceFilter.GITHUB -> wii.accentCyan
                        HomebrewSourceFilter.WIKI -> wii.retroBadgeAccent
                        HomebrewSourceFilter.CUSTOM -> StatusWarning
                        HomebrewSourceFilter.ALL -> wii.accentCyan
                    }
                    val label = when (filter) {
                        HomebrewSourceFilter.ALL -> stringResource(R.string.filter_all)
                        HomebrewSourceFilter.OSC -> stringResource(R.string.homebrew_source_osc)
                        HomebrewSourceFilter.GITHUB -> stringResource(R.string.homebrew_source_github)
                        HomebrewSourceFilter.WIKI -> stringResource(R.string.homebrew_badge_wiki)
                        HomebrewSourceFilter.CUSTOM -> stringResource(R.string.homebrew_source_custom)
                    }
                    WiiChannelChip(
                        label = label,
                        selected = uiState.selectedSourceFilter == filter,
                        onClick = { onSourceFilterChange(filter) },
                        accentColor = chipAccent,
                        modifier = Modifier.testTag("homebrew_source_${filter.name.lowercase()}")
                    )
                }
                item(key = "manage_custom_repos") {
                    WiiChannelChip(
                        label = stringResource(R.string.homebrew_btn_repo).removePrefix("+ ").trim(),
                        selected = uiState.customRepos.any { it.enabled },
                        onClick = { showManageReposDialog = true },
                        accentColor = StatusWarning,
                        leadingIcon = Icons.Filled.Add,
                        modifier = Modifier.testTag("homebrew_manage_repos_button")
                    )
                }
            }

            // Dedicated symmetric 2-column quick-action row for FTP and Cloud / NAS (above search bar)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 4.dp)
            ) {
                HomebrewRemoteActionCard(
                    label = stringResource(R.string.homebrew_chip_ftp),
                    icon = Icons.Filled.Wifi,
                    selected = showFtpSheet,
                    onClick = { showFtpSheet = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("homebrew_open_ftp_chip")
                )
                HomebrewRemoteActionCard(
                    label = stringResource(R.string.homebrew_chip_cloud_nas),
                    icon = Icons.Filled.Cloud,
                    selected = showCloudNasSheet,
                    onClick = { showCloudNasSheet = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("homebrew_open_cloud_nas_chip")
                )
            }

            // Row 3: Compact flat console search bar (42.dp height)
            WiiSearchField(
                query = uiState.searchQuery,
                onQueryChange = onSearchChange,
                placeholder = stringResource(R.string.homebrew_search_all_placeholder),
                accentColor = wii.homebrewBadgeAccent,
                testTagName = "homebrew_search_input",
                fieldHeight = 42.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .padding(top = 4.dp)
            )

            // Row 4: Full-width category filter chips (Emerald Homebrew accent)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 4.dp)
            ) {
                items(HomebrewCategory.entries) { cat ->
                    val label = categoryLabel(cat)
                    WiiChannelChip(
                        label = label,
                        selected = uiState.selectedCategory == cat,
                        onClick = { onCategoryChange(cat) },
                        accentColor = wii.homebrewBadgeAccent
                    )
                }
            }

            // Non-blocking GitHub feed notices (rate limit, error, loading) — cache status is folded into summary line
            val showGitHubCacheInline = showGitHubBanners &&
                uiState.githubStatus == GitHubFeedStatus.OK &&
                uiState.githubFromCache

            if (showGitHubBanners) {
                when (uiState.githubStatus) {
                    GitHubFeedStatus.LOADING -> {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            HomebrewNoticeBanner(
                                text = stringResource(R.string.homebrew_github_loading),
                                accentColor = wii.accentCyan,
                                isProgress = true
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    GitHubFeedStatus.RATE_LIMITED -> {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            HomebrewNoticeBanner(
                                text = stringResource(R.string.homebrew_github_rate_limited),
                                accentColor = StatusWarning,
                                isWarning = true
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    GitHubFeedStatus.ERROR -> {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            HomebrewNoticeBanner(
                                text = stringResource(
                                    R.string.homebrew_github_error,
                                    uiState.githubErrorDetail ?: "HTTP"
                                ),
                                accentColor = StatusWarning,
                                isWarning = true
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    GitHubFeedStatus.OK, GitHubFeedStatus.IDLE -> Unit
                }
            }

            // Non-blocking per-repo custom JSON error notices
            if (showCustomRepoErrors && uiState.customRepoErrors.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    uiState.customRepoErrors.entries.take(2).forEach { (repoId, err) ->
                        val repoName = repoNamesById[repoId] ?: repoId
                        HomebrewNoticeBanner(
                            text = stringResource(R.string.homebrew_custom_repo_error, repoName, err),
                            accentColor = MaterialTheme.colorScheme.error,
                            isWarning = true
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            if (!uiState.hasAnyEnabledSource) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Public,
                            contentDescription = null,
                            tint = wii.accentCyan,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = stringResource(R.string.homebrew_all_sources_disabled_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.homebrew_all_sources_disabled_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        WiiChannelButton(
                            onClick = onOpenHomebrewSourcesSettings,
                            accented = true,
                            modifier = Modifier.testTag("homebrew_enable_sources_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.homebrew_btn_enable_sources))
                        }
                    }
                }
            } else when (val catalog = uiState.catalogState) {
                is HomebrewCatalogState.Loading -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = wii.accentCyan)
                            Text(
                                text = stringResource(R.string.homebrew_catalog_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is HomebrewCatalogState.Error -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.homebrew_catalog_unreachable),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = catalog.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(onClick = onRefresh) {
                                Text(stringResource(R.string.homebrew_btn_reconnect))
                            }
                        }
                    }
                }

                is HomebrewCatalogState.Success -> {
                    val targetLabel = targetDriveName ?: stringResource(R.string.homebrew_select_on_download)
                    val summaryText = stringResource(
                        R.string.homebrew_count_summary,
                        uiState.visibleApps.size,
                        targetLabel
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 6.dp)
                    ) {
                        Text(
                            text = if (showGitHubCacheInline) {
                                "$summaryText • ${stringResource(R.string.homebrew_github_cached_short)}"
                            } else {
                                summaryText
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (uiState.visibleApps.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = when (uiState.selectedSourceFilter) {
                                        HomebrewSourceFilter.CUSTOM -> Icons.Filled.Public
                                        else -> Icons.Filled.Extension
                                    },
                                    contentDescription = null,
                                    tint = wii.accentCyan,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = when (uiState.selectedSourceFilter) {
                                        HomebrewSourceFilter.CUSTOM -> stringResource(R.string.homebrew_empty_source_custom)
                                        HomebrewSourceFilter.GITHUB -> stringResource(R.string.homebrew_empty_source_github)
                                        else -> stringResource(R.string.homebrew_empty_filtered)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                if (uiState.selectedSourceFilter == HomebrewSourceFilter.CUSTOM) {
                                    WiiChannelButton(
                                        onClick = { showManageReposDialog = true },
                                        accented = true
                                    ) {
                                        Text(stringResource(R.string.homebrew_btn_repo))
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(
                                items = uiState.visibleApps,
                                key = { "${it.source.name}:${it.sourceRepoId.orEmpty()}:${it.slug}" }
                            ) { app ->
                                val job = uiState.homebrewJobsBySlug[app.slug]
                                HomebrewAppCard(
                                    app = app,
                                    job = job,
                                    onOpenInfo = { resolvedApp -> inspectedApp = resolvedApp },
                                    onInstall = { resolvedApp -> onRequestInstallApp(resolvedApp) },
                                    onLaunchOnWii = { resolvedApp -> onLaunchOnWii(resolvedApp) },
                                    onCancel = { job?.let { onCancelJob(it.id) } }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    inspectedApp?.let { selectedApp ->
        val selectedJob = uiState.homebrewJobsBySlug[selectedApp.slug]
        HomebrewAppInfoSheet(
            app = selectedApp,
            job = selectedJob,
            customRepos = uiState.customRepos,
            onLaunchOnWii = { resolvedApp -> onLaunchOnWii(resolvedApp) },
            onInstall = { resolvedApp -> onRequestInstallApp(resolvedApp) },
            onCancelJob = { selectedJob?.let { onCancelJob(it.id) } },
            onDismiss = { inspectedApp = null }
        )
    }

    if (showManageReposDialog) {
        ManageCustomReposDialog(
            repos = uiState.customRepos,
            repoErrors = uiState.customRepoErrors,
            sourceToggles = uiState.sourceToggles,
            onTogglePreset = onTogglePreset,
            onAddRepo = onAddCustomRepo,
            onToggleRepoEnabled = onToggleCustomRepoEnabled,
            onDeleteRepo = onDeleteCustomRepo,
            onOpenDirectZipImport = { url, slug ->
                prefillZipUrl = url
                prefillZipSlug = slug
                showCustomZipDialog = true
            },
            onDismiss = { showManageReposDialog = false }
        )
    }

    if (showCustomZipDialog) {
        CustomHomebrewZipDialog(
            targetDriveUri = targetDriveUri,
            targetDriveName = targetDriveName,
            initialUrl = prefillZipUrl,
            initialSlug = prefillZipSlug,
            onDismiss = {
                prefillZipUrl = ""
                prefillZipSlug = ""
                showCustomZipDialog = false
            },
            onPickDest = onPickCustomDestAndInstall,
            onConfirm = { slug, url, uri, name ->
                onInstallCustomZip(slug, url, uri, name)
                prefillZipUrl = ""
                prefillZipSlug = ""
                showCustomZipDialog = false
            }
        )
    }

    if (showFtpSheet) {
        FtpTransferSheet(
            fallbackWiiIp = wiiIpAddress,
            targetDriveName = targetDriveName,
            onDownloadAndConvert = onHandoffCloudFile,
            onLogFtpEvent = onLogFtpEvent,
            onDismiss = { showFtpSheet = false }
        )
    }

    if (showCloudNasSheet) {
        CloudNasManagerSheet(
            targetDriveName = targetDriveName,
            onPickTargetDrive = onPickTargetDrive,
            onHandoffDownloadedFile = onHandoffCloudFile,
            onLogCloudEvent = onLogCloudEvent,
            onDismiss = { showCloudNasSheet = false }
        )
    }
}

@Composable
internal fun homebrewCategoryLabel(category: HomebrewCategory): String = when (category) {
    HomebrewCategory.ALL -> stringResource(R.string.filter_all)
    HomebrewCategory.UTILITIES -> stringResource(R.string.homebrew_category_utilities)
    HomebrewCategory.EMULATORS -> stringResource(R.string.homebrew_category_emulators)
    HomebrewCategory.GAMES -> stringResource(R.string.homebrew_category_games)
    HomebrewCategory.MEDIA -> stringResource(R.string.homebrew_category_media)
    HomebrewCategory.DEMOS -> stringResource(R.string.homebrew_category_demos)
}

@Composable
private fun categoryLabel(category: HomebrewCategory): String = homebrewCategoryLabel(category)

@Composable
private fun CompactHeaderPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    fillWidth: Boolean = false,
    showStatusDot: Boolean = false,
    statusDotColor: Color = accentColor
) {
    val wii = WiiTheme.colors
    val containerColor = when {
        filled -> wii.tileSurfaceElevated
        highlighted -> accentColor.copy(alpha = if (wii.isDark) 0.14f else 0.11f)
        else -> wii.tileSurface.copy(alpha = 0.85f)
    }
    val borderColor = when {
        highlighted -> accentColor.copy(alpha = 0.72f)
        filled -> if (wii.isDark) wii.cardTopHighlight else wii.tileBorder
        else -> wii.tileBorder
    }
    val iconTint = when {
        highlighted -> accentColor
        filled -> wii.accentCyan
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(containerColor)
                .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                .padding(horizontal = 6.dp)
        ) {
            if (showStatusDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = if (highlighted || filled) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HomebrewNoticeBanner(
    text: String,
    accentColor: Color,
    isWarning: Boolean = false,
    isProgress: Boolean = false
) {
    Surface(
        color = accentColor.copy(alpha = 0.12f),
        shape = WiiChipShape,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            when {
                isProgress -> CircularProgressIndicator(
                    color = accentColor,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                )
                isWarning -> Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                else -> Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun HomebrewJobBanner(
    job: BackupJob,
    onCancel: () -> Unit
) {
    val isError = job.status == JobStatus.FAILED
    val wii = WiiTheme.colors
    Surface(
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            wii.homebrewBadgeContainer
        },
        shape = WiiChipShape,
        border = BorderStroke(
            1.dp,
            if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else wii.homebrewBadgeAccent.copy(alpha = 0.6f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isError) {
                        stringResource(R.string.queue_error_prefix, job.title)
                    } else {
                        "${job.title}: ${job.currentFileName.ifBlank { job.stageDescription }}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        wii.homebrewBadgeAccent
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!job.status.isTerminal) {
                    IconButton(onClick = onCancel) {
                        Icon(
                            Icons.Filled.Cancel,
                            contentDescription = stringResource(R.string.action_cancel),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            if (isError) {
                Text(
                    text = job.errorMessage ?: stringResource(R.string.homebrew_download_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            } else {
                val hasKnownTotal = job.totalBytes > 0L
                if (hasKnownTotal) {
                    LinearProgressIndicator(
                        progress = { job.progressFraction },
                        color = wii.homebrewBadgeAccent,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(
                        color = wii.homebrewBadgeAccent,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val formattedProcessed = BinaryUtils.formatByteSize(job.bytesProcessed)
                val formattedSpeed = BinaryUtils.formatSpeed(job.speedBytesPerSec)
                val bannerText = when {
                    hasKnownTotal -> stringResource(
                        R.string.homebrew_progress_downloading,
                        formattedProcessed,
                        BinaryUtils.formatByteSize(job.totalBytes),
                        formattedSpeed,
                        (job.progressFraction * 100f).toInt()
                    )
                    job.speedBytesPerSec > 0.0 -> stringResource(
                        R.string.homebrew_progress_downloaded_unknown,
                        formattedProcessed,
                        formattedSpeed
                    )
                    else -> stringResource(
                        R.string.homebrew_progress_downloaded_only,
                        formattedProcessed
                    )
                }
                Text(
                    text = bannerText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun HomebrewAppCard(
    app: HomebrewApp,
    job: BackupJob?,
    onOpenInfo: (HomebrewApp) -> Unit,
    onInstall: (HomebrewApp) -> Unit,
    onLaunchOnWii: (HomebrewApp) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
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
        if (app.archiveSizeBytes <= 0L && known > 0L) {
            app.copy(archiveSizeBytes = known)
        } else {
            app
        }
    }

    val isActive = job != null && !job.status.isTerminal
    val isFailed = job?.status == JobStatus.FAILED
    val isCompleted = job?.status == JobStatus.COMPLETED
    val wii = WiiTheme.colors
    val (hbBg, hbFg) = homebrewBadgeColors()
    val cardTagKey = "${app.source.name.lowercase()}_${app.slug}"

    val sourceBadgeText = when (app.source) {
        HomebrewSource.OSC -> stringResource(R.string.homebrew_badge_osc)
        HomebrewSource.GITHUB -> stringResource(R.string.homebrew_badge_github)
        HomebrewSource.WIKI -> stringResource(R.string.homebrew_badge_wiki)
        HomebrewSource.CUSTOM -> stringResource(R.string.homebrew_badge_custom)
    }
    val (sourceBg, sourceFg) = when (app.source) {
        HomebrewSource.OSC -> wii.homebrewBadgeContainer to wii.homebrewBadgeAccent
        HomebrewSource.GITHUB -> wii.cyanGlowSubtle to wii.accentCyan
        HomebrewSource.WIKI -> wii.retroBadgeContainer to wii.retroBadgeAccent
        HomebrewSource.CUSTOM -> StatusWarning.copy(alpha = 0.16f) to StatusWarning
    }

    Card(
        onClick = { onOpenInfo(effectiveApp) },
        shape = WiiChannelShape,
        colors = CardDefaults.cardColors(containerColor = wii.tileSurface.copy(alpha = if (wii.isDark) 0.94f else 0.92f)),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                isCompleted -> StatusSuccess.copy(alpha = 0.65f)
                isActive -> wii.accentCyan
                else -> wii.tileBorder
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("homebrew_card_$cardTagKey")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                HomebrewAppIcon(app = app)

                Spacer(Modifier.width(12.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = app.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (app.isWikiEntry) {
                                app.author
                            } else {
                                val verPrefix = if (app.version.startsWith("★")) "" else "v"
                                "${app.author} • $verPrefix${app.version}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = sourceFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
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
                    val displayDescription = remember(app.source, app.shortDescription) {
                        if (app.source == HomebrewSource.GITHUB) {
                            stripSimpleMarkdown(app.shortDescription)
                        } else {
                            app.shortDescription
                        }
                    }
                    Text(
                        text = displayDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MonoTagChip(
                            text = sourceBadgeText,
                            containerColor = sourceBg,
                            contentColor = sourceFg
                        )
                        MonoTagChip(
                            text = categoryLabel(app.category).uppercase(),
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
                        if (app.assetIsDirectDol) {
                            MonoTagChip(
                                text = "DOL",
                                containerColor = wii.tileSurfaceElevated,
                                contentColor = wii.accentCyan
                            )
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { onOpenInfo(effectiveApp) },
                        modifier = Modifier.testTag("info_homebrew_$cardTagKey")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.homebrew_info_open_desc, app.name),
                            tint = wii.accentCyan.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    if (app.isDirectDownloadable) {
                        if (isActive) {
                            WiiChannelOutlinedButton(
                                onClick = onCancel,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("cancel_homebrew_$cardTagKey")
                            ) {
                                Icon(
                                    Icons.Filled.Cancel,
                                    contentDescription = "${stringResource(R.string.action_cancel)} ${app.name}"
                                )
                            }
                        } else {
                            val installLabel = stringResource(R.string.homebrew_btn_install)
                            WiiChannelButton(
                                onClick = { onInstall(effectiveApp) },
                                accented = !isFailed && !isCompleted,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("install_homebrew_$cardTagKey")
                            ) {
                                Icon(
                                    imageVector = if (isFailed) Icons.Filled.Refresh else Icons.Filled.Download,
                                    contentDescription = "$installLabel ${app.name}"
                                )
                            }
                        }
                    }
                }
            }

            if (!isActive) {
                if (!app.isDirectDownloadable) {
                    val safePageUrl = app.pageUrl?.takeIf { AppUpdateChecker.isSafeHttpsUrl(it) }
                    if (safePageUrl != null) {
                        WiiChannelOutlinedButton(
                            onClick = { AppUpdateChecker.openUrlInBrowser(context, safePageUrl) },
                            highlighted = true,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_page_homebrew_$cardTagKey")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.homebrew_btn_open_page),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        WiiChannelOutlinedButton(
                            onClick = { onLaunchOnWii(effectiveApp) },
                            highlighted = true,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wiiload_homebrew_$cardTagKey")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cast,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.wiiload_btn_launch_on_wii),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        WiiChannelOutlinedButton(
                            onClick = { onInstall(effectiveApp) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("install_label_homebrew_$cardTagKey")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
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

            if (isActive && job != null) {
                val hasKnownTotal = job.totalBytes > 0L
                if (hasKnownTotal) {
                    LinearProgressIndicator(
                        progress = { job.progressFraction },
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(
                        color = wii.accentCyan,
                        trackColor = wii.tileBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val stageText = job.currentFileName.ifBlank { job.stageDescription }
                val isUsbTransfer = stageText.startsWith("USB/SD:", ignoreCase = true) ||
                    stageText.startsWith("Schreibe ", ignoreCase = true)
                val formattedProcessed = BinaryUtils.formatByteSize(job.bytesProcessed)
                val formattedSpeed = BinaryUtils.formatSpeed(job.speedBytesPerSec)
                val liveLine = when {
                    isUsbTransfer -> stringResource(
                        R.string.homebrew_progress_transferring_usb,
                        stageText.removePrefix("USB/SD:").trim()
                    )
                    hasKnownTotal -> stringResource(
                        R.string.homebrew_progress_downloading,
                        formattedProcessed,
                        BinaryUtils.formatByteSize(job.totalBytes),
                        formattedSpeed,
                        (job.progressFraction * 100f).toInt()
                    )
                    job.speedBytesPerSec > 0.0 -> stringResource(
                        R.string.homebrew_progress_downloaded_unknown,
                        formattedProcessed,
                        formattedSpeed
                    )
                    else -> stringResource(
                        R.string.homebrew_progress_downloaded_only,
                        formattedProcessed
                    )
                }
                Text(
                    text = liveLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = wii.accentCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (isFailed && job != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = job.errorMessage ?: stringResource(R.string.homebrew_download_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (isCompleted && job != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = job.resultSummary ?: stringResource(R.string.homebrew_installed_in, app.slug),
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusSuccess,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun HomebrewSizeBadge(
    sizeBytes: Long?,
    containerColor: Color,
    contentColor: Color
) {
    val label = when {
        sizeBytes == null -> stringResource(R.string.homebrew_size_loading)
        sizeBytes > 0L -> BinaryUtils.formatByteSize(sizeBytes)
        else -> stringResource(R.string.homebrew_size_unknown)
    }
    val accessibilityText = when {
        sizeBytes == null -> stringResource(R.string.homebrew_size_loading_desc)
        sizeBytes > 0L -> label
        else -> stringResource(R.string.homebrew_size_unknown_desc)
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(7.dp),
        modifier = Modifier
            .widthIn(min = 52.dp)
            .semantics { contentDescription = accessibilityText }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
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

@Composable
internal fun HomebrewAppIcon(app: HomebrewApp) {
    val wii = WiiTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { HomebrewImageLoader.get(context) }

    // Ordered candidate URLs: primary normalized icon + source-specific fallback (OSC v3 / GitHub avatar)
    val candidateUrls = remember(app.source, app.slug, app.author, app.sourceRepoId, app.iconUrl) {
        buildList {
            HomebrewImageLoader.normalizeIconUrl(app.iconUrl)?.let { add(it) }
            when (app.source) {
                HomebrewSource.OSC -> {
                    HomebrewImageLoader.oscFallbackIconUrl(app.slug)?.let { fallback ->
                        if (fallback !in this) add(fallback)
                    }
                }
                HomebrewSource.GITHUB -> {
                    val repoOwner = app.sourceRepoId?.substringBefore('/')?.takeIf { it.isNotBlank() } ?: app.author
                    HomebrewImageLoader.githubOwnerAvatarUrl(repoOwner)?.let { fallback ->
                        if (fallback !in this) add(fallback)
                    }
                }
                HomebrewSource.WIKI,
                HomebrewSource.CUSTOM -> Unit
            }
        }
    }

    key(app.source, app.sourceRepoId, app.slug, app.iconUrl) {
        var urlIndex by remember { mutableIntStateOf(0) }
        val activeUrl = candidateUrls.getOrNull(urlIndex)

        val isWideBannerSource = app.source == HomebrewSource.OSC
        val iconShape = RoundedCornerShape(if (isWideBannerSource) 10.dp else 12.dp)
        val containerModifier = if (isWideBannerSource) {
            Modifier.size(width = 84.dp, height = 44.dp)
        } else {
            Modifier.size(60.dp)
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = containerModifier
                .clip(iconShape)
                .background(wii.iconContainerBg)
                .border(1.dp, wii.iconContainerBorder, iconShape)
        ) {
            if (activeUrl == null) {
                HomebrewFallbackIconGlyph(source = app.source)
            } else {
                val request = remember(context, activeUrl) {
                    ImageRequest.Builder(context)
                        .data(activeUrl)
                        .memoryCacheKey(activeUrl)
                        .diskCacheKey(activeUrl)
                        .crossfade(160)
                        .build()
                }
                SubcomposeAsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = "${app.name} icon",
                    contentScale = if (isWideBannerSource) ContentScale.Fit else ContentScale.Crop,
                    loading = {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            CircularProgressIndicator(
                                color = wii.accentCyan.copy(alpha = 0.7f),
                                strokeWidth = 1.5.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    },
                    error = {
                        HomebrewFallbackIconGlyph(source = app.source)
                    },
                    onError = {
                        if (urlIndex + 1 < candidateUrls.size) {
                            urlIndex += 1
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (isWideBannerSource) Modifier.padding(2.dp) else Modifier)
                )
            }
        }
    }
}

@Composable
private fun HomebrewFallbackIconGlyph(source: HomebrewSource) {
    val wii = WiiTheme.colors
    val tint = when (source) {
        HomebrewSource.OSC -> wii.homebrewBadgeAccent
        HomebrewSource.GITHUB -> wii.accentCyan
        HomebrewSource.WIKI -> wii.retroBadgeAccent
        HomebrewSource.CUSTOM -> StatusWarning
    }
    Icon(
        imageVector = if (source == HomebrewSource.WIKI) Icons.Filled.Public else Icons.Filled.Extension,
        contentDescription = null,
        tint = tint.copy(alpha = 0.85f),
        modifier = Modifier.size(22.dp)
    )
}

@Composable
private fun CustomHomebrewZipDialog(
    targetDriveUri: String?,
    targetDriveName: String?,
    initialUrl: String = "",
    initialSlug: String = "",
    onDismiss: () -> Unit,
    onPickDest: ((Uri, String) -> Unit) -> Unit,
    onConfirm: (String, String, Uri, String) -> Unit
) {
    var slugText by remember(initialSlug) { mutableStateOf(initialSlug) }
    var urlText by remember(initialUrl) { mutableStateOf(initialUrl) }
    var destUri by remember { mutableStateOf(targetDriveUri?.let { Uri.parse(it) }) }
    val noFolderLabel = androidx.compose.ui.res.stringResource(com.example.R.string.drive_no_target)
    var destName by remember { mutableStateOf(targetDriveName ?: noFolderLabel) }

    val canSubmit = urlText.trim().let { it.startsWith("http://") || it.startsWith("https://") } && destUri != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Homebrew / .wii / .wad Download") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Unterstützt direkte .zip-, .wii-, .wad- und .dol-Links inklusive Retry, Range-Resume & atomarem Schreiben.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = slugText,
                    onValueChange = { slugText = it },
                    label = { Text("App- / Paketname (z. B. usbloader_gx)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Direkte HTTPS/HTTP-URL (.zip / .wii / .wad)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Ziel: $destName (${slugText.ifBlank { "Dateiname aus URL" }})",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        onPickDest { uri, name ->
                            destUri = uri
                            destName = name
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Ziel-Laufwerk wählen (SAF)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(slugText, urlText, destUri!!, destName) },
                enabled = canSubmit
            ) {
                Text("Herunterladen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(com.example.R.string.action_cancel)) }
        }
    )
}

private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*]\([^)]*\)""")
private val MD_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
private val MD_BOLD_STAR_REGEX = Regex("""\*\*([^*]+)\*\*""")
private val MD_BOLD_UNDER_REGEX = Regex("""__([^_]+)__""")
private val MD_ITALIC_STAR_REGEX = Regex("""\*([^*]+)\*""")
private val MD_INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
private val MD_HEADING_PREFIX_REGEX = Regex("""^\s{0,3}#{1,6}\s+""", RegexOption.MULTILINE)
private val MD_LIST_PREFIX_REGEX = Regex("""^\s*[-*>]\s+""", RegexOption.MULTILINE)
private val MULTI_SPACE_REGEX = Regex("""\s+""")

/**
 * Strips simple Markdown formatting from GitHub release descriptions so Homebrew cards
 * show clean readable text instead of raw links, hashes, or bold markers.
 */
internal fun stripSimpleMarkdown(raw: String): String {
    if (raw.isBlank()) return raw
    return raw
        .replace(MD_IMAGE_REGEX, "")
        .replace(MD_LINK_REGEX, "$1")
        .replace(MD_BOLD_STAR_REGEX, "$1")
        .replace(MD_BOLD_UNDER_REGEX, "$1")
        .replace(MD_ITALIC_STAR_REGEX, "$1")
        .replace(MD_INLINE_CODE_REGEX, "$1")
        .replace(MD_HEADING_PREFIX_REGEX, "")
        .replace(MD_LIST_PREFIX_REGEX, "")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
}

@Composable
private fun HomebrewRemoteActionCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wii = WiiTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) wii.cyanGlowSubtle else wii.tileSurfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) wii.accentCyan.copy(alpha = 0.8f) else wii.tileBorder
        ),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = wii.accentCyan,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

