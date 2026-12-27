package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * A saved emblem. One made here has its choices ([design]) and its drawing ([grid]), so a later change to the art never alters it.
 * One drawn by hand has its [code] instead of a grid, and the choices it started from. One loaded from a game code has only the
 * [code]: it can hold any colours, and it does not say which parts it was made from.
 * [folder] is an id from [EmblemFolders], null for none. [palette] is the look of a company logo; the code never changes with it.
 * [custom] are this logo's own 15 colours for the Custom look; null until it had that look once.
 */
data class SavedEmblem(val id: String, val name: String, val design: EmblemDesign?, val grid: List<String>, val savedMs: Long, val code: String? = null, val folder: String? = null, val palette: String? = null, val custom: List<Int>? = null)

/** The player's saved emblems, newest first, kept as one text. */
object EmblemBook {
    const val MAX_NAME = 40

    /** [damaged] is true when some of the text could not be read; the caller then keeps the original text aside. */
    class Read(val items: List<SavedEmblem>, val damaged: Boolean)

    fun write(items: List<SavedEmblem>): String = JSONArray(
        items.map { e ->
            val o = JSONObject().put("id", e.id).put("name", e.name).put("savedMs", e.savedMs)
            e.design?.let { o.put("design", it.toJson()) }
            e.folder?.let { o.put("folder", it) }
            e.palette?.let { o.put("palette", it) }
            e.custom?.let { o.put("custom", CustomColours.write(it)) }
            if (e.code != null) o.put("code", e.code) else o.put("grid", JSONArray(e.grid))
        },
    ).toString()

    fun read(text: String?): Read {
        if (text.isNullOrBlank()) return Read(emptyList(), false)
        val a = runCatching { JSONArray(text) }.getOrNull() ?: return Read(emptyList(), true)
        val items = List(a.length()) { a.optJSONObject(it)?.let(::one) }
        return Read(items.filterNotNull().distinctBy { it.id }, null in items)
    }

    private fun one(o: JSONObject): SavedEmblem? = picture(o)?.copy(
        folder = o.optString("folder").takeIf { it in EmblemFolders.STOCK }, palette = o.optString("palette").takeIf { it.isNotEmpty() },
        custom = CustomColours.all(o.optString("custom")),
    )

    private fun picture(o: JSONObject): SavedEmblem? {
        val id = o.optString("id").ifEmpty { return null }
        if (o.has("code")) return Logo.checked(o.optString("code")).first?.let { SavedEmblem(id, name(o.optString("name")), o.optJSONObject("design")?.let(EmblemDesign::fromJson), emptyList(), o.optLong("savedMs"), it) }
        val g = o.optJSONArray("grid") ?: return null
        val grid = List(g.length()) { g.optString(it) }
        if (grid.size != EmblemArt.SIZE || grid.any { it.length != EmblemArt.SIZE }) return null
        return SavedEmblem(id, name(o.optString("name")), EmblemDesign.fromJson(o.optJSONObject("design") ?: JSONObject()), grid, o.optLong("savedMs"))
    }

    fun name(typed: String): String = typed.trim().take(MAX_NAME).ifEmpty { "My emblem" }

    /** Adds [e] on top, or replaces the one with the same id where it stands. */
    fun put(items: List<SavedEmblem>, e: SavedEmblem): List<SavedEmblem> =
        if (items.any { it.id == e.id }) items.map { if (it.id == e.id) e else it } else listOf(e) + items

    /**
     * [mine] with the emblems of a backup added under it, and how many were new. Nothing of [mine] changes or goes away: an emblem
     * that looks the same and has the same id or name is skipped, and one that only shares its id comes in as a new one.
     */
    fun add(mine: List<SavedEmblem>, backup: List<SavedEmblem>, sameLook: (SavedEmblem, SavedEmblem) -> Boolean): Pair<List<SavedEmblem>, Int> {
        val all = backup.fold(mine) { l, e ->
            when {
                l.any { (it.id == e.id || it.name == e.name) && sameLook(it, e) } -> l
                l.any { it.id == e.id } -> l + e.copy(id = newId(l, e.savedMs))
                else -> l + e
            }
        }
        return all to all.size - mine.size
    }

    fun newId(items: List<SavedEmblem>, nowMs: Long): String =
        generateSequence(nowMs) { it + 1 }.map { "e" + it.toString(36) }.first { id -> items.none { it.id == id } }
}
