package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Combat alerts say who fought: us, an ally or the navy; wrecks of one battle are one alert; open space reads as words. */
class CombatAlertsTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)
    private val me = 22L
    private val ally = 60L
    private val rival = 5L
    private val deep = "pt:sun:2.541:79.17:0.455"

    private fun ctx() = CombatContext(
        me, setOf(me, ally, 93L), setOf("ganymede/b"), setOf("corvette", "cruiser"),
        mapOf("corvette" to "Corvette", "asat" to "Asat", "cruiser" to "Cruiser"), mapOf("ganymede/b" to "Ganymede base"), emptyMap(),
        mapOf(me to "Our Co", ally to "Ally Co", rival to "Maeldel Logistics and Services", 93L to "[AC] Navy"), false,
    )

    private fun map(battles: String = "[]", wrecks: String = "[]", engagements: String = "[]") = CombatParse.fleetMap(
        """{"fleetMoves":[],"battles":$battles,"wrecks":$wrecks,"engagements":$engagements,"sieges":[]}""",
    )

    private fun wreck(id: Int, owner: Long, battle: Int = 6, place: String = deep) =
        """{"id":$id,"placeId":"$place","unitId":"corvette","ownerId":$owner,"battleId":$battle}"""

    private val battle6 = """[{"id":6,"day":12099.0,"placeId":"$deep","attackerId":$ally,"defenderId":$rival,"attackerLosses":{"corvette":9},"defenderLosses":{"asat":2,"cruiser":1},"seized":false}]"""

    @Test fun openSpaceIsWordsAndNamedPlacesAreUntouched() {
        assertEquals("open space near the Sun", openSpace(deep))
        assertEquals("open space near Jupiter", openSpace("pt:jupiter:1:2:3"))
        assertEquals("in open space near the Sun", placeWhere(deep, emptyMap()))
        assertEquals("at Ganymede base", placeWhere("ganymede/b", mapOf("ganymede/b" to "Ganymede base")))
        assertEquals("a site id with no game name becomes the body name and letter", "Patientia A (asteroid)", placeText("patientia/a", emptyMap()))
    }

    @Test fun anAlliedBattleNamesWhoFoughtAndWhatEachSideLostAndIsNotUrgent() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now) // baseline
        val a = w.update(map(battles = battle6), ctx(), clock, now)
        assertEquals(listOf("battle_ally"), a.map { it.kind })
        assertEquals(Priority.NORMAL, a[0].priority)
        assertEquals("Allied battle", a[0].title)
        assertEquals(
            "Ally Co (ally) attacked Maeldel Logistics and Services in open space near the Sun. The attackers lost 9 Corvette; the defenders lost 2 Asat, 1 Cruiser.",
            a[0].text,
        )
        assertEquals("c:Ally Co\nc:Maeldel Logistics and Services", a[0].who) // d41: attacker first, then defender
    }

    @Test fun aBattleWeAreInIsStillUrgentAndSaysUs() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        val b = """[{"id":7,"day":12099.0,"placeId":"ganymede/b","attackerId":$rival,"defenderId":$me,"attackerLosses":{},"defenderLosses":{"corvette":1}}]"""
        val a = w.update(map(battles = b), ctx(), clock, now)
        assertEquals(listOf("battle_ours"), a.map { it.kind })
        assertEquals(Priority.URGENT, a[0].priority)
        assertTrue(a[0].text, a[0].text.startsWith("Maeldel Logistics and Services attacked us at Ganymede base."))
        assertTrue(a[0].text, a[0].text.contains("The defenders lost 1 Corvette."))
    }

    @Test fun sevenWrecksOfOneBattleAreOneAlertThatNamesTheOwner() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        val wrecks = "[" + (1..7).joinToString(",") { wreck(it, ally) } + "]"
        val a = w.update(map(wrecks = wrecks), ctx(), clock, now)
        assertEquals(listOf("wreck_ally"), a.map { it.kind })
        assertEquals(Priority.NORMAL, a[0].priority)
        assertEquals("7 Corvette of Ally Co (ally) were wrecked in open space near the Sun (battle 6).", a[0].text)
        assertEquals("c:Ally Co", a[0].who)
        assertTrue("not again", w.update(map(wrecks = wrecks), ctx(), clock, now).isEmpty())
    }

    @Test fun ourOwnWrecksAreUrgentAndSayOurs() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        val a = w.update(map(wrecks = "[${wreck(1, me, place = "ganymede/b")}]"), ctx(), clock, now)
        assertEquals(listOf("combat_ours"), a.map { it.kind })
        assertEquals(Priority.URGENT, a[0].priority)
        assertEquals("1 Corvette ours was wrecked at Ganymede base (battle 6).", a[0].text)
    }

    @Test fun wrecksOfTwoBattlesOrTwoOwnersAreTwoAlerts() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        val a = w.update(map(wrecks = "[${wreck(1, ally, 6)},${wreck(2, ally, 8)},${wreck(3, 93L, 6)}]"), ctx(), clock, now)
        assertEquals(3, a.size)
        assertEquals(3, a.map { it.key }.toSet().size)
    }

    @Test fun aWreckOfSomeoneElseIsIgnored() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        assertTrue(w.update(map(wrecks = "[${wreck(1, rival)}]"), ctx(), clock, now).isEmpty())
    }

    @Test fun anAlliedFightUnderWayNamesTheAllyAndTheKindsAreAllies() {
        val w = CombatWatcher()
        w.update(map(), ctx(), clock, now)
        val a = w.update(map(engagements = """[{"id":3,"placeId":"ganymede/b","attackerId":$ally,"defenderId":$rival}]"""), ctx(), clock, now)
        assertEquals(listOf("combat_ally"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.contains("Ally Co (ally)") && a[0].text.contains("at Ganymede base"))
        for (k in listOf("battle_ally", "wreck_ally", "combat_ally")) {
            assertEquals("Allies", AlertKinds.info(k)!!.category)
            assertEquals(NotifyLevel.SILENT, NotifyPolicy(categories = mapOf("Combat" to NotifyLevel.GENTLE)).levelFor(Alert(k, Priority.NORMAL, "t", "x", 0.0, 1L, k, "s", "Combat")))
        }
        assertFalse(AlertKinds.info("battle_ours")!!.category == "Allies")
    }
}
