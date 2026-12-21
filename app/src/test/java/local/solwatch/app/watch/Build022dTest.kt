package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2d1: phone offline versus game server down, the chat tone, company names, quiet allied fleets. */
class Build022dTest {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    private fun alert(kind: String, priority: Priority = Priority.NORMAL, topic: String = "Chat", key: String = kind) =
        Alert(kind, priority, "T $kind", "text", Double.NaN, 1_000L, key, "x", topic)

    // ---- phone offline ----

    @Test fun aPhoneWithNoConnectionIsNotBlamedOnTheServerAndTheLineIsHistoryOnly() {
        val s = Setup()
        s.game.fail = true
        val notes = ArrayList<String>()
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = { true }, connectionNote = { _, t -> notes += t })
        val all = ArrayList<Alert>()
        repeat(6) { all += r.step(set).alerts; s.advance(61_000) }
        assertEquals(listOf("phone_offline"), all.map { it.kind })
        assertEquals("no notification at all", NotifyLevel.NONE, NotifyPolicy().levelFor(all[0]))
        assertEquals("even when every category is Gentle", NotifyLevel.NONE, NotifyPolicy(categories = mapOf("Server" to NotifyLevel.GENTLE)).levelFor(all[0]))
        s.game.fail = false
        assertEquals(listOf("phone_online"), r.step(set).alerts.map { it.kind })
        assertTrue(notes.any { it.contains("phone has no connection") })
        assertTrue(notes.any { it.contains("after the phone was offline") })
    }

    @Test fun aDeadServerWithTheNetworkUpStillGivesTheServerAlerts() {
        val s = Setup()
        s.game.fail = true
        val notes = ArrayList<String>()
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = { false }, connectionNote = { _, t -> notes += t })
        val all = ArrayList<Alert>()
        repeat(6) { all += r.step(set).alerts; s.advance(61_000) }
        assertEquals("no 90-second server alert any more (d47)", emptyList<String>(), all.map { it.kind })
        s.game.fail = false
        assertEquals("no short recovered alert either", emptyList<String>(), r.step(set).alerts.map { it.kind })
        assertTrue(notes.any { it.contains("the phone has a connection") })
    }

    @Test fun thePhoneCountsAsOfflineWhenAndroidSaysSoOrJustAfterALoss() {
        assertTrue(ConnectionState.phoneOffline(connected = false, nowMs = 10_000_000, lastLostMs = 0))
        assertTrue(ConnectionState.phoneOffline(connected = true, nowMs = 10_000_000, lastLostMs = 10_000_000 - 60_000))
        assertFalse(ConnectionState.phoneOffline(connected = true, nowMs = 10_000_000, lastLostMs = 10_000_000 - 200_000))
        assertFalse("never lost", ConnectionState.phoneOffline(connected = true, nowMs = 10_000_000, lastLostMs = 0))
    }

    @Test fun theReportListsConnectionMomentsOnlyWhenThereAreSome() {
        fun report(lines: List<String>) = ReportBuilder.build(
            ReportInput(
                1_000_000L, "1.0 (1)", "Android 17", metered = false, running = true, startedAtMs = null, status = null, stats = emptyMap(),
                network = NetworkSettings(), chatGlobal = true, chatAlliance = true, ignore = IgnoreSettings(), policy = NotifyPolicy(), calendar = emptyList(),
                recentAlerts = emptyList(), events = emptyList(), keyPresent = true, connectionLines = lines,
            ),
        )
        assertFalse(report(emptyList()).contains("== Connection"))
        val r = report(listOf("23 Nov 12:23:50 connection: phone network lost"))
        assertTrue(r.contains("== Connection"))
        assertTrue(r.contains("phone network lost"))
    }

    @Test fun theEventLogKeepsConnectionMomentsApartFromBusyTurns() {
        val log = EventLog(max = 3)
        log.addConnection(1_000L, "connection: phone network lost")
        repeat(10) { log.add(2_000L + it, "turn: 1 reads, 0 alerts") }
        assertEquals(1, log.connectionLines().size)
        assertTrue(log.connectionLines()[0].contains("phone network lost"))
    }

    // ---- chat tone ----

    @Test fun audibleChatUsesTheChatChannelAndEverythingElseKeepsItsTone() {
        val pick = ToneChoice(loud = 1, gentle = 1)
        assertEquals(AndroidNotifier.chatChannelId(0), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick, chat = true))
        assertEquals(AndroidNotifier.chatChannelId(0), AndroidNotifier.channelFor(NotifyLevel.LOUD, pick, chat = true))
        assertEquals(AndroidNotifier.CHANNEL_SILENT, AndroidNotifier.channelFor(NotifyLevel.SILENT, pick, chat = true))
        assertEquals(AndroidNotifier.channelId(NotifyLevel.GENTLE, 1), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick, chat = false))
        assertEquals(AndroidNotifier.channelId(NotifyLevel.GENTLE, 1), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick))
    }

    @Test fun aNotificationIsMarkedChatOnlyWhenEveryAlertInItIsChat() {
        val policy = NotifyPolicy(categories = mapOf("Chat" to NotifyLevel.GENTLE))
        val n = Notifier(policy, { true })
        val global = alert("chat_global", key = "g1")
        val alliance = alert("chat_alliance", key = "a1")
        val other = alert("construction_finished", topic = "Company", key = "c1")
        assertTrue(n.plan(listOf(global), 0)!!.chat)
        assertTrue(n.plan(listOf(global, alliance), 0)!!.chat)
        assertFalse(n.plan(listOf(global, other), 0)!!.chat)
        assertFalse(n.plan(listOf(other), 0)!!.chat)
    }

    // ---- company names and allied fleets ----

    @Test fun theCompanyListGivesEveryCompanyItsName() {
        val body = """{"companies":[{"id":15,"name":"Random Sums","allianceId":1},{"id":16,"name":"  "},{"id":17,"name":"Orion"},{"name":"No id"}]}"""
        assertEquals(mapOf(15L to "Random Sums", 17L to "Orion"), CombatParse.companyNames(body))
        assertTrue(CombatParse.companyNames("""{"stations":[]}""").isEmpty())
    }

    @Test fun anAlliedFleetNoticeIsSilentByDefaultEvenWhenCombatIsGentle() {
        val a = alert("ally_fleet", topic = "Combat")
        assertEquals(NotifyLevel.SILENT, NotifyPolicy().levelFor(a))
        assertEquals("Allies", AlertKinds.info("ally_fleet")!!.category)
        assertEquals(NotifyLevel.SILENT, NotifyPolicy(categories = mapOf("Combat" to NotifyLevel.GENTLE)).levelFor(a))
        assertEquals("a rival is still Loud", NotifyLevel.LOUD, NotifyPolicy().levelFor(alert("incoming_fleet", Priority.URGENT, "Combat")))
    }
}
