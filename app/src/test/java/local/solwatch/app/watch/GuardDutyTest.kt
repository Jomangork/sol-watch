package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2d10: guard duties. The reply shape is copied from a real /fleets sample taken 40 minutes before the owner's 25 Nov fight. */
class GuardDutyTest {
    private val noteText = "Could not intercept: A fleet needs a warship to intercept."

    private fun body(status455: String = "chasing", intercepts455: Int = 2, note297: String? = noteText, withMove: Boolean = true): String {
        val move = if (withMove) "{\"id\":2419,\"companyId\":22,\"fromId\":\"LEO\",\"toId\":\"pt:sun:1.065:121.92:0.016\",\"departDay\":12326.58,\"arriveDay\":12330.875,\"interceptId\":2121}" else ""
        val note = if (note297 == null) "" else ",\"note\":\"" + note297 + "\""
        return "{\"fleetElements\":[" +
            "{\"id\":164,\"name\":\"Palla Pals\",\"groups\":[],\"building\":0,\"craft\":[1]}," +
            "{\"id\":286,\"name\":\"LEO station 10\",\"groups\":[{\"moveId\":null,\"placeId\":\"orbit/jupiter\",\"ships\":[{\"id\":\"a\"}]}],\"building\":0," +
            "\"duty\":{\"duty\":{\"kind\":\"guard\",\"placeId\":\"orbit/jupiter\",\"minTanks\":0.5,\"after\":\"return\"},\"status\":\"post\",\"homeId\":\"orbit/jupiter\",\"intercepts\":2}}," +
            "{\"id\":297,\"name\":\"Ganymede Fingers\",\"groups\":[{\"moveId\":null,\"placeId\":\"orbit/ganymede\",\"ships\":[{\"id\":\"a\"},{\"id\":\"b\"}]}],\"building\":0," +
            "\"duty\":{\"duty\":{\"kind\":\"guard\",\"placeId\":\"orbit/ganymede\",\"minTanks\":0.5,\"after\":\"return\"},\"status\":\"post\",\"homeId\":\"orbit/ganymede\",\"intercepts\":0" + note + "}}," +
            "{\"id\":455,\"name\":\"LEO station 14\",\"groups\":[{\"moveId\":2419,\"placeId\":null,\"ships\":[{\"id\":\"a\"},{\"id\":\"b\"},{\"id\":\"c\"},{\"id\":\"d\"},{\"id\":\"e\"},{\"id\":\"f\"},{\"id\":\"g\"}]}],\"building\":0," +
            "\"duty\":{\"duty\":{\"kind\":\"guard\",\"placeId\":\"LEO\",\"station\":22,\"minTanks\":0.5,\"after\":\"return\"},\"status\":\"" + status455 + "\",\"homeId\":\"LEO\",\"intercepts\":" + intercepts455 + "}}]," +
            "\"fleetMoves\":[" + move + "]}"
    }

    private val names = { id: String -> if (id == "LEO") "LEO station" else id.replaceFirstChar { it.uppercase() } }

    @Test fun theReplyIsReadIntoDutiesWithTheirMove() {
        val items = GuardParse.parse(body())
        assertEquals(listOf("LEO station 10", "Ganymede Fingers", "LEO station 14"), items.map { it.name })
        val g = items.last()
        assertEquals("Guard station", g.label)
        assertEquals(7, g.ships)
        assertEquals("chasing", g.status)
        assertEquals("pt:sun:1.065:121.92:0.016", g.toId)
        assertEquals(12330.875, g.arriveDay!!, 0.0001)
        assertEquals(0.5, g.minTanks!!, 0.0001)
        assertEquals("Guard orbit", items[0].label)
        assertNotNull(items[1].note)
    }

    @Test fun elementsWithNoDutyAreSkippedAndABrokenReplyThrows() {
        assertEquals(0, GuardParse.parse("{\"fleetElements\":[{\"id\":1,\"name\":\"x\",\"groups\":[]}]}").size)
        assertEquals(0, GuardParse.parse("{}").size)
        assertTrue(runCatching { GuardParse.parse("{ broken") }.isFailure)
    }

    @Test fun theFirstLookOnlyRemembersEvenIfAChaseIsAlreadyRunning() {
        val w = GuardWatcher()
        assertEquals(emptyList<Alert>(), w.update(GuardParse.parse(body()), names, null, 1L))
    }

    @Test fun aFleetGoingFromPostToChasingGivesOneAlertThatSaysItWentOutOnItsOwn() {
        val w = GuardWatcher()
        w.update(GuardParse.parse(body(status455 = "post", intercepts455 = 1, note297 = null)), names, null, 1L)
        val out = w.update(GuardParse.parse(body(note297 = null)), names, null, 2L)
        assertEquals(1, out.size)
        val a = out[0]
        assertEquals("guard_chase", a.kind)
        assertEquals("Combat", a.topic)
        assertEquals("Guard station: LEO station 14 is chasing a fleet", a.title)
        assertTrue(a.text, a.text.contains("7 ships of LEO station 14 left its post to intercept a fleet"))
        assertTrue(a.text, a.text.contains("heading for Pt:sun:1.065:121.92:0.016"))
        assertTrue(a.text, a.text.contains("chase with tanks at least 50%") && a.text.contains("after a chase: return") && a.text.contains("You gave no order"))
        assertEquals(emptyList<Alert>(), w.update(GuardParse.parse(body(note297 = null)), names, null, 3L))
    }

    @Test fun backAtPostIsAQuietNoteAndAnotherChaseIsANewAlert() {
        val w = GuardWatcher()
        w.update(GuardParse.parse(body(status455 = "post", note297 = null)), names, null, 1L)
        w.update(GuardParse.parse(body(note297 = null)), names, null, 2L)
        val end = w.update(GuardParse.parse(body(status455 = "post", intercepts455 = 3, note297 = null, withMove = false)), names, null, 3L)
        assertEquals(1, end.size)
        assertEquals("guard_post", end[0].kind)
        assertEquals(Priority.LOW, end[0].priority)
        val again = w.update(GuardParse.parse(body(intercepts455 = 3, note297 = null)), names, null, 4L)
        assertEquals(listOf("guard_chase"), again.map { it.kind })
        assertFalse(again[0].key == end[0].key)
    }

    @Test fun theGamesOwnNoteIsAlertedOncePerNewNote() {
        val w = GuardWatcher()
        w.update(GuardParse.parse(body(status455 = "post", note297 = null)), names, null, 1L)
        val out = w.update(GuardParse.parse(body(status455 = "post")), names, null, 2L)
        assertEquals(listOf("guard_note"), out.map { it.kind })
        assertTrue(out[0].text.contains("needs a warship"))
        assertEquals(emptyList<Alert>(), w.update(GuardParse.parse(body(status455 = "post")), names, null, 3L))
    }

    @Test fun theWatcherSurvivesARestartWithoutRepeatingOrMissingAChase() {
        val w = GuardWatcher()
        w.update(GuardParse.parse(body(status455 = "post", note297 = null)), names, null, 1L)
        val back = GuardWatcher.restore(w.snapshotJson())
        assertEquals(listOf("guard_chase"), back.update(GuardParse.parse(body(note297 = null)), names, null, 2L).map { it.kind })
        val chasing = GuardWatcher()
        chasing.update(GuardParse.parse(body(note297 = null)), names, null, 1L)
        assertEquals(emptyList<Alert>(), GuardWatcher.restore(chasing.snapshotJson()).update(GuardParse.parse(body(note297 = null)), names, null, 2L))
    }

    @Test fun aChaseSavesEvidenceAndOnlyElementsWithADutyAreCopied() {
        val a = Alert("guard_chase", Priority.NORMAL, "t", "x", 1.0, 1L, "k", "/fleets", "Combat")
        assertTrue(BattleEvidence.isTrigger(a))
        val t = BattleEvidence.build("x", "y", body(), null)
        assertTrue(t, t.contains("/fleets fleetElements (3 entries)"))
        assertFalse(t, t.contains("Palla Pals"))
        assertTrue(t, t.contains("\"status\":\"chasing\"") && t.contains("interceptId"))
    }

    @Test fun theNewKindsAreInTheAlertTable() {
        assertEquals("Combat", AlertKinds.info("guard_chase")?.category)
        assertEquals(NotifyLevel.SILENT, AlertKinds.info("guard_post")?.fixed)
        assertEquals(NotifyLevel.SILENT, AlertKinds.info("guard_note")?.fixed)
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("guard_chase"))
    }
}
