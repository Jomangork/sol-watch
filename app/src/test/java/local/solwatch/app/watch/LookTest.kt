package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test
    fun defaultsAreDarkGoldAndThePhonesClock() {
        val d = LookSettings()
        assertEquals(ThemeMode.DARK, d.mode)
        assertEquals("gold", d.accent)
        assertEquals(ClockMode.PHONE, d.clock)
    }

    @Test
    fun theSixAccentsAreTheGamesOwnNames() {
        assertEquals(listOf("Standard", "Teal", "Violet", "Rose", "Gold", "Mint"), Accents.all.map { it.label })
        assertEquals(6, Accents.all.map { it.id }.toSet().size)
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
}
