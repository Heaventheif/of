package org.openfilemanager.app.ui.feature.texteditor

import androidx.compose.ui.semantics.selected
import org.openfilemanager.ui.components.DialogMessage
import org.openfilemanager.ui.components.OfmDivider
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfilemanager.app.R
import org.openfilemanager.app.editor.FontNote
import org.openfilemanager.app.editor.ReadFailure
import org.openfilemanager.app.editor.TextEditorState
import org.openfilemanager.core.AppDispatchers
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmBottomSheet
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.SwitchRow
import org.openfilemanager.ui.theme.Dim
import org.openfilemanager.ui.theme.OfmContentColors
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File
import java.io.InputStream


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

internal val BG_PRESETS = OfmContentColors.EditorBackgrounds
internal val TEXT_PRESETS = OfmContentColors.EditorForegrounds

internal fun readableCombo(bg: Color?, fg: Color?, themeBg: Color, themeFg: Color): Boolean {
    fun luminance(c: Color): Float = c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StyleSheet(style: EditorStyle, editor: TextEditorState, onDismiss: () -> Unit) {
    // Set when the user picked a pair that would be unreadable.
    var contrastRejected by remember { mutableStateOf(false) }
    OfmBottomSheet(onDismissRequest = { style.save(); onDismiss() }) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(
                horizontal = Dim.Gutter + Spacing.sm
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            OfmText(stringResource(R.string.ui_editor_style), style = OfmTheme.typography.itemTitle)
            SwitchRow(stringResource(R.string.ui_line_numbers), style.lineNumbers) { style.lineNumbers = it }
            FontPicker(style, editor)

            Row(verticalAlignment = Alignment.CenterVertically) {
                val minSize = EditorStyle.MIN_TEXT_EDITOR_FONT
                val maxSize = EditorStyle.MAX_TEXT_EDITOR_FONT
                OfmText(stringResource(R.string.ui_font_size), Modifier.weight(1f), style = OfmTheme.typography.body)
                OfmIconButton({ style.size = (style.size - 1).coerceAtLeast(minSize) }, enabled = style.size > minSize) {
                    OfmIcon(Icons.Outlined.Remove, stringResource(R.string.ui_font_size) + " −")
                }
                OfmText(
                    "${style.size}", Modifier.width(32.dp), textAlign = TextAlign.Center,
                    style = OfmTheme.typography.mono
                )
                OfmIconButton({ style.size = (style.size + 1).coerceAtMost(maxSize) }, enabled = style.size < maxSize) {
                    OfmIcon(Icons.Outlined.Add, stringResource(R.string.ui_font_size) + " +")
                }
            }

            OfmText(stringResource(R.string.ui_font_weight), style = OfmTheme.typography.body)
            val labels = listOf(R.string.ui_weight_light, R.string.ui_weight_normal, R.string.ui_weight_medium, R.string.ui_weight_bold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                labels.forEachIndexed { i, label ->
                    OfmChip(
                        selected = style.weight == i,
                        role = Role.RadioButton,
                        onClick = { style.weight = i },
                        label = { OfmText(stringResource(label)) }
                    )
                }
            }

            EditorColorSection(style, contrastRejected) { contrastRejected = it }

            OfmDivider(color = OfmTheme.colors.borderDecorative)
            OfmTextButton({ style.reset() }) { OfmText(stringResource(R.string.ui_reset_style)) }
            Spacer(Modifier.size(Spacing.md))
        }
    }
}

@Composable
private fun EditorColorSection(
    style: EditorStyle,
    contrastRejected: Boolean,
    onReject: (Boolean) -> Unit
) {
    OfmText(stringResource(R.string.ui_bg_color), style = OfmTheme.typography.body)
    val bgTheme = OfmTheme.colors.canvas
    val fgTheme = OfmTheme.colors.textPrimary
    val currentFg = TEXT_PRESETS.getOrNull(style.fg) ?: fgTheme
    Swatches(BG_PRESETS, style.bg, bgTheme) { pick ->
        val pickedBg = BG_PRESETS.getOrNull(pick) ?: bgTheme
        if (readableCombo(pickedBg, currentFg, bgTheme, fgTheme)) {
            style.bg = pick
            onReject(false)
        } else {
            onReject(true)
        }
    }

    OfmText(stringResource(R.string.ui_text_color), style = OfmTheme.typography.body)
    val currentBg = BG_PRESETS.getOrNull(style.bg) ?: bgTheme
    Swatches(TEXT_PRESETS, style.fg, fgTheme) { pick ->
        val pickedFg = TEXT_PRESETS.getOrNull(pick) ?: fgTheme
        if (readableCombo(currentBg, pickedFg, bgTheme, fgTheme)) {
            style.fg = pick
            onReject(false)
        } else {
            onReject(true)
        }
    }
    if (contrastRejected) {
        OfmText(
            stringResource(R.string.ui_color_contrast),
            style = OfmTheme.typography.supporting,
            color = OfmTheme.colors.danger
        )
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
        OfmDialog(
            title = name.substringBeforeLast('.'),
            onDismiss = { pendingFontDelete = null },
            text = { DialogMessage(stringResource(R.string.ui_font_delete_body)) },
            confirm = DialogAction(stringResource(R.string.ui_delete), {
                editor.deleteImportedFont(name)
                if (style.font == "file:$name") style.font = "default"
                pendingFontDelete = null
            }, destructive = true),
            dismiss = DialogAction(stringResource(R.string.ui_cancel), { pendingFontDelete = null })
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
    OfmText(stringResource(R.string.ui_font_family), style = OfmTheme.typography.body)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        listOf(
            "default" to R.string.ui_font_default, "sans" to R.string.ui_font_sans,
            "serif" to R.string.ui_font_serif, "mono" to R.string.ui_font_mono
        ).forEach { (key, label) ->
            OfmChip(
                selected = style.font == key, role = Role.RadioButton, onClick = { style.font = key },
                label = { OfmText(stringResource(label)) }
            )
        }
        imported.forEach { name ->
            ImportedFontPill(
                label = name.substringBeforeLast('.'),
                selected = style.font == "file:$name",
                onSelect = { style.font = "file:$name" },
                onDelete = { pendingFontDelete = name }
            )
        }
    }
    OfmTextButton({ editor.onFontPickRequested(); picker.launch(arrayOf("*/*")) }) {
        OfmIcon(Icons.Outlined.FileOpen, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.sm))
        OfmText(stringResource(R.string.ui_import_font))
    }
    OfmText(
        stringResource(fontNoteRes(note)), style = OfmTheme.typography.body,
        color = if (note == FontNote.Error) OfmTheme.colors.danger else OfmTheme.colors.textSecondary
    )
}
