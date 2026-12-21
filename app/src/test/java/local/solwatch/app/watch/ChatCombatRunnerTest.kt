package local.solwatch.app.watch

import local.solwatch.app.data.RawResponse
import local.solwatch.app.data.ok
import local.solwatch.app.data.status
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCombatRunnerTest {
    private val chatSet = IntervalSet(mapOf(Check.CHAT to 30))
    private val mapSet = IntervalSet(mapOf(Check.FLEETS_MAP to 30))
    private val fleetsSet = IntervalSet(mapOf(Check.FLEETS to 30))

    /** The fake game's replies for the extra paths; tests change these between steps. */
    private class World {
        var chat = chatBody(listOf(1 to "old news"))
        var allianceChat = """{"alliance":[]}"""
        var fleetMap = """{"fleetMoves":[],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}"""
        var fleets = """{"engagementOrders":[],"duels":[],"ourSieges":[],"navy":{"companyId":99}}"""
        var military: RawResponse? = null
        val company = """{"queues":[],"sustainment":[{"placeId":"ganymede/b"}],"stations":[{"placeId":"luna/a"}]}"""

        companion object {
            fun chatBody(global: List<Pair<Int, String>>, company: Int = 5) =
                """{"global":[${global.joinToString(",") { """{"id":${it.first},"channel":"global","companyId":$company,"companyName":"Rival Co","text":"${it.second}","sentAt":1800000000000}""" }}],"alliance":[]}"""
        }
    }

    private fun setup(world: World): Setup {
        val s = Setup()
        s.game.company = world.company
        s.game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":22,"name":"Us"}""")
                "/chat" -> ok(world.chat)
                "/chat/alliance" -> ok(world.allianceChat)
                "/alliance" -> ok("""{"alliance":{"members":[{"companyId":22,"name":"Us"},{"companyId":23,"name":"Ally"}]},"hostileMarks":[]}""", etag = "\"a1\"")
                "/reference/military" -> world.military
                    ?: ok("""{"military":{"cruiser":{"id":"cruiser","name":"Cruiser","role":"combat"},"mining_ship":{"id":"mining_ship","role":"civilian"}}}""", etag = "\"m1\"")
                "/reference/places" -> ok("""{"places":[{"id":"ganymede/b","name":"Ganymede base","bodyId":"ganymede"},{"id":"luna/a","name":"Luna A","bodyId":"moon"}]}""", etag = "\"p1\"")
                "/discoveries" -> ok("""{"hostileTo":[]}""", etag = "\"d1\"")
                "/fleets/map" -> ok(world.fleetMap)
                "/fleets" -> ok(world.fleets)
                else -> null
            }
        }
        return s
    }

    private fun move(id: Int, company: Int, to: String) =
        """{"fleetMoves":[{"id":$id,"companyId":$company,"fromId":"callisto/b","toId":"$to","units":{"cruiser":2},"departDay":12000.0,"arriveDay":12005.0}],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}"""

    @Test
    fun chatBaselineThenANewMessageFromSomeoneElseThenNothingMore() {
        val w = World()
        val s = setup(w)
        val first = s.runner.step(chatSet)
        assertTrue(first.alerts.isEmpty())
        assertEquals(setOf("/clock", "/me", "/chat", "/companies"), s.paths().toSet()) // /companies: one read for the logos of companies that talk
        w.chat = World.chatBody(listOf(1 to "old news", 2 to "ours"), company = 22) // our own message
        s.advance(31_000)
        assertTrue("our own message does not alert us", s.runner.step(chatSet).alerts.isEmpty())
        w.chat = World.chatBody(listOf(1 to "old news", 2 to "ours", 3 to "pay up"))
        s.advance(31_000)
        val a = s.runner.step(chatSet).alerts
        assertEquals(listOf("chat_global"), a.map { it.kind })
        assertEquals("pay up", a[0].text)
        s.advance(31_000)
        assertTrue(s.runner.step(chatSet).alerts.isEmpty())
    }

    @Test
    fun theChatSwitchesPickTheReadOrSkipItEntirely() {
        val w = World()
        val s = setup(w)
        s.runner.chatGlobal = false
        s.runner.chatAlliance = false
        val off = s.runner.step(chatSet)
        assertEquals(0, off.reads)
        assertTrue(s.paths().isEmpty())

        s.runner.chatAlliance = true
        s.advance(31_000)
        s.runner.step(chatSet)
        assertTrue("alliance only: the smaller read", s.paths().contains("/chat/alliance") && !s.paths().contains("/chat"))
    }

    @Test
    fun combatGathersItsContextOnceThenReadsOnlyTheFleetMap() {
        val w = World()
        w.fleetMap = move(1, 51, "ganymede/b")
        val s = setup(w)
        val first = s.runner.step(mapSet)
        assertEquals(listOf("incoming_fleet"), first.alerts.map { it.kind })
        assertTrue(first.alerts[0].text, first.alerts[0].text.contains("Company #51 is sending 2 Cruiser from Callisto B (moon of Jupiter) to our Ganymede base"))
        assertEquals(setOf("/clock", "/me", "/alliance", "/discoveries", "/ueg", "/fleets", "/companies", "/reference/military", "/reference/places", "/company", "/fleets/map"), s.paths().toSet())
        val before = s.paths().size
        s.advance(31_000)
        val second = s.runner.step(mapSet)
        assertTrue(second.alerts.isEmpty())
        assertEquals(listOf("/fleets/map"), s.paths().drop(before))
    }

    @Test
    fun anAlliesFleetAndAnEarlierAnnouncementAreNotAnnouncedAndARestartRemembers() {
        val st = MemoryStore()
        val w = World()
        val s = Setup(store = st)
        // reuse the world wiring on a store-backed setup
        val wired = setup(w)
        w.fleetMap = move(2, 23, "ganymede/b") // an ally: a quiet notice, never an alarm
        assertEquals(listOf("ally_fleet"), wired.runner.step(mapSet).alerts.map { it.kind })

        val w2 = World()
        w2.fleetMap = move(3, 51, "ganymede/b")
        s.game.company = w2.company
        s.game.override = wired.game.override
        w.fleetMap = w2.fleetMap
        val first = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, st)
        assertEquals(1, first.step(mapSet).alerts.size)
        s.advance(31_000)
        val back = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, st)
        assertTrue("announced before the restart: not again", back.step(mapSet).alerts.isEmpty())
    }

    @Test
    fun withoutTheUnitRolesNothingIsGuessedAndNothingIsHammered() {
        val w = World()
        w.fleetMap = move(1, 51, "ganymede/b")
        w.military = status(404)
        val s = setup(w)
        val step = s.runner.step(mapSet)
        assertTrue(step.alerts.isEmpty())
        val n = s.paths().size
        s.advance(31_000)
        s.runner.step(mapSet)
        assertTrue("held back, not retried every 30 s: ${s.paths().drop(n)}", s.paths().drop(n).count { it == "/reference/military" } == 0)
    }

    @Test
    fun theBigCompanyReadIsSharedByResearchCombatAndTheCompanyCheckInOneStep() {
        val w = World()
        val s = setup(w)
        val all = IntervalSet(mapOf(Check.FLEETS_MAP to 30, Check.FLEETS to 30, Check.RESEARCH to 60, Check.COMPANY to 300, Check.CHAT to 30, Check.CALENDAR to 3600))
        s.runner.step(all)
        assertEquals("one /company download", 1, s.paths().count { it == "/company" })
        assertEquals("and the clock once", 1, s.paths().count { it == "/clock" })
    }

    @Test
    fun ourAlliancesNavyIsAFriendFromTheVeryFirstLookEvenBeforeTheFleetsCheckHasRun() {
        val w = World()
        w.fleetMap = move(1, 99, "ganymede/b") // company 99 is the navy in the fake /fleets reply
        val s = setup(w)
        val step = s.runner.step(mapSet) // only the fleet-map check is on
        assertTrue("the navy is not a threat: ${step.alerts.map { it.text }}", step.alerts.none { it.kind == "incoming_fleet" })
        assertEquals(listOf("ally_fleet"), step.alerts.map { it.kind })
        assertEquals("/fleets read once to learn the navy", 1, s.paths().count { it == "/fleets" })
        s.advance(31_000)
        s.runner.step(mapSet)
        assertEquals("and not again", 1, s.paths().count { it == "/fleets" })
        w.fleetMap = move(2, 51, "ganymede/b") // a stranger is still announced
        s.advance(31_000)
        assertEquals(listOf("incoming_fleet"), s.runner.step(mapSet).alerts.map { it.kind })
    }

    @Test
    fun ourOwnBattleFromTheFleetsReadIsAnnouncedOnce() {
        val w = World()
        val s = setup(w)
        assertTrue(s.runner.step(fleetsSet).alerts.isEmpty())
        w.fleets = """{"engagementOrders":[{"id":4,"placeId":"ganymede/b"}],"duels":[],"ourSieges":[],"navy":{"companyId":99}}"""
        s.advance(31_000)
        val a = s.runner.step(fleetsSet).alerts
        assertEquals(listOf("our_combat"), a.map { it.kind })
        assertEquals("Our fleet is in battle at Ganymede base.", a[0].text)
        s.advance(31_000)
        assertTrue(s.runner.step(fleetsSet).alerts.isEmpty())
    }
}
