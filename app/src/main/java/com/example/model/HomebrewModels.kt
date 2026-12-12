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
    val metaUrl: String? = null
)

sealed interface HomebrewCatalogState {
    data object Loading : HomebrewCatalogState
    data class Success(val apps: List<HomebrewApp>) : HomebrewCatalogState
    data class Error(val message: String) : HomebrewCatalogState
}
