package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** d36: construction and craft grouping per read, money wording, the construction body, and finding an alert for the full view. */
class D57Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)

    private fun bill(ref: String, ready: Double) = WorkBill("shipyard", ref, "a shipyard", "at Tros $ref", ready)

    @Test
    fun constructionsReadySecondsApartAreOneAlertInTheSameRead() {
        val w = ConstructionWatcher()
        // ready 20 s apart (0.01 game day = 36 s real here is more; use 0.0002 day)
        w.update(listOf(bill("a", 12_010.0), bill("b", 12_010.0003), bill("c", 12_010.0006)), clock, at(12_001.0))
        val out = w.update(emptyList(), clock, at(12_010.01)) // one ordinary read after all three
        val a = out.single()
        assertEquals("3 constructions finished", a.title)
        assertEquals(3, a.text.lines().size)
    }

    @Test
    fun aSingleConstructionBodyDoesNotRepeatTheTitle() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("a", 12_010.0)), clock, at(12_001.0))
        val a = w.update(emptyList(), clock, at(12_010.01)).single()
        assertEquals("Construction finished", a.title)
        assertEquals("A shipyard at Tros a.", a.text)
        assertEquals("construction_finished", a.kind)
    }

    private fun mission(id: Int, status: String, name: String = "Coyote-$id") =
        """{"id":$id,"companyId":22,"name":"$name","status":"$status","destinationId":"callisto","launchDay":12000.0,"arriveDay":12010.0,"endDay":${if (status == "transit") "null" else "12009.0"},"outcome":null,"rangeQueued":false,"launchRegion":"guiana"}"""

    private fun craft(vararg m: String) = CraftParse.parse("""{"missions":[${m.joinToString(",")}],"losses":[],"safeMode":[],"capsules":[]}""")

    @Test
    fun craftLaunchedAndCompletedInOneReadAreOneAlertEachAndSinglesKeepTheirText() {
        val w = CraftWatcher()
        w.update(craft(mission(1, "preparing"), mission(2, "preparing"), mission(3, "preparing"), mission(4, "active"), mission(5, "active"), mission(6, "active")), 22, clock, at(12_001.0))
        val out = w.update(craft(mission(1, "transit"), mission(2, "transit"), mission(3, "transit"), mission(4, "complete"), mission(5, "complete"), mission(6, "active")), 22, clock, at(12_002.0))
        val launched = out.single { it.kind == "craft_launched" }
        assertEquals("3 craft launched", launched.title)
        assertEquals(3, launched.text.lines().size)
        assertTrue(launched.text.lines().all { it.startsWith("\u2022 ") })
        val done = out.single { it.kind == "craft_completed" }
        assertEquals("2 craft missions complete", done.title)
        // a single one keeps today's text
        val w2 = CraftWatcher()
        w2.update(craft(mission(1, "preparing")), 22, clock, at(12_001.0))
        val one = w2.update(craft(mission(1, "transit")), 22, clock, at(12_002.0)).single()
        assertEquals("Craft launched", one.title)
        assertEquals("Coyote-1 launched for Callisto.", one.text)
        assertEquals("craft:1:transit", one.key)
    }

    @Test
    fun groupedCraftAlertHasAStableKeyAndNothingRepeats() {
        val w = CraftWatcher()
        w.update(craft(mission(1, "preparing"), mission(2, "preparing")), 22, clock, at(12_001.0))
        val first = w.update(craft(mission(1, "transit"), mission(2, "transit")), 22, clock, at(12_002.0)).single()
        assertTrue(first.key.startsWith("group:"))
        assertTrue(w.update(craft(mission(1, "transit"), mission(2, "transit")), 22, clock, at(12_003.0)).isEmpty())
    }

    @Test
    fun moneyUsesHomesFormatEverywhere() {
        assertEquals("\$123B", GameText.money(123_229.4))
        assertEquals("\$1.23B", GameText.money(1_232.0))
        assertEquals("\$153M", GameText.money(153.2))
        assertEquals("\$2.5M", GameText.money(2.5))
        assertEquals("\$123B + 5 RP", GameText.reward(123_229.4, 5.0))
        assertEquals("\$217B", GlanceText.money(217_000.0))
        assertEquals("\$662M", GlanceText.money(662.0))
        assertEquals("+\$1.10B/day", GlanceText.income(1_100.0))
        assertEquals("\$1.23B", CraftWatcher.money(1_232.0)) // two decimals under $10B, as Home's income
        assertEquals("\$153M", CraftWatcher.money(153.0))
        assertEquals("unknown", CraftWatcher.money(Double.NaN))
    }

    @Test
    fun anAlertIsFoundByKeyForTheFullViewAndAMissingOneIsLeftOut() {
        val store = MemoryStore()
        val grouped = Alert("craft_launched", Priority.LOW, "3 craft launched", "\u2022 a\n\u2022 b\n\u2022 c", 1.0, 1000L, "group:x", "/craft", "Craft")
        val single = Alert("craft_failed", Priority.URGENT, "Craft failed", "Coyote failed!", 1.0, 2000L, "craft:9:failed", "/craft", "Craft")
        store.saveAlert(grouped, 1000L); store.saveAlert(single, 2000L)
        assertEquals(grouped, store.alertByKey("group:x")?.alert)
        assertNull(store.alertByKey("nope"))
        val found = AlertFull.find(store, listOf("craft:9:failed", "gone", "group:x"))
        assertEquals(listOf("Craft failed", "3 craft launched"), found.map { it.title })
        assertEquals("\u2022 a\n\u2022 b\n\u2022 c", found[1].text) // the whole body, nothing cut
        assertTrue(AlertFull.find(store, listOf("gone")).isEmpty())
    }

    @Test
    fun aPlannedNotificationCarriesTheKeysOfItsAlerts() {
        val shown = ArrayList<PlannedNotification>()
        val n = Notifier(NotifyPolicy(), NotificationSink { shown += it; true })
        val a = Alert("craft_failed", Priority.URGENT, "Craft failed", "x", 1.0, 1000L, "k1", "/craft", "Craft")
        val b = Alert("craft_failed", Priority.URGENT, "Craft failed", "y", 1.0, 1001L, "k2", "/craft", "Craft")
        assertEquals(listOf("k1"), n.plan(listOf(a), 0)!!.keys)
        assertEquals(listOf("k1", "k2"), n.plan(listOf(a, b), 0)!!.keys)
        assertEquals(40, AlertFull.pack((1..100).map { "k$it" }).size)
    }
}
