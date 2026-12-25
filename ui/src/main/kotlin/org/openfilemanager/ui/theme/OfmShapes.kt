package org.openfilemanager.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/** Corner scale: 4 for tiny marks, 8 controls, 12 cards, 16 dialogs and sheets. */
@Immutable
data class OfmShapeScale(
    val xs: RoundedCornerShape = RoundedCornerShape(4.dp),
    val sm: RoundedCornerShape = RoundedCornerShape(8.dp),
    val md: RoundedCornerShape = RoundedCornerShape(8.dp),
    val lg: RoundedCornerShape = RoundedCornerShape(12.dp),
    val xl: RoundedCornerShape = RoundedCornerShape(16.dp),
    val sheet: RoundedCornerShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
)

val LocalOfmShapes = staticCompositionLocalOf { OfmShapeScale() }
