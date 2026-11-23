package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import local.solwatch.app.data.ok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnoreTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)
    private val names = mapOf(51L to "Rival Co", 93L to "[OO] Navy")

    // ---- the list itself ----

    @Test
    fun whatTheUserTypesIsTidiedAndDuplicatesAndEmptyEntriesAreRefused() {
        assertEquals("Rival Co", IgnoreSettings.clean("   Rival    Co  "))
        assertNull(IgnoreSettings.clean("   "))
        assertEquals(60, IgnoreSettings.clean("x".repeat(100))!!.length)
        val l = IgnoreSettings.added(IgnoreSettings.added(emptyList(), "#93"), "  #93 ")
        assertEquals(listOf("#93"), l)
        assertEquals("a duplicate in other capitals is refused", listOf("Rival Co"), IgnoreSettings.added(listOf("Rival Co"), "rival co"))
        assertEquals(listOf("a"), IgnoreSettings.added(listOf("a"), "  "))
        val full = (1..IgnoreSettings.MAX_ENTRIES).map { "c$it" }
        assertEquals("the list is capped", full, IgnoreSettings.added(full, "one more"))
    }

    @Test
    fun aCompanyMatchesByNumberWithOrWithoutTheHashOrByNameAnyCapitals() {
        val s = IgnoreSettings(companies = listOf("#93", "51", "rival co", "Unknown Corp"))
        assertTrue(s.companyIgnored(93, names))
        assertTrue(s.companyIgnored(51, names))
        assertTrue("by name too, whichever way", IgnoreSettings(companies = listOf("RIVAL CO")).companyIgnored(51, names))
        assertFalse(s.companyIgnored(7, names))
        assertFalse("a name that nobody has", IgnoreSettings(companies = listOf("Unknown Corp")).companyIgnored(7, names))
        assertFalse("a number is a number, not part of a name", IgnoreSettings(companies = listOf("#9")).companyIgnored(93, names))
        assertFalse(IgnoreSettings().companyIgnored(93, names))
    }

    @Test
    fun aPlaceMatchesByIdOrName() {
        val s = IgnoreSettings(places = listOf("ganymede/b", "luna base"))
        val place = mapOf("ganymede/b" to "Ganymede base", "luna/a" to "Luna Base")
        assertTrue(s.placeIgnored("ganymede/b", place))
        assertTrue(s.placeIgnored("luna/a", place))
        assertFalse(s.placeIgnored("callisto/b", place))
    }

    @Test
    fun chatMuteMatchesBySpeakerNumberOrName() {
        val s = IgnoreSettings(chatCompanies = listOf("#51", "Loud Guy"))
        assertTrue(s.chatMuted(51, "Rival Co"))
        assertTrue(s.chatMuted(8, "loud guy"))
        assertFalse(s.chatMuted(9, "Quiet Gal"))
    }

    @Test
    fun theListSurvivesSavingAndADamagedOneGivesTheDefaults() {
        val s = IgnoreSettings(listOf("#93", "Rival Co"), listOf("ganymede/b"), earthMoon = false, chatCompanies = listOf("Loud Guy"))
        assertEquals(s, IgnoreSettings.fromJson(s.toJson()))
        assertEquals(IgnoreSettings(), IgnoreSettings.fromJson(null))
        assertEquals(IgnoreSettings(), IgnoreSettings.fromJson("{ broken"))
        assertTrue("Earth and Moon ignored by default", IgnoreSettings().earthMoon)
        assertEquals(listOf("a"), IgnoreSettings.fromJson("""{"companies":["a","A","  ",""]}""").companies)
    }

    // ---- what it does to combat ----

    private fun ctx(ignore: IgnoreSettings, marked: Boolean = false) = CombatContext(
        myId = 22, friends = setOf(22L), ourPlaces = setOf("ganymede/b", "LEO"), warUnits = setOf("cruiser"),
        unitNames = mapOf("cruiser" to "Cruiser"), placeNames = mapOf("ganymede/b" to "Ganymede base", "LEO" to "Low Earth orbit"),
        placeBodies = mapOf("LEO" to "earth", "ganymede/b" to "ganymede"), companyNames = names, marked = marked, ignore = ignore,
    )

    private fun fleets(id: Int, company: Int, to: String, battles: String = "[]") = CombatParse.fleetMap(
        """{"fleetMoves":[{"id":$id,"companyId":$company,"fromId":"x","toId":"$to","units":{"cruiser":2},"departDay":12099.0,"arriveDay":12103.0}],"battles":$battles,"sieges":[],"engagements":[],"wrecks":[]}""",
    )

    @Test
    fun anIgnoredCompanyByNumberOrNameNeverRaisesAnIncomingAlert() {
        for (entry in listOf("#51", "51", "Rival Co")) {
            val w = CombatWatcher()
            assertTrue(entry, w.update(fleets(1, 51, "ganymede/b"), ctx(IgnoreSettings(companies = listOf(entry))), clock, now).isEmpty())
        }
        assertEquals("another company still does", 1, CombatWatcher().update(fleets(1, 52, "ganymede/b"), ctx(IgnoreSettings(companies = listOf("#51"))), clock, now).size)
    }

    @Test
    fun unIgnoringAnAlreadyIncomingFleetAnnouncesItThen() {
        val w = CombatWatcher()
        assertTrue(w.update(fleets(1, 51, "ganymede/b"), ctx(IgnoreSettings(companies = listOf("#51"))), clock, now).isEmpty())
        assertEquals(1, w.update(fleets(1, 51, "ganymede/b"), ctx(IgnoreSettings()), clock, now + 60_000).size)
    }

    @Test
    fun anIgnoredPlaceNeverRaisesAnIncomingAlert() {
        assertTrue(CombatWatcher().update(fleets(1, 51, "ganymede/b"), ctx(IgnoreSettings(places = listOf("Ganymede base"))), clock, now).isEmpty())
    }

    @Test
    fun theEarthAndMoonRuleCanBeSwitchedOffAndThenEarthSpaceAlertsLikeAnyOtherPlace() {
        assertTrue(CombatWatcher().update(fleets(1, 51, "LEO"), ctx(IgnoreSettings()), clock, now).isEmpty())
        val a = CombatWatcher().update(fleets(1, 51, "LEO"), ctx(IgnoreSettings(earthMoon = false)), clock, now)
        assertEquals(1, a.size)
        assertFalse("no 'marked hostile' note: it is simply a normal alert", a[0].text.contains("marked hostile"))
    }

    @Test
    fun battlesInvolvingUsAreNeverIgnoredEvenIfTheAttackerIsOnTheList() {
        val w = CombatWatcher()
        val ig = IgnoreSettings(companies = listOf("#51"))
        w.update(fleets(1, 51, "x"), ctx(ig), clock, now)
        val a = w.update(fleets(1, 51, "x", battles = """[{"id":9,"day":12099.0,"placeId":"ganymede/b","attackerId":51,"defenderId":22}]"""), ctx(ig), clock, now)
        assertEquals(listOf("battle_ours"), a.map { it.kind })
    }

    // ---- what it does to chat ----

    @Test
    fun aMutedChatterIsSkippedButTheirMessagesStillAdvanceSoNothingDumpsLater() {
        val w = ChatWatcher()
        fun msg(id: Long, company: Long, name: String) = ChatMessage(id, "global", company, name, "hello $id", 1L)
        val mute = IgnoreSettings(chatCompanies = listOf("#5"))
        val isMuted = { m: ChatMessage -> mute.chatMuted(m.companyId, m.companyName) }
        w.update(listOf(msg(1, 6, "Other")), 22, true, true, null, isMuted)
        val a = w.update(listOf(msg(1, 6, "Other"), msg(2, 5, "Loud Guy"), msg(3, 6, "Other")), 22, true, true, null, isMuted)
        assertEquals(listOf("hello 3"), a.map { it.text })
        assertTrue(w.update(listOf(msg(2, 5, "Loud Guy"), msg(3, 6, "Other")), 22, true, true, null).isEmpty())
    }

    // ---- through the runner ----

    @Test
    fun theRunnerAppliesTheListToCombatAndChat() {
        val s = Setup()
        s.game.company = """{"queues":[],"sustainment":[{"placeId":"ganymede/b"}]}"""
        var map = """{"fleetMoves":[{"id":1,"companyId":51,"fromId":"x","toId":"ganymede/b","units":{"cruiser":2},"departDay":12000.0,"arriveDay":12003.0}],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}"""
        s.game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":22}""")
                "/alliance" -> ok("""{"alliance":{"members":[{"companyId":22,"name":"Us"}]},"hostileMarks":[]}""")
                "/reference/military" -> ok("""{"military":{"cruiser":{"id":"cruiser","name":"Cruiser","role":"combat"}}}""")
                "/reference/places" -> ok("""{"places":[{"id":"ganymede/b","name":"Ganymede base","bodyId":"ganymede"}]}""")
                "/fleets" -> ok("""{"engagementOrders":[],"duels":[],"ourSieges":[]}""")
                "/fleets/map" -> ok(map)
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.FLEETS_MAP to 30))
        s.runner.ignore = IgnoreSettings(companies = listOf("#51"))
        assertTrue(s.runner.step(set).alerts.isEmpty())
        s.runner.ignore = IgnoreSettings()
        s.advance(31_000)
        assertEquals("un-ignored: announced", listOf("incoming_fleet"), s.runner.step(set).alerts.map { it.kind })
        map = map.replace("\"id\":1,", "\"id\":2,")
        s.runner.ignore = IgnoreSettings(places = listOf("ganymede/b"))
        s.advance(31_000)
        assertTrue("a new fleet to an ignored place", s.runner.step(set).alerts.isEmpty())
    }
}
