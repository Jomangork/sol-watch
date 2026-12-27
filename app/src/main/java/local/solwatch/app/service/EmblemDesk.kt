package local.solwatch.app.service

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import local.solwatch.app.watch.CustomColours
import local.solwatch.app.watch.EmblemArt
import local.solwatch.app.watch.EmblemBook
import local.solwatch.app.watch.EmblemDesign
import local.solwatch.app.watch.EmblemFolders
import local.solwatch.app.watch.PixelTools
import local.solwatch.app.watch.SavedEmblem
import org.json.JSONObject

/**
 * The emblem on the desk: its design, and the saved emblem it was opened from (null for a new one). [drawn] is the drawing once it was
 * changed by hand or loaded from a code; it is then the emblem. [loaded]: it came from a code, so [design] says nothing about it.
 * [palette] and [custom]: its look as a company logo, as in [SavedEmblem]. The drawing itself always holds the standard colours.
 */
data class Draft(
    val design: EmblemDesign = EmblemDesign(), val openId: String? = null, val drawn: List<Int>? = null, val loaded: Boolean = false,
    val palette: String? = null, val custom: List<Int>? = null,
)

/**
 * What the Emblem builder is working on, kept outside the screen so rotating or leaving the page loses nothing, Undo included.
 * The draft and the saved emblems are on the phone only (own file, "emblem"). No network, no game key.
 */
object EmblemDesk {
    private const val DRAFT = "draft"
    private const val BOOK = "book"
    private const val DAMAGED = "book_damaged"
    private const val FOLDERS = "folders"
    private const val CUSTOM = "custom"
    private const val UNDO_STEPS = 60

    private var art: EmblemArt? = null
    private var loaded = false
    private var past by mutableStateOf(emptyList<Draft>())
    var draft by mutableStateOf(Draft()); private set
    var saved by mutableStateOf(emptyList<SavedEmblem>()); private set
    /** The folder names by id, renamed ones included. */
    var folders by mutableStateOf(EmblemFolders.read(null)); private set
    val canUndo get() = past.isNotEmpty()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("emblem", Context.MODE_PRIVATE)

    /** The emblem parts, or null when this build does not carry them. */
    fun art(context: Context): EmblemArt? {
        val a = art ?: runCatching { EmblemArt(context.assets.open(EmblemArt.FILE).bufferedReader().use { it.readText() }) }.getOrNull()?.also { art = it } ?: return null
        if (!loaded) {
            loaded = true
            val p = prefs(context)
            val text = p.getString(BOOK, null)
            val book = EmblemBook.read(text)
            if (book.damaged) p.edit().putString(DAMAGED, text).apply() // never lost by the next save
            saved = book.items
            folders = EmblemFolders.read(p.getString(FOLDERS, null))
            // up to 0.5.1d19 all logos shared one set of custom colours; now each keeps its own
            val shared = CustomColours.all(p.getString(CUSTOM, null)) ?: gameCustom()
            val own = saved.map { if (it.custom == null && a.paletteOf(it) == CustomColours.NAME) it.copy(custom = shared) else it }
            if (own != saved) store(context, own)
            runCatching { JSONObject(p.getString(DRAFT, null).orEmpty()) }.getOrNull()?.let { o ->
                draft = Draft(
                    a.known(EmblemDesign.fromJson(o)), o.optString("openId").takeIf { id -> saved.any { it.id == id } },
                    PixelTools.fromText(o.optString("drawn")), o.optBoolean("loaded"),
                    o.optString("palette").takeIf { it.isNotEmpty() }, CustomColours.all(o.optString("custom")),
                )
            }
        }
        return a
    }

    /** Shows [next]. [undo] is false while one drag goes on, so a whole drag is one step back. */
    fun set(context: Context, next: Draft, undo: Boolean = true) {
        if (next == draft) return
        if (undo) past = (past + draft).takeLast(UNDO_STEPS)
        keep(context, next)
    }

    fun undo(context: Context) {
        val last = past.lastOrNull() ?: return
        past = past.dropLast(1)
        keep(context, last.copy(openId = last.openId?.takeIf { id -> saved.any { it.id == id } }))
    }

    private fun keep(context: Context, d: Draft) {
        draft = d
        val o = d.design.toJson().put("openId", d.openId.orEmpty()).put("loaded", d.loaded)
        d.drawn?.let { o.put("drawn", PixelTools.toText(it)) }
        d.palette?.let { o.put("palette", it) }
        d.custom?.let { o.put("custom", CustomColours.write(it)) }
        prefs(context).edit().putString(DRAFT, o.toString()).apply()
    }

    /** What the emblem on the desk looks like. */
    fun pixels(a: EmblemArt, d: Draft = draft): IntArray = d.drawn?.toIntArray() ?: a.pixels(a.grid(d.design))

    /** Whether it can have another look than Classic: not in a folder for emblems the game always shows in Classic. */
    val canBeLogo get() = saved.firstOrNull { it.id == draft.openId }?.folder.let { it == null || it == EmblemFolders.LOGO }
    fun palette(a: EmblemArt): String? = draft.palette?.takeIf { canBeLogo && it in a.looks }
    fun custom(a: EmblemArt): List<Int> = draft.custom ?: gameColours(a)

    /** Changes the look only. That is no step of Undo, and going back a step does not change the look either. */
    fun setLook(context: Context, palette: String?, custom: List<Int>? = draft.custom) {
        val was = draft
        val same = past.takeLastWhile { it.palette == was.palette && it.custom == was.custom }.size
        past = past.dropLast(same) + past.takeLast(same).map { it.copy(palette = palette, custom = custom) }
        keep(context, was.copy(palette = palette, custom = custom))
    }

    /** Its game code: as it was loaded or saved while the drawing is still the same. Null when the drawing is empty. */
    fun code(a: EmblemArt): String? {
        val px = pixels(a)
        if (px.all { it == 0 }) return null
        return saved.firstOrNull { it.id == draft.openId }?.takeIf { a.pixels(it).contentEquals(px) }?.let(a::code) ?: a.code(px)
    }

    fun open(context: Context, e: SavedEmblem) {
        val a = art(context) ?: return
        set(context, Draft(a.known(e.design ?: EmblemDesign()), e.id, if (e.code == null) null else a.pixels(e).toList(), e.design == null, a.paletteOf(e), e.custom))
    }

    /** Whether the emblem on the desk is exactly [e]. */
    fun isSavedAs(a: EmblemArt, e: SavedEmblem): Boolean = a.pixels(e).contentEquals(pixels(a)) && (e.design == null) == draft.loaded &&
        (draft.loaded || e.design == draft.design) && (e.code == null) == (draft.drawn == null) &&
        a.paletteOf(e) == palette(a) && (palette(a) != CustomColours.NAME || (e.custom ?: gameColours(a)) == custom(a))

    /** Saves the emblem on the desk under [name]: over the one it was opened from, or as a new one. False when the phone could not store it. */
    fun save(context: Context, name: String, asNew: Boolean): Boolean {
        val a = art(context) ?: return false
        val now = System.currentTimeMillis()
        val id = draft.openId?.takeIf { !asNew } ?: EmblemBook.newId(saved, now)
        val design = draft.design.takeIf { !draft.loaded }
        // it stays in its folder, and a copy goes there too; with another look than Classic it can only be a company logo
        val look = palette(a)
        val folder = if (look != null) EmblemFolders.LOGO else saved.firstOrNull { it.id == draft.openId }?.folder
        val custom = if (look == CustomColours.NAME) custom(a) else draft.custom
        val e = if (draft.drawn == null) SavedEmblem(id, EmblemBook.name(name), design, a.grid(draft.design), now)
        else SavedEmblem(id, EmblemBook.name(name), design, emptyList(), now, code(a) ?: return false)
        if (!store(context, EmblemBook.put(saved, e.copy(folder = folder, palette = look, custom = custom)))) return false
        keep(context, draft.copy(openId = id, palette = look, custom = custom))
        return true
    }

    fun rename(context: Context, e: SavedEmblem, name: String): Boolean = change(context, e.copy(name = EmblemBook.name(name)))

    /** Stores [e] in place of the one with its id. A new look also goes to the desk when it is open there. */
    fun change(context: Context, e: SavedEmblem): Boolean {
        val was = saved.firstOrNull { it.id == e.id }
        if (!store(context, EmblemBook.put(saved, e))) return false
        if (draft.openId == e.id && (was?.palette != e.palette || was?.custom != e.custom)) setLook(context, e.palette, e.custom)
        return true
    }

    /** Stores [e] as a new emblem. */
    fun addNew(context: Context, e: SavedEmblem): Boolean {
        val now = System.currentTimeMillis()
        return store(context, EmblemBook.put(saved, e.copy(id = EmblemBook.newId(saved, now), savedMs = now)))
    }

    fun nameFolder(context: Context, id: String, name: String) = setFolders(context, EmblemFolders.rename(folders, id, name))

    private fun setFolders(context: Context, names: Map<String, String>) {
        folders = names
        prefs(context).edit().putString(FOLDERS, EmblemFolders.write(names)).apply()
    }

    fun delete(context: Context, e: SavedEmblem): Boolean {
        if (!store(context, saved.filter { it.id != e.id })) return false
        if (draft.openId == e.id) keep(context, draft.copy(openId = null)) // the design stays on the desk as a new one
        return true
    }

    /** Saves an emblem from a game code ([code] already checked by `Logo.checked`). */
    fun load(context: Context, name: String, code: String, folder: String?): Boolean =
        addNew(context, SavedEmblem("", EmblemBook.name(name), null, emptyList(), 0, code, folder))

    /** The saved emblems for the backup file; null when there are none (or no builder in this version). */
    fun forBackup(context: Context): String? = if (art(context) == null || saved.isEmpty()) null else EmblemBook.write(saved)

    /** The custom colours of the company logo as the game sent it; null when it has none. */
    fun gameCustom(): List<Int>? = CustomColours.ofGameLogo(Graph.logoCodes[Logos.COMPANY])

    /** What Custom starts from for a logo that has no custom colours of its own yet. */
    fun gameColours(a: EmblemArt): List<Int> = gameCustom() ?: a.classic

    /** The renamed folders for the backup file; null when this version has no builder. */
    fun foldersForBackup(context: Context): String? = if (art(context) == null) null else EmblemFolders.write(folders)
    fun foldersFromBackup(context: Context, text: String) { if (art(context) != null) setFolders(context, EmblemFolders.read(text)) }

    /** Adds a backup's emblems to the ones on the phone and says what happened; empty when this version has no builder. */
    fun addFromBackup(context: Context, text: String): String {
        val a = art(context) ?: return ""
        val book = EmblemBook.read(text)
        val (all, added) = EmblemBook.add(saved, book.items) { x, y -> a.pixels(x).contentEquals(a.pixels(y)) }
        if (added > 0 && !store(context, all)) return " The emblems could not be added. Try again."
        return when (added) { 0 -> " No new emblems in the backup."; 1 -> " 1 emblem added."; else -> " $added emblems added." } +
            if (book.damaged) " Some emblems in the file could not be read." else ""
    }

    private fun store(context: Context, items: List<SavedEmblem>): Boolean {
        val ok = prefs(context).edit().putString(BOOK, EmblemBook.write(items)).commit()
        if (ok) saved = items
        return ok
    }
}
