package com.example.model

enum class HomebrewCategory(val apiSlug: String, val label: String) {
    ALL("all", "All"),
    UTILITIES("utilities", "Utilities"),
    EMULATORS("emulators", "Emulators"),
    GAMES("games", "Games"),
    MEDIA("media", "Media"),
    DEMOS("demos", "Demos");

    companion object {
        fun fromApi(raw: String): HomebrewCategory {
            val lower = raw.lowercase()
            return when {
                lower == "utilities" || lower == "tools" || lower == "tool" || lower == "utility" -> UTILITIES
                lower == "emulators" || lower == "emu" || lower == "emulator" -> EMULATORS
                lower == "games" || lower == "game" -> GAMES
                lower == "media" || lower == "video" || lower == "audio" -> MEDIA
                lower == "demos" || lower == "demo" || lower == "concept" -> DEMOS
                else -> entries.firstOrNull { it.apiSlug == lower } ?: UTILITIES
            }
        }
    }
}

enum class HomebrewSource(val defaultBadge: String) {
    OSC("OSC"),
    GITHUB("GitHub"),
    WIKI("Wiki"),
    CUSTOM("Custom")
}

enum class HomebrewSourceFilter {
    ALL,
    OSC,
    GITHUB,
    WIKI,
    CUSTOM
}

enum class HomebrewRepoType(val badgeLabel: String) {
    OSC_JSON("JSON / OSC"),
    LIBGET_JSON("libget JSON"),
    GITHUB_RELEASES("GitHub API"),
    GITHUB_SEARCH("GitHub API"),
    GITLAB_RELEASES("GitLab API"),
    CODEBERG_RELEASES("Codeberg / Gitea"),
    MEDIAWIKI("MediaWiki"),
    DIRECT_FILE(".ZIP / .DOL"),
    UNSUPPORTED("Unsupported");

    companion object {
        fun fromStored(raw: String?): HomebrewRepoType {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(clean, ignoreCase = true) } ?: OSC_JSON
        }
    }
}

enum class HomebrewPresetId(
    val prefKey: String,
    val defaultEnabled: Boolean,
    val url: String,
    val repoType: HomebrewRepoType,
    val isWiiUOnly: Boolean = false
) {
    WIIBREW_WIKI(
        prefKey = "source_preset_wiibrew_enabled",
        defaultEnabled = false,
        url = "https://wiibrew.org/w/api.php",
        repoType = HomebrewRepoType.MEDIAWIKI,
        isWiiUOnly = false
    ),
    GITHUB_WII_SEARCH(
        prefKey = "source_preset_github_search_enabled",
        defaultEnabled = false,
        url = "https://api.github.com/search/repositories?q=topic:wii-homebrew",
        repoType = HomebrewRepoType.GITHUB_SEARCH,
        isWiiUOnly = false
    ),
    FORTHEUSERS_WIIU(
        prefKey = "source_preset_fortheusers_wiiu_enabled",
        defaultEnabled = false,
        url = "https://wiiu.cdn.fortheusers.org/repo.json",
        repoType = HomebrewRepoType.LIBGET_JSON,
        isWiiUOnly = true
    );

    fun toVirtualRepo(displayName: String): CustomHomebrewRepo = CustomHomebrewRepo(
        id = "preset_${name.lowercase()}",
        name = displayName,
        url = url,
        enabled = true,
        repoType = repoType,
        resolvedApiUrl = url,
        isWiiUOnly = isWiiUOnly
    )
}

data class HomebrewSourceToggles(
    val oscEnabled: Boolean = true,
    val githubCuratedEnabled: Boolean = true,
    val wiibrewEnabled: Boolean = HomebrewPresetId.WIIBREW_WIKI.defaultEnabled,
    val githubSearchEnabled: Boolean = HomebrewPresetId.GITHUB_WII_SEARCH.defaultEnabled,
    val forTheUsersWiiUEnabled: Boolean = HomebrewPresetId.FORTHEUSERS_WIIU.defaultEnabled
) {
    fun isPresetEnabled(preset: HomebrewPresetId): Boolean = when (preset) {
        HomebrewPresetId.WIIBREW_WIKI -> wiibrewEnabled
        HomebrewPresetId.GITHUB_WII_SEARCH -> githubSearchEnabled
        HomebrewPresetId.FORTHEUSERS_WIIU -> forTheUsersWiiUEnabled
    }

    fun hasAnyEnabledSource(customRepos: List<CustomHomebrewRepo>): Boolean =
        oscEnabled ||
            githubCuratedEnabled ||
            wiibrewEnabled ||
            githubSearchEnabled ||
            forTheUsersWiiUEnabled ||
            customRepos.any { it.enabled }

    fun enabledCount(customRepos: List<CustomHomebrewRepo>): Int {
        var count = 0
        if (oscEnabled) count++
        if (githubCuratedEnabled) count++
        if (wiibrewEnabled) count++
        if (githubSearchEnabled) count++
        if (forTheUsersWiiUEnabled) count++
        count += customRepos.count { it.enabled }
        return count
    }

    fun totalCount(customRepos: List<CustomHomebrewRepo>): Int = 5 + customRepos.size
}

data class CustomHomebrewRepo(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val repoType: HomebrewRepoType = HomebrewRepoType.OSC_JSON,
    val resolvedApiUrl: String? = null,
    val isWiiUOnly: Boolean = false
) {
    val effectiveApiUrl: String
        get() = resolvedApiUrl?.takeIf { it.isNotBlank() } ?: url
}

data class CuratedGitHubRepo(
    val owner: String,
    val repo: String,
    val slug: String,
    val displayName: String,
    val category: HomebrewCategory,
    val fallbackDescription: String,
    val fallbackDirectDolUrl: String? = null
)

data class HomebrewApp(
    val slug: String,
    val name: String,
    val author: String,
    val version: String,
    val category: HomebrewCategory,
    val shortDescription: String,
    val longDescription: String,
    val downloadsCount: Int,
    val iconUrl: String?,
    val archiveUrl: String,
    val archiveSizeBytes: Long,
    val archiveMd5Hex: String?,
    val binaryUrl: String? = null,
    val metaUrl: String? = null,
    val source: HomebrewSource = HomebrewSource.OSC,
    val sourceBadgeLabel: String = source.defaultBadge,
    val sourceRepoId: String? = null,
    val assetIsDirectDol: Boolean = false,
    val isWikiEntry: Boolean = false,
    val pageUrl: String? = null,
    val isWiiUOnly: Boolean = false
) {
    val isDirectDownloadable: Boolean
        get() = !isWikiEntry && archiveUrl.startsWith("https://", ignoreCase = true)
}

sealed interface HomebrewCatalogState {
    data object Loading : HomebrewCatalogState
    data class Success(val apps: List<HomebrewApp>) : HomebrewCatalogState
    data class Error(val message: String) : HomebrewCatalogState
}

enum class GitHubFeedStatus {
    IDLE,
    LOADING,
    OK,
    RATE_LIMITED,
    ERROR
}
