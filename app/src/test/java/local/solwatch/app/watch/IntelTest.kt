package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntelTest {
    private val clock = GameClock(1_000_000_000L, 12000.0, 24.0) // 1 game day = 1 real hour
    private val now = 1_000_000_000L
    private val names = mapOf(1L to "Us", 15L to "Random Sums", 42L to "UEG Navy", 67L to "Dynamics Reaction")
    private val kinds = mapOf(42L to "navy")
    private val units = mapOf("corvette" to "Corvette", "cruiser" to "Cruiser")
    private val places = mapOf("leo" to "LEO", "mars" to "Mars high")

    private val body = """{"fleetMoves":[
      {"id":1,"companyId":42,"fromId":"leo","toId":"mars","units":{"cruiser":2},"departDay":12000.0,"arriveDay":12002.0},
      {"id":2,"companyId":15,"fromId":"mars","toId":"leo","units":{"corvette":1},"departDay":12000.0,"arriveDay":12001.0},
      {"id":3,"companyId":15,"fromId":"mars","toId":"leo","units":{"corvette":1},"departDay":11990.0,"arriveDay":11995.0},
      {"id":4,"companyId":1,"fromId":"mars","toId":"leo","units":{"corvette":1},"departDay":12000.0,"arriveDay":12001.0}],
     "unitBuilds":[
      {"id":9,"companyId":67,"placeId":"leo","unitId":"cruiser","count":2,"startDay":11990.0,"readyDay":12005.0},
      {"id":10,"companyId":67,"placeId":"leo","unitId":"corvette","count":1,"startDay":11990.0,"readyDay":12003.0},
      {"id":11,"companyId":88,"placeId":"leo","unitId":"cruiser","count":1,"startDay":9999961.0,"readyDay":10000000.0,"waiting":true},
      {"id":12,"companyId":1,"placeId":"leo","unitId":"cruiser","count":1,"startDay":11990.0,"readyDay":12009.0}],
     "fleets":[{"companyId":15,"placeId":"mars","units":{"corvette":1}},{"companyId":67,"placeId":"leo","units":{"cruiser":2,"corvette":1},"hulks":{"cruiser":9}},
               {"companyId":1,"placeId":"leo","units":{"cruiser":9}},{"companyId":42,"placeId":"leo","units":{}}],
     "battles":[{"id":6,"day":11999.0,"placeId":"mars","attackerId":67,"defenderId":15,"seized":false},
                {"id":7,"day":11980.0,"placeId":"leo","attackerId":15,"defenderId":67}]}"""

    private fun view() = Intel.build(body, 1L, names, kinds, units, places, clock, now)

    @Test fun buildsAreSortedByReadyTimeOurOwnAreLeftOutAndAPlaceholderIsQueued() {
        val b = view().building
        assertEquals(listOf("1 Corvette", "2 Cruiser", "1 Cruiser"), b.map { it.text.substringBefore(" at ").substringBefore(" in ") })
        assertEquals(clock.realMsFor(12003.0), b[0].timeMs)
        assertNull(b[2].timeMs)
        assertEquals("queued", b[2].extra)
        assertEquals("Company #88", b[2].company)
    }

    @Test fun movesSkipOursAndLandedOnesAndSplitNpcFromCorps() {
        val m = view().moving
        assertEquals(listOf("Random Sums", "UEG Navy"), m.map { it.company })
        assertEquals(listOf(false, true), m.map { it.npc })
        assertEquals("1 Corvette, Mars high to LEO", m[0].text)
    }

    @Test fun parkedFleetsAreBiggestFirstSkipOursAndEmptyOnes() {
        val p = view().parked
        assertEquals(listOf("Dynamics Reaction", "Random Sums"), p.map { it.company })
        assertEquals("3 ships", p[0].extra)
        assertEquals("1 ship", p[1].extra)
        assertEquals("2 Cruiser, 1 Corvette at LEO", p[0].text)
    }

    @Test fun everyRowKeepsThePlaceItCanOpenOnTheMap() {
        val v = view()
        assertEquals("leo", v.building[0].placeId)
        assertEquals("leo", v.moving[0].placeId) // a move opens its destination
        assertEquals("mars", v.fights[0].placeId)
        assertEquals("leo", v.parked[0].placeId)
        assertEquals(v, Intel.parse(Intel.toJson(v)))
    }

    @Test fun theHomeCardCountsBuildsReadyWithinTheHourAndCorpsFleetsOnTheMove() {
        val c = Intel.homeCard(view(), now) // builds are ready 3 and 5 game days (hours) ahead, so none within the hour
        assertEquals("No rival builds ready within the hour · 1 Corps fleet moving", c.summary)
        assertEquals(listOf("Dynamics Reaction", "Dynamics Reaction", "Random Sums"), c.rows.map { it.company })
        val later = Intel.homeCard(view(), now + 3 * 3_600_000L - 1000)
        assertTrue(later.summary, later.summary.startsWith("1 rival build ready within the hour"))
        assertEquals("No fleet read saved yet.", Intel.homeCard(null, now).summary)
    }

    @Test fun aBuildThatDisappearsAfterItsReadyTimeIsRememberedAsFinishedAndOneThatVanishesEarlyIsNot() {
        val v1 = view()
        val (v1b, mem1) = Intel.remember(v1, null, now)
        assertTrue("nothing finished the first time", v1b.finished.isEmpty())
        // 6 hours on: both Dynamics Reaction builds (ready +3h and +5h) are gone from the feed
        val later = now + 6 * 3_600_000L
        val gone = v1.copy(building = v1.building.filter { it.company != "Dynamics Reaction" })
        val (v2, mem2) = Intel.remember(gone, mem1, later)
        assertEquals(2, v2.finished.size)
        assertEquals("Dynamics Reaction", v2.finished[0].company)
        assertTrue(v2.finished[0].timeMs!! > v2.finished[1].timeMs!!) // newest first
        // a build that vanishes long before its ready time is dropped quietly
        val (v3, _) = Intel.remember(gone, mem1, now + 3_600_000L)
        assertTrue(v3.finished.isEmpty())
        // kept for 3 days, then gone
        val (v4, _) = Intel.remember(gone, mem2, later + 4 * 24 * 3_600_000L)
        assertTrue(v4.finished.isEmpty())
        // the saved view keeps the finished list
        assertEquals(v2, Intel.parse(Intel.toJson(v2)))
    }

    @Test fun fightsAreNewestFirstAndNameBothSides() {
        val f = view().fights
        assertEquals(2, f.size)
        assertTrue(f[0].text, f[0].text.startsWith("Dynamics Reaction attacked Random Sums"))
    }

    @Test fun aNameEndingNavyIsNpcWhenTheCompanyListIsMissing() {
        assertTrue(Intel.isNpc(42, "UEG Navy", emptyMap()))
        assertEquals(false, Intel.isNpc(15, "Random Sums", emptyMap()))
    }

    @Test fun fourGroupsCorpsNaviesNpcAndHoldouts() {
        val k = mapOf(5L to "independent", 42L to "navy", 88L to Intel.PLAYER_NAVY, 97L to "pirate", 113L to "exchange")
        assertEquals(Intel.CORP, Intel.groupOf(15, "Random Sums", k))
        assertEquals(Intel.NPC, Intel.groupOf(42, "UEG Navy", k))
        assertEquals(Intel.NAVY, Intel.groupOf(88, "[SOLHQ] Navy", k))
        assertEquals(Intel.NPC, Intel.groupOf(97, "The Ashen Fleet", k))
        assertEquals(Intel.NPC, Intel.groupOf(113, "[UEG] Exchange", k))
        assertEquals(Intel.HOLDOUT, Intel.groupOf(5, "Maeldel Logistics and Services", k))
        assertEquals("Halcyon has no kind in the game's list: its name decides", Intel.NPC, Intel.groupOf(100, "Halcyon Arms Exchange", k))
        assertEquals(Intel.NPC, Intel.groupOf(100, "Halcyon Arms Exchange", emptyMap()))
    }

    @Test fun theCompanyListSplitsPlayerNaviesFromFactionNavies() {
        val body = """{"companies":[{"id":42,"name":"UEG Navy","kind":"navy","navyOf":null},{"id":88,"name":"[SOLHQ] Navy","kind":"navy","navyOf":1},
          {"id":5,"name":"Maeldel","kind":"independent"},{"id":15,"name":"Random Sums"}]}"""
        val k = CombatParse.companyKinds(body)
        assertEquals("navy", k[42L]); assertEquals(Intel.PLAYER_NAVY, k[88L]); assertEquals("independent", k[5L]); assertNull(k[15L])
    }

    @Test fun rowsCarryTheirGroupThroughSavingAndOldRowsFallBackToNpcOrCorp() {
        val nm = names + (5L to "Maeldel") + (88L to "[SOLHQ] Navy")
        val k = mapOf(5L to "independent", 88L to Intel.PLAYER_NAVY, 42L to "navy")
        val b = """{"fleets":[{"companyId":5,"placeId":"leo","units":{"cruiser":1}},{"companyId":88,"placeId":"leo","units":{"cruiser":1}},{"companyId":42,"placeId":"leo","units":{"cruiser":1}},{"companyId":15,"placeId":"leo","units":{"cruiser":1}}]}"""
        val v = Intel.build(b, 1L, nm, k, units, places, clock, now)
        assertEquals(mapOf("Maeldel" to Intel.HOLDOUT, "[SOLHQ] Navy" to Intel.NAVY, "UEG Navy" to Intel.NPC, "Random Sums" to Intel.CORP), v.parked.associate { it.company to it.group })
        assertEquals(v.parked.map { it.group }, Intel.parse(Intel.toJson(v))!!.parked.map { it.group })
        val old = """{"at":1,"parked":[{"id":42,"co":"UEG Navy","npc":true,"t":"x","ms":null},{"id":15,"co":"Random Sums","npc":false,"t":"y","ms":null}]}"""
        assertEquals(listOf(Intel.NPC, Intel.CORP), Intel.parse(old)!!.parked.map { it.group })
    }

    @Test fun lastConflictLineGivesTheRealDateOrIsQuietWhenSomethingJustHappened() {
        val z = java.time.ZoneId.of("UTC")
        val day = 24 * 3_600_000L
        val t = java.time.ZonedDateTime.of(2026, 12, 16, 15, 42, 0, 0, z).toInstant().toEpochMilli()
        val fight = IntelRow(1, "A", false, "x", t)
        assertEquals("Last conflict: 16 Dec, 3:42 PM (4d 18h ago)", Intel.lastConflictLine(listOf(fight), t + 4 * day + 18 * 3_600_000L, z))
        assertNull("a fight in the last 24 hours needs no line", Intel.lastConflictLine(listOf(fight), t + 3_600_000L, z))
        assertEquals("No conflicts seen yet", Intel.lastConflictLine(emptyList(), t, z))
        assertEquals("16 Dec, 3:42 PM", Intel.stamp(t, z))
    }

    @Test fun theViewSurvivesSavingAndLoading() {
        val v = view()
        val back = Intel.parse(Intel.toJson(v))
        assertNotNull(back)
        assertEquals(v, back)
        assertNull(Intel.parse("not json"))
    }

    @Test fun d53RowsLeadWithThePlaceThenTheStatusThenTheUnits() {
        val v = view()
        val move = v.moving.first { it.company == "UEG Navy" }
        assertEquals("LEO \u2192 Mars high", Intel.lead(move))
        assertEquals("2 Cruiser", move.units)
        assertTrue(Intel.status("move", move, now).startsWith("Lands in 2h"))
        val build = v.building.first { it.units == "1 Corvette" }
        assertEquals("LEO", Intel.lead(build))
        assertTrue(Intel.status("build", build, now).startsWith("Ready in 3h"))
        assertEquals("Queued", Intel.status("build", v.building.first { it.timeMs == null }, now))
        val park = v.parked.first { it.company == "Dynamics Reaction" }
        assertEquals("LEO", Intel.lead(park))
        assertEquals("2 Cruiser, 1 Corvette", park.units)
        assertEquals("Parked", Intel.status("park", park, now))
        val fight = v.fights.first()
        assertEquals("Mars high", Intel.lead(fight))
        assertEquals("Attacked Random Sums", fight.units)
        assertTrue(Intel.status("fight", fight, now).contains(" ago \u00b7 "))
    }

    @Test fun rowsSavedBeforeD53FallBackToTheirSentence() {
        val old = IntelRow(1, "A", false, "1 Cruiser at LEO", null)
        assertEquals("1 Cruiser at LEO", Intel.lead(old))
    }

    @Test fun placeIdsBecomeNamesAPlayerKnows() {
        val none = emptyMap<String, String>()
        assertEquals("Messalina A (asteroid)", placeText("messalina/a", none))
        assertEquals("Io (moon of Jupiter)", placeText("io", none))
        assertEquals("Io low orbit (moon of Jupiter)", placeText("seg/io:low", none))
        assertEquals("Mars high orbit", placeText("seg/mars:high", none))
        assertEquals("Callisto B (moon of Jupiter)", placeText("callisto/b", none))
        assertEquals("zzz/q", placeText("zzz/q", none))
        assertEquals("LEO", placeText("leo", mapOf("leo" to "LEO")))
    }

    @Test fun aCompanySiteReadsAsItsOwnersSiteAndTheLeadStartsWithACapital() {
        assertEquals("LEO, Dynamics Reaction's site", Intel.placeLine("leo/c67", places, names))
        assertEquals("Mars high", Intel.placeLine("mars", places, names))
        assertEquals("Open space near the Sun", Intel.lead(IntelRow(1, "A", false, "", null, place = "open space near the Sun")))
    }
}
