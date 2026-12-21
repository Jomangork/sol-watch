package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhoTest {
    @Test fun companyAndFactionRoundTrip() {
        assertEquals("c:Random Sums", Who.company("Random Sums"))
        assertEquals(Who.Ref.Company("Random Sums"), Who.parse(Who.company("  Random Sums ")))
        assertEquals("f:wsa", Who.faction("wsa"))
        assertEquals(Who.Ref.Faction("wsa"), Who.parse("f:wsa"))
    }

    @Test fun emptyOrBadTextNamesNoOne() {
        assertEquals("", Who.company(null))
        assertEquals("", Who.company("   "))
        assertEquals("", Who.faction(""))
        assertNull(Who.parse(""))
        assertNull(Who.parse(null))
        assertNull(Who.parse("c:"))
        assertNull(Who.parse("x:thing"))
    }

    @Test fun twoSidesOfAFightKeepTheirOrder() {
        val both = Who.join(Who.company("Ally Co"), Who.company("Random Sums"))
        assertEquals("c:Ally Co\nc:Random Sums", both)
        assertEquals(listOf(Who.Ref.Company("Ally Co"), Who.Ref.Company("Random Sums")), Who.parseAll(both))
        assertEquals(Who.Ref.Company("Ally Co"), Who.parse(both)) // parse is the first one
        assertEquals(listOf(Who.Ref.Company("Ally Co"), Who.Ref.Faction("belt_compact")), Who.parseAll(Who.join(Who.company("Ally Co"), Who.faction("belt_compact"))))
        assertEquals("c:Solo", Who.join("", Who.company("Solo"), "")) // an unknown side is dropped
        assertEquals(emptyList<Who.Ref>(), Who.parseAll(""))
    }

    @Test fun aDefaultAlertHasNoWho() {
        val a = Alert("k", Priority.NORMAL, "t", "x", 1.0, 1L, "key", "src", "topic")
        assertEquals("", a.who)
    }
}

class NavyLogoTest {
    @org.junit.Test fun aNavyIsMatchedToItsAllianceByNavyOfNotByTheTag() {
        val companies = """{"companies":[{"id":88,"name":"[SOLHQ] Navy","kind":"navy","navyOf":1},{"id":42,"name":"UEG Navy","kind":"navy","navyOf":null},{"id":93,"name":"[OO] Navy","navyOf":6}]}"""
        val alliances = """{"alliances":[{"id":1,"tag":"SOLO","logo":"5000005600000005550000675"},{"id":6,"tag":"OO","logo":"11111111111bbb11111111222"}]}"""
        val m = GameLogo.navyLogos(GameLogo.navyOfFrom(companies), GameLogo.allianceLogosById(alliances))
        org.junit.Assert.assertEquals(setOf("[SOLHQ] Navy", "[OO] Navy"), m.keys)
        org.junit.Assert.assertTrue(GameLogo.isSaved(m["[SOLHQ] Navy"]))
    }

    @org.junit.Test fun aPlayerNavyGetsItsAllianceLogoUnderTheNavyName() {
        val body = """{"alliances":[{"id":6,"name":"Olympus Orbital","tag":"OO","logo":"11111111111bbb11111111222"},{"id":9,"name":"No Logo","tag":"NL","logo":null}]}"""
        val m = GameLogo.navyLogosFrom(body)
        org.junit.Assert.assertEquals(setOf("[OO] Navy"), m.keys)
        org.junit.Assert.assertTrue(GameLogo.isSaved(m["[OO] Navy"]))
    }
}
