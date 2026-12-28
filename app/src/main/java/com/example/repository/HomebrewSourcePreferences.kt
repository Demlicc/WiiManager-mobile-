package com.example.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.model.HomebrewPresetId
import com.example.model.HomebrewSourceToggles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists all Homebrew source enable/disable switches in SharedPreferences
 * so built-in sources, optional presets, and per-custom-repo toggles survive app restarts
 * and take effect immediately across both Tools Settings and the Homebrew tab.
 */
class HomebrewSourcePreferences(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _toggles = MutableStateFlow(readToggles())
    val togglesFlow: StateFlow<HomebrewSourceToggles> = _toggles.asStateFlow()

    fun currentToggles(): HomebrewSourceToggles = _toggles.value

    fun setOscEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OSC_ENABLED, enabled).apply()
        _toggles.value = readToggles()
    }

    fun setGitHubCuratedEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GITHUB_CURATED_ENABLED, enabled).apply()
        _toggles.value = readToggles()
    }

    fun setPresetEnabled(preset: HomebrewPresetId, enabled: Boolean) {
        prefs.edit().putBoolean(preset.prefKey, enabled).apply()
        _toggles.value = readToggles()
    }

    fun saveCustomRepoEnabled(repoId: String, enabled: Boolean) {
        prefs.edit().putBoolean(customRepoKey(repoId), enabled).apply()
    }

    fun removeCustomRepoState(repoId: String) {
        prefs.edit().remove(customRepoKey(repoId)).apply()
    }

    fun isCustomRepoEnabledOrDefault(repoId: String, defaultEnabled: Boolean): Boolean {
        val key = customRepoKey(repoId)
        return if (prefs.contains(key)) prefs.getBoolean(key, defaultEnabled) else defaultEnabled
    }

    private fun readToggles(): HomebrewSourceToggles = HomebrewSourceToggles(
        oscEnabled = prefs.getBoolean(KEY_OSC_ENABLED, true),
        githubCuratedEnabled = prefs.getBoolean(KEY_GITHUB_CURATED_ENABLED, true),
        wiibrewEnabled = prefs.getBoolean(
            HomebrewPresetId.WIIBREW_WIKI.prefKey,
            HomebrewPresetId.WIIBREW_WIKI.defaultEnabled
        ),
        githubSearchEnabled = prefs.getBoolean(
            HomebrewPresetId.GITHUB_WII_SEARCH.prefKey,
            HomebrewPresetId.GITHUB_WII_SEARCH.defaultEnabled
        ),
        forTheUsersWiiUEnabled = prefs.getBoolean(
            HomebrewPresetId.FORTHEUSERS_WIIU.prefKey,
            HomebrewPresetId.FORTHEUSERS_WIIU.defaultEnabled
        )
    )

    companion object {
        const val PREFS_NAME = "wii_manager_homebrew_sources"
        private const val KEY_OSC_ENABLED = "source_osc_enabled"
        private const val KEY_GITHUB_CURATED_ENABLED = "source_github_curated_enabled"
        private const val KEY_CUSTOM_PREFIX = "source_custom_enabled_"

        private fun customRepoKey(repoId: String): String = "$KEY_CUSTOM_PREFIX$repoId"
    }
}
