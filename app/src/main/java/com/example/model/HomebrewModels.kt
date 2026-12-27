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
            return entries.firstOrNull { it.apiSlug == lower } ?: UTILITIES
        }
    }
}

enum class HomebrewSource(val defaultBadge: String) {
    OSC("OSC"),
    GITHUB("GitHub"),
    CUSTOM("Custom")
}

enum class HomebrewSourceFilter {
    ALL,
    OSC,
    GITHUB,
    CUSTOM
}

data class CustomHomebrewRepo(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true
)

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
    val assetIsDirectDol: Boolean = false
)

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
