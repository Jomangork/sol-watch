package local.solwatch.app.watch

/** The tools of the Edit pixels page. A drawing is 16 x 16 values 0xAARRGGBB row by row, 0 = empty. No Android types here. */
object PixelTools {
    private const val SIZE = EmblemArt.SIZE
    /** What one game code can hold. */
    const val MAX_COLOURS = 15

    fun colours(px: List<Int>): Set<Int> = px.filter { it != 0 }.toSet()
    fun isEmpty(px: List<Int>) = px.all { it == 0 }

    /** The squares from one to the other without gaps, so a fast finger still draws a whole line. */
    fun line(from: Pair<Int, Int>, to: Pair<Int, Int>): List<Pair<Int, Int>> {
        val dx = to.first - from.first
        val dy = to.second - from.second
        val steps = maxOf(Math.abs(dx), Math.abs(dy))
        return if (steps == 0) listOf(from) else List(steps + 1) { from.first + Math.round(dx * it / steps.toFloat()) to from.second + Math.round(dy * it / steps.toFloat()) }
    }

    /** [px] with [cells] in [colour] (0 erases), and with [mirror] also the squares opposite them. Squares outside are skipped. */
    fun paint(px: List<Int>, cells: List<Pair<Int, Int>>, colour: Int, mirror: Boolean): List<Int> {
        val out = px.toMutableList()
        for ((x, y) in cells) if (x in 0 until SIZE && y in 0 until SIZE) {
            out[y * SIZE + x] = colour
            if (mirror) out[y * SIZE + SIZE - 1 - x] = colour
        }
        return out
    }

    /** [px] with the whole patch of one colour at [x], [y] turned into [colour]; with [mirror] also the patch opposite. */
    fun fill(px: List<Int>, x: Int, y: Int, colour: Int, mirror: Boolean): List<Int> {
        val once = fill(px, x, y, colour)
        return if (mirror) fill(once, SIZE - 1 - x, y, colour) else once
    }

    private fun fill(px: List<Int>, x: Int, y: Int, colour: Int): List<Int> {
        if (x !in 0 until SIZE || y !in 0 until SIZE) return px
        val old = px[y * SIZE + x]
        if (old == colour) return px
        val out = px.toMutableList()
        val todo = ArrayDeque(listOf(x to y))
        while (todo.isNotEmpty()) {
            val (cx, cy) = todo.removeLast()
            if (cx !in 0 until SIZE || cy !in 0 until SIZE || out[cy * SIZE + cx] != old) continue
            out[cy * SIZE + cx] = colour
            todo += listOf(cx + 1 to cy, cx - 1 to cy, cx to cy + 1, cx to cy - 1)
        }
        return out
    }

    fun toText(px: List<Int>): String = px.joinToString(",")
    fun fromText(s: String?): List<Int>? = s?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == SIZE * SIZE }
}
