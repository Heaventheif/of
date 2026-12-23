package org.openfilemanager.app.ui.shell

import org.openfilemanager.app.media.LibraryTab

internal object RouteCodec {
    const val MAX_VIEWER_CHARS = 32_000

    fun encode(route: Route): String = buildString { write(route) }

    fun decode(text: String): Route? = runCatching {
        val reader = FieldReader(text)
        reader.route().also { require(reader.atEnd()) }
    }.getOrNull()

    private fun StringBuilder.field(s: String) { append(s.length).append(':').append(s) }

    private fun StringBuilder.write(r: Route) {
        when (r) {
            Route.Home -> field("home")
            Route.Files -> field("files")
            Route.Settings -> field("settings")
            Route.Recent -> field("recent")
            Route.RecoveryCenter -> field("recovery")
            Route.OperationHistory -> field("history")
            is Route.Media -> { field("media"); field(r.tab.name) }
            is Route.Viewer -> {
                field("viewer")
                val huge = r.paths.sumOf { it.length } > MAX_VIEWER_CHARS
                val paths = if (huge) listOfNotNull(r.paths.getOrNull(r.index)) else r.paths
                val index = if (huge) 0 else r.index
                field(index.toString()); field(paths.size.toString()); paths.forEach { field(it) }
                field(encode(r.returnTo))
            }
            is Route.Editor -> {
                field("editor"); field(r.path); field(r.readOnly.toString())
                field(if (r.zipEntry == null) "0" else "1"); field(r.zipEntry.orEmpty())
                field(encode(r.returnTo))
            }
            is Route.ImageEditor -> { field("imageeditor"); field(r.path); field(r.resume.toString()); field(r.session.toString()); field(encode(r.returnTo)) }
            is Route.Reader -> { field("reader"); field(r.path); field(encode(r.returnTo)) }
            is Route.Player -> { field("player"); field(encode(r.returnTo)) }
        }
    }

    private class FieldReader(private val s: String) {
        private var pos = 0

        fun atEnd() = pos == s.length

        fun field(): String {
            val colon = s.indexOf(':', pos)
            require(colon > pos) { "bad field" }
            val len = s.substring(pos, colon).toInt()
            require(len >= 0) { "bad length" }
            val start = colon + 1
            val end = start + len
            require(end <= s.length) { "truncated" }
            pos = end
            return s.substring(start, end)
        }

        private fun nested(): Route {
            val inner = FieldReader(field())
            return inner.route().also { require(inner.atEnd()) }
        }

        fun route(): Route = when (field()) {
            "home" -> Route.Home
            "files" -> Route.Files
            "settings" -> Route.Settings
            "recent" -> Route.Recent
            "recovery" -> Route.RecoveryCenter
            "history" -> Route.OperationHistory
            "media" -> Route.Media(LibraryTab.valueOf(field()))
            "viewer" -> {
                val index = field().toInt()
                val n = field().toInt()
                require(n in 0..100_000)
                val paths = List(n) { field() }
                Route.Viewer(paths, index, nested())
            }
            "editor" -> {
                val path = field()
                val readOnly = field().toBooleanStrict()
                val hasZip = field() == "1"
                val zip = field()
                Route.Editor(path, readOnly, nested(), if (hasZip) zip else null)
            }
            "imageeditor" -> {
                val path = field()
                val resume = field().toBooleanStrict()
                val session = field().toLong()
                Route.ImageEditor(path, nested(), resume, session)
            }
            "reader" -> Route.Reader(field(), nested())
            "player" -> Route.Player(nested())
            else -> error("unknown route tag")
        }
    }
}

internal fun Route.restorable(
    exists: (String) -> Boolean,
    hasDraft: (String) -> Boolean = { false }
): Route = when (this) {
    Route.Home, Route.Files, Route.Settings, Route.Recent,
    Route.RecoveryCenter, Route.OperationHistory, is Route.Media -> this
    is Route.Viewer -> {
        val back = returnTo.restorable(exists, hasDraft)
        val kept = paths.filter(exists)
        if (kept.isEmpty()) back
        else {
            val current = paths.getOrNull(index)
            Route.Viewer(kept, kept.indexOf(current).takeIf { it >= 0 } ?: index.coerceIn(0, kept.lastIndex), back)
        }
    }
    is Route.Editor -> if (exists(path)) copy(returnTo = returnTo.restorable(exists, hasDraft)) else returnTo.restorable(exists, hasDraft)
    is Route.Reader -> if (exists(path)) copy(returnTo = returnTo.restorable(exists, hasDraft)) else returnTo.restorable(exists, hasDraft)
    is Route.ImageEditor ->
        if (exists(path) && hasDraft(path)) copy(returnTo = returnTo.restorable(exists, hasDraft), resume = true)
        else returnTo.restorable(exists, hasDraft)
    is Route.Player -> returnTo.restorable(exists, hasDraft)
}
