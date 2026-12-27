package local.solwatch.app.watch

import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** The app must draw exactly what the builder page draws. Both files come from projects/emblem-builder/export_app_art.py. */
class EmblemArtTest {
    private val art = EmblemArt(File("src/main/assets/${EmblemArt.FILE}").readText())
    private val golden = JSONArray(File("src/test/resources/emblem_golden.json").readText())
    private fun eachGolden(check: (EmblemDesign, org.json.JSONObject) -> Unit) {
        assertTrue(golden.length() > 400)
        for (i in 0 until golden.length()) golden.getJSONObject(i).let { check(EmblemDesign.fromJson(it.getJSONObject("design")), it) }
    }

    @Test fun everyDrawingAndCodeMatchesThePage() = eachGolden { d, o ->
        val g = art.grid(d)
        assertEquals("$d", List(16) { o.getJSONArray("grid").getString(it) }, g)
        assertEquals("$d", o.getString("code"), art.code(g))
    }

    @Test fun theWarningsMatchThePage() = eachGolden { d, o ->
        assertEquals("$d", o.getBoolean("dark"), art.darkEdge(art.grid(d)))
        assertEquals("$d", o.getBoolean("lost"), art.hardToSee(d))
    }

    @Test fun everyCodeReadsBackTheSame() = eachGolden { d, _ ->
        val g = art.grid(d)
        val logo = Logo.decode(art.code(g))
        assertNotNull(logo)
        assertArrayEquals("$d", art.pixels(g), logo!!.pixels())
    }

    @Test fun noTemplateWarnsAndEverySymbolIsInAGroup() {
        assertEquals(20, art.templates.size)
        art.templates.forEach { (n, d) ->
            assertFalse(n, art.darkEdge(art.grid(d)))
            assertFalse(n, art.hardToSee(d))
        }
        assertEquals(art.symbols.keys, art.groups.flatMap { it.second }.toSet())
        assertEquals(art.palette.map { it.key }.toSet(), art.colours.map { it.key }.toSet())
    }

    @Test fun surpriseNeverHidesItsSymbolOrWarns() {
        val r = Random(3)
        repeat(300) {
            val d = art.surprise(r)
            assertEquals("$d", 0.0, art.hiddenShare(d), 0.0)
            assertFalse("$d", art.darkEdge(art.grid(d)))
        }
    }

    @Test fun designsSurviveSavingAndOddOnesStillOpen() {
        val d = art.templates.getValue("Squad 42").moved(9, -9)
        assertEquals(3 to -3, d.dx to d.dy)
        assertEquals(d, EmblemDesign.fromJson(org.json.JSONObject(d.toJson().toString())))
        val odd = art.known(EmblemDesign(shape = "gone", back = "", sym = "gone", rim = '?'))
        assertEquals(EmblemDesign(), odd)
        assertEquals("", art.known(EmblemDesign(sym = "")).sym) // "No symbol" is a choice, not a mistake
        assertEquals("A1", EmblemDesign.cleanText(" a-1b"))
    }

    @Test fun theBookKeepsUpdatesAndDeletes() {
        fun saved(id: String, name: String) = SavedEmblem(id, name, EmblemDesign(), art.grid(EmblemDesign()), 5L)
        var l = EmblemBook.put(EmblemBook.put(emptyList(), saved("a", "One")), saved("b", "Two \"x\""))
        assertEquals(listOf("b", "a"), l.map { it.id })
        l = EmblemBook.put(l, saved("a", "Uno"))
        assertEquals(listOf("Two \"x\"", "Uno"), l.map { it.name })
        val back = EmblemBook.read(EmblemBook.write(l))
        assertEquals(l, back.items)
        assertFalse(back.damaged)
        assertEquals("e" + 8L.toString(36), EmblemBook.newId(listOf(saved("e7", "x")), 7L))
        assertEquals("My emblem", EmblemBook.name("  "))
    }

    private fun made(id: String, name: String, d: EmblemDesign = EmblemDesign()) = SavedEmblem(id, name, d, art.grid(d), 5L)
    private val same = { a: SavedEmblem, b: SavedEmblem -> art.pixels(a).contentEquals(art.pixels(b)) }
    private val cat = EmblemDesign(sym = "")

    @Test fun everyCodeCanBeLoadedAsItIs() = eachGolden { _, o ->
        val code = o.getString("code")
        assertEquals(code to null, Logo.checked(code))
    }

    @Test fun aCodeIsFoundInOtherTextButADamagedOneIsRefused() {
        val code = art.code(art.grid(EmblemDesign()))
        listOf("  $code\n", "Try this: $code thanks", code.chunked(60).joinToString("\n"), "\"$code\".", "$code==").forEach { assertEquals(it, code, Logo.checked(it).first) }
        for (i in 5 until code.length step 7) { // one wrong letter anywhere
            val typo = code.replaceRange(i, i + 1, if (code[i] == 'A') "B" else "A")
            assertEquals("$i", null, Logo.checked(typo).first)
        }
        listOf("", "hello", "SOL1:", "SOL1:!!!!", code.dropLast(1), code.dropLast(9), code + "AAAA").forEach {
            assertEquals(it, null, Logo.checked(it).first)
            assertNotNull(Logo.checked(it).second)
        }
    }

    @Test fun aLoadedEmblemKeepsItsOwnColoursAndCode() {
        val px = IntArray(256) { if (it < 40) 0xff123456.toInt() else if (it < 80) 0xffabcdef.toInt() else 0 }
        val code = Logo.encode(16, px, listOf(0xffabcdef.toInt(), 0xff123456.toInt()))
        val e = SavedEmblem("a", "Mine", null, emptyList(), 5L, code)
        val back = EmblemBook.read(EmblemBook.write(listOf(e)))
        assertEquals(listOf(e), back.items)
        assertFalse(back.damaged)
        assertArrayEquals(px, art.pixels(back.items[0]))
        assertEquals(code, art.code(back.items[0]))
        assertTrue(EmblemBook.read("[{\"id\":\"a\",\"code\":\"SOL1:AAAA\"}]").damaged)
    }

    @Test fun aBackupAddsEmblemsAndNeverChangesTheOnesOnThePhone() {
        val mine = listOf(made("a", "Renamed"), made("b", "Two", cat))
        val file = listOf(made("a", "One"), made("b", "Two old"), made("c", "Three"), made("d", "Two", cat))
        val (all, added) = EmblemBook.add(mine, file, same)
        assertEquals(2, added)
        assertEquals(mine, all.take(2))
        assertEquals(listOf("Two old", "Three"), all.drop(2).map { it.name })
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all to 0, EmblemBook.add(all, file, same)) // a second restore adds nothing
        assertEquals(file to 4, EmblemBook.add(emptyList(), file, same))
    }

    @Test fun theBackupFileCarriesTheEmblemsAndOlderOnesStillWork() {
        val book = EmblemBook.write(listOf(made("a", "One")))
        val text = Backup.make("{}", null, emptyMap(), 5L, null, book)
        assertEquals(1, org.json.JSONObject(text).getInt("version")) // so an older app still opens it
        assertEquals(EmblemBook.read(book).items, EmblemBook.read(Backup.parse(text).first!!.emblems).items)
        assertEquals(null, Backup.parse(Backup.make("{}", null, emptyMap(), 5L)).first!!.emblems)
        assertEquals(null, Backup.parse("{\"app\":\"sol-watch-remake\",\"version\":1,\"settings\":{},\"emblems\":\"odd\"}").first!!.emblems)
    }

    @Test fun aDamagedBookIsNoticedAndTheGoodOnesStay() {
        assertFalse(EmblemBook.read(null).damaged)
        assertTrue(EmblemBook.read("not a list").damaged)
        val good = EmblemBook.write(listOf(SavedEmblem("a", "One", EmblemDesign(), art.grid(EmblemDesign()), 5L)))
        val r = EmblemBook.read(good.dropLast(1) + ",{\"id\":\"b\",\"grid\":[\"..\"]}]")
        assertTrue(r.damaged)
        assertEquals(listOf("a"), r.items.map { it.id })
    }
}
