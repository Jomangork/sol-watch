package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dev 0.3.1d1: the phone leaving Wi-Fi is not blamed on the game server (4 Dec 19:40: reads failed 14 s before Android reported the loss),
 * and the app says plainly, on the Watch tab and the widget, when it cannot read the game.
 */
class D32Test {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    private fun runner(s: Setup, offline: () -> Boolean = { false }, changed: (Long) -> Boolean = { false }) =
        Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = offline, networkChangedSince = changed)

    @Test fun theLossReportedAfterTheFirstFailuresMeansNoServerAlert() {
        val s = Setup()
        s.game.fail = true
        var lossAt = 0L
        val r = runner(s, changed = { since -> lossAt > 0 && lossAt >= since })
        val all = ArrayList<Alert>()
        all += r.step(set).alerts // reads fail, the phone still looks fine
        s.advance(14_000)
        lossAt = s.rig.time.now // Android now says the network was lost
        repeat(4) { s.advance(30_000); all += r.step(set).alerts }
        assertEquals(listOf("phone_offline"), all.map { it.kind })
        assertEquals(Priority.LOW, all[0].priority)
        assertTrue(r.connectionProblem()!!.phone)
    }

    @Test fun aRealServerOutageIsReportedOnlyAfterTheHold() {
        val s = Setup()
        s.game.fail = true
        val r = runner(s)
        val start = s.rig.time.now
        var problemAt = -1L
        val kinds = ArrayList<String>()
        repeat(14) {
            r.step(set).alerts.forEach { kinds += it.kind }
            if (problemAt < 0 && r.connectionProblem() != null) problemAt = s.rig.time.now
            if (problemAt < 0) assertNull("no verdict before the hold", r.connectionProblem())
            s.advance(30_000)
        }
        assertEquals("d47: the verdict is kept for the screen but no alert is sent", emptyList<String>(), kinds)
        assertTrue("held at least the hold time: ${problemAt - start}", problemAt - start >= ConnectionState.HOLD_MS)
        assertFalse(r.connectionProblem()!!.phone)
        s.game.fail = false
        assertEquals(emptyList<String>(), r.step(set).alerts.map { it.kind })
        assertNull(r.connectionProblem())
    }

    @Test fun aBriefFailureThatRecoversBeforeTheVerdictSaysNothing() {
        val s = Setup()
        s.game.fail = true
        val r = runner(s)
        val all = ArrayList<Alert>()
        all += r.step(set).alerts
        s.game.fail = false
        s.advance(20_000)
        all += r.step(set).alerts
        s.advance(ConnectionState.HOLD_MS + 5_000)
        all += r.step(set).alerts
        assertTrue("no outage alerts: ${all.map { it.kind }}", all.none { it.kind.startsWith("server_") || it.kind.startsWith("phone_") })
        assertNull(r.connectionProblem())
    }

    @Test fun aPhoneThatIsAlreadyOfflineIsBlamedAtOnceAndTheWidgetFigureShowsIt() {
        val s = Setup()
        s.game.fail = true
        val r = runner(s, offline = { true })
        val all = ArrayList<Alert>()
        repeat(3) { all += r.step(set).alerts; s.advance(61_000) }
        assertEquals(listOf("phone_offline"), all.map { it.kind })
        val g = r.glance()
        assertNotNull(g.offline)
        assertTrue(g.offline!!.phone)
        assertTrue("since is a real time", g.offline!!.sinceMs > 0)
        s.game.fail = false
        assertEquals(listOf("phone_online"), r.step(set).alerts.map { it.kind })
        assertNull(r.glance().offline)
    }

    @Test fun theNetworkChangeCheckIsTrueOnlyFromTheStartOfTheFailures() {
        assertTrue(ConnectionState.changedSince(lastChangeMs = 5_000, sinceMs = 4_000))
        assertTrue(ConnectionState.changedSince(lastChangeMs = 4_000, sinceMs = 4_000))
        assertFalse(ConnectionState.changedSince(lastChangeMs = 3_999, sinceMs = 4_000))
        assertFalse("never changed", ConnectionState.changedSince(lastChangeMs = 0, sinceMs = 0))
    }

    @Test fun theLinesSayWhoIsToBlameAndHowOldTheDataIs() {
        fun t(ms: Long) = "t$ms"
        val phone = ConnectionProblem(sinceMs = 100, phone = true, lastGoodMs = 90)
        assertEquals("Phone offline since t100. Data from t90", ConnectionText.line(phone, ::t))
        assertEquals("Offline since t100", ConnectionText.short(phone, ::t))
        val game = ConnectionProblem(sinceMs = 100, phone = false, lastGoodMs = null)
        assertEquals("Game not answering since t100", ConnectionText.line(game, ::t))
        assertEquals("Game down since t100", ConnectionText.short(game, ::t))
    }
}
