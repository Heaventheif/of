package org.openfilemanager.app.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals

/** Content-URI locations must survive route encoding and restoration checks. */
class RouteCodecTest {

    @Test
    fun `viewer content uri locations round trip`() {
        val route = Route.Viewer(listOf("content://provider/doc/1", "/data/local/x.jpg"), 1, Route.Home)
        assertEquals(route, RouteCodec.decode(RouteCodec.encode(route)))
    }

    @Test
    fun `editor content uri round trips with read only flag`() {
        val route = Route.Editor("content://provider/doc/2", readOnly = true, returnTo = Route.Files)
        assertEquals(route, RouteCodec.decode(RouteCodec.encode(route)))
    }

    @Test
    fun `unavailable uri routes are dropped on restore`() {
        val viewer = Route.Viewer(listOf("content://gone/1"), 0, Route.Home)
        assertEquals(Route.Home, viewer.restorable(exists = { false }))
        val editor = Route.Editor("content://gone/2", readOnly = false, returnTo = Route.Home)
        assertEquals(Route.Home, editor.restorable(exists = { false }))
    }
}
