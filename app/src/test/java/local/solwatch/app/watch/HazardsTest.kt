package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class HazardsTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)
    private val causes = mapOf("flare" to "a solar flare", "dust" to "a dust storm", "jovian" to "a radiation storm in Jupiter's belts")

    private fun ctx(
        places: Set<String> = setOf("LEO", "ganymede/b"), techs: Set<String> = emptySet(), safe: Map<Long, Long?> = emptyMap(),
        allies: Set<Long> = setOf(7L),
    ) = HazardContext(
        me = 2L, allies = allies, ourPlaces = places, missionNames = mapOf(539L to "Ravine II-3"), knownTechs = techs, safeMode = safe,
        placeNames = mapOf("ganymede" to "Ganymede", "mars/d" to "Mars D"), allyNames = mapOf(7L to "Orion Industries"),
    )

    private fun inc(id: Long, hazard: String = "flare", start: Double, end: Double = start + 1.0, size: String = "minor") =
        HazardIncident(id, hazard, start - 3.0, start, end, size)

    private fun state(incidents: List<HazardIncident> = emptyList(), damage: List<HazardDamageRow> = emptyList(), debris: List<DebrisField> = emptyList()) =
        DefenseState(causes, incidents, damage, debris)

    private fun hit(id: Long, company: Long, kind: String = "mission", day: Double = 12_000.5, deadline: Double? = 12_200.0, mission: Long? = 539L, place: String = "ganymede") =
        HazardDamageRow(id, "flare", kind, mission, company, place, day, deadline)

    @Test
    fun aFlareForecastIsTheFirstNoticeThreeHoursAheadWithTheStormRating() {
        val w = HazardWatcher()
        val a = w.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_000.0)).single()
        assertEquals("hazard_flare_forecast", a.kind)
        assertEquals("Solar flare forecast", a.title)
        assertEquals("Hazards", a.topic)
        assertTrue(a.text, a.text.startsWith("Lands in 3h 0m. Lasts about 1 hour. Proton storm rating: S1 minor."))
        assertTrue(a.text, a.text.contains("autonomous safe-mode computer"))
        assertTrue("announced once", w.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_000.5)).isEmpty())
    }

    @Test
    fun whenItLandsThereIsAQuietNoteWithTheSafeModeCount() {
        val w = HazardWatcher()
        w.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_000.0))
        assertTrue(w.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_002.9)).isEmpty())
        val a = w.update(state(listOf(inc(1, start = 12_003.0))), ctx(safe = mapOf(10L to 1L, 11L to 1L, 12L to null)), clock, at(12_003.1)).single()
        assertEquals("hazard_arrived", a.kind)
        assertTrue(a.text, a.text.contains("2 of your craft are in safe mode for it."))
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel("hazard_arrived"))
        assertTrue("once", w.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_003.5)).isEmpty())
    }

    @Test
    fun theFirstLookSaysNothingAboutWhatAlreadyStartedButStillAnnouncesAForecastNotYetLanded() {
        val started = HazardWatcher().update(state(listOf(inc(1, start = 11_999.0))), ctx(), clock, at(12_000.0))
        assertTrue(started.isEmpty())
        val upcoming = HazardWatcher().update(state(listOf(inc(2, "jovian", start = 12_002.0))), ctx(), clock, at(12_000.0)).single()
        assertEquals("hazard_forecast", upcoming.kind)
        assertEquals("Jupiter radiation storm forecast", upcoming.title)
        assertTrue(upcoming.text, upcoming.text.contains("radiation shields"))
    }

    @Test
    fun aDustStormIsOnlyAnnouncedWhenWeHaveMarsOutposts() {
        val dust = state(listOf(inc(3, "dust", start = 12_002.0)))
        assertTrue(HazardWatcher().update(dust, ctx(), clock, at(12_000.0)).isEmpty())
        val a = HazardWatcher().update(dust, ctx(places = setOf("mars/d")), clock, at(12_000.0)).single()
        assertTrue(a.text, a.text.contains("not dust-sealed make less: Mars D."))
        val sealed = HazardWatcher().update(dust, ctx(places = setOf("mars/d"), techs = setOf("dust_sealing")), clock, at(12_000.0)).single()
        assertTrue(sealed.text, sealed.text.contains("We know dust sealing") && !sealed.text.contains("are dust-sealed"))
    }

    @Test
    fun ourDamageIsOneAlertWithARealTimeDeadlineAndOthersAreIgnored() {
        val w = HazardWatcher()
        w.update(state(damage = listOf(hit(1, 2))), ctx(), clock, at(12_000.0)) // first look: recorded
        val out = w.update(state(damage = listOf(hit(1, 2), hit(2, 2, mission = 539), hit(3, 99), hit(4, 98))), ctx(), clock, at(12_001.0))
        val a = out.single()
        assertEquals("hazard_damage", a.kind)
        assertEquals("Damaged by a solar flare", a.title)
        assertTrue(a.text, a.text.startsWith("Your craft Ravine II-3 at Ganymede was damaged by a solar flare. Repair it within "))
        assertTrue(a.text, a.text.endsWith(" or it is lost."))
        assertFalse("no real-time year in the text", a.text.contains("2037"))
    }

    @Test
    fun anOutpostHitStopsProductionWithoutALossThreat() {
        val w = HazardWatcher()
        w.update(state(), ctx(), clock, at(12_000.0))
        val a = w.update(state(damage = listOf(hit(5, 2, kind = "outpost", mission = null, place = "mars/d", deadline = 12_010.0))), ctx(), clock, at(12_001.0)).single()
        assertTrue(a.text, a.text.startsWith("Your outpost at Mars D was hit by a solar flare: its mines and plants make nothing for "))
        assertTrue(a.text, a.text.endsWith("then work again on their own."))
        assertFalse(a.text.contains("lost"))
    }

    @Test
    fun anAllyHitIsAQuietLineAndNamesTheAlly() {
        val w = HazardWatcher()
        w.update(state(), ctx(), clock, at(12_000.0))
        val out = w.update(state(damage = listOf(hit(6, 7, mission = 1), hit(7, 7, mission = 2))), ctx(), clock, at(12_001.0))
        val a = out.single()
        assertEquals("hazard_damage_ally", a.kind)
        assertEquals("Orion Industries x2: damaged by solar flare.", a.text)
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel("hazard_damage_ally"))
    }

    @Test
    fun repairDeadlinesAreCountedDownAndTheLastMarksAreLoud() {
        val w = HazardWatcher()
        val deadline = 12_100.0
        fun look(day: Double) = w.update(state(damage = listOf(hit(1, 2, deadline = deadline))), ctx(), clock, at(day))
        assertTrue("first look: 100 h left, nothing", look(12_000.0).isEmpty())
        assertTrue("80 h left, before the first mark", look(12_020.0).isEmpty())
        val a = look(12_030.0).single() // 70 h left: crossed the 72 h mark
        assertEquals("hazard_repair_due", a.kind)
        assertTrue(a.text, a.text.contains("Repair it or it is lost."))
        assertTrue("same mark, once", look(12_031.0).isEmpty())
        val early = look(12_078.0).single() // 22 h left: crossed the 24 h mark, still Gentle (d37)
        assertEquals("hazard_repair_due", early.kind)
        val soon = look(12_090.0).single() // 10 h left: crossed the 12 h mark
        assertEquals("hazard_repair_due_soon", soon.kind)
        assertEquals(Priority.URGENT, soon.priority)
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("hazard_repair_due_soon"))
        // repaired: it leaves the list and the countdown stops
        assertTrue(w.update(state(), ctx(), clock, at(12_092.0)).isEmpty())
        assertTrue(w.repairsDue().isEmpty())
    }

    @Test
    fun aRepairNameThatArrivesLaterReplacesThePlaceholder() {
        val w = HazardWatcher()
        val noNames = ctx().copy(missionNames = emptyMap())
        w.update(state(damage = listOf(hit(1, 2, deadline = 12_100.0))), noNames, clock, at(12_000.0))
        assertEquals("mission #539", w.repairsDue().single().name)
        w.update(state(damage = listOf(hit(1, 2, deadline = 12_100.0))), ctx(), clock, at(12_001.0))
        assertEquals("Ravine II-3", w.repairsDue().single().name)
    }

    @Test
    fun theCalendarGetsOurRepairDeadlinesOnly() {
        val w = HazardWatcher()
        w.update(state(damage = listOf(hit(1, 2, deadline = 12_100.0), hit(2, 99, deadline = 12_100.0))), ctx(), clock, at(12_000.0))
        val due = w.repairsDue()
        assertEquals(listOf(1L), due.map { it.id })
        val e = Calendar.build(clock, at(12_000.0), null, null, TechNames(), repairs = due).single { it.id == "repair:1" }
        assertEquals("ours", e.kind)
        assertEquals("Repair deadline: Ravine II-3", e.title)
        assertEquals(CalendarSource.DEFENSE, CalendarBook.sourceOf(e))
    }

    @Test
    fun aNewDebrisFieldIsAnnouncedOnlyWithAPresenceInLowEarthOrbit() {
        val f = DebrisField("11", "debris from a failed launch", 12_000.0, 12_100.0, 0.5, 4L)
        val w = HazardWatcher()
        assertTrue("first look is silent", w.update(state(), ctx(), clock, at(12_000.0)).isEmpty())
        val a = w.update(state(debris = listOf(f)), ctx(), clock, at(12_001.0)).single()
        assertEquals("debris_field", a.kind)
        assertTrue(a.text, a.text.startsWith("Debris from a failed launch."))
        val w2 = HazardWatcher()
        w2.update(state(), ctx(places = setOf("ganymede/b")), clock, at(12_000.0))
        assertTrue(w2.update(state(debris = listOf(f)), ctx(places = setOf("ganymede/b")), clock, at(12_001.0)).isEmpty())
    }

    @Test
    fun aTimerIsSetForTheNextLandingAndStateSurvivesARestart() {
        val w = HazardWatcher()
        w.update(state(listOf(inc(1, start = 12_003.0)), damage = listOf(hit(1, 2, deadline = 12_100.0))), ctx(), clock, at(12_000.0))
        assertEquals(at(12_003.0) + 2_000, w.nextDueMs(clock, at(12_000.0)))
        val back = HazardWatcher.restore(w.snapshotJson())
        assertEquals(w.nextDueMs(clock, at(12_000.0)), back.nextDueMs(clock, at(12_000.0)))
        assertTrue("already announced after a restart", back.update(state(listOf(inc(1, start = 12_003.0))), ctx(), clock, at(12_001.0)).isEmpty())
        assertTrue(HazardWatcher.restore("garbage").update(state(), ctx(), clock, at(12_000.0)).isEmpty())
        assertTrue(HazardWatcher().update(state(listOf(inc(1, start = 12_003.0))), ctx(), null, 0L).isEmpty())
    }

    @Test
    fun kindsAreRegisteredAndTheRealSavedReplyParses() {
        for (id in listOf("hazard_flare_forecast", "hazard_forecast", "hazard_arrived", "hazard_damage", "hazard_repair_due", "hazard_repair_due_soon", "hazard_damage_ally", "debris_field")) {
            assertTrue(id, AlertKinds.all.any { it.id == id && it.category == "Hazards" })
        }
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("hazard_flare_forecast"))
        val f = File("../../prototype/samples/defense.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val s = DefenseParse.parse(f.readText())
        assertEquals(7, s.causes.size)
        assertEquals("a solar flare", s.causes["flare"])
        val i = s.incidents.single()
        assertEquals("flare", i.hazardId)
        assertEquals("minor", i.size)
        assertEquals(12_155.0, i.startDay!!, 0.001)
        assertEquals(188, s.damage.size)
        assertNotNull(s.damage.first().deadlineDay)
        // a quiet first look at the real reply: its flare started long before "now" in this test clock
        val w = HazardWatcher()
        val c = GameClock(1_800_000_000_000L, 12_160.0, 24.0)
        assertTrue(w.update(s, ctx(), c, c.realMsFor(12_160.0)).isEmpty())
    }

    @Test
    fun theCardListsARepairDeadlineWithinAWeekAmberThenRedInTheLastDay() {
        val w = HazardWatcher()
        // timeScale 24: one game day is one real hour, so 168 game days is a real week
        w.update(state(damage = listOf(hit(1, 2, deadline = 12_100.0))), ctx(), clock, at(12_000.0))
        assertTrue("100 hours away: amber", w.attentionLines(clock, at(12_000.0)).single().amber)
        val soon = w.attentionLines(clock, at(12_090.0)).single()
        assertEquals("10 hours away: red", false, soon.amber)
        assertEquals("repair:1", soon.id)
        assertTrue("passed: gone", w.attentionLines(clock, at(12_101.0)).isEmpty())
        val far = HazardWatcher()
        far.update(state(damage = listOf(hit(1, 2, deadline = 12_400.0))), ctx(), clock, at(12_000.0))
        assertTrue("more than a week away: not listed", far.attentionLines(clock, at(12_000.0)).isEmpty())
        assertTrue(w.attentionLines(null, at(12_000.0)).isEmpty())
    }
}
