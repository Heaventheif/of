package org.openfilemanager.ui.common

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModelStoreOwner
import org.openfilemanager.ui.components.OfmSnacker

val LocalSnack = staticCompositionLocalOf<OfmSnacker> { error("OfmSnacker not provided") }

val LocalOpenDrawer = compositionLocalOf<() -> Unit> { {} }

val LocalActivityOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no owner") }
