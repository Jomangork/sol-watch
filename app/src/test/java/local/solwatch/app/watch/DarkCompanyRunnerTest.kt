package local.solwatch.app.watch

import local.solwatch.app.data.RawResponse
import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import local.solwatch.app.data.ok
import local.solwatch.app.data.status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** d16: through the real Runner, a new "went dark" news line gives one alert (and reads /craft/map only for an unallied company). */
class DarkCompanyRunnerTest {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.NEWS })

    private fun news(vararg lines: String) = "[" + lines.joinToString(",") + "]"
    private fun line(id: Int, cid: Int, kind: String, text: String) = """{"id":$id,"companyId":$cid,"kind":"$kind","text":"$text","day":12000.5}"""

    private fun setup(newsBody: () -> String, craftBody: String): Setup {
        val game = Game()
        game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":1,"name":"Us"}""")
                "/companies" -> ok("""{"companies":[{"id":1,"name":"Us"}]}""")
                "/news" -> ok(newsBody())
                "/craft/map" -> ok(craftBody)
                else -> null
            }
        }
        return Setup(game)
    }

    @Test fun unalliedDarkCompanyGivesOneAlertWithSalvage() {
        var body = news(line(10, 5, "price_move", "old"))
        val craft = """{"missions":[{"status":"derelict","companyId":79,"lootValue":7000.0},{"status":"derelict","companyId":79,"lootValue":7160.0}]}"""
        val s = setup({ body }, craft)
        assertTrue(s.runner.step(set).alerts.isEmpty())          // first look is silent
        body = news(line(11, 79, "inactive", "Gamma went dark after two weeks of silence."), line(10, 5, "price_move", "old"))
        s.advance(11 * 60_000L)
        val alerts = s.runner.step(set).alerts.filter { it.kind == "company_dark" }
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].text, alerts[0].text.contains("2 derelict") && alerts[0].text.contains("\$14.16B"))
        assertEquals("dark:11", alerts[0].key)
        s.advance(11 * 60_000L)
        assertTrue("fires once", s.runner.step(set).alerts.none { it.kind == "company_dark" })
    }

    @Test fun alliedDarkCompanyGivesAlertWithoutReadingCraftMap() {
        var body = news(line(10, 5, "price_move", "old"))
        val s = setup({ body }, "{}")
        s.runner.step(set)
        body = news(line(12, 36, "inactive", "Alpha went dark. Its assets passed to alliance leader Beta."), line(10, 5, "price_move", "old"))
        s.advance(11 * 60_000L)
        val alerts = s.runner.step(set).alerts.filter { it.kind == "company_dark" }
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].text.contains("Beta"))
        assertTrue("no craft map read for an allied company", s.paths().none { it == "/craft/map" })
    }
}
