package com.smart.smartintervaltimer

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

object LocaleHelper {

    private const val PREFS_NAME = "app_settings"
    private const val KEY_LOCALE = "app_locale"

    fun wrapContext(base: Context): Context {
        val prefs = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lang = prefs.getString(KEY_LOCALE, null) ?: return base

        val locale = Locale(lang)
        Locale.setDefault(locale)

        val config: Configuration = base.resources.configuration
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    fun setLocale(context: Context, lang: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCALE, lang)
            .apply()
    }

    fun getCurrentLang(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LOCALE, Locale.getDefault().language) ?: "en"
    }
}

