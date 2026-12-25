package org.openfilemanager.ui
import java.util.Locale
import android.text.BidiFormatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection

/**
 * Aligns a name to the start of the UI, not of its own script: an Arabic name
 * in an LTR layout stays on the left. Character order is left untouched.
 */
@Composable
@ReadOnlyComposable
fun uiStartAlign(): TextAlign =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left

object BidiText {
    // Looked up per call: the in-app language switch changes the default locale
    // without restarting the process, and the platform caches common instances.
    fun wrap(name: String?): String =
        if (name.isNullOrEmpty()) "" else BidiFormatter.getInstance(Locale.getDefault()).unicodeWrap(name)
}
