package org.openfilemanager.app.ui.shell

import android.content.Context

internal fun findOfmActivity(ctx: Context): OfmActivity? {
    var c: Context? = ctx
    while (c is android.content.ContextWrapper) { if (c is OfmActivity) return c; c = c.baseContext }
    return null
}
