package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** SCRATCH (not part of the app): dumps the planner's buildings for the six Callisto plots so they can be compared with the advisor's page. */
class CallistoPlanDumpScratch {
    @Test
    fun dump() {
        val base = File("../../../api-samples")
        fun latest(d: String): String? = File(base, d).listFiles { f -> f.name.endsWith(".json") }?.maxByOrNull { it.name }
            ?.let { JSONObject(it.readText()).get("body").toString() }
        val recipes = latest("reference__recipes"); val places = latest("reference__places")
        assumeTrue(recipes != null && places != null)
        val out = JSONObject()
        for (id in listOf("callisto/a", "callisto/b", "callisto/c", "callisto/d", "callisto/e", "callisto/valhalla")) {
            val phases = PlanModel.build(recipes, places, id)
            val arr = JSONArray()
            for (p in phases) for (st in p.stages) for (s in st.steps) {
                val c = s.cond
                val o = JSONObject().put("phase", p.id).put("title", s.title)
                when (c) {
                    is Cond.Site -> o.put("type", "site").put("kind", c.kind).put("good", c.good()).put("level", c.level)
                    is Cond.Plant -> o.put("type", "plant").put("kind", c.kind).put("level", c.level)
                    else -> o.put("type", "other")
                }
                arr.put(o)
            }
            val notes = JSONArray(); phases.forEach { p -> p.notes.forEach { notes.put("P${p.id}: $it") } }
            out.put(id, JSONObject().put("steps", arr).put("notes", notes))
        }
        File("C:/Users/the owner/AppData/Local/Temp/claude/be138b57021fc85e/dbe0edc4-dec6-4c47-9e55-827942e6410e/scratchpad/app_plans.json").writeText(out.toString(1))
    }

    private fun Cond.Site.good() = this.goodId
}
