package org.openfilemanager.app.settings
import android.content.Context
import androidx.core.content.edit
import android.content.res.Configuration
import java.util.Locale

object LanguageManager {
    const val SYSTEM = ""
    const val ARABIC = "ar"
    const val ENGLISH = "en"

    private const val PREFS = "ofm_language"
    private const val KEY = "tag"

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM) ?: SYSTEM

    fun save(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, tag) }
    }

    fun wrap(base: Context): Context {
        val tag = current(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

fun android.content.Context.applyLanguage(): android.content.Context = LanguageManager.wrap(this)
