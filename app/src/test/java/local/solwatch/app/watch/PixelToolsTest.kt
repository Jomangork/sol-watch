package local.solwatch.app.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PixelToolsTest {
    private val art = EmblemArt(File("src/main/assets/${EmblemArt.FILE}").readText())
    private val empty = List(256) { 0 }
    private val red = 0xffe0453a.toInt()
    private val odd = 0xff123456.toInt()
    private fun at(px: List<Int>, x: Int, y: Int) = px[y * 16 + x]

    @Test fun aFastLineHasNoGaps() {
        for (to in listOf(9 to 3, 3 to 12, 0 to 0, 15 to 15, 2 to 5)) {
            val l = PixelTools.line(2 to 5, to)
            assertEquals(2 to 5, l.first()); assertEquals(to, l.last())
            l.zipWithNext { a, b -> assertTrue(Math.abs(a.first - b.first) <= 1 && Math.abs(a.second - b.second) <= 1) }
        }
    }

    @Test fun paintMirrorsErasesAndSkipsOutside() {
        val one = PixelTools.paint(empty, listOf(2 to 3, -1 to 3, 16 to 3, 4 to 16), red, true)
        assertEquals(2, one.count { it != 0 })
        assertEquals(red, at(one, 2, 3)); assertEquals(red, at(one, 13, 3))
        assertEquals(1, PixelTools.paint(one, listOf(2 to 3), 0, false).count { it != 0 })
        assertEquals(empty, PixelTools.paint(one, listOf(2 to 3), 0, true))
    }

    @Test fun fillStaysInsideItsPatch() {
        val wall = PixelTools.paint(empty, PixelTools.line(5 to 0, 5 to 15), red, false)
        val left = PixelTools.fill(wall, 0, 0, odd, false)
        assertEquals(5 * 16, left.count { it == odd }); assertEquals(16, left.count { it == red })
        assertEquals(240, PixelTools.fill(wall, 0, 0, odd, true).count { it == odd })
        assertEquals(wall, PixelTools.fill(wall, 5, 5, red, false))
        assertEquals(List(256) { odd }, PixelTools.fill(empty, 8, 8, odd, true))
    }

    @Test fun aDrawingBecomesACodeAndComesBack() {
        val px = PixelTools.paint(art.pixels(art.grid(EmblemDesign())).toList(), listOf(0 to 0), odd, false)
        val code = art.code(px.toIntArray())
        assertEquals(code to null, Logo.checked(code))
        assertArrayEquals(px.toIntArray(), Logo.decode(code)!!.pixels())
        assertEquals(px, PixelTools.fromText(PixelTools.toText(px)))
        assertNull(PixelTools.fromText("")); assertNull(PixelTools.fromText(null)); assertNull(PixelTools.fromText("1,2,x"))
        assertTrue(PixelTools.isEmpty(empty)); assertFalse(PixelTools.isEmpty(px))
        val e = SavedEmblem("a", "Drawn", EmblemDesign(back = "Plain"), emptyList(), 5L, code)
        assertEquals(listOf(e), EmblemBook.read(EmblemBook.write(listOf(e))).items)
        // an untouched emblem has the same code either way
        art.templates.values.forEach { assertEquals(art.code(art.grid(it)), art.code(art.pixels(art.grid(it)))) }
    }

    @Test fun fifteenColoursFitInACode() {
        val px = IntArray(256) { if (it < 15) (0xff000000.toInt() or (it * 9 + 1)) else 0 }
        assertArrayEquals(px, Logo.decode(art.code(px))!!.pixels())
    }
}
