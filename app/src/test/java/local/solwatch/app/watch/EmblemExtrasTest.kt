package local.solwatch.app.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EmblemExtrasTest {
    private val art = EmblemArt(File("src/main/assets/${EmblemArt.FILE}").readText())
    private fun made(d: EmblemDesign = EmblemDesign()) = SavedEmblem("a", "One", d, art.grid(d), 5L)

    @Test fun foldersCanBeRenamedAndGoBack() {
        val stock = EmblemFolders.read(null)
        assertEquals(listOf("Fleets", "Ground forces", "Company logo"), stock.values.toList())
        val own = EmblemFolders.rename(stock, "fleets", "  Mining ships  ")
        assertEquals("Mining ships", own["fleets"])
        assertEquals(own, EmblemFolders.read(EmblemFolders.write(own)))
        assertEquals(stock.keys.toList(), EmblemFolders.read(EmblemFolders.write(own)).keys.toList())
        assertEquals(stock, EmblemFolders.rename(own, "fleets", " "))
        assertEquals("{}", EmblemFolders.write(stock))
        assertEquals(stock, EmblemFolders.read("odd"))
        assertEquals(20, EmblemFolders.rename(stock, "logo", "x".repeat(50))["logo"]!!.length)
        assertTrue(EmblemFolders.taken(own, "logo", "mining SHIPS "))
        assertFalse(EmblemFolders.taken(own, "fleets", "Mining ships"))
    }

    @Test fun folderAndColoursSurviveSavingAndTheBackup() {
        val e = made().copy(folder = EmblemFolders.LOGO, palette = "Neon")
        assertEquals(listOf(e), EmblemBook.read(EmblemBook.write(listOf(e))).items)
        assertNull(EmblemBook.read(EmblemBook.write(listOf(e.copy(folder = "gone")))).items[0].folder)
        val names = EmblemFolders.write(EmblemFolders.rename(EmblemFolders.read(null), "ground", "Marines"))
        val back = Backup.parse(Backup.make("{}", null, emptyMap(), 5L, null, EmblemBook.write(listOf(e)), names)).first!!
        assertEquals("Marines", EmblemFolders.read(back.emblemFolders)["ground"])
        assertEquals(listOf(e), EmblemBook.read(back.emblems).items)
        assertNull(Backup.parse(Backup.make("{}", null, emptyMap(), 5L)).first!!.emblemFolders)
    }

    @Test fun onlyALogoShowsOtherColoursAndItsCodeStaysClassic() {
        assertEquals(listOf("Neon", "Earth tones", "Pastel"), art.logoPalettes.keys.toList())
        assertTrue(art.logoPalettes.values.all { it.size == 15 && art.palette.size == 15 })
        val logo = made().copy(folder = EmblemFolders.LOGO, palette = "Neon")
        assertFalse(art.shown(logo, art.classic).contentEquals(art.pixels(logo)))
        assertEquals(art.code(made()), art.code(logo))
        assertArrayEquals(art.pixels(logo), art.shown(logo.copy(folder = "fleets"), art.classic))
        assertArrayEquals(art.pixels(logo), art.shown(logo.copy(palette = "gone"), art.classic))
        assertTrue(art.gameTakes(art.pixels(logo)))
        assertFalse(art.gameTakes(intArrayOf(0, 0xff123456.toInt())))
    }

    @Test fun aNumberTakesTheSymbolsPlace() {
        val n = art.numbered(made(), "k7", 'y', 0, 1)!!
        assertEquals(EmblemDesign(text = "K7", ink = 'y', dy = 1), n.design)
        assertEquals(art.grid(n.design!!), n.grid)
        assertNull(art.numbered(made(), "-", 'y', 0, 0))
        assertTrue(art.hardToRead(made(), "7", 'S', 0, 0)) // the letters are as slate as the background
        assertFalse(art.hardToRead(made(), "7", 'W', 0, 0))
    }

    @Test fun aNumberIsDrawnOverAHandMadeEmblem() {
        val code = art.code(art.grid(EmblemDesign(sym = "")))
        val e = SavedEmblem("a", "One", null, emptyList(), 5L, code)
        val n = art.numbered(e, "42", 'W', 0, 0)!!
        assertNull(n.design)
        assertNotEquals(code, n.code)
        assertEquals(n.code to null, Logo.checked(n.code!!))
        assertArrayEquals(art.pixels(art.grid(EmblemDesign(text = "42"))), art.pixels(n)) // the same picture as the builder makes
        // fifteen other colours leave no room for one more
        val full = IntArray(256) { 0xff000000.toInt() or (it % 15 * 9 + 1) }
        assertNull(art.numbered(e.copy(code = art.code(full)), "4", 'W', 0, 0))
    }

    @Test fun customColoursAreReadInOrder() {
        val fifteen = List(15) { 0xff000000.toInt() or (it * 0x111111) }
        assertEquals("#000000 #111111", CustomColours.write(fifteen).take(15))
        assertEquals(fifteen, CustomColours.all(CustomColours.write(fifteen)))
        assertEquals(fifteen, CustomColours.all(fifteen.mapIndexed { i, c -> "${i + 1}. ${CustomColours.hex(c).uppercase().drop(1)}," }.joinToString("\n")))
        assertNull(CustomColours.all(CustomColours.write(fifteen.drop(1))))
        assertNull(CustomColours.all(CustomColours.write(fifteen) + " ffffff"))
        assertNull(CustomColours.all(null))
        assertEquals(0xffa1b2c3.toInt(), CustomColours.one(" #A1b2C3 "))
        listOf("", "#12345", "1234567", "12345g").forEach { assertNull(it, CustomColours.one(it)) }
    }

    @Test fun customColoursComeFromTheGamesOwnLogo() {
        val own = List(15) { CustomColours.hex(it * 0x0f0f0f) }
        assertEquals(own, CustomColours.ofGameLogo(GameLogo.save("0123".repeat(64), own))!!.map(CustomColours::hex))
        assertNull(CustomColours.ofGameLogo(GameLogo.save("0123".repeat(64), null))) // Classic
        assertNull(CustomColours.ofGameLogo(art.code(made())))
        assertNull(CustomColours.ofGameLogo(null))
    }

    @Test fun aCustomLogoShowsSwatchBySwatchAndKeepsItsCode() {
        val custom = List(15) { 0xff000000.toInt() or (0x101010 + it) }
        val logo = made().copy(folder = EmblemFolders.LOGO, palette = CustomColours.NAME)
        assertEquals("Custom", art.paletteOf(logo))
        art.pixels(logo).zip(art.shown(logo, custom)).forEach { (was, now) -> assertEquals(if (was == 0) 0 else custom[art.classic.indexOf(was)], now) }
        assertEquals(art.code(made()), art.code(logo))
        assertArrayEquals(art.pixels(logo), art.shown(logo.copy(folder = null), custom))
        assertEquals(GameLogo.CLASSIC, art.classic.map(CustomColours::hex))
    }

    @Test fun aNumberIsJudgedInTheColoursTheLogoShows() {
        val logo = made().copy(folder = EmblemFolders.LOGO, palette = CustomColours.NAME)
        // Custom swatches that look alike: white on slate can no longer be read, though the usual colours can
        val alike = List(15) { 0xff336699.toInt() }
        assertFalse(art.hardToRead(logo, "7", 'W', 0, 0))
        assertTrue(art.hardToRead(logo, "7", 'W', 0, 0, alike))
        assertFalse(art.hardToRead(logo.copy(palette = null), "7", 'W', 0, 0, alike))
    }

    @Test fun eachLogoKeepsItsOwnCustomColours() {
        val game = List(15) { 0xff000000.toInt() or it }
        val own = List(15) { 0xff000000.toInt() or (0x202020 + it) }
        val a = made().copy(id = "a", folder = EmblemFolders.LOGO, palette = CustomColours.NAME, custom = own)
        val b = a.copy(id = "b", custom = null)
        val book = EmblemBook.read(EmblemBook.write(listOf(a, b)))
        assertFalse(book.damaged)
        assertEquals(listOf(own, null), book.items.map { it.custom })
        assertArrayEquals(art.inPalette(art.pixels(a), CustomColours.NAME, own), art.shown(book.items[0], game))
        assertArrayEquals(art.inPalette(art.pixels(b), CustomColours.NAME, game), art.shown(book.items[1], game))
        assertEquals(art.code(a), art.code(b)) // the code never carries them
        assertTrue(art.hardToRead(a.copy(custom = List(15) { own[0] }), "7", 'W', 0, 0, game))
        assertNull(art.paletteOf(a.copy(folder = "fleets")))
        assertNull(art.paletteOf(a.copy(folder = "ground")))
    }

    @Test fun swatchesFollowTheLook() {
        assertEquals(listOf(null, "Neon", "Earth tones", "Pastel", "Custom"), art.looks)
        assertEquals(art.colours.map { it.name }, art.swatches(null, art.classic).map { it.name })
        val custom = List(15) { 0xff000000.toInt() or (0x303030 + it) }
        val own = art.swatches(CustomColours.NAME, custom)
        assertEquals(custom, own.map { it.shown }) // in the order of the game's swatches
        assertEquals(art.classic, own.map { it.rgb }) // the drawing still holds the standard colours
        assertEquals("Colour 15", own.last().name)
        assertEquals(art.logoPalettes["Neon"], art.swatches("Neon", custom).map { it.shown })
    }
}
