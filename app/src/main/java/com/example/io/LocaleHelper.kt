package com.example.io

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import com.example.model.AppLanguage
import java.util.Locale

/**
 * Zero-dependency locale manager that caches the selected [AppLanguage] synchronously
 * in SharedPreferences so [MainActivity.attachBaseContext] applies it before Compose inflates.
 */
object LocaleHelper {

    private const val PREFS_NAME = "wii_manager_locale"
    private const val KEY_LANGUAGE_CODE = "app_language_code"

    fun getSavedLanguage(context: Context): AppLanguage {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val code = prefs.getString(KEY_LANGUAGE_CODE, AppLanguage.SYSTEM.code).orEmpty()
        return AppLanguage.fromCode(code)
    }

    fun saveLanguage(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE_CODE, language.code)
            .apply()
    }

    fun wrapContext(base: Context, language: AppLanguage = getSavedLanguage(base)): Context {
        if (language == AppLanguage.SYSTEM) return base
        val targetLocale = Locale.forLanguageTag(language.code)
        Locale.setDefault(targetLocale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(android.os.LocaleList(targetLocale))
        }
        return base.createConfigurationContext(config)
    }
}
