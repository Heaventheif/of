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

    /**
     * Process-wide cache of the persisted tag. The very first read happens
     * during attachBaseContext (where the value is required synchronously
     * before any view inflation); caching it keeps later lookups - e.g.
     * per-composition calls in the activity - off the disk entirely.
     */
    @Volatile
    private var cachedTag: String? = null

    /** Process-start locale, restored when the user switches back to SYSTEM. */
    private val systemLocale: Locale = Locale.getDefault()

    fun current(context: Context): String {
        cachedTag?.let { return it }
        val tag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM) ?: SYSTEM
        cachedTag = tag
        return tag
    }

    fun save(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, tag) }
        cachedTag = tag
    }

    fun wrap(base: Context): Context {
        val tag = current(base)
        if (tag.isEmpty()) {
            // Switching back to SYSTEM must undo a previously applied locale
            // without waiting for a process restart.
            Locale.setDefault(systemLocale)
            return base
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

fun android.content.Context.applyLanguage(): android.content.Context = LanguageManager.wrap(this)
