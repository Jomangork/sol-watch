package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CombatTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)

    private fun ctx(marked: Boolean = false) = CombatContext(
        myId = 22, friends = setOf(22L, 23L), ourPlaces = setOf("LEO", "ganymede/b", "luna/a"),
        warUnits = setOf("cruiser", "battleship", "corvette"),
        unitNames = mapOf("cruiser" to "Cruiser"), placeNames = mapOf("ganymede/b" to "Ganymede base", "LEO" to "Low Earth orbit"),
        placeBodies = mapOf("LEO" to "earth", "luna/a" to "moon", "ganymede/b" to "ganymede"),
        companyNames = mapOf(51L to "Rival Co"), marked = marked,
    )

    private fun move(id: Int, company: Int, to: String, units: String = """{"cruiser":2,"mining_ship":1}""", extra: String = "") =
        """{"id":$id,"companyId":$company,"fromId":"callisto/b","toId":"$to","units":$units,"departDay":12099.0,"arriveDay":12103.5$extra}"""

    private fun map(vararg moves: String, battles: String = "[]", sieges: String = "[]") =
        CombatParse.fleetMap("""{"fleetMoves":[${moves.joinToString(",")}],"battles":$battles,"sieges":$sieges,"engagements":[],"wrecks":[]}""")

    @Test
    fun anIncomingWarFleetIsAnnouncedEvenOnTheFirstLookAndOnlyOnce() {
        val w = CombatWatcher()
        val a = w.update(map(move(1, 51, "ganymede/b")), ctx(), clock, now)
        assertEquals(1, a.size)
        assertEquals("incoming_fleet", a[0].kind)
        assertEquals(Priority.URGENT, a[0].priority)
        assertEquals("Combat", a[0].topic)
        assertEquals("Rival Co is sending 2 Cruiser, 1 mining ship from Callisto B (moon of Jupiter) to our Ganymede base. Arrives in 3 h 30 min.", a[0].text)
        assertTrue("not twice", w.update(map(move(1, 51, "ganymede/b")), ctx(), clock, now + 60_000).isEmpty())
    }

    @Test
    fun aDivertedFleetIsAnnouncedAgainWithItsOldTarget() {
        val w = CombatWatcher()
        w.update(map(move(1, 51, "ganymede/b")), ctx(), clock, now)
        val a = w.update(map(move(1, 51, "luna/a", extra = ""","turnedFrom":"ganymede/b"""")), ctx(marked = true), clock, now + 60_000)
        assertEquals(1, a.size)
        assertTrue(a[0].text, a[0].text.contains("has diverted 2 Cruiser, 1 mining ship (was heading for Ganymede base) to our luna/a"))
    }

    @Test
    fun friendsNonWarshipsAndPlacesThatAreNotOursAreIgnored() {
        val w = CombatWatcher()
        val a = w.update(
            map(
                move(1, 23, "ganymede/b"), // an ally
                move(2, 22, "ganymede/b"), // us
                move(3, 51, "ganymede/b", units = """{"mining_ship":3}"""), // no warships
                move(4, 51, "titan/c"), // not our place
            ),
            ctx(), clock, now,
        )
        // an ally gets a quiet notice (never an alarm); our own fleet, non-warships and places that are not ours say nothing
        assertEquals(listOf("ally_fleet"), a.map { it.kind })
    }

    @Test
    fun earthAndMoonSpaceIsIgnoredUnlessWeAreMarkedHostile() {
        assertTrue(CombatWatcher().update(map(move(1, 51, "LEO"), move(2, 51, "luna/a")), ctx(), clock, now).isEmpty())
        val a = CombatWatcher().update(map(move(1, 51, "LEO")), ctx(marked = true), clock, now)
        assertEquals(1, a.size)
        assertTrue(a[0].text.contains("marked hostile"))
    }

    @Test
    fun battlesAreSilentTheFirstTimeThenAnnouncedOnlyWhenTheyInvolveUs() {
        val w = CombatWatcher()
        val old = """[{"id":5,"day":12020.7,"placeId":"x","attackerId":1,"defenderId":60}]"""
        assertTrue(w.update(map(battles = old), ctx(), clock, now).isEmpty())
        val next = """[{"id":5,"day":12020.7,"placeId":"x","attackerId":1,"defenderId":60},
            {"id":6,"day":12099.0,"placeId":"ganymede/b","attackerId":51,"defenderId":22,"seized":true},
            {"id":7,"day":12099.5,"placeId":"y","attackerId":8,"defenderId":9}]"""
        val a = w.update(map(battles = next), ctx(), clock, now)
        assertEquals(listOf("battle_ours"), a.map { it.kind })
        assertEquals("Rival Co attacked us at Ganymede base. The place was seized. No ships were lost.", a[0].text)
        assertTrue(w.update(map(battles = next), ctx(), clock, now).isEmpty())
    }

    @Test
    fun siegesNamingUsAreAnnouncedAfterTheBaselineAndOthersAreNot() {
        val w = CombatWatcher()
        assertTrue(w.update(map(), ctx(), clock, now).isEmpty())
        val a = w.update(map(sieges = """[{"id":1,"besiegerId":51,"ownerId":22,"placeId":"ganymede/b"},{"id":2,"besiegerId":8,"ownerId":9}]"""), ctx(), clock, now)
        assertEquals(listOf("combat_ours"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.contains("siege") && a[0].text.contains("Ganymede base"))
    }

    @Test
    fun theWatcherSurvivesARestartAndDamagedStateIsIgnored() {
        val w = CombatWatcher()
        w.update(map(move(1, 51, "ganymede/b")), ctx(), clock, now)
        val back = CombatWatcher.restore(w.snapshotJson())
        assertTrue("already announced before the restart", back.update(map(move(1, 51, "ganymede/b")), ctx(), clock, now).isEmpty())
        assertEquals("a new fleet still is", 1, back.update(map(move(2, 51, "ganymede/b")), ctx(), clock, now).size)
        assertEquals(1, CombatWatcher.restore("{ broken").update(map(move(1, 51, "ganymede/b")), ctx(), clock, now).size)
    }

    // ---- our own fleets (/fleets) ----

    private fun own(vararg engagements: String, duels: String = "[]") = mapOf(
        "engagementOrders" to engagements.map { JSONObject(it) }, "duels" to org.json.JSONArray(duels).let { a -> (0 until a.length()).map { a.getJSONObject(it) } },
        "ourSieges" to emptyList(),
    )

    @Test
    fun ourOwnBattleIsAnnouncedWhenItStartsAndWhenItEnds() {
        val w = OwnFleetsWatcher()
        val started = w.update(own("""{"id":9,"placeId":"ganymede/b"}"""), ctx(), clock, now)
        assertEquals(listOf("our_combat"), started.map { it.kind })
        assertEquals("Our fleet is in battle at Ganymede base.", started[0].text)
        assertTrue(w.update(own("""{"id":9,"placeId":"ganymede/b"}"""), ctx(), clock, now).isEmpty())
        val over = w.update(own(), ctx(), clock, now)
        assertEquals(listOf("our_combat_over"), over.map { it.kind })
        assertEquals("Battle over at Ganymede base.", over[0].text)
    }

    @Test
    fun anOldBattleSeenAtStartIsAnnouncedButNeverReportedAsOver() {
        val w = OwnFleetsWatcher()
        assertEquals(1, w.update(own("""{"id":9}"""), ctx(), clock, now).size)
        val back = OwnFleetsWatcher.restore(w.snapshotJson())
        assertTrue(back.update(own("""{"id":9}"""), ctx(), clock, now).isEmpty())
        assertEquals(listOf("our_combat_over"), back.update(own(), ctx(), clock, now).map { it.kind })
    }

    @Test
    fun itemsWithoutAnIdAreTrackedByTheirContent() {
        val w = OwnFleetsWatcher()
        assertEquals(1, w.update(own(duels = """[{"with":"X","where":"LEO"}]"""), ctx(), clock, now).size)
        assertTrue(w.update(own(duels = """[{"with":"X","where":"LEO"}]"""), ctx(), clock, now).isEmpty())
    }

    // ---- sieges, from the shape documented in the old bridge and seen in the old app's report ----

    private fun siegeOf(daysLeft: Double) = """{"siteId":"yalode","attackerId":93,"defenderId":0,"defenderFactionId":"ubn","startedDay":12100.0,"daysLeft":$daysLeft}"""

    private fun ownSieges(vararg items: String) = mapOf(
        "engagementOrders" to emptyList<JSONObject>(), "duels" to emptyList(), "ourSieges" to items.map { JSONObject(it) },
    )

    @Test
    fun aSiegeWithoutAnIdStaysTheSameItemWhileItsDaysLeftCountsDown() {
        val w = OwnFleetsWatcher()
        val c = ctx().let { CombatContext(it.myId, it.friends, it.ourPlaces, it.warUnits, it.unitNames, mapOf("yalode" to "yalode"), it.placeBodies, mapOf(93L to "[OO] Navy"), false) }
        val first = w.update(ownSieges(siegeOf(4.0)), c, clock, now)
        assertEquals(listOf("our_combat"), first.map { it.kind })
        assertEquals("[OO] Navy laid siege to the ubn's outpost at Yalode. Falls in about 4 hours unless it is broken.", first[0].text)
        for (left in listOf(3.0, 2.0, 1.0)) {
            assertTrue("daysLeft $left must not look like a new siege or an ended one", w.update(ownSieges(siegeOf(left)), c, clock, now).isEmpty())
        }
        val over = w.update(ownSieges(), c, clock, now)
        assertEquals(listOf("our_combat_over"), over.map { it.kind })
        assertEquals("[OO] Navy ended its siege of the ubn's outpost at Yalode. It most likely fell, or was broken or lifted.", over[0].text)
    }

    @Test
    fun theItemKeyIgnoresFieldsThatCountDownButNotOtherChanges() {
        assertEquals(itemKey(JSONObject(siegeOf(4.0))), itemKey(JSONObject(siegeOf(1.0))))
        assertTrue("a different site is a different siege", itemKey(JSONObject(siegeOf(4.0))) != itemKey(JSONObject(siegeOf(4.0).replace("yalode", "other"))))
        assertEquals("an id wins", "7", itemKey(JSONObject("""{"id":7,"daysLeft":2}""")))
    }

    @Test
    fun aSiegeAnAllyLaysWithTheNavyInTheFleetMapIsDescribedProperlyAndOnlyOnce() {
        val w = CombatWatcher()
        val c = ctx()
        w.update(map(), c, clock, now) // baseline
        val siege = """[{"siteId":"yalode","attackerId":23,"defenderId":60,"startedDay":12100.0}]"""
        val a = w.update(map(sieges = siege), c, clock, now)
        assertEquals("an ally's siege that does not name us is an allied notice, not an alarm", listOf("combat_ally"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.contains("laid siege to") && a[0].text.contains("Yalode"))
        assertTrue(w.update(map(sieges = siege), c, clock, now).isEmpty())
    }

    // ---- the parsers on the real saved replies ----

    private fun sample(name: String): String? = File("../../prototype/samples/$name.json").takeIf { it.exists() }?.readText()

    @Test
    fun theRealSavedRepliesParseAndGiveSensibleContext() {
        val fm = sample("fleets_map")
        val mil = sample("reference_military")
        val places = sample("reference_places")
        val alliance = sample("alliance")
        val company = sample("company")
        val me = sample("me")
        val fleets = sample("fleets")
        assumeTrue("saved samples not on this PC", listOf(fm, mil, places, alliance, company, me, fleets).all { it != null })

        val data = CombatParse.fleetMap(fm!!)
        assertTrue(data.moves.size > 5)
        val (roles, names) = CombatParse.military(mil!!)
        assertEquals("combat", roles["cruiser"])
        assertEquals("capital", roles["battleship"])
        assertEquals("civilian", roles["mining_ship"])
        assertTrue(names.getValue("cruiser").isNotBlank())
        val (pNames, pBodies) = CombatParse.places(places!!)
        assertTrue(pNames.size > 20 && pBodies.isNotEmpty())
        val my = CombatParse.myId(me!!)
        assertEquals(22L, my)
        val ally = CombatParse.alliance(alliance!!)
        assertTrue(ally.memberIds.isNotEmpty())
        val ours = CombatParse.ourPlaces(company!!)
        assertTrue("our places found: $ours", ours.isNotEmpty())
        val (lists, _) = CombatParse.ownFleets(fleets!!)
        assertEquals(setOf("engagementOrders", "duels", "ourSieges"), lists.keys)

        val navy = CombatParse.navy(fleets)
        assertEquals(93L to "[OO] Navy", navy)
        val ctx = CombatContext(
            my!!, ally.memberIds + my + navy!!.first, ours, roles.filterValues { it == "combat" || it == "capital" }.keys, names, pNames, pBodies,
            emptyMap(), ally.hostileMarked,
        )
        val alerts = CombatWatcher().update(data, ctx, clock, clock.realMsFor(12_165.0))
        println("real data: ${data.moves.size} fleet moves, ours ${ours.size} places, allies ${ally.memberIds.size}, incoming alerts ${alerts.size}: ${alerts.map { it.text }}")
        assertTrue("with the navy counted as a friend, nothing in the saved sample is a threat: ${alerts.map { it.text }}", alerts.none { it.kind == "incoming_fleet" })
        assertFalse("never alerts about our own or allied fleets", alerts.any { a -> a.key.startsWith("incoming:") && data.moves.any { m -> "${m.id}>${m.toId}" == a.key.removePrefix("incoming:") && m.companyId in ctx.friends } })
        assertTrue(OwnFleetsWatcher().update(lists, ctx, clock, now).isEmpty()) // nothing of ours is fighting in the saved sample
    }
}
