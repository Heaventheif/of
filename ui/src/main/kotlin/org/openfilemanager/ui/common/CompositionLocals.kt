package org.openfilemanager.ui.common

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModelStoreOwner
import org.openfilemanager.ui.components.OfmSnacker

val LocalSnack = staticCompositionLocalOf<org.openfilemanager.ui.components.OfmSnacker> { error("OfmSnacker not provided") }

val LocalOpenDrawer = compositionLocalOf<() -> Unit> { {} }

val LocalActivityOwner = androidx.compose.runtime.staticCompositionLocalOf<ViewModelStoreOwner> { error("no owner") }
