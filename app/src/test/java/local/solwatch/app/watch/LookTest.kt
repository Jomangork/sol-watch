package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test
    fun defaultsAreDarkStandardAndThePhonesClock() {
        val d = LookSettings()
        assertEquals(ThemeMode.DARK, d.mode)
        assertEquals("standard", d.accent)
        assertEquals(ClockMode.PHONE, d.clock)
    }

    @Test
    fun theNamedAccentsAreTheGamesOwnNamesPlusOrange() {
        assertEquals(listOf("Standard", "Teal", "Violet", "Rose", "Gold", "Orange", "Mint"), Accents.all.map { it.label })
        assertEquals(7, Accents.all.map { it.id }.toSet().size)
    }

    @Test
    fun aSavedChoiceComesBack() {
        val l = LookSettings(ThemeMode.LIGHT, "violet", ClockMode.H12)
        assertEquals(l, LookSettings.fromJson(l.toJson()))
    }

    @Test
    fun missingOrBrokenSavedValuesFallBackToTheDefaults() {
        assertEquals(LookSettings(), LookSettings.fromJson(null))
        assertEquals(LookSettings(), LookSettings.fromJson("not json"))
        assertEquals(LookSettings(), LookSettings.fromJson("{\"mode\":\"PURPLE\",\"accent\":\"lime\",\"clock\":\"X\"}"))
    }

    @Test
    fun theClockChoiceDecidesThePattern() {
        assertEquals("d MMM HH:mm", Clock.pattern(ClockMode.H24, phone24 = false))
        assertEquals("d MMM h:mm a", Clock.pattern(ClockMode.H12, phone24 = true))
        assertEquals("d MMM HH:mm", Clock.pattern(ClockMode.PHONE, phone24 = true))
        assertEquals("d MMM h:mm:ss a", Clock.pattern(ClockMode.PHONE, phone24 = false, seconds = true))
        assertEquals("HH:mm", Clock.pattern(ClockMode.H24, phone24 = false, date = false))
    }

    @Test
    fun aTimeOfDayReadsInBothClocks() {
        assertEquals("22:30", Clock.minuteOfDay(ClockMode.H24, false, 22 * 60 + 30))
        assertEquals("10:30 PM", Clock.minuteOfDay(ClockMode.H12, true, 22 * 60 + 30))
        assertEquals("12:00 AM", Clock.minuteOfDay(ClockMode.H12, true, 0))
        assertEquals("12:15 PM", Clock.minuteOfDay(ClockMode.H12, true, 12 * 60 + 15))
        assertEquals("07:00", Clock.minuteOfDay(ClockMode.PHONE, true, 7 * 60))
        assertTrue(Clock.minuteOfDay(ClockMode.H24, true, 1440 + 5).startsWith("00:05"))
    }

    @Test
    fun colourCodesAcceptSixOrThreeDigitsWithOrWithoutAHash() {
        assertEquals(0xFF8800, Accents.parseHex("FF8800"))
        assertEquals(0xFF8800, Accents.parseHex(" #ff8800 "))
        assertEquals(0xFF8800, Accents.parseHex("f80"))
        assertEquals(null, Accents.parseHex("FF88"))
        assertEquals(null, Accents.parseHex("GG8800"))
        assertEquals(null, Accents.parseHex(""))
        assertEquals(null, Accents.parseHex(null))
    }

    @Test
    fun aTooDarkOrTooBrightColourIsNudgedIntoReadableRange() {
        val dark = Accents.readable(0x101010)
        val bright = Accents.readable(0xFFFFFF)
        assertTrue(Accents.lightness(dark) >= Accents.MIN_LIGHT)
        assertTrue(Accents.lightness(bright) <= Accents.MAX_LIGHT)
        assertEquals(0xFF9A3C, Accents.readable(0xFF9A3C)) // a good colour is left alone
        assertEquals(0x1E88E5, Accents.readable(0x1E88E5))
    }

    @Test
    fun aCustomColourIsSavedAndUsedAndAnOldSaveStillLoads() {
        val l = LookSettings(ThemeMode.DARK, Accents.CUSTOM, ClockMode.PHONE, customRgb = 0x1E88E5)
        val back = LookSettings.fromJson(l.toJson())
        assertEquals(l, back)
        assertEquals(0x1E88E5, back.accentRgb)
        assertEquals("Custom #1E88E5", back.accentLabel)
        val old = LookSettings.fromJson("{\"mode\":\"LIGHT\",\"accent\":\"mint\",\"clock\":\"H24\"}")
        assertEquals("mint", old.accent)
        assertEquals(0x69DB9B, old.accentRgb)
        assertEquals(Accents.CUSTOM_START, old.customRgb)
    }

    @Test
    fun anUnknownAccentFallsBackToStandardButGoldAndCustomAreKept() {
        assertEquals("gold", LookSettings.fromJson("{\"accent\":\"gold\"}").accent)
        assertEquals("standard", LookSettings.fromJson("{\"accent\":\"nope\"}").accent)
        assertEquals(Accents.CUSTOM, LookSettings.fromJson("{\"accent\":\"custom\",\"custom\":16744448}").accent)
    }
}
