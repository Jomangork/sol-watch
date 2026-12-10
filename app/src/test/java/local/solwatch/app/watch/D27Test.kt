package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Delivery-aware stock-out alerts (Tycho's Deuterium/helium-3, 4 Dec 2026). */
class D27Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val places = mapOf("moon/tycho" to "Tycho")
    private val goods = mapOf("fusion_fuel" to GoodInfo("Deuterium/helium-3", "refined", 1.0), "he3" to GoodInfo("Helium-3", "raw", 1.0))
    private fun at(day: Double) = clock.realMsFor(day)
    private val use = mapOf("moon/tycho|fusion_fuel" to FlowLine(-7.3, 0.0), "moon/tycho|he3" to FlowLine(-1.2, 0.0))

    private fun fuel(qty: Double) = StockLine("moon/tycho", "fusion_fuel", qty, -4.7)

    private fun vehicle(dest: String, arrive: Double, upTo: Boolean = false, good: String = "fusion_fuel") = """
        {"industry":{"vehicles":[{"id":1303,"kind":"surface_train","destinationId":"$dest","arriveDay":$arrive,"cargoGoodId":"$good","cargoQty":28.64,
          "stops":[{"placeId":"moon/tranquillitatis","load":{"goodId":"$good","qty":null}},{"placeId":"moon/tycho","upTo":$upTo}]}]}}"""

    @Test
    fun aTimedDeliveryThatLandsInTimeAndIsBigSilencesTheWarning() {
        val w = StockWatcher()
        val inbound = Inbound.parse(vehicle("moon/tycho", 12_100.5))
        assertEquals(1, inbound.timed.size)
        w.update(listOf(fuel(30.0)), use, goods, places, clock, at(12_100.0), inbound)
        // 4.7 t a day left 12 days... 7 t left: runs out in 1.5 days; the train lands in 0.4
        val a = w.update(listOf(fuel(7.0)), use, goods, places, clock, at(12_100.1), inbound)
        assertTrue(a.toString(), a.isEmpty())
        assertTrue("forecast dropped too", w.forecasts.isEmpty())
    }

    @Test
    fun aLateDeliveryStillWarnsAndSaysSo() {
        val w = StockWatcher()
        val inbound = Inbound.parse(vehicle("moon/tycho", 12_103.0))
        w.update(listOf(fuel(30.0)), use, goods, places, clock, at(12_100.0), inbound)
        val a = w.update(listOf(fuel(12.0)), use, goods, places, clock, at(12_100.1), inbound).single()
        assertEquals("stock_running_out_soon", a.kind)
        assertTrue(a.text, a.text.contains("after it runs out"))
    }

    @Test
    fun aRouteWithNoKnownTimeGivesOnlyAQuietHeadsUp() {
        val w = StockWatcher()
        val inbound = Inbound.parse(vehicle("moon/copernicus", 12_100.4))
        assertTrue(inbound.timed.none { it.placeId == "moon/tycho" }) // not heading to Tycho yet
        assertTrue("moon/tycho|fusion_fuel" in inbound.standing)
        w.update(listOf(fuel(30.0)), use, goods, places, clock, at(12_100.0), inbound)
        val a = w.update(listOf(fuel(12.0)), use, goods, places, clock, at(12_100.1), inbound).single()
        assertEquals("stock_delivery_expected", a.kind)
        assertEquals(Priority.LOW, a.priority)
        assertTrue(w.forecasts.single().detail.contains("a route brings more"))
    }

    @Test
    fun anUpToTargetStopNeverCountsSoTheGoodRidingRoundStillWarns() {
        val inbound = Inbound.parse(vehicle("moon/tycho", 12_100.5, upTo = true, good = "he3"))
        assertTrue(inbound.timed.isEmpty())
        assertTrue(inbound.standing.none { it.startsWith("moon/tycho|") })
        val w = StockWatcher()
        val he3 = { q: Double -> StockLine("moon/tycho", "he3", q, -1.2) }
        w.update(listOf(he3(200.0)), use, goods, places, clock, at(12_100.0), inbound)
        val a = w.update(listOf(he3(70.0)), use, goods, places, clock, at(12_100.1), inbound).single()
        assertEquals("stock_running_out", a.kind)
    }

    @Test
    fun noDeliveriesAtAllBehavesAsBefore() {
        val w = StockWatcher()
        w.update(listOf(fuel(30.0)), use, goods, places, clock, at(12_100.0))
        assertEquals("stock_running_out_soon", w.update(listOf(fuel(12.0)), use, goods, places, clock, at(12_100.1)).single().kind)
        assertTrue(AlertKinds.all.any { it.id == "stock_delivery_expected" })
    }

    /** Replays the logged Tycho probe (16 h, two refills): the old logic warned each lap, the new one stays quiet while the train is on its way. */
    @Test
    fun replayOfTheLoggedTychoProbe() {
        val file = listOf("../../reference/live/probe/tycho.jsonl", "../reference/live/probe/tycho.jsonl").map { java.io.File(it) }.firstOrNull { it.exists() } ?: java.io.File("none")
        org.junit.Assume.assumeTrue(file.exists())
        val oldW = StockWatcher()
        val newW = StockWatcher()
        var oldN = 0
        var newN = 0
        for (line in file.readLines().filter { it.isNotBlank() }) {
            val o = org.json.JSONObject(line)
            val ff = o.optJSONObject("stock")?.optJSONObject("fusion_fuel") ?: continue
            val day = o.getDouble("gameDay")
            val timed = ArrayList<GoodDelivery>()
            val standing = HashSet<String>()
            val vs = o.optJSONArray("vehicles")
            for (i in 0 until (vs?.length() ?: 0)) {
                val v = vs!!.getJSONObject(i)
                val cargo = v.optJSONArray("cargo")
                val hasFuel = cargo != null && (0 until cargo.length()).any { cargo.getJSONArray(it).getString(0) == "fusion_fuel" }
                val stops = v.optJSONArray("stops")
                val list = (0 until (stops?.length() ?: 0)).map { stops!!.getJSONObject(it) }
                val upTo = list.any { it.optString("p") == "moon/tycho" && it.optBoolean("upTo", false) }
                fun loads(st: org.json.JSONObject) = st.optString("load") == "fusion_fuel" || (st.optJSONArray("also")?.let { al -> (0 until al.length()).any { al.optString(it) == "fusion_fuel" } } ?: false)
                val loadedElsewhere = list.any { it.optString("p") != "moon/tycho" && loads(it) }
                val visits = list.any { it.optString("p") == "moon/tycho" }
                if (upTo || !visits || !(hasFuel || loadedElsewhere)) continue
                if (v.optString("dest") == "moon/tycho") timed += GoodDelivery("moon/tycho", "fusion_fuel", v.getDouble("arrive"), 28.0, "surface train")
                else standing += "moon/tycho|fusion_fuel"
            }
            val line1 = StockLine("moon/tycho", "fusion_fuel", ff.getDouble("qty"), ff.getDouble("rate"))
            oldN += oldW.update(listOf(line1), use, goods, places, clock, at(day)).size
            val na = newW.update(listOf(line1), use, goods, places, clock, at(day), Inbound(timed, standing))
            newN += na.count { it.priority != Priority.LOW }
        }
        println("Tycho replay: old logic $oldN alerts, new logic $newN above quiet")
        assertTrue("old logic warned each lap ($oldN)", oldN >= 4)
        assertEquals("the new logic only leaves quiet notes", 0, newN)
    }
}
