package org.openfilemanager.imageedit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.StrikethroughS
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.EditorFontFamily
import org.openfilemanager.imageedit.model.TextAlignment
import org.openfilemanager.imageedit.engine.EditorFonts

private enum class TextTab(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: Int) {
    TEXT(Icons.Outlined.TextFields, R.string.ie_tab_text),
    FONT(Icons.Outlined.FontDownload, R.string.ie_tab_font),
    STYLE(Icons.Outlined.FormatSize, R.string.ie_tab_style),
    COLOR(Icons.Outlined.Palette, R.string.ie_tab_color),
    EFFECTS(Icons.Outlined.AutoAwesome, R.string.ie_tab_effects),
    LAYER(Icons.Outlined.Layers, R.string.ie_tab_layer)
}

@Composable
internal fun TextToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected as? EditLayer.Text
    if (sel == null) {
        PanelColumn {
            PanelLabel(stringResource(R.string.ie_text_intro))
            FilledTonalButton(onClick = { vm.addTextLayer() }) {
                Icon(Icons.Outlined.TextFields, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.ie_add_text))
            }
        }
        return
    }
    var tab by remember { mutableStateOf(TextTab.TEXT) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextTab.entries.forEach { t ->
                FilterChip(
                    selected = tab == t,
                    onClick = { tab = t },
                    label = { Text(stringResource(t.label), maxLines = 1) },
                    leadingIcon = { Icon(t.icon, null, Modifier.size(18.dp)) }
                )
            }
        }
        PanelColumn {
            when (tab) {
                TextTab.TEXT -> TextContentSection(vm, sel)
                TextTab.FONT -> TextFontSection(vm, sel)
                TextTab.STYLE -> TextStyleSection(vm, sel, state)
                TextTab.COLOR -> {
                    PanelLabel(stringResource(R.string.ie_color))
                    EditorColorRow(sel.color) { c -> vm.updateSelectedText { it.copy(color = c) } }
                }
                TextTab.EFFECTS -> TextEffectsSection(vm, sel, state)
                TextTab.LAYER -> LayerCommonRow(vm, state)
            }
        }
    }
}

@Composable
private fun TextContentSection(vm: ImageEditorViewModel, sel: EditLayer.Text) {
    OutlinedTextField(
        value = sel.text,
        onValueChange = { v -> vm.updateSelectedText { it.copy(text = v) } },
        label = { Text(stringResource(R.string.ie_text_hint)) },
        modifier = Modifier.fillMaxWidth(),
        minLines = 1, maxLines = 4
    )
}

private fun englishFontName(f: EditorFontFamily): String = when (f) {
    EditorFontFamily.SANS -> "Sans"
    EditorFontFamily.SERIF -> "Serif"
    EditorFontFamily.MONOSPACE -> "Mono"
    EditorFontFamily.CURSIVE -> "Cursive"
    EditorFontFamily.EN_THIN -> "Thin"
    EditorFontFamily.EN_LIGHT -> "Light"
    EditorFontFamily.EN_MEDIUM -> "Medium"
    EditorFontFamily.EN_BLACK -> "Black"
    EditorFontFamily.EN_CONDENSED -> "Condensed"
    EditorFontFamily.EN_CASUAL -> "Casual"
    EditorFontFamily.EN_SMALLCAPS -> "Small caps"
    EditorFontFamily.EN_SERIF_MONO -> "Serif mono"
    else -> "Default"
}

@Composable
private fun arabicFontName(f: EditorFontFamily): String = stringResource(
    when (f) {
        EditorFontFamily.AR_AMIRI -> R.string.ie_font_ar_amiri
        EditorFontFamily.AR_SCHEHERAZADE -> R.string.ie_font_ar_scheherazade
        EditorFontFamily.AR_TAJAWAL -> R.string.ie_font_ar_tajawal
        EditorFontFamily.AR_ALMARAI -> R.string.ie_font_ar_almarai
        EditorFontFamily.AR_LATEEF -> R.string.ie_font_ar_lateef
        EditorFontFamily.AR_NASKH -> R.string.ie_font_ar_naskh
        EditorFontFamily.AR_SANS -> R.string.ie_font_ar_sans
        EditorFontFamily.AR_MEDIUM -> R.string.ie_font_ar_medium
        EditorFontFamily.AR_LIGHT -> R.string.ie_font_ar_light
        EditorFontFamily.AR_CONDENSED -> R.string.ie_font_ar_condensed
        EditorFontFamily.AR_BLACK -> R.string.ie_font_ar_black
        else -> R.string.ie_font_default
    }
)

@Composable
private fun FontChip(selected: Boolean, label: String, family: EditorFontFamily, fonts: org.openfilemanager.imageedit.engine.EditorFonts, onClick: () -> Unit) {
    val fontFamily = remember(family) {
        FontFamily(fonts.resolve(family))
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontFamily = fontFamily, maxLines = 1, softWrap = false) }
    )
}

@Composable
private fun TextFontSection(vm: ImageEditorViewModel, sel: EditLayer.Text) {
    PanelLabel(stringResource(R.string.ie_font_group_arabic))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorFontFamily.ARABIC_LIST.forEach { f ->
            FontChip(sel.fontFamily == f, arabicFontName(f), f, vm.fonts) {
                vm.updateSelectedText { it.copy(fontFamily = f) }
            }
        }
    }
    PanelLabel(stringResource(R.string.ie_font_group_english))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorFontFamily.ENGLISH_LIST.forEach { f ->
            FontChip(sel.fontFamily == f, englishFontName(f), f, vm.fonts) {
                vm.updateSelectedText { it.copy(fontFamily = f) }
            }
        }
    }
}

@Composable
private fun TextSlider(
    vm: ImageEditorViewModel,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    apply: (EditLayer.Text, Float) -> EditLayer.Text
) {
    LabeledSlider(label, value, range) { v, done ->
        vm.beginSliderCommit()
        vm.updateSelectedText(record = false) { apply(it, v) }
        if (done) vm.endSliderCommit()
    }
}

@Composable
private fun TextStyleSection(vm: ImageEditorViewModel, sel: EditLayer.Text, state: EditorUiState) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = sel.bold, onClick = { vm.updateSelectedText { it.copy(bold = !it.bold) } },
            label = { Icon(Icons.Outlined.FormatBold, stringResource(R.string.ie_bold)) })
        FilterChip(selected = sel.italic, onClick = { vm.updateSelectedText { it.copy(italic = !it.italic) } },
            label = { Icon(Icons.Outlined.FormatItalic, stringResource(R.string.ie_italic)) })
        FilterChip(selected = sel.underline, onClick = { vm.updateSelectedText { it.copy(underline = !it.underline) } },
            label = { Icon(Icons.Outlined.FormatUnderlined, stringResource(R.string.ie_underline)) })
        FilterChip(selected = sel.strike, onClick = { vm.updateSelectedText { it.copy(strike = !it.strike) } },
            label = { Icon(Icons.Outlined.StrikethroughS, stringResource(R.string.ie_strike)) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = sel.alignment == TextAlignment.START,
            onClick = { vm.updateSelectedText { it.copy(alignment = TextAlignment.START) } },
            label = { Icon(Icons.AutoMirrored.Outlined.FormatAlignLeft, stringResource(R.string.ie_align_start)) })
        FilterChip(selected = sel.alignment == TextAlignment.CENTER,
            onClick = { vm.updateSelectedText { it.copy(alignment = TextAlignment.CENTER) } },
            label = { Icon(Icons.Outlined.FormatAlignCenter, stringResource(R.string.ie_align_center)) })
        FilterChip(selected = sel.alignment == TextAlignment.END,
            onClick = { vm.updateSelectedText { it.copy(alignment = TextAlignment.END) } },
            label = { Icon(Icons.AutoMirrored.Outlined.FormatAlignRight, stringResource(R.string.ie_align_end)) })
    }
    TextSlider(vm, stringResource(R.string.ie_font_size), sel.fontSizePx * state.previewScale, 10f..140f) { t, v ->
        t.copy(fontSizePx = v / state.previewScale)
    }
    TextSlider(vm, stringResource(R.string.ie_text_width), sel.boxWidthFrac * 100f, 20f..100f) { t, v ->
        t.copy(boxWidthFrac = v / 100f)
    }
    TextSlider(vm, stringResource(R.string.ie_line_spacing), sel.lineSpacing * 100f, 70f..250f) { t, v ->
        t.copy(lineSpacing = v / 100f)
    }
    TextSlider(vm, stringResource(R.string.ie_letter_spacing), sel.letterSpacing * 100f, 0f..40f) { t, v ->
        t.copy(letterSpacing = v / 100f)
    }
}

@Composable
private fun TextEffectsSection(vm: ImageEditorViewModel, sel: EditLayer.Text, state: EditorUiState) {
    FilterChip(selected = sel.outline, onClick = { vm.updateSelectedText { it.copy(outline = !it.outline) } },
        label = { Text(stringResource(R.string.ie_outline)) })
    if (sel.outline) {
        PanelLabel(stringResource(R.string.ie_outline_color))
        EditorColorRow(sel.outlineColor ?: 0xFF000000) { c -> vm.updateSelectedText { it.copy(outlineColor = c) } }
        val widthScreen = (if (sel.outlineWidthPx > 0f) sel.outlineWidthPx else sel.fontSizePx * 0.08f) * state.previewScale
        TextSlider(vm, stringResource(R.string.ie_outline_width), widthScreen, 1f..24f) { t, v ->
            t.copy(outlineWidthPx = v / state.previewScale)
        }
    }
    FilterChip(selected = sel.shadow, onClick = { vm.updateSelectedText { it.copy(shadow = !it.shadow) } },
        label = { Text(stringResource(R.string.ie_shadow)) })
    if (sel.shadow) {
        PanelLabel(stringResource(R.string.ie_shadow_color))
        EditorColorRow(sel.shadowColor or 0xFF000000L) { c ->
            vm.updateSelectedText { it.copy(shadowColor = (c and 0x00FFFFFFL) or (it.shadowColor and 0xFF000000L)) }
        }
    }
    FilterChip(selected = sel.bgColor != null,
        onClick = { vm.updateSelectedText { it.copy(bgColor = if (it.bgColor == null) 0xCC000000 else null) } },
        label = { Text(stringResource(R.string.ie_background)) })
    val bg = sel.bgColor
    if (bg != null) {
        PanelLabel(stringResource(R.string.ie_bg_color))
        EditorColorRow(bg or 0xFF000000L) { c ->
            vm.updateSelectedText { it.copy(bgColor = (c and 0x00FFFFFFL) or ((it.bgColor ?: 0xCC000000) and 0xFF000000L)) }
        }
        val alphaPct = ((bg ushr 24) and 0xFFL).toFloat() / 255f * 100f
        TextSlider(vm, stringResource(R.string.ie_card_opacity), alphaPct, 5f..100f) { t, v ->
            val a = (v / 100f * 255f).toLong().coerceIn(0L, 255L)
            t.copy(bgColor = ((t.bgColor ?: 0xCC000000) and 0x00FFFFFFL) or (a shl 24))
        }
    }
}
