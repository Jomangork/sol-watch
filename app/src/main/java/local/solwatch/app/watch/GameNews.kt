package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * Changes in the game itself, from reads that are tiny or already made:
 *  - a new game version: every `/reference` reply carries a `rulesVersion` that changes when the game's rules are updated
 *    (the index is about 1.5 KB and the game answers 304 when it has not changed);
 *  - new places: places that appear in the places list (`/reference/places`, read once a day or after a version change).
 * Both are silent at the first look and survive a restart.
 */

object RulesParse {
    /** The `rulesVersion` of a `/reference` reply, or null. */
    @Throws(JSONException::class)
    fun version(body: String): String? = JSONObject(body).optString("rulesVersion").ifEmpty { null }
}

class GameVersionWatcher {
    private var version: String? = null

    /** Returns an alert when the version changed since the last one seen; also true in [changed] so the caller can refresh its reference data. */
    fun update(newVersion: String?, nowMs: Long): List<Alert> {
        if (newVersion == null) return emptyList()
        val old = version
        version = newVersion
        if (old == null || old == newVersion) return emptyList()
        return listOf(
            Alert(
                "game_update", Priority.NORMAL, "A new game version is live",
                "The game's rules were updated (version $newVersion). Places and goods are read again now; check the game's news for what changed.",
                0.0, nowMs, "game_update:$newVersion", "/reference", "Server",
            ),
        )
    }

    fun changedFrom(newVersion: String?): Boolean = newVersion != null && version != null && version != newVersion

    fun snapshotJson(): String = JSONObject().put("version", version ?: JSONObject.NULL).toString()

    companion object {
        fun restore(json: String): GameVersionWatcher = GameVersionWatcher().also { w ->
            runCatching { JSONObject(json).let { o -> w.version = if (o.isNull("version")) null else o.getString("version") } }
        }
    }
}

class NewPlacesWatcher {
    private val seen = LinkedHashSet<String>()
    private var seeded = false

    fun update(names: Map<String, String>, nowMs: Long): List<Alert> {
        if (names.isEmpty()) return emptyList() // an empty list is a bad read, not "all places gone"
        val fresh = names.keys.filter { it !in seen }
        seen += names.keys
        val first = !seeded
        seeded = true
        if (first || fresh.isEmpty()) return emptyList()
        val shown = fresh.take(5).joinToString(", ") { names[it]?.takeIf { n -> n.isNotBlank() } ?: GameText.tidy(it) }
        val more = if (fresh.size > 5) " and ${fresh.size - 5} more" else ""
        return listOf(
            Alert(
                "new_places", Priority.NORMAL, if (fresh.size == 1) "A new place in the game" else "${fresh.size} new places in the game",
                "$shown$more.", 0.0, nowMs, "new_places:" + fresh.sorted().joinToString(","), "/reference/places", "Server",
            ),
        )
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("seen", JSONArray(seen.toList())).toString()

    companion object {
        fun restore(json: String): NewPlacesWatcher = NewPlacesWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("seen")?.let { a -> for (i in 0 until a.length()) w.seen += a.getString(i) }
            }
        }
    }
}
