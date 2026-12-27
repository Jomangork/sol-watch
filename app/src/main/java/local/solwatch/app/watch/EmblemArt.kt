package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/** One emblem as the player chose it: names of the parts, a palette letter per colour, and how far the symbol is moved. */
data class EmblemDesign(
    val shape: String = "Round", val back: String = "Plain", val sym: String = "star", val text: String = "",
    val rim: Char = 'G', val body: Char = 'S', val pat: Char = 'B', val ink: Char = 'W', val second: Char = 'o',
    val dx: Int = 0, val dy: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("shape", shape).put("back", back).put("sym", sym).put("text", text)
        .put("rim", rim.toString()).put("body", body.toString()).put("pat", pat.toString()).put("ink", ink.toString()).put("second", second.toString())
        .put("dx", dx).put("dy", dy)

    fun moved(x: Int, y: Int) = copy(dx = x.coerceIn(-MOVE, MOVE), dy = y.coerceIn(-MOVE, MOVE))

    companion object {
        const val MOVE = 3

        /** Letters and numbers only, at most two, in capitals. */
        fun cleanText(s: String) = s.uppercase(java.util.Locale.ROOT).filter { it in 'A'..'Z' || it in '0'..'9' }.take(2)

        fun fromJson(o: JSONObject): EmblemDesign {
            val d = EmblemDesign()
            fun c(k: String, other: Char) = o.optString(k).singleOrNull() ?: other
            return EmblemDesign(
                o.optString("shape", d.shape), o.optString("back", d.back), o.optString("sym", d.sym), cleanText(o.optString("text")),
                c("rim", d.rim), c("body", d.body), c("pat", d.pat), c("ink", d.ink), c("second", d.second),
            ).moved(o.optInt("dx"), o.optInt("dy"))
        }
    }
}

/**
 * The parts of the Emblem builder and how they become a 16 x 16 drawing. All art comes from `emblem_art.json`, which
 * `projects/emblem-builder/export_app_art.py` writes from the builder page, so the page and the app draw the same emblem
 * (EmblemArtTest compares them). A drawing is 16 rows of 16 letters: a palette letter, or '.' for empty. No Android types here.
 */
class EmblemArt(json: String) {
    class Colour(val key: Char, val name: String, val rgb: Int)

    /** In the game's palette order, which is also the order inside a code. */
    val palette: List<Colour>
    /** In the order the player sees them. */
    val colours: List<Colour>
    val shapes: Map<String, List<String>>
    val patterns: Map<String, List<String>>
    val symbols: Map<String, List<String>>
    val groups: List<Pair<String, List<String>>>
    val templates: Map<String, EmblemDesign>
    /** The game's other colour sets for a company logo: one colour for each of [palette]. */
    val logoPalettes: Map<String, List<Int>>
    private val small: Map<String, List<String>>
    private val big: Map<String, List<String>>

    init {
        val o = JSONObject(json)
        fun strings(a: JSONArray) = List(a.length()) { a.getString(it) }
        fun <T> pairs(key: String, read: (JSONArray) -> T) = o.getJSONArray(key).let { a -> List(a.length()) { read(a.getJSONArray(it)) } }
        fun drawings(key: String) = pairs(key) { it.getString(0) to strings(it.getJSONArray(1)) }.toMap()
        palette = pairs("palette") { Colour(it.getString(0).single(), it.getString(1), it.getString(2).toInt(16)) }
        colours = strings(o.getJSONArray("colourOrder")).map { k -> palette.first { it.key == k.single() } }
        shapes = drawings("shapes"); patterns = drawings("patterns"); symbols = drawings("symbols")
        small = drawings("small"); big = drawings("big")
        groups = drawings("groups").toList()
        logoPalettes = drawings("logoPalettes").mapValues { (_, c) -> c.map { it.toInt(16) or OPAQUE } }
        templates = pairs("templates") { it.getString(0) to EmblemDesign.fromJson(it.getJSONObject(1)) }.toMap()
    }

    private val rgbOf = palette.associate { it.key to it.rgb }
    fun rgb(key: Char): Int = rgbOf[key] ?: 0

    /** [d] with anything this version does not know replaced by the usual choice, so an odd saved design still opens. */
    fun known(d: EmblemDesign): EmblemDesign {
        val u = EmblemDesign()
        fun c(k: Char, other: Char) = if (k in rgbOf) k else other
        return d.copy(
            shape = d.shape.takeIf { it in shapes } ?: u.shape, back = d.back.takeIf { it in patterns } ?: u.back,
            sym = d.sym.takeIf { it.isEmpty() || it in symbols } ?: u.sym,
            rim = c(d.rim, u.rim), body = c(d.body, u.body), pat = c(d.pat, u.pat), ink = c(d.ink, u.ink), second = c(d.second, u.second),
        )
    }

    fun grid(d: EmblemDesign): List<String> {
        val shape = shapes.getValue(d.shape)
        val pattern = patterns.getValue(d.back)
        fun has(x: Int, y: Int) = x in 0 until SIZE && y in 0 until SIZE && shape[y][x] == '#'
        val g = Array(SIZE) { y ->
            CharArray(SIZE) { x ->
                when {
                    !has(x, y) -> EMPTY
                    !(has(x + 1, y) && has(x - 1, y) && has(x, y + 1) && has(x, y - 1)) -> d.rim
                    pattern[y][x] == '#' -> d.pat
                    else -> d.body
                }
            }
        }
        fun put(rows: List<String>, x0: Int, y0: Int, colour: (Char) -> Char) = rows.forEachIndexed { j, row ->
            row.forEachIndexed { i, ch -> if (ch != '.' && x0 + i in 0 until SIZE && y0 + j in 0 until SIZE) g[y0 + j][x0 + i] = colour(ch) }
        }
        if (d.text.isNotEmpty()) letters(d) { rows, x, y -> put(rows, x, y) { d.ink } }
        else if (d.sym.isNotEmpty()) put(symbols.getValue(d.sym), 4 + d.dx, 4 + d.dy) { if (it == 'o') d.second else d.ink }
        return g.map { String(it) }
    }

    /** One character is drawn big; two share the width, with a wider gap when both are narrow. */
    private fun letters(d: EmblemDesign, put: (List<String>, Int, Int) -> Unit) {
        val x0 = 4 + d.dx
        val y0 = 5 + d.dy
        if (d.text.length == 1) return put(big.getValue(d.text), (x0 + 1).coerceIn(0, 9), (y0 - 1).coerceIn(0, 7))
        val glyphs = d.text.map { small.getValue(it.toString()) }
        val gap = if (glyphs.all { it[0].length == 3 }) 2 else 1
        val total = glyphs.sumOf { it[0].length } + gap * (glyphs.size - 1)
        var x = Math.floorDiv(2 * (x0 + 4) - total, 2).coerceIn(0, SIZE - total)
        glyphs.forEach { put(it, x, y0); x += it[0].length + gap }
    }

    /** The drawing as 0xAARRGGBB values, row by row; 0 is empty. */
    fun pixels(grid: List<String>): IntArray = IntArray(SIZE * SIZE) { i -> rgbOf[grid[i / SIZE][i % SIZE]]?.let { it or OPAQUE } ?: 0 }

    /** The game's share code for a drawing. */
    fun code(grid: List<String>): String = Logo.encode(SIZE, pixels(grid), palette.map { it.rgb or OPAQUE })

    /** The code for a drawing made by hand, which may hold colours from outside the usual ones. At most 15 colours, not empty. */
    fun code(px: IntArray): String = palette.map { it.rgb or OPAQUE }.let { usual -> Logo.encode(SIZE, px, usual + px.filter { it != 0 && it !in usual }.distinct()) }
    fun code(e: SavedEmblem): String = e.code ?: code(e.grid)
    fun pixels(e: SavedEmblem): IntArray = e.code?.let { Logo.decode(it)?.pixels() } ?: pixels(e.grid)

    /** How [e] looks in the game: a company logo in its colour set, anything else in the usual colours, as the game does. [game] stands in for a logo without custom colours of its own. */
    fun shown(e: SavedEmblem, game: List<Int>): IntArray = inPalette(pixels(e), paletteOf(e), e.custom ?: game)
    fun paletteOf(e: SavedEmblem): String? = e.palette?.takeIf { e.folder == EmblemFolders.LOGO && it in looks }

    /** Every look a company logo can have; null is Classic, the game's standard colours and the only ones for any other emblem. */
    val looks: List<String?> get() = listOf(null) + logoPalettes.keys + CustomColours.NAME

    /** A colour to pick: [rgb] is what the drawing holds, [shown] how it looks. */
    class Swatch(val key: Char, val name: String, val rgb: Int, val shown: Int)

    /** The colours to pick from: by name for the standard ones; in another look by their number in the game's palette. */
    fun swatches(look: String?, custom: List<Int>): List<Swatch> =
        if (look == null) colours.map { Swatch(it.key, it.name, it.rgb or OPAQUE, it.rgb or OPAQUE) }
        else inPalette(classic.toIntArray(), look, custom).let { to -> palette.mapIndexed { i, c -> Swatch(c.key, "Colour ${i + 1}", c.rgb or OPAQUE, to[i]) } }

    /** The usual colours in the game's order. */
    val classic: List<Int> get() = palette.map { it.rgb or OPAQUE }

    /** [px] in the colour set called [name]; [custom] is what "Custom" stands for. */
    fun inPalette(px: IntArray, name: String?, custom: List<Int>): IntArray {
        val to = (if (name == CustomColours.NAME) custom else logoPalettes[name]) ?: return px
        val look = palette.indices.associate { (palette[it].rgb or OPAQUE) to to[it] }
        return IntArray(px.size) { look[px[it]] ?: px[it] }
    }

    /** Whether the game takes this drawing as a code: it refuses colours outside its own fifteen. */
    fun gameTakes(px: IntArray): Boolean = px.all { c -> c == 0 || palette.any { it.rgb or OPAQUE == c } }

    /**
     * [e] with [text] (1 or 2 letters or numbers) on it: in place of the symbol, or over the middle of a drawing made by hand.
     * Null when there is no text, or when the colour would be one too many for a code.
     */
    fun numbered(e: SavedEmblem, text: String, ink: Char, dx: Int, dy: Int): SavedEmblem? {
        val d = known(e.design ?: EmblemDesign()).copy(text = EmblemDesign.cleanText(text), ink = ink).moved(dx, dy)
        if (d.text.isEmpty()) return null
        if (e.design != null && e.code == null) return e.copy(design = d, grid = grid(d))
        val px = pixels(e)
        eachLetterPixel(d) { px[it] = rgb(ink) or OPAQUE }
        return if (PixelTools.colours(px.toList()).size > PixelTools.MAX_COLOURS) null else e.copy(code = code(px))
    }

    /** Whether the number [numbered] adds would be hard to read against what is behind it, in the colours [e] is shown in. */
    fun hardToRead(e: SavedEmblem, text: String, ink: Char, dx: Int, dy: Int, game: List<Int> = classic): Boolean {
        val custom = e.custom ?: game
        val d = known(e.design ?: EmblemDesign()).copy(text = EmblemDesign.cleanText(text), ink = ink).moved(dx, dy)
        val under = inPalette(if (e.design != null && e.code == null) pixels(grid(d.copy(text = "", sym = ""))) else pixels(e), paletteOf(e), custom)
        val letter = inPalette(intArrayOf(rgb(ink) or OPAQUE), paletteOf(e), custom)[0]
        var all = 0
        var same = 0
        eachLetterPixel(d) { all++; if (under[it] == letter) same++ }
        return all > 0 && same >= all * 0.4
    }

    private fun eachLetterPixel(d: EmblemDesign, at: (Int) -> Unit) = letters(d) { rows, x0, y0 ->
        rows.forEachIndexed { j, row -> row.forEachIndexed { i, ch -> if (ch != '.' && x0 + i in 0 until SIZE && y0 + j in 0 until SIZE) at((y0 + j) * SIZE + x0 + i) } }
    }

    /** Whether a dark pixel touches empty space: it would vanish against the game's dark background. */
    fun darkEdge(grid: List<String>): Boolean = darkEdge(pixels(grid))

    fun darkEdge(px: IntArray): Boolean {
        fun empty(x: Int, y: Int) = x !in 0 until SIZE || y !in 0 until SIZE || px[y * SIZE + x] == 0
        return (0 until SIZE).any { y ->
            (0 until SIZE).any { x ->
                !empty(x, y) && light(px[y * SIZE + x]) < 0.3 && (empty(x + 1, y) || empty(x - 1, y) || empty(x, y + 1) || empty(x, y - 1))
            }
        }
    }

    private fun light(c: Int): Double = (0.299 * (c shr 16 and 255) + 0.587 * (c shr 8 and 255) + 0.114 * (c and 255)) / 255

    /** The share (0 to 1) of the symbol or letters that has the same colour as what is behind it. */
    fun hiddenShare(d: EmblemDesign): Double {
        val under = grid(d.copy(text = "", sym = ""))
        val mark = grid(d.copy(ink = '?', second = '!'))
        var all = 0
        var same = 0
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            val c = when (mark[y][x]) { '?' -> d.ink; '!' -> d.second; else -> continue }
            all++
            if (c == under[y][x]) same++
        }
        return if (all == 0) 0.0 else same.toDouble() / all
    }

    fun hardToSee(d: EmblemDesign): Boolean = hiddenShare(d) >= 0.4

    /** Whether the Detail colour shows: some symbols have only one colour, and letters never use it. */
    fun usesDetail(d: EmblemDesign): Boolean = d.text.isEmpty() && symbols[d.sym].orEmpty().any { 'o' in it }

    /** A random emblem whose symbol never has the colour of what is behind it. */
    fun surprise(random: Random = Random): EmblemDesign {
        fun roll() = EmblemDesign(
            shapes.keys.random(random), patterns.keys.random(random), symbols.keys.random(random), "",
            "GWbyo".random(random), "SlRpm".random(random), "Bgok".random(random), 'W', "oyb".random(random),
        )
        var r = roll()
        var tries = 0
        while (tries++ < 40 && (r.second == r.pat || hiddenShare(r) > 0)) r = roll()
        return r
    }

    /** A first name to offer when saving. */
    fun nameFor(d: EmblemDesign): String = when {
        d.text.isNotEmpty() -> "Unit ${d.text}"
        d.sym.isNotEmpty() -> label(d.sym)
        else -> d.shape
    }

    companion object {
        const val SIZE = 16
        const val EMPTY = '.'
        const val FILE = "emblem_art.json"
        private const val OPAQUE = 0xff shl 24
        fun label(symbol: String) = symbol.replaceFirstChar { it.uppercaseChar() }
    }
}
