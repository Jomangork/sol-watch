package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d25: incoming fleets by the game's own rules (UEG Navy, Earth-fight day, branded) and the alliance's Rival / Friendly marks. */
class D46Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)

    private fun ctx(
        marked: Boolean = false, branded: Boolean = false, fightDay: Double? = null, marks: Map<Long, String> = emptyMap(),
    ) = CombatContext(
        myId = 22, friends = setOf(22L, 23L), ourPlaces = setOf("LEO", "luna/a", "mars/m", "ganymede/b"),
        warUnits = setOf("cruiser"), unitNames = mapOf("cruiser" to "Cruiser"),
        placeNames = mapOf("ganymede/b" to "Ganymede base", "luna/a" to "Lunar base"),
        placeBodies = mapOf("LEO" to "earth", "luna/a" to "moon", "mars/m" to "mars", "ganymede/b" to "ganymede"),
        companyNames = mapOf(42L to "UEG Navy", 112L to "[UEG] Navy", 51L to "Rival Co", 60L to "Pal Co", 61L to "Buddy Co", 70L to "Blocked Co", 80L to "Plain Co"),
        marked = marked, marks = marks, branded = branded, earthFightDay = fightDay,
    )

    private fun move(id: Int, company: Int, to: String, extra: String = "") =
        """{"id":$id,"companyId":$company,"fromId":"x","toId":"$to","units":{"cruiser":2},"departDay":12099.0,"arriveDay":12103.0$extra}"""

    private fun map(vararg moves: String) =
        CombatParse.fleetMap("""{"fleetMoves":[${moves.joinToString(",")}],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}""")

    // ---- the UEG Navy ----

    @Test
    fun theUegNavyIsQuietEverywhereUnlessWeAreBrandedOrMarkedHostile() {
        val m = map(move(1, 42, "ganymede/b"), move(2, 42, "luna/a"))
        assertTrue(CombatWatcher().update(m, ctx(fightDay = 12_050.0), clock, now).isEmpty())
        assertEquals(2, CombatWatcher().update(m, ctx(fightDay = 12_050.0, branded = true), clock, now).size)
        assertEquals(1, CombatWatcher().update(map(move(1, 42, "ganymede/b")), ctx(marked = true), clock, now).size)
    }

    @Test
    fun thePlayerAllianceNavyWithUegInItsNameStillAlerts() {
        val a = CombatWatcher().update(map(move(1, 112, "ganymede/b")), ctx(), clock, now)
        assertEquals(listOf("incoming_fleet"), a.map { it.kind })
        assertFalse(UegNavy.isIt(112, mapOf(112L to "[UEG] Navy")))
        assertTrue("found by #42 when the name is not known yet", UegNavy.isIt(42, emptyMap()))
        assertFalse("a renamed #42 is no longer the navy", UegNavy.isIt(42, mapOf(42L to "Someone Else")))
    }

    // ---- Earth and Moon space ----

    @Test
    fun earthAndMoonAreQuietBeforeTheFightDayAndAlertAfterIt() {
        val m = map(move(1, 51, "LEO"), move(2, 51, "luna/a"), move(3, 51, "mars/m"))
        assertEquals("only Mars before the fight day", listOf("incoming_fleet"), CombatWatcher().update(m, ctx(fightDay = 12_200.0), clock, now).map { it.kind })
        val after = CombatWatcher().update(m, ctx(fightDay = 12_050.0), clock, now)
        assertEquals(3, after.size)
        assertTrue(after[0].text, after[0].text.contains("costs them 25 UEG standing"))
        assertFalse("no Earth note for Mars", after[2].text.contains("UEG standing"))
    }

    @Test
    fun aFleetHeldQuietBeforeTheFightDayIsToldOnceFightingOpens() {
        val w = CombatWatcher()
        val m = map(move(1, 51, "luna/a"))
        assertTrue(w.update(m, ctx(fightDay = 12_100.5), clock, now).isEmpty())
        val later = clock.realMsFor(12_101.0)
        assertEquals(1, w.update(m, ctx(fightDay = 12_100.5), clock, later).size)
        assertTrue("and only once", w.update(m, ctx(fightDay = 12_100.5), clock, later + 60_000).isEmpty())
    }

    @Test
    fun brandedOrMarkedHostileMakesEarthSpaceUnsafeWithTheReasonSaid() {
        val b = CombatWatcher().update(map(move(1, 51, "LEO")), ctx(branded = true), clock, now)
        assertTrue(b[0].text, b[0].text.contains("branded terrorists"))
        val h = CombatWatcher().update(map(move(1, 51, "LEO")), ctx(marked = true), clock, now)
        assertTrue(h[0].text, h[0].text.contains("marked hostile"))
    }

    // ---- the alliance's marks ----

    @Test
    fun marksDecideTheWording() {
        val marks = mapOf(51L to "rival", 60L to "friendly", 61L to "ally", 70L to "blocked")
        val a = CombatWatcher().update(
            map(move(1, 51, "ganymede/b"), move(2, 60, "ganymede/b"), move(3, 61, "ganymede/b"), move(4, 70, "ganymede/b"), move(5, 80, "ganymede/b")),
            ctx(marks = marks), clock, now,
        )
        assertEquals(
            listOf("incoming_fleet", "friendly_fleet", "friendly_fleet", "incoming_fleet", "incoming_fleet"), a.map { it.kind },
        )
        assertEquals("Incoming fleet from a rival", a[0].title)
        assertTrue(a[0].text, a[0].text.contains("(marked Rival by our alliance)"))
        assertEquals(Priority.NORMAL, a[1].priority)
        assertEquals("blocked is an alarm like no mark", "Incoming fleet", a[3].title)
        assertEquals("Incoming fleet", a[4].title)
    }

    @Test
    fun aDarkFleetIsUrgentEvenWhenFriendlyMarked() {
        val a = CombatWatcher().update(map(move(1, 60, "ganymede/b", extra = ""","dark":true""")), ctx(marks = mapOf(60L to "friendly")), clock, now)
        assertEquals(1, a.size)
        assertEquals("Fleet running dark", a[0].title)
        assertEquals(Priority.URGENT, a[0].priority)
        assertTrue(a[0].text, a[0].text.contains("transponder off"))
    }

    @Test
    fun ourAllianceMembersStayAlliedWhateverTheMarks() {
        val a = CombatWatcher().update(map(move(1, 23, "ganymede/b", extra = ""","dark":true""")), ctx(marks = mapOf(23L to "rival")), clock, now)
        assertEquals(listOf("ally_fleet"), a.map { it.kind })
    }

    // ---- reading the replies ----

    @Test
    fun allianceStandingsAreReadAsMarks() {
        val a = CombatParse.alliance(
            """{"alliance":{"name":"Us","members":[{"companyId":22,"name":"Me"}],"standings":[
              {"subjectId":51,"subjectKind":"company","name":"Rival Co","tier":"rival"},
              {"subjectId":60,"subjectKind":"company","name":"Pal Co","tier":"Friendly"},
              {"subjectId":9,"subjectKind":"alliance","name":"Other","tier":"ally"},
              {"subjectId":22,"subjectKind":"company","name":"Renamed","tier":"ally"}]},"hostileMarks":[]}""",
        )
        assertEquals(mapOf(51L to "rival", 60L to "friendly", 22L to "ally"), a.marks)
        assertEquals("Rival Co", a.names[51L])
        assertEquals("a member's own name wins", "Me", a.names[22L])
        assertEquals(emptyMap<Long, String>(), CombatParse.alliance("""{"alliance":{"members":[]}}""").marks)
    }

    @Test
    fun theTerroristListIsReadInEitherShape() {
        assertFalse(CombatParse.branded("""{"terrorists":[]}""", 22))
        assertFalse(CombatParse.branded("""{}""", 22))
        assertTrue(CombatParse.branded("""{"terrorists":[22]}""", 22))
        assertTrue(CombatParse.branded("""{"terrorists":[{"companyId":22,"name":"Me"}]}""", 22))
        assertTrue(CombatParse.branded("""{"terrorists":[{"id":22}]}""", 22))
        assertFalse(CombatParse.branded("""{"terrorists":[{"companyId":5}, 7]}""", 22))
    }

    @Test
    fun theDarkFlagIsRead() {
        assertTrue(map(move(1, 51, "x", extra = ""","dark":true""")).moves[0].dark)
        assertFalse(map(move(1, 51, "x")).moves[0].dark)
    }

    // ---- the Needs you card ----

    @Test
    fun needsYouSkipsQuietAndFriendlyFleetsAndMarksRivalsAndDarkOnes() {
        val m = map(
            move(1, 42, "ganymede/b"), move(2, 51, "LEO"), move(3, 60, "ganymede/b"),
            move(4, 51, "ganymede/b"), move(5, 80, "ganymede/b", extra = ""","dark":true"""),
        )
        val lines = incomingFleetLines(m, ctx(marks = mapOf(51L to "rival", 60L to "friendly")), clock, now)
        assertEquals(2, lines.size)
        assertTrue(lines[0].text, lines[0].text.startsWith("Rival Co (Rival):"))
        assertTrue(lines[1].text, lines[1].text.startsWith("Plain Co (transponder off):"))
    }
}
