package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhoBadgeRulesTest {
    @Test fun colourParsing() {
        assertEquals(0xFF81C784.toInt(), WhoBadgeRules.parseColor("#81c784"))
        assertEquals(0xFFFFFFFF.toInt(), WhoBadgeRules.parseColor(" #ffffff "))
        assertNull(WhoBadgeRules.parseColor(null))
        assertNull(WhoBadgeRules.parseColor("None"))
        assertNull(WhoBadgeRules.parseColor("#fff"))
        assertNull(WhoBadgeRules.parseColor("#zzzzzz"))
    }

    @Test fun whiteNeedsARingOnLightButNotOnDark() {
        val white = WhoBadgeRules.parseColor("#ffffff")!!
        assertTrue(WhoBadgeRules.needsRing(white, 1.0))
        assertFalse(WhoBadgeRules.needsRing(white, 0.04))
    }

    @Test fun darkColourNeedsARingOnDarkButNotOnLight() {
        val dark = WhoBadgeRules.parseColor("#1a1a2e")!!
        assertTrue(WhoBadgeRules.needsRing(dark, 0.04))
        assertFalse(WhoBadgeRules.needsRing(dark, 1.0))
    }

    @Test fun midColoursNeverNeedARing() {
        for (hex in listOf("#81c784", "#4fc3f7", "#a1887f", "#4dd0e1")) {
            val c = WhoBadgeRules.parseColor(hex)!!
            assertFalse(hex, WhoBadgeRules.needsRing(c, 1.0))
            assertFalse(hex, WhoBadgeRules.needsRing(c, 0.04))
        }
    }

    @Test fun unknownIsAQuestionMark() { assertEquals("?", WhoBadgeRules.UNKNOWN) }

    @Test fun colourListFromTheCompaniesReply() {
        val body = """{"companies":[{"id":1,"name":"A Co","color":"#4fc3f7"},{"id":2,"name":"B Co","color":"None"},{"id":3,"name":"C Co"},{"id":4,"name":" D Co ","color":"#ffffff"}]}"""
        assertEquals(mapOf("A Co" to "#4fc3f7", "D Co" to "#ffffff"), GameLogo.colorsFrom(body))
        assertEquals(emptyMap<String, String>(), GameLogo.colorsFrom("not json"))
    }
}
