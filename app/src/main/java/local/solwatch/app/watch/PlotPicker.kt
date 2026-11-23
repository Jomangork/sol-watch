package local.solwatch.app.watch

import org.json.JSONObject

/** Who holds a plot, seen from our company. */
enum class Holder { OURS, ALLIANCE, FREE, OTHER }

/** The picker's source switch: Ours, Alliance, Free, All. */
enum class PlotSource(val label: String) {
    OURS("Ours"), ALLIANCE("Alliance"), FREE("Free"), ALL("All");

    fun accepts(h: Holder): Boolean = when (this) {
        OURS -> h == Holder.OURS
        ALLIANCE -> h == Holder.ALLIANCE
        FREE -> h == Holder.FREE
        ALL -> true
    }
}

data class Plot(val id: String, val name: String, val bodyId: String, val holder: Holder)
data class PickerBody(val id: String, val name: String, val plots: List<Plot>)
data class PickerSystem(val id: String, val name: String, val bodies: List<PickerBody>)

/**
 * Colony plan picker data: System, then Body, then Plot (the plan's first step). Pure logic, no network.
 *
 * Plots are the "surface" places of `/reference/places`. A body's system is found by walking up its parent: a moon belongs to
 * its planet (Ganymede to Jupiter); a planet is its own system; each dwarf planet (Ceres, Vesta, Pluto) is its own system;
 * every asteroid goes into one group named "Belt" (asteroids with one plot each would otherwise fill the list).
 * Holders come from `/factions` `outposts[]` (`{siteId, companyId, factionId}`): our company id is ours, a company in our
 * alliance is Alliance, a plot with no row is Free, anything else is Other. A plot where we already hold something
 * ([presence]: places with a row in `/company` `sustainment` or a station) is Ours even when an ally holds the claim; an allied
 * plot we have nothing on stays Alliance.
 * Only plots are read here; Earth has regions, not plots, so it never appears.
 */
object PlotPicker {
    const val BELT_ID = "belt"

    private class Body(val id: String, val name: String, val type: String, val parent: String?)

    /** `/factions` outposts: place id to (company id or null, faction id or null). */
    fun outposts(factionsBody: String): Map<String, Pair<Long?, String?>> {
        val arr = JSONObject(factionsBody).optJSONArray("outposts") ?: return emptyMap()
        val out = HashMap<String, Pair<Long?, String?>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val site = m.optString("siteId", "")
            if (site.isEmpty()) continue
            val company = if (m.isNull("companyId")) null else m.optLong("companyId")
            val faction = if (m.isNull("factionId")) null else m.optString("factionId", "").ifEmpty { null }
            out[site] = company to faction
        }
        return out
    }

    fun holderOf(placeId: String, myId: Long, friends: Set<Long>, outposts: Map<String, Pair<Long?, String?>>, presence: Set<String> = emptySet()): Holder {
        // a plot where we already hold people, stock or a station is ours, whoever holds the claim (allies share a claim)
        if (placeId in presence) return Holder.OURS
        val row = outposts[placeId] ?: return Holder.FREE
        val company = row.first ?: return Holder.OTHER
        return when {
            company == myId -> Holder.OURS
            company in friends -> Holder.ALLIANCE
            else -> Holder.OTHER
        }
    }

    /**
     * Builds the tree for [source]. Systems, bodies and plots are sorted by name; the Belt group goes last. Systems and bodies
     * left with no plot after the filter are dropped. Unknown bodies (not in the bodies list) are kept under their own id.
     */
    fun build(placesBody: String, bodiesBody: String, factionsBody: String, myId: Long, friends: Set<Long>, source: PlotSource, presence: Set<String> = emptySet()): List<PickerSystem> {
        val bodies = HashMap<String, Body>()
        JSONObject(bodiesBody).optJSONArray("bodies")?.let { arr ->
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val id = b.optString("id", "")
                if (id.isEmpty()) continue
                bodies[id] = Body(id, b.optString("name", "").ifEmpty { id }, b.optString("type", ""), if (b.isNull("parent")) null else b.optString("parent", "").ifEmpty { null })
            }
        }
        val posts = outposts(factionsBody)

        fun systemOf(bodyId: String): Pair<String, String> {
            var cur = bodies[bodyId] ?: return bodyId to bodyId
            if (cur.type == "asteroid") return BELT_ID to "Belt"
            var guard = 0
            while (cur.type == "moon" && guard++ < 6) cur = cur.parent?.let { bodies[it] } ?: break
            return cur.id to cur.name
        }

        val byBody = LinkedHashMap<String, MutableList<Plot>>()
        JSONObject(placesBody).optJSONArray("places")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (p.optString("kind") != "surface") continue
                val id = p.optString("id", "")
                val bodyId = p.optString("bodyId", "")
                if (id.isEmpty() || bodyId.isEmpty()) continue
                val holder = holderOf(id, myId, friends, posts, presence)
                if (!source.accepts(holder)) continue
                byBody.getOrPut(bodyId) { ArrayList() } += Plot(id, p.optString("name", "").ifEmpty { id }, bodyId, holder)
            }
        }

        val systems = LinkedHashMap<String, Pair<String, MutableList<PickerBody>>>()
        for ((bodyId, plots) in byBody) {
            val (sysId, sysName) = systemOf(bodyId)
            val bodyName = bodies[bodyId]?.name ?: bodyId
            systems.getOrPut(sysId) { sysName to ArrayList() }.second += PickerBody(bodyId, bodyName, plots.sortedBy { it.name.lowercase() })
        }
        return systems.map { (id, v) -> PickerSystem(id, v.first, v.second.sortedBy { it.name.lowercase() }) }
            .sortedWith(compareBy({ it.id == BELT_ID }, { it.name.lowercase() }))
    }
}
