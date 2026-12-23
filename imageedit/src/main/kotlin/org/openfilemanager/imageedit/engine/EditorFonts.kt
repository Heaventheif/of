package org.openfilemanager.imageedit.engine

import android.content.res.AssetManager
import android.graphics.Typeface
import org.openfilemanager.imageedit.model.EditorFontFamily

/**
 * Resolves bundled font assets to [Typeface]s. One instance is owned by
 * the app container and handed to the editor components that need it
 * (no global state).
 */
class EditorFonts(private val assets: AssetManager) {
    private val cache = HashMap<String, Typeface?>()

    private fun loadAsset(file: String): Typeface? = synchronized(cache) {
        cache.getOrPut(file) {
            runCatching { Typeface.createFromAsset(assets, "fonts/$file") }.getOrNull()
        }
    }

    fun resolve(family: EditorFontFamily, bold: Boolean = false, italic: Boolean = false): Typeface {
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val regular = family.asset?.let(::loadAsset)
        if (regular != null) {
            val boldFace = if (bold) family.assetBold?.let(::loadAsset) else null
            return when {
                boldFace != null -> if (italic) Typeface.create(boldFace, Typeface.ITALIC) else boldFace
                style == Typeface.NORMAL -> regular
                else -> Typeface.create(regular, style)
            }
        }
        val base = Typeface.create(family.systemName, Typeface.NORMAL)
        return if (style == Typeface.NORMAL) base else Typeface.create(base, style)
    }
}
