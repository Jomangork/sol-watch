package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.watch.WhatsNew

/** The bundled release notes (`assets/whats_new/<version>.md`) and the memory of which version was last opened. */
object WhatsNewNotes {
    private const val FOLDER = "whats_new"
    private const val SEEN = "whats_new_seen"

    private fun available(context: Context): List<String> =
        context.assets.list(FOLDER).orEmpty().filter { it.endsWith(".md") }.map { it.removeSuffix(".md") }

    fun notes(context: Context, version: String): String =
        runCatching { context.assets.open("$FOLDER/$version.md").bufferedReader().readText().trim() }.getOrDefault("")

    /** The notes of the running version, for the "What's new" button. */
    fun current(context: Context): List<Pair<String, String>> {
        val v = UpdateRefresh.currentVersion(context)
        return listOf(v to notes(context, v)).filter { it.second.isNotBlank() }
    }

    /** (version, notes) to show now, newest first; remembers this version as seen so it shows once. Empty on a fresh install. */
    fun pending(context: Context): List<Pair<String, String>> {
        val store = Graph.store(context)
        val seen = runCatching { store.loadState(SEEN) }.getOrNull()?.takeIf { it.isNotBlank() }
        val existing = runCatching { store.loadState("settings") }.getOrNull() != null
        val current = UpdateRefresh.currentVersion(context)
        if (current.isEmpty()) return emptyList()
        val decision = WhatsNew.decide(seen, existing, current, available(context))
        runCatching { store.saveState(SEEN, decision.newSeen) }
        return decision.show.map { it to notes(context, it) }.filter { it.second.isNotBlank() }
    }
}
