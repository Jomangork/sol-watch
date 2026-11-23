package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class KitPlannerTest {
    private val masses = mapOf("structure" to 1.0, "power_unit" to 0.5, "avionics" to 0.2, "reactor" to 5.0, "catalyst" to 1.0)

    @Test
    fun aStandardKitWeighsTenPointFourTonnes() {
        val r = KitPlanner.compute(KitSettings(counts = mapOf("standard" to 1)), masses, null)
        assertEquals(10.4, r.partsT, 1e-9)
        assertEquals(listOf("structure", "power_unit", "avionics"), r.goods.map { it.goodId })
        assertEquals(listOf(8.0, 4.0, 2.0), r.goods.map { it.qty })
        assertEquals(listOf(8.0, 2.0, 0.4), r.goods.map { it.tonnes })
    }

    @Test
    fun kitsAddUpPerGood() {
        // 4 standard kits + a bunker + 1 fusion plant: structures 32 + 24 + 40 = 96
        val r = KitPlanner.compute(KitSettings(counts = mapOf("standard" to 4, "bunker" to 1, "fusion" to 1, "catalyst" to 2)), masses, null)
        assertEquals(96.0, r.goods.first { it.goodId == "structure" }.qty, 1e-9)
        assertEquals(16.0 + 2.0 + 20.0, r.goods.first { it.goodId == "power_unit" }.qty, 1e-9)
        assertEquals(10.0, r.goods.first { it.goodId == "catalyst" }.tonnes, 1e-9)
    }

    @Test
    fun missingWeightsUseTheDefaultsAndOneTonneForUnknownGoods() {
        val r = KitPlanner.compute(KitSettings(counts = mapOf("standard" to 1, "fission" to 1)), emptyMap(), null)
        assertEquals(10.4 + 10.0, r.partsT, 1e-9) // reactors 5 t each by default
        val odd = KitPlanner.compute(KitSettings(counts = mapOf("x" to 1)), emptyMap(), null, listOf(KitType("x", "X", listOf("widget" to 3.0), "")))
        assertEquals(3.0, odd.partsT, 1e-9)
    }

    @Test
    fun defenceKitsFromTheNotes() {
        val r = KitPlanner.compute(KitSettings(counts = mapOf("pd_battery" to 2, "lz_guns" to 1)), masses + ("sensor_suite" to 0.2), null)
        assertEquals(12.0 * 2 + 14.0, r.goods.first { it.goodId == "structure" }.qty, 1e-9)
        assertEquals(4.0, r.goods.first { it.goodId == "sensor_suite" }.qty, 1e-9)
        assertEquals(0.8, r.goods.first { it.goodId == "sensor_suite" }.tonnes, 1e-9)
    }

    @Test
    fun fissionLevelsBringFuelForTheBuffer() {
        // 2 levels x 0.01 t x 48 game days (2 real days) = 0.96 t; no fission kits, no fuel
        val r = KitPlanner.compute(KitSettings(counts = mapOf("fission" to 2), bufferDays = 2), masses, null)
        assertEquals(0.96, r.fuelT, 1e-9)
        assertEquals(0.0, KitPlanner.compute(KitSettings(), masses, null).fuelT, 1e-9)
        assertEquals(10.0 * 2 + 0.96, r.packT, 1e-9) // 2 reactors x 5 t per level x 2 levels = 20 t, plus fuel
    }

    @Test
    fun crewIsOptionalAndOrganicUsesTheGlossaryRate() {
        assertEquals(0.0, KitPlanner.compute(KitSettings(), masses, null).organicT, 1e-9)
        // 6 crew * 1.4 kg * 48 game days = 403.2 kg
        assertEquals(0.266688, KitPlanner.compute(KitSettings(crew = 6, bufferDays = 2), masses, null).organicT, 1e-9)
    }

    @Test
    fun typedOrganicsReplaceTheCrewFigureAndSurviveEncoding() {
        val r = KitPlanner.compute(KitSettings(crew = 6, bufferDays = 2, organicT = 3.5), masses, null)
        assertEquals(3.5, r.organicT, 1e-9)
        val s = KitSettings(counts = mapOf("standard" to 1), organicT = 2.5)
        assertEquals(s, KitSettings.decode(s.encode()))
        // settings saved before the field existed (six parts) still load
        assertEquals(4, KitSettings.decode("standard=4;0;2;;;").count("standard"))
    }

    @Test
    fun mechanicalIsTypedOrEstimatedOrUnknown() {
        val s = KitSettings(counts = mapOf("standard" to 4), bufferDays = 2)
        val none = KitPlanner.compute(s, masses, null)
        assertNull(none.mechanicalT)
        val est = KitPlanner.compute(s, masses, 0.5) // 0.5 t per level a game day * 4 kits * 48 game days
        assertEquals(96.0, est.mechanicalT!!, 1e-9)
        assertTrue(est.mechanicalEstimated)
        val typed = KitPlanner.compute(s.copy(mechanicalT = 30.0), masses, 0.5)
        assertEquals(30.0, typed.mechanicalT!!, 1e-9)
        assertFalse(typed.mechanicalEstimated)
    }

    @Test
    fun usedAndFreeTonnageFollowWhatWasTyped() {
        val s = KitSettings(counts = mapOf("standard" to 2), availableT = 50.0, loadedT = 10.0)
        val r = KitPlanner.compute(s, masses, null)
        assertEquals(20.8, r.packT, 1e-9)
        assertEquals(30.8, r.usedT, 1e-9)
        assertEquals(19.2, r.freeT!!, 1e-9)
        val over = KitPlanner.compute(s.copy(availableT = 25.0), masses, null)
        assertTrue(over.freeT!! < 0)
        assertNull(KitPlanner.compute(KitSettings(), masses, null).freeT)
    }

    @Test
    fun settingsRoundTripAndStayInRange() {
        val s = KitSettings(mapOf("standard" to 3, "bunker" to 1), 6, 4, 120.5, 8.0, 12.0)
        assertEquals(s, KitSettings.decode(s.encode()))
        assertEquals(KitSettings(), KitSettings.decode("junk"))
        assertEquals(99, KitSettings(bufferDays = 99).clamped().bufferDays)
        assertEquals(365, KitSettings(bufferDays = 999).clamped().bufferDays)
        assertEquals(1, KitSettings(bufferDays = 0).clamped().bufferDays)
        assertNull(KitSettings(availableT = -4.0).clamped().availableT)
    }

    @Test
    fun realSavedGoodsListGivesTheGameWeights() {
        val f = File("../../../api-samples/reference__goods").listFiles { x -> x.name.endsWith(".json") }?.maxByOrNull { it.name }
        assumeTrue(f != null)
        val m = KitPlanner.masses(org.json.JSONObject(f!!.readText()).get("body").toString())
        assertNotNull(m["power_unit"])
        assertEquals(0.5, m["power_unit"]!!, 1e-9)
        assertEquals(0.2, m["avionics"]!!, 1e-9)
        assertEquals(10.4, KitPlanner.compute(KitSettings(counts = mapOf("standard" to 1)), m, null).partsT, 1e-9)
    }
}
