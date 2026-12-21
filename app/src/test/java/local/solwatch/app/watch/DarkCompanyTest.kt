package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkCompanyTest {
    private fun row(id: Long, cid: Long?, text: String, kind: String = "inactive") = NewsRow(id, cid, kind, text, 12711.4)

    @Test fun allied_wording() {
        val e = DarkCompany.parse(row(26546, 36, "Alpha Co went dark. Its assets passed to alliance leader Beta Industries."))!!
        assertTrue(e.allied); assertEquals("Alpha Co", e.name); assertEquals("Beta Industries", e.leader); assertEquals(36L, e.companyId)
    }

    @Test fun unallied_wording_with_and_without_derelicts() {
        val a = DarkCompany.parse(row(1, 117, "Gamma went dark after two weeks of silence. 1 derelict spacecraft are up for salvage."))!!
        assertFalse(a.allied); assertEquals(1, a.derelictsInText); assertNull(a.leader)
        val b = DarkCompany.parse(row(2, 111, "Delta went dark after two weeks of silence."))!!
        assertFalse(b.allied); assertNull(b.derelictsInText)
    }

    @Test fun other_kinds_and_odd_text_are_ignored() {
        assertNull(DarkCompany.parse(row(3, 5, "X went independent after its founder left.", "company")))
        assertNull(DarkCompany.parse(row(4, 5, "something else entirely")))
    }

    @Test fun salvage_sums_only_that_companys_derelicts() {
        val body = """{"missions":[
            {"status":"derelict","companyId":84,"lootValue":1247.5},
            {"status":"derelict","companyId":84,"lootValue":700.0},
            {"status":"derelict","companyId":90,"lootValue":55.0},
            {"status":"active","companyId":84,"lootValue":null},
            {"status":"derelict","companyId":84,"lootValue":null}]}"""
        val s = DarkCompany.salvage(body, 84)!!
        assertEquals(2, s.count); assertEquals(1947.5, s.totalMillions, 0.001)
        assertEquals(0, DarkCompany.salvage(body, 7)!!.count)
        assertNull(DarkCompany.salvage("not json", 84))
    }

    @Test fun money_text() {
        assertEquals("\$1.87B", DarkCompany.money(1865.24)); assertEquals("\$700M", DarkCompany.money(700.0))
    }

    @Test fun alert_texts() {
        val allied = DarkCompany.alert(DarkCompany.parse(row(9, 36, "Alpha went dark. Its assets passed to alliance leader Beta."))!!, null, 1.0, 1000L)
        assertEquals("company_dark", allied.kind); assertEquals("dark:9", allied.key)
        assertTrue(allied.title.contains("allied")); assertTrue(allied.text.contains("Beta")); assertTrue(allied.text.contains("nothing to salvage"))
        val un = DarkCompany.alert(DarkCompany.parse(row(10, 79, "Gamma went dark after two weeks of silence."))!!, DarkCompany.Salvage(4, 28500.0), 1.0, 1000L)
        assertTrue(un.text.contains("4 derelict")); assertTrue(un.text.contains("\$28.50B"))
        val none = DarkCompany.alert(DarkCompany.parse(row(11, 80, "Eps went dark after two weeks of silence."))!!, DarkCompany.Salvage(0, 0.0), 1.0, 1000L)
        assertTrue(none.text.contains("No derelict"))
        val unknown = DarkCompany.alert(DarkCompany.parse(row(12, 81, "Zeta went dark after two weeks of silence. 2 derelict spacecraft are up for salvage."))!!, null, 1.0, 1000L)
        assertTrue(unknown.text.contains("2 derelict"))
    }

    @Test fun news_watcher_hands_over_new_dark_lines_and_is_silent_at_first_look() {
        val w = NewsWatcher()
        val old = row(100, 5, "Old went dark after two weeks of silence.")
        assertTrue(w.update(listOf(old), 1L, "Us", 0L).isEmpty()); assertTrue(w.takeDark().isEmpty())
        val fresh = row(101, 36, "Alpha went dark. Its assets passed to alliance leader Beta.")
        assertTrue(w.update(listOf(fresh, old), 1L, "Us", 0L).isEmpty())   // no generic alert: the runner builds it
        val d = w.takeDark(); assertEquals(1, d.size); assertEquals(101L, d[0].id)
        assertTrue(w.takeDark().isEmpty())
        w.update(listOf(fresh, old), 1L, "Us", 0L); assertTrue(w.takeDark().isEmpty())  // seen already
        assertNotNull(DarkCompany.parse(d[0]))
    }
}

class DarkCompanyReturnTest {
    private fun row(id: Long, kind: String, text: String) = NewsRow(id, 29, kind, text, 12478.5)

    @Test fun returnLineIsParsedAndMakesAQuietAlert() {
        val name = DarkCompany.parseReturn(row(5, "return", "LGS Aerospace returned to business after a long silence."))
        assertEquals("LGS Aerospace", name)
        assertNull(DarkCompany.parseReturn(row(6, "inactive", "X went dark after two weeks of silence.")))
        val a = DarkCompany.returnAlert(name!!, 5, 1.0, 1000L)
        assertEquals("company_return", a.kind); assertEquals(Priority.LOW, a.priority); assertEquals("return:5", a.key)
        assertTrue(a.title.contains("back from dark"))
    }

    @Test fun watcherHandsOverReturnLinesToo() {
        val w = NewsWatcher()
        val old = row(100, "price_move", "old")
        w.update(listOf(old), 1L, "Us", 0L)
        w.update(listOf(row(101, "return", "Zed Co returned to business after a long silence."), old), 1L, "Us", 0L)
        assertEquals(listOf(101L), w.takeDark().map { it.id })
    }

    @Test fun the_news_count_wins_over_an_empty_craft_list() {
        val e = DarkCompany.parse(NewsRow(1L, 117L, "inactive", "Gamma went dark after two weeks of silence. 3 derelict spacecraft are up for salvage.", 12711.4))!!
        val t = DarkCompany.alert(e, DarkCompany.Salvage(0, 0.0), 12711.4, 0L).text
        assertTrue(t, t.contains("3 derelict spacecraft are up for salvage"))
        assertFalse(t, t.contains("No derelict"))
        val none = DarkCompany.parse(NewsRow(2L, 111L, "inactive", "Delta went dark after two weeks of silence.", 12711.4))!!
        assertTrue(DarkCompany.alert(none, DarkCompany.Salvage(0, 0.0), 12711.4, 0L).text.contains("No derelict"))
    }

    @Test fun back_from_dark_is_quiet_and_dark_stays_gentle() {
        assertEquals(NotifyLevel.NONE, AlertKinds.defaultLevel("company_return"))
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("company_dark"))
    }
}
