package org.openfilemanager.app.ui.feature.texteditor

import org.openfilemanager.core.AppDispatchers
import android.content.Context
import androidx.core.content.edit
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.editor.FontNote
import org.openfilemanager.app.editor.ReadFailure
import org.openfilemanager.app.editor.TextEditorState
import org.openfilemanager.ui.components.SwitchRow
import org.openfilemanager.ui.theme.Dim


/**
 * Owner of the text-editor appearance persisted in the "editor_style"
 * SharedPreferences file — including the editor font size, which previously
 * leaked into :reader's ReaderStore. Same file/keys as before, so no on-disk
 * migration is needed for these values.
 */
@Stable
internal class EditorStyle(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    var lineNumbers by mutableStateOf(prefs.getBoolean("line_numbers", true))
    var font by mutableStateOf(prefs.getString("font", null) ?: if (prefs.getBoolean("mono", false)) "mono" else "default")
    var size by mutableIntStateOf(
        prefs.getInt("size", DEFAULT_TEXT_EDITOR_FONT).coerceIn(MIN_TEXT_EDITOR_FONT, MAX_TEXT_EDITOR_FONT)
    )
    var weight by mutableIntStateOf(prefs.getInt("weight", 1).coerceIn(0, WEIGHTS.lastIndex))
    var bg by mutableIntStateOf(prefs.getInt("bg", 0).coerceIn(0, BG_PRESETS.lastIndex))
    var fg by mutableIntStateOf(prefs.getInt("fg", 0).coerceIn(0, TEXT_PRESETS.lastIndex))

    fun save() {
        prefs.edit {
            putBoolean("line_numbers", lineNumbers).putString("font", font)
                .putInt("size", size).putInt("weight", weight).putInt("bg", bg).putInt("fg", fg)
        }
    }

    /** Persists just the font size (called on a debounced size change). */
    fun persistSize() {
        prefs.edit { putInt("size", size.coerceIn(MIN_TEXT_EDITOR_FONT, MAX_TEXT_EDITOR_FONT)) }
    }

    /**
     * One-time migration of the font size that :reader's ReaderStore used to
     * own in its DataStore. That value was written on every change while the
     * "editor_style" copy was only flushed on sheet dismissal, so the DataStore
     * value can be newer. Reads the legacy value on IO and adopts it on Main
     * so the Compose state write never happens on the IO dispatcher (REV-M2).
     */
    suspend fun migrateLegacyTextEditorFont(store: org.openfilemanager.reader.ReaderStore) {
        val legacy = withContext(AppDispatchers.io) {
            runCatching { store.takeLegacyTextEditorFont() }.getOrNull()
        } ?: return
        withContext(AppDispatchers.main) {
            if (legacy != size) {
                size = legacy
                persistSize()
            }
        }
    }

    fun reset() {
        lineNumbers = true; font = "default"; size = DEFAULT_TEXT_EDITOR_FONT; weight = 1; bg = 0; fg = 0
        save()
    }

    companion object {
        const val PREFS_NAME = "editor_style"
        const val DEFAULT_TEXT_EDITOR_FONT = 16
        const val MIN_TEXT_EDITOR_FONT = 11
        const val MAX_TEXT_EDITOR_FONT = 28

        /**
         * Forces the "editor_style" SharedPreferences file to load on the
         * caller's (background) thread, so later reads during composition hit
         * the in-memory snapshot instead of the disk (StrictMode).
         */
        fun warmUp(ctx: Context) {
            val p = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            p.getBoolean("line_numbers", true)
        }
    }
}

internal val BG_PRESETS: List<Color?> = listOf(
    null, Color(0xFF1E1E1E), Color(0xFF0D1B2A), Color(0xFF14261A),
    Color(0xFF2B2118), Color(0xFFFFFFFF), Color(0xFFF5ECD9), Color(0xFFE8EAED)
)
internal val TEXT_PRESETS: List<Color?> = listOf(
    null, Color(0xFFFFFFFF), Color(0xFFD4D4D4), Color(0xFF00E476),
    Color(0xFFFFC857), Color(0xFF7FDBFF), Color(0xFF111111), Color(0xFF3B2F1E)
)

internal fun luminance(c: Color): Float =
    (c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f)

internal fun readableCombo(bg: Color?, fg: Color?, themeBg: Color, themeFg: Color): Boolean {
    val b = bg ?: themeBg
    val f = fg ?: themeFg
    return kotlin.math.abs(luminance(b) - luminance(f)) >= 0.25f
}
internal val WEIGHTS = listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.Bold)
internal val WEIGHT_VALUES = listOf(300, 400, 500, 700)


internal fun readFailureRes(f: ReadFailure?): Int = when (f) {
    ReadFailure.TooLarge -> R.string.ui_err_too_large
    ReadFailure.ReadError, null -> R.string.ui_err_read_file
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StyleSheet(style: EditorStyle, editor: TextEditorState, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = { style.save(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Dim.Gutter + 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(stringResource(R.string.ui_editor_style), style = MaterialTheme.typography.titleMedium)
            SwitchRow(stringResource(R.string.ui_line_numbers), style.lineNumbers) { style.lineNumbers = it }
            FontPicker(style, editor)

            Row(verticalAlignment = Alignment.CenterVertically) {
                val minSize = EditorStyle.MIN_TEXT_EDITOR_FONT
                val maxSize = EditorStyle.MAX_TEXT_EDITOR_FONT
                Text(stringResource(R.string.ui_font_size), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                IconButton({ style.size = (style.size - 1).coerceAtLeast(minSize) }, enabled = style.size > minSize) {
                    Icon(Icons.Outlined.Remove, stringResource(R.string.ui_font_size) + " −")
                }
                Text("${style.size}", Modifier.width(32.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                IconButton({ style.size = (style.size + 1).coerceAtMost(maxSize) }, enabled = style.size < maxSize) {
                    Icon(Icons.Outlined.Add, stringResource(R.string.ui_font_size) + " +")
                }
            }

            Text(stringResource(R.string.ui_font_weight), style = MaterialTheme.typography.bodyLarge)
            val labels = listOf(R.string.ui_weight_light, R.string.ui_weight_normal, R.string.ui_weight_medium, R.string.ui_weight_bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, label ->
                    FilterChip(selected = style.weight == i, onClick = { style.weight = i }, label = { Text(stringResource(label)) })
                }
            }

            Text(stringResource(R.string.ui_bg_color), style = MaterialTheme.typography.bodyLarge)
            val bgTheme = MaterialTheme.colorScheme.background
            val fgTheme = MaterialTheme.colorScheme.onSurface
            val currentFg = TEXT_PRESETS.getOrNull(style.fg) ?: fgTheme
            Swatches(BG_PRESETS, style.bg, bgTheme) { pick ->
                val pickedBg = BG_PRESETS.getOrNull(pick) ?: bgTheme
                if (readableCombo(pickedBg, currentFg, bgTheme, fgTheme)) style.bg = pick
            }

            Text(stringResource(R.string.ui_text_color), style = MaterialTheme.typography.bodyLarge)
            val currentBg = BG_PRESETS.getOrNull(style.bg) ?: bgTheme
            Swatches(TEXT_PRESETS, style.fg, fgTheme) { pick ->
                val pickedFg = TEXT_PRESETS.getOrNull(pick) ?: fgTheme
                if (readableCombo(currentBg, pickedFg, bgTheme, fgTheme)) style.fg = pick
            }

            TextButton({ style.reset() }) { Text(stringResource(R.string.ui_reset_style)) }
            Spacer(Modifier.size(12.dp))
        }
    }
}

internal fun fontsDir(ctx: Context) = File(ctx.filesDir, "fonts")

/** Resolves the Compose [FontFamily] for a style key; imported file fonts are
 *  cached (and evicted on import/delete) by the editor's [EditorFontManager]. */
internal fun resolveFamily(editor: TextEditorState, key: String, weight: Int): FontFamily = when {
    key == "serif" -> FontFamily.Serif
    key == "sans" -> FontFamily.SansSerif
    key == "mono" -> FontFamily.Monospace
    key.startsWith("file:") -> runCatching {
        val base = editor.resolveBaseFont(key.removePrefix("file:")) ?: error("bad font")
        FontFamily(Typeface.create(base, weight, false))
    }.getOrDefault(FontFamily.Default)
    else -> FontFamily.Default
}

private suspend fun fontDisplayAndOpener(ctx: Context, uri: Uri): Pair<String?, (() -> InputStream?)?> =
    withContext(AppDispatchers.io) {
        runCatching {
            val resolver = ctx.contentResolver
            val display = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            display to { resolver.openInputStream(uri) }
        }.getOrNull() ?: (null to null)
    }

internal fun fontNoteRes(n: FontNote?): Int = when (n) {
    FontNote.Imported -> R.string.ui_font_imported
    FontNote.Error -> R.string.ui_err_font
    null -> R.string.ui_font_hint
}

@Composable
internal fun FontPicker(style: EditorStyle, editor: TextEditorState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by editor.uiState.collectAsState()
    val imported = ui.importedFonts
    val note = ui.fontNote
    var pendingFontDelete by remember { mutableStateOf<String?>(null) }
    pendingFontDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { pendingFontDelete = null },
            title = { Text(name.substringBeforeLast('.')) },
            confirmButton = {
                TextButton({
                    editor.deleteImportedFont(name)
                    if (style.font == "file:$name") style.font = "default"
                    pendingFontDelete = null
                }) { Text(stringResource(R.string.ui_delete)) }
            },
            dismissButton = { TextButton({ pendingFontDelete = null }) { Text(stringResource(R.string.ui_cancel)) } }
        )
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val (display, opener) = fontDisplayAndOpener(ctx, uri)
            val canLoad: (File) -> Boolean = { f -> runCatching { Typeface.Builder(f).build() }.getOrNull() != null }
            val name = editor.importFont(display, opener, canLoad)
            if (name == null) editor.onFontImportFailed()
            else {
                editor.onFontImported()
                style.font = "file:$name"
            }
        }
    }
    Text(stringResource(R.string.ui_font_family), style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            "default" to R.string.ui_font_default, "sans" to R.string.ui_font_sans,
            "serif" to R.string.ui_font_serif, "mono" to R.string.ui_font_mono
        ).forEach { (key, label) ->
            FilterChip(selected = style.font == key, onClick = { style.font = key }, label = { Text(stringResource(label)) })
        }
        imported.forEach { name ->
            val key = "file:$name"
            FilterChip(
                selected = style.font == key, onClick = { style.font = key },
                label = { Text(name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp)) },
                trailingIcon = {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { pendingFontDelete = name },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.ui_delete), modifier = Modifier.size(18.dp))
                    }
                }
            )
        }
    }
    TextButton({ editor.onFontPickRequested(); picker.launch(arrayOf("*/*")) }) {
        Icon(Icons.Outlined.FileOpen, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.ui_import_font))
    }
    Text(
        stringResource(fontNoteRes(note)), style = MaterialTheme.typography.bodyMedium,
        color = if (note == FontNote.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun Swatches(colors: List<Color?>, selected: Int, themeColor: Color, onPick: (Int) -> Unit) {
    Column {
        colors.withIndex().chunked(SWATCHES_PER_LINE).forEach { line ->
            Row {
                line.forEach { (i, c) ->
                    val fill = c ?: themeColor
                    Box(Modifier.size(48.dp).clickable { onPick(i) }, contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(fill)
                                .border(if (i == selected) 2.dp else 1.dp, if (i == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (i == selected) {
                                val luminance = fill.red * 0.299f + fill.green * 0.587f + fill.blue * 0.114f
                                Icon(Icons.Filled.Check, null, tint = if (luminance > 0.55f) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val SWATCHES_PER_LINE = 4

