package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PlotPickerTest {
    private val bodies = """{"bodies":[
      {"id":"sun","name":"Sun","type":"star","parent":null},
      {"id":"jupiter","name":"Jupiter","type":"planet","parent":"sun"},
      {"id":"ganymede","name":"Ganymede","type":"moon","parent":"jupiter"},
      {"id":"callisto","name":"Callisto","type":"moon","parent":"jupiter"},
      {"id":"ceres","name":"Ceres","type":"dwarf","parent":"sun"},
      {"id":"pallas","name":"Pallas","type":"asteroid","parent":"sun"},
      {"id":"juno","name":"Juno","type":"asteroid","parent":"sun"}]}"""
    private val places = """{"places":[
      {"id":"ganymede/tros","name":"Tros","kind":"surface","bodyId":"ganymede"},
      {"id":"ganymede/a","name":"a Ganymede plot","kind":"surface","bodyId":"ganymede"},
      {"id":"callisto/a","name":"Valhalla","kind":"surface","bodyId":"callisto"},
      {"id":"ceres/a","name":"Occator","kind":"surface","bodyId":"ceres"},
      {"id":"pallas/a","name":"Pallas south","kind":"surface","bodyId":"pallas"},
      {"id":"juno/a","name":"Juno one","kind":"surface","bodyId":"juno"},
      {"id":"LEO","name":"Low Earth orbit","kind":"orbit","bodyId":"earth"}]}"""
    private val factions = """{"outposts":[
      {"siteId":"ganymede/tros","companyId":22,"factionId":null},
      {"siteId":"callisto/a","companyId":23,"factionId":null},
      {"siteId":"ceres/a","companyId":null,"factionId":"wsa"},
      {"siteId":"pallas/a","companyId":51,"factionId":null}]}"""

    private fun tree(src: PlotSource) = PlotPicker.build(places, bodies, factions, 22, setOf(22L, 23L), src)

    @Test
    fun allShowsSystemsBodiesAndPlotsWithBeltLast() {
        val t = tree(PlotSource.ALL)
        assertEquals(listOf("Ceres", "Jupiter", "Belt"), t.map { it.name })
        val jupiter = t.first { it.id == "jupiter" }
        assertEquals(listOf("Callisto", "Ganymede"), jupiter.bodies.map { it.name })
        assertEquals(listOf("a Ganymede plot", "Tros"), jupiter.bodies.last().plots.map { it.name })
        assertEquals(listOf("Juno", "Pallas"), t.last().bodies.map { it.name })
    }

    @Test
    fun onlySurfacePlotsAreListed() {
        assertTrue(tree(PlotSource.ALL).flatMap { it.bodies }.flatMap { it.plots }.none { it.id == "LEO" })
    }

    @Test
    fun sourceSwitchFiltersByHolder() {
        assertEquals(listOf("ganymede/tros"), tree(PlotSource.OURS).flatMap { it.bodies }.flatMap { it.plots }.map { it.id })
        assertEquals(listOf("callisto/a"), tree(PlotSource.ALLIANCE).flatMap { it.bodies }.flatMap { it.plots }.map { it.id })
        assertEquals(setOf("ganymede/a", "juno/a"), tree(PlotSource.FREE).flatMap { it.bodies }.flatMap { it.plots }.map { it.id }.toSet())
    }

    @Test
    fun anAlliedPlotWeHaveFoundedOnIsOursAndOtherwiseStaysAlliance() {
        // callisto/a is claimed by ally 23: Alliance until we hold something there
        assertEquals(Holder.ALLIANCE, PlotPicker.holderOf("callisto/a", 22, setOf(22L, 23L), PlotPicker.outposts(factions)))
        val withUs = PlotPicker.holderOf("callisto/a", 22, setOf(22L, 23L), PlotPicker.outposts(factions), setOf("callisto/a"))
        assertEquals(Holder.OURS, withUs)
        val t = PlotPicker.build(places, bodies, factions, 22, setOf(22L, 23L), PlotSource.ALLIANCE, setOf("callisto/a"))
        assertEquals(emptyList<String>(), t.flatMap { it.bodies }.flatMap { it.plots }.map { it.id })
        val ours = PlotPicker.build(places, bodies, factions, 22, setOf(22L, 23L), PlotSource.OURS, setOf("callisto/a"))
        assertEquals(setOf("ganymede/tros", "callisto/a"), ours.flatMap { it.bodies }.flatMap { it.plots }.map { it.id }.toSet())
    }

    @Test
    fun emptySystemsAreDropped() {
        assertEquals(listOf("Jupiter"), tree(PlotSource.OURS).map { it.name })
    }

    @Test
    fun factionAndOtherCompanyHeldPlotsAreOther() {
        val all = tree(PlotSource.ALL).flatMap { it.bodies }.flatMap { it.plots }.associateBy { it.id }
        assertEquals(Holder.OTHER, all["ceres/a"]!!.holder)
        assertEquals(Holder.OTHER, all["pallas/a"]!!.holder)
        assertEquals(Holder.FREE, all["juno/a"]!!.holder)
    }

    @Test
    fun realSavedRepliesGiveJupiterWithSixGanymedePlots() {
        val dir = File("../../../api-samples")
        fun latest(d: String): String? = File(dir, d).listFiles { f -> f.name.endsWith(".json") }?.maxByOrNull { it.name }
            ?.let { JSONObject(it.readText()).get("body").toString() }
        val p = latest("reference__places"); val b = latest("reference__bodies"); val f = latest("factions")
        assumeTrue(p != null && b != null && f != null)
        val t = PlotPicker.build(p!!, b!!, f!!, 22, emptySet(), PlotSource.ALL)
        val jupiter = t.first { it.id == "jupiter" }
        assertEquals(6, jupiter.bodies.first { it.id == "ganymede" }.plots.size)
        assertTrue(t.sumOf { s -> s.bodies.sumOf { it.plots.size } } >= 120) // 120 when first saved, 138 on 2 Dec: live data grows
        assertEquals("Belt", t.last().name)
    }
}
