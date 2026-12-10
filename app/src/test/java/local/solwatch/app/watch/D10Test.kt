package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d10: supplies falling with and without a delivery on the way; supplies back with the crew count (shapes read live 3 Dec 2026). */
class D10Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private val now = clock.realMsFor(12500.0)
    private val names = mapOf("io/outpost1" to "Outpost One", "ganymede/a" to "Ganymede A")

    private fun company(place: String, crew: Double, netDays: Double?, draw: Double = 0.027): String =
        """{"sustainment":[{"placeId":"$place","crew":$crew,"supplies":{"held":1,"drawPerDay":$draw,"netDaysLeft":${netDays ?: "null"}}}]}"""

    @Test
    fun deliveriesAreReadFromPodsVehiclesAndMassDrivers() {
        val craft = """{"missions":[
            {"id":1,"companyId":22,"name":"Hauler","status":"transit","payloadId":"cargo_pod","destinationId":"io","siteId":"io/outpost1","crew":0,"arriveDay":12515.72,"cargo":{"crew_supplies":434.61}},
            {"id":2,"companyId":22,"name":"Shuttle","status":"preparing","payloadId":"crew_pod","destinationId":"io","siteId":"io/outpost2","crew":20,"arriveDay":12516.08,"cargo":{"supplies":5,"crew_supplies":15}},
            {"id":3,"companyId":22,"name":"Done","status":"complete","payloadId":"cargo_pod","destinationId":"io","siteId":"io/a","crew":0,"arriveDay":12400,"cargo":{"crew_supplies":9}},
            {"id":4,"companyId":22,"name":"Station","status":"transit","payloadId":"cargo_pod","destinationId":"LEO","siteId":null,"crew":0,"arriveDay":12515,"cargo":{"crew_supplies":7}}]}"""
        val c = SupplyDeliveries.fromCraft(CraftParse.parse(craft).missions, 22)
        assertEquals(listOf("io/outpost1", "io/outpost2", "LEO"), c.map { it.placeId })
        assertEquals(15.0, c[1].qty, 1e-9)
        val industry = """{"industry":{"vehicles":[
            {"id":2316,"kind":"surface_train","regionId":"ganymede/e","destinationId":"ganymede/a","arriveDay":12513.5,"cargoGoodId":"crew_supplies","cargoQty":100,"extraCargo":[{"goodId":"lithium","qty":200}]},
            {"id":5,"kind":"heavy_freighter","regionId":"x","destinationId":"orbit/mars","arriveDay":12514,"cargoGoodId":"lithium","cargoQty":50,"extraCargo":[{"goodId":"crew_supplies","qty":12}]},
            {"id":6,"kind":"train","regionId":"x","destinationId":"y","arriveDay":12514,"cargoGoodId":"natural_gas","cargoQty":50,"extraCargo":[]},
            {"id":7,"kind":"tug","regionId":"LEO","destinationId":null,"arriveDay":null,"cargoGoodId":null,"cargoQty":0,"extraCargo":[]}]},
            "surface":{"shipments":[{"id":28489,"fromId":"moon","toId":"LEO","cargo":[{"qty":20,"goodId":"hydrolox_fuel"},{"qty":5,"goodId":"crew_supplies"}],"arriveDay":12513.65}]}}"""
        val v = SupplyDeliveries.fromIndustry(industry)
        assertEquals(listOf("ganymede/a", "orbit/mars", "LEO"), v.map { it.placeId })
        assertEquals("surface train", v[0].how)
        assertEquals("mass driver", v[2].how)
        assertEquals(12.0, v[1].qty, 1e-9)
        val hours = SupplyDeliveries.arrivalHours(v, clock, now)
        assertEquals(13.5 / 1.0, hours["ganymede/a"]!!, 1e-6) // game days equal real hours here
    }

    @Test
    fun aDeliveryInTimeGivesOneQuietNoticePerMark() {
        val w = SupplyOutlook()
        val d = listOf(Delivery("io/outpost1", 12510.0, 400.0, "pod"))
        assertTrue(w.update(company("io/outpost1", 26.0, 90.0), d, names, clock, now).isEmpty()) // above 72 h
        val a = w.update(company("io/outpost1", 26.0, 60.0), d, names, clock, now).single()
        assertEquals("supplies_incoming", a.kind)
        assertEquals(Priority.LOW, a.priority)
        assertTrue(a.text, a.text.contains("lands in about 10 h"))
        assertTrue(w.update(company("io/outpost1", 26.0, 59.0), d, names, clock, now).isEmpty()) // same mark: once
        assertEquals("supplyflow:io/outpost1:48", w.update(company("io/outpost1", 26.0, 40.0), d, names, clock, now).single().key)
    }

    @Test
    fun nothingComingALateDeliveryOrATinyOneIsUrgent() {
        val none = SupplyOutlook().update(company("io/outpost1", 26.0, 60.0), emptyList(), names, clock, now).single()
        assertEquals("supplies_gap_early", none.kind) // 60 h left: Gentle (d37)
        assertEquals(Priority.NORMAL, none.priority)
        assertTrue(none.text, none.text.contains("Nothing is headed there"))
        val late = SupplyOutlook().update(company("io/outpost1", 26.0, 20.0), listOf(Delivery("io/outpost1", 12530.0, 400.0, "pod")), names, clock, now).single()
        assertEquals(Priority.NORMAL, late.priority) // 20 h left
        assertTrue(late.text, late.text.contains("after the supplies run out"))
        val tiny = SupplyOutlook().update(company("io/outpost1", 26.0, 60.0), listOf(Delivery("io/outpost1", 12510.0, 0.05, "pod")), names, clock, now).single()
        assertEquals(Priority.NORMAL, tiny.priority)
        assertTrue(tiny.text, tiny.text.contains("too small"))
        // another place's delivery does not count
        assertEquals("supplies_gap_early", SupplyOutlook().update(company("io/outpost1", 26.0, 60.0), listOf(Delivery("io/a", 12510.0, 400.0, "pod")), names, clock, now).single().kind)
    }

    @Test
    fun quietCasesAndTheRefillRestart() {
        val w = SupplyOutlook(MemoryStore())
        assertTrue(w.update(company("io/outpost1", 26.0, null), emptyList(), names, clock, now).isEmpty()) // production keeps up
        assertTrue(w.update(company("io/outpost1", 0.0, 10.0), emptyList(), names, clock, now).isEmpty()) // no crew: not watched
        assertEquals(1, w.update(company("io/outpost1", 26.0, 70.0), emptyList(), names, clock, now).size)
        assertTrue(SupplyOutlook(MemoryStore()).update(company("io/outpost1", 26.0, 0.0), emptyList(), names, clock, now).isEmpty()) // at zero: CrewRisk
        assertTrue(w.update(company("io/outpost1", 26.0, 500.0), emptyList(), names, clock, now).isEmpty()) // refilled
        assertEquals(1, w.update(company("io/outpost1", 26.0, 70.0), emptyList(), names, clock, now).size) // warns again
        // a restart keeps what was already said
        val store = MemoryStore()
        SupplyOutlook(store).update(company("io/outpost1", 26.0, 70.0), emptyList(), names, clock, now)
        assertTrue(SupplyOutlook(store).update(company("io/outpost1", 26.0, 69.0), emptyList(), names, clock, now).isEmpty())
    }

    @Test
    fun suppliesBackSaysHowManyCrewWereLostAndRemain() {
        val r = CrewRisk(MemoryStore())
        val eta = mapOf("io/outpost1" to 3.0)
        assertTrue(r.update(company("io/outpost1", 26.0, 5.0), names, clock, now, eta).isEmpty())
        val out = r.update(company("io/outpost1", 26.0, 0.0), names, clock, now, eta).single()
        assertTrue(out.text, out.text.contains("first lands in about 3 h"))
        r.update(company("io/outpost1", 24.0, 0.0), names, clock, now, eta)
        r.update(company("io/outpost1", 22.0, 0.0), names, clock, now, eta)
        val back = r.update(company("io/outpost1", 22.0, 900.0), names, clock, now).single()
        assertEquals("supplies_restored", back.kind)
        assertEquals(Priority.NORMAL, back.priority)
        assertTrue(back.text, back.text.contains("At least 4 crew were lost") && back.text.contains("22 remain"))
        assertTrue(r.update(company("io/outpost1", 22.0, 900.0), names, clock, now).isEmpty()) // once
        // production catching up (no net days left) also ends the spell
        val r2 = CrewRisk(MemoryStore())
        r2.update(company("io/outpost1", 10.0, 0.0), names, clock, now)
        assertTrue(r2.update(company("io/outpost1", 10.0, null), names, clock, now).single().text.contains("No crew were lost that I saw"))
    }
}
