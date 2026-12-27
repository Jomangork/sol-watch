package local.solwatch.app.watch

import local.solwatch.app.data.ok
import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.5.1d21: dark companies from the `status` in `/companies`. */
class DarkStatusTest {
    private val hour = 3_600_000L
    private val wait = DarkStatus.WAIT_MS

    @Test fun onlyStatusSaysDark() {
        val body = """{"companies":[{"id":60,"name":"O","status":"abandoned"},{"id":23,"name":"I","status":"active","away":true,"allianceId":null,"netPerDay":0},{"id":7,"name":"N"}]}"""
        assertEquals(mapOf(60L to true, 23L to false), CombatParse.companyDark(body))
    }

    @Test fun firstLookOnlyTakesNote() {
        val s = DarkStatus()
        s.look((1L..80L).associateWith { true }, 200, 0)
        assertEquals(80, s.dark.size)
        assertTrue(s.due(10 * hour).isEmpty())
    }

    @Test fun aChangeIsToldOnceAfterTheWaitAndSurvivesARestart() {
        var s = DarkStatus()
        s.look(mapOf(5L to false, 9L to false, 1L to false), 1, 0)
        s.look(mapOf(5L to true, 1L to true), 1, hour) // 9 is missing from the list: nothing known changes; 1 is us
        assertTrue(s.due(hour).isEmpty())
        s = DarkStatus.restore(s.snapshotJson())
        assertEquals(listOf(5L), s.due(hour + wait).map { it.id })
        assertTrue(s.due(9 * hour).isEmpty())
        assertFalse("the late news line is the same event", s.news(5, true, 9 * hour))
        s.look(mapOf(5L to false), 1, 10 * hour)
        assertEquals(listOf(false), s.due(11 * hour).map { it.dark })
        s.look(mapOf(5L to true), 1, 12 * hour)
        assertEquals("dark again is a new event", listOf(true), s.due(13 * hour).map { it.dark })
    }

    @Test fun theNewsLineComesFirst() {
        val s = DarkStatus()
        s.look(mapOf(5L to false), 1, 0)
        assertTrue(s.news(5, true, hour))
        s.look(mapOf(5L to true), 1, 2 * hour)
        assertTrue(s.due(5 * hour).isEmpty())
        assertEquals(setOf(5L), s.dark)
    }

    @Test fun manyAtOnceAreOneAlert() {
        val many = DarkCompany.statusAlerts((1L..5L).map { DarkStatus.Change(it, true, 9) }, { "Co $it" }, { null }, 1.0, 10)
        assertEquals(listOf("5 companies went dark"), many.map { it.title })
        val one = DarkCompany.statusAlerts(listOf(DarkStatus.Change(1, true, 9)), { "Alpha" }, { DarkCompany.Salvage(2, 700.0) }, 1.0, 10).single()
        assertEquals("company_dark", one.kind)
        assertTrue(one.text, "2 derelict" in one.text)
    }

    @Test fun throughTheRunnerWithoutANewsLine() {
        var status = "active"
        val game = Game()
        game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":1,"name":"Us"}""")
                "/companies" -> ok("""{"companies":[{"id":1,"name":"Us","status":"active"},{"id":60,"name":"Vesper Group","status":"$status"}]}""")
                "/news" -> ok("""[{"id":10,"companyId":5,"kind":"price_move","text":"old","day":12000.5}]""")
                "/craft/map" -> ok("""{"missions":[]}""")
                else -> null
            }
        }
        val s = Setup(game)
        val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.NEWS })
        fun run(hours: Int) = (1..hours * 5).flatMap { s.advance(12 * 60_000L); s.runner.step(set).alerts }.filter { it.kind.startsWith("company_") }
        s.runner.step(set)
        assertTrue(run(2).isEmpty())
        status = "abandoned"
        assertEquals(listOf("Vesper Group went dark"), run(3).map { it.title })
        status = "active"
        assertEquals(listOf("Vesper Group is back from dark"), run(3).map { it.title })
        assertTrue("the list is read about once an hour", s.paths().count { it == "/companies" } in 7..10)
    }

    @Test fun intelKeepsThemApart() {
        val kinds = mapOf(5L to "independent")
        assertEquals(Intel.DARK, Intel.groupOf(60, "Vesper Group", kinds, setOf(60L, 5L)))
        assertEquals(Intel.CORP, Intel.groupOf(23, "Cobalt Industries", kinds, setOf(60L, 5L)))
        assertEquals("a holdout stays one", Intel.HOLDOUT, Intel.groupOf(5, "Maeldel", kinds, setOf(60L, 5L)))
        val body = """{"fleets":[{"companyId":60,"originalCompanyId":23,"placeId":"LEO","units":{"frigate":9}},{"companyId":23,"originalCompanyId":60,"placeId":"LEO","units":{"frigate":2}}]}"""
        val v = Intel.build(body, 1L, mapOf(60L to "Vesper Group", 23L to "Cobalt Industries"), kinds, emptyMap(), emptyMap(), null, 0, setOf(60L))
        assertEquals(listOf("Vesper Group (dark)", "Cobalt Industries"), v.parked.map { Intel.title(it) })
        assertEquals(listOf(Intel.DARK, Intel.CORP), Intel.parse(Intel.toJson(v))!!.parked.map { it.group })
        assertEquals("Vesper Group", v.parked[0].company)
    }
}
