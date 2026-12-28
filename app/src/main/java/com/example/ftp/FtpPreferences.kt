package com.example.ftp

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists FTP connection parameters in app-private SharedPreferences.
 * Passwords are never logged anywhere in the application.
 */
class FtpPreferences(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun loadConfig(fallbackHost: String = ""): FtpConnectionConfig {
        val savedHost = prefs.getString(KEY_HOST, null)?.trim().orEmpty()
        val host = savedHost.ifBlank { fallbackHost.trim() }
        val port = prefs.getInt(KEY_PORT, FtpConnectionConfig.DEFAULT_FTP_PORT)
            .takeIf { it in 1..65535 } ?: FtpConnectionConfig.DEFAULT_FTP_PORT
        val username = prefs.getString(KEY_USERNAME, "")?.trim().orEmpty()
        val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
        val passive = prefs.getBoolean(KEY_PASSIVE_MODE, true)
        return FtpConnectionConfig(
            host = host,
            port = port,
            username = username,
            password = password,
            passiveMode = passive
        )
    }

    fun saveConfig(config: FtpConnectionConfig) {
        prefs.edit()
            .putString(KEY_HOST, config.host.trim())
            .putInt(KEY_PORT, config.port.coerceIn(1, 65535))
            .putString(KEY_USERNAME, config.username.trim())
            .putString(KEY_PASSWORD, config.password)
            .putBoolean(KEY_PASSIVE_MODE, config.passiveMode)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "wii_manager_ftp_prefs"
        private const val KEY_HOST = "ftp_host"
        private const val KEY_PORT = "ftp_port"
        private const val KEY_USERNAME = "ftp_username"
        private const val KEY_PASSWORD = "ftp_password"
        private const val KEY_PASSIVE_MODE = "ftp_passive_mode"
    }
}
