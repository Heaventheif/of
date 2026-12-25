@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.engine.ShapeRenderer
import org.openfilemanager.imageedit.model.EditLayer
import org.openfilemanager.imageedit.model.ShapeKind
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing

private val SHAPE_ORDER = listOf(
    ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW, ShapeKind.BLOCK_ARROW,
    ShapeKind.RECT, ShapeKind.SQUARE, ShapeKind.ROUNDED_RECT, ShapeKind.CIRCLE, ShapeKind.ELLIPSE,
    ShapeKind.TRIANGLE, ShapeKind.RIGHT_TRIANGLE, ShapeKind.DIAMOND, ShapeKind.PENTAGON,
    ShapeKind.HEXAGON, ShapeKind.STAR, ShapeKind.HEART, ShapeKind.PLUS, ShapeKind.CHEVRON,
    ShapeKind.BUBBLE
)

private fun shapeLabel(kind: ShapeKind): Int = when (kind) {
    ShapeKind.LINE -> R.string.ie_shape_line
    ShapeKind.ARROW -> R.string.ie_shape_arrow
    ShapeKind.DOUBLE_ARROW -> R.string.ie_shape_double_arrow
    ShapeKind.BLOCK_ARROW -> R.string.ie_shape_block_arrow
    ShapeKind.RECT -> R.string.ie_shape_rect
    ShapeKind.SQUARE -> R.string.ie_shape_square
    ShapeKind.ROUNDED_RECT -> R.string.ie_shape_rounded_rect
    ShapeKind.CIRCLE -> R.string.ie_shape_circle
    ShapeKind.ELLIPSE -> R.string.ie_shape_ellipse
    ShapeKind.TRIANGLE -> R.string.ie_shape_triangle
    ShapeKind.RIGHT_TRIANGLE -> R.string.ie_shape_right_triangle
    ShapeKind.DIAMOND -> R.string.ie_shape_diamond
    ShapeKind.PENTAGON -> R.string.ie_shape_pentagon
    ShapeKind.HEXAGON -> R.string.ie_shape_hexagon
    ShapeKind.STAR -> R.string.ie_shape_star
    ShapeKind.HEART -> R.string.ie_shape_heart
    ShapeKind.PLUS -> R.string.ie_shape_plus
    ShapeKind.CHEVRON -> R.string.ie_shape_chevron
    ShapeKind.BUBBLE -> R.string.ie_shape_bubble
}

@Composable
private fun ShapeIcon(kind: ShapeKind, tint: Color, modifier: Modifier = Modifier.size(28.dp)) {
    val argb = tint.toArgb()
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val pad = w * 0.14f
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = argb
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = w * 0.085f
            strokeJoin = android.graphics.Paint.Join.ROUND
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            fun head(x1: Float, y1: Float, x2: Float, y2: Float) {
                val ang = kotlin.math.atan2(y2 - y1, x2 - x1)
                val len = w * 0.26f
                val sp = Math.toRadians(28.0)
                val dxMinus = (len * kotlin.math.cos(ang - sp)).toFloat()
                val dyMinus = (len * kotlin.math.sin(ang - sp)).toFloat()
                val dxPlus = (len * kotlin.math.cos(ang + sp)).toFloat()
                val dyPlus = (len * kotlin.math.sin(ang + sp)).toFloat()
                nc.drawLine(x2, y2, x2 - dxMinus, y2 - dyMinus, paint)
                nc.drawLine(x2, y2, x2 - dxPlus, y2 - dyPlus, paint)
            }
            when (kind) {
                ShapeKind.LINE -> nc.drawLine(pad, h - pad, w - pad, pad, paint)
                ShapeKind.ARROW -> {
                    nc.drawLine(pad, h - pad, w - pad, pad, paint)
                    head(pad, h - pad, w - pad, pad)
                }
                ShapeKind.DOUBLE_ARROW -> {
                    nc.drawLine(pad, h - pad, w - pad, pad, paint)
                    head(pad, h - pad, w - pad, pad)
                    head(w - pad, pad, pad, h - pad)
                }
                ShapeKind.BUBBLE -> {
                    val r = RectF(pad, pad, w - pad, h * 0.70f)
                    nc.drawRoundRect(r, w * 0.2f, w * 0.2f, paint)
                    val tail = android.graphics.Path().apply {
                        moveTo(w * 0.32f, h * 0.70f); lineTo(w * 0.22f, h - pad); lineTo(w * 0.5f, h * 0.70f)
                    }
                    nc.drawPath(tail, paint)
                }
                ShapeKind.RECT, ShapeKind.ELLIPSE ->
                    ShapeRenderer.shapePath(kind, pad, h * 0.26f, w - pad, h * 0.74f)?.let { nc.drawPath(it, paint) }
                else ->
                    ShapeRenderer.shapePath(kind, pad, pad, w - pad, h - pad)?.let { nc.drawPath(it, paint) }
            }
        }
    }
}

@Composable
internal fun ShapesToolPanel(vm: ImageEditorViewModel, state: EditorUiState) {
    val sel = state.selected as? EditLayer.Shape
    // Keyed on the layer's text too, so undo and redo refresh the field.
    var bubbleText by remember(sel?.id, sel?.bubbleText) { mutableStateOf(sel?.bubbleText ?: "") }
    val activeKind = sel?.kind ?: state.shapeKind
    val activeStroke = sel?.strokeColor ?: state.shapeStrokeColor
    val activeFill = if (sel != null) sel.fillColor else state.shapeFillColor
    val activeWidth = (sel?.strokeWidthPx?.let { it * state.previewScale }) ?: state.shapeWidthScreenPx

    PanelColumn {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            SHAPE_ORDER.forEach { kind ->
                val chosen = activeKind == kind
                val tint = if (chosen) OfmTheme.colors.accent else OfmTheme.colors.textSecondary
                val desc = stringResource(shapeLabel(kind))
                Box(
                    Modifier
                        .size(48.dp)
                        .background(
                            if (chosen) OfmTheme.colors.accentContainer else Color.Transparent,
                            OfmTheme.shapes.lg
                        )
                        .border(
                            BorderStroke(
                                1.dp,
                                if (chosen) OfmTheme.colors.accent else OfmTheme.colors.borderDecorative
                            ),
                            OfmTheme.shapes.lg
                        )
                        .semantics {
                            contentDescription = desc
                            selected = chosen
                        }
                        .clickable(role = Role.Button) {
                            vm.setShapeSettings(kind = kind)
                            if (sel != null) vm.updateSelectedShape { it.copy(kind = kind) }
                        },
                    contentAlignment = Alignment.Center
                ) { ShapeIcon(kind, tint) }
            }
        }
        PanelLabel(stringResource(R.string.ie_color))
        EditorColorRow(activeStroke) { c ->
            vm.setShapeSettings(strokeColor = c)
            if (sel != null) vm.updateSelectedShape { it.copy(strokeColor = c) }
        }
        if (!activeKind.isLinear) {
            OfmChip(role = Role.Checkbox,
                selected = activeFill != null,
                onClick = {
                    if (activeFill == null) {
                        vm.setShapeSettings(fillColor = 0xFFFFFFFF)
                        if (sel != null) vm.updateSelectedShape { it.copy(fillColor = 0xFFFFFFFF) }
                    } else {
                        vm.setShapeSettings(clearFill = true)
                        if (sel != null) vm.updateSelectedShape { it.copy(fillColor = null) }
                    }
                },
                label = { OfmText(stringResource(R.string.ie_shape_fill)) }
            )
            if (activeFill != null) {
                EditorColorRow(activeFill) { c ->
                    vm.setShapeSettings(fillColor = c)
                    if (sel != null) vm.updateSelectedShape { it.copy(fillColor = c) }
                }
            }
        }
        val activeOutline = if (sel != null) sel.outlineColor else state.shapeOutlineColor
        OfmChip(role = Role.Checkbox,
            selected = activeOutline != null,
            onClick = { vm.setShapeOutline(if (activeOutline == null) 0xFFFFFFFF else null) },
            label = { OfmText(stringResource(R.string.ie_shape_outline)) }
        )
        if (activeOutline != null) EditorColorRow(activeOutline) { c -> vm.setShapeOutline(c) }
        LabeledSlider(stringResource(R.string.ie_shape_width), activeWidth, 2f..40f) { v, done ->
            vm.setShapeSettings(widthScreenPx = v)
            if (sel != null) {
                vm.beginSliderCommit()
                vm.updateSelectedShape(record = false) { it.copy(strokeWidthPx = v / state.previewScale) }
                if (done) vm.endSliderCommit()
            }
        }
        if (sel != null) {
            if (sel.kind == ShapeKind.BUBBLE) {
                OfmTextField(
                    value = bubbleText,
                    onValueChange = { v ->
                        bubbleText = v
                        vm.updateSelectedShape { it.copy(bubbleText = v) }
                    },
                    label = stringResource(R.string.ie_bubble_text),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 2
                )
            }
            LayerCommonRow(vm, state)
        } else {
            PanelLabel(stringResource(R.string.ie_shapes_hint))
        }
    }
}
