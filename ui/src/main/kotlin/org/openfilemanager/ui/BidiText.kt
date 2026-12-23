package org.openfilemanager.ui
import android.text.BidiFormatter

object BidiText {
    private val bidi = BidiFormatter.getInstance()

    fun wrap(name: String?): String =
        if (name.isNullOrEmpty()) "" else bidi.unicodeWrap(name)
}
