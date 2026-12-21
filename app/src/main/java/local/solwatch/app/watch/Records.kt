package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * Badges and Solar News about us.
 *  - `/records` lists every badge every company has earned: {companyId, badgeId, day, first}. About 18 KB gzipped, 304 when unchanged.
 *    Ours are announced once; a badge another company is first in Sol to earn is announced once too (a race to know about).
 *  - `/news` is the latest 50 Solar News lines. Only the ones that name us and are not already covered elsewhere
 *    (combat, craft and badge alerts have their own) are announced: sabotage, raids, crew lost, colony evacuated, a failed launch,
 *    a project honour.
 * Both are silent at the first look (what was already there is not news) and survive a restart.
 */

data class BadgeRow(val companyId: Long, val badgeId: String, val day: Double, val first: Boolean)

object RecordsParse {
    @Throws(JSONException::class)
    fun badges(body: String): List<BadgeRow> {
        val a = JSONObject(body).getJSONArray("badges")
        val out = ArrayList<BadgeRow>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val id = o.optString("badgeId")
            if (id.isEmpty() || !o.has("companyId") || o.isNull("companyId")) continue
            out += BadgeRow(o.getLong("companyId"), id, o.optDouble("day", Double.NaN), o.optBoolean("first"))
        }
        return out
    }

    /** "frequent_flyer_ii" becomes "Frequent Flyer II". The game gives ids, not names, so this works for badges added later too. */
    fun badgeName(id: String): String {
        val roman = setOf("i", "ii", "iii", "iv", "v", "vi")
        return id.split('_').filter { it.isNotEmpty() }.joinToString(" ") { w ->
            if (w in roman) w.uppercase() else w.replaceFirstChar { it.uppercase() }
        }
    }
}

class BadgeWatcher {
    private var seeded = false
    private val ours = LinkedHashSet<String>()
    private val firsts = LinkedHashSet<String>()

    fun update(rows: List<BadgeRow>, myId: Long?, nameOf: (Long) -> String, nowMs: Long): List<Alert> {
        if (myId == null || rows.isEmpty()) return emptyList() // an empty list is a bad read, not "all badges gone"
        val out = ArrayList<Alert>()
        val first = !seeded
        for (r in rows.sortedBy { if (it.day.isNaN()) Double.MAX_VALUE else it.day }) {
            if (r.companyId == myId) {
                if (!ours.add(r.badgeId)) continue
                if (first) continue
                val name = RecordsParse.badgeName(r.badgeId)
                val firstInSol = r.first
                out += Alert(
                    "badge_earned", Priority.NORMAL,
                    if (firstInSol) "First in Sol: $name" else "Badge earned: $name",
                    (if (firstInSol) "We are the first company in Sol to earn $name. " else "We earned $name. ") + "Every badge earns a merit to spend on a perk.",
                    r.day, nowMs, "badge:${r.badgeId}", "/records", "Company",
                )
                if (r.first) firsts += r.badgeId
            } else if (r.first) {
                if (!firsts.add(r.badgeId)) continue
                if (first) continue
                val name = RecordsParse.badgeName(r.badgeId)
                out += Alert(
                    "badge_rival_first", Priority.NORMAL, "Rival first: $name",
                    "${nameOf(r.companyId)} is the first company in Sol to earn $name.",
                    r.day, nowMs, "badge_first:${r.badgeId}", "/records", "Company", who = Who.company(nameOf(r.companyId)),
                )
            }
        }
        // our own first-in-Sol badges are known even when announced earlier
        rows.filter { it.first && it.companyId == myId }.forEach { firsts += it.badgeId }
        seeded = true
        return out.take(MAX_PER_LOOK)
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("ours", JSONArray(ours.toList())).put("firsts", JSONArray(firsts.toList())).toString()

    companion object {
        const val MAX_PER_LOOK = 6
        fun restore(json: String): BadgeWatcher = BadgeWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("ours")?.let { a -> for (i in 0 until a.length()) w.ours += a.getString(i) }
                o.optJSONArray("firsts")?.let { a -> for (i in 0 until a.length()) w.firsts += a.getString(i) }
            }
        }
    }
}

data class NewsRow(val id: Long, val companyId: Long?, val kind: String, val text: String, val day: Double)

object NewsParse {
    /** `/news` is a plain list, newest first. */
    @Throws(JSONException::class)
    fun rows(body: String): List<NewsRow> {
        val a = JSONArray(body)
        val out = ArrayList<NewsRow>(a.length())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (!o.has("id")) continue
            out += NewsRow(
                o.getLong("id"), if (o.isNull("companyId") || !o.has("companyId")) null else o.getLong("companyId"),
                o.optString("kind"), o.optString("text"), o.optDouble("day", Double.NaN),
            )
        }
        return out
    }
}

class NewsWatcher {
    private var seeded = false
    private var lastId = 0L
    /** d16: "went dark" and "returned" lines (kinds inactive, return) that arrived in the last look; the runner turns them into alerts (it may read the salvage value first). */
    private var dark: List<NewsRow> = emptyList()
    fun takeDark(): List<NewsRow> = dark.also { dark = emptyList() }
    /** Places where our crews walked off the job (Clear Sky): place name to (the "output stops until" date, when we saw the line). */
    private val walkOffs = LinkedHashMap<String, Pair<String, Long>>()

    /** The line for a "site stopped" alert at a place whose crews walked off the job lately, or null. [title] is the alert title ("... stopped at <place>"). */
    fun walkOffNote(title: String, nowMs: Long): String? {
        val hit = walkOffs.entries.lastOrNull { nowMs - it.value.second <= WALK_OFF_KEEP_MS && title.contains(it.key, ignoreCase = true) } ?: return null
        val until = hit.value.first.takeIf { it.isNotEmpty() }?.let { " Its output stops until $it." } ?: ""
        return "The crews there walked off the job in support of Clear Sky (Solar News).$until This is not a supply problem."
    }

    /** d48: places where saboteurs cut power to our outpost lately (Solar News "strike"): place name to when we saw the line. A power cut stops the outpost for about 3 game days (API chat, 10 Dec). */
    private val sabotages = LinkedHashMap<String, Long>()

    /** The line for a "site stopped" alert at a place whose power saboteurs cut lately, or null. */
    fun sabotageNote(title: String, nowMs: Long): String? {
        val hit = sabotages.entries.lastOrNull { nowMs - it.value <= SABOTAGE_KEEP_MS && title.contains(it.key, ignoreCase = true) } ?: return null
        return "Saboteurs cut power to our outpost there (Solar News); a power cut stops an outpost for about 3 game days (seen ${TimeSpan.words(nowMs - hit.value)} ago). This is not a supply problem."
    }

    private fun noteSabotage(rows: List<NewsRow>, myId: Long?, myName: String?, nowMs: Long) {
        sabotages.entries.removeAll { nowMs - it.value > SABOTAGE_KEEP_MS }
        for (r in rows.filter { it.id > lastId }.sortedBy { it.id }) {
            if (r.kind != "strike" || !r.text.contains("cut power", ignoreCase = true)) continue
            if (!(r.companyId == myId || (!myName.isNullOrBlank() && r.text.contains(myName)))) continue
            val place = SABOTAGE_PLACE.find(r.text)?.groupValues?.get(1)?.trim() ?: continue
            sabotages.remove(place)
            sabotages[place] = nowMs
            while (sabotages.size > 20) sabotages.remove(sabotages.keys.first())
        }
    }

    private fun noteWalkOffs(rows: List<NewsRow>, myId: Long?, myName: String?, nowMs: Long) {
        walkOffs.entries.removeAll { nowMs - it.value.second > WALK_OFF_KEEP_MS }
        for (r in rows.sortedBy { it.id }) {
            if (!r.text.contains("walked off the job")) continue
            if (!(r.companyId == myId || (!myName.isNullOrBlank() && r.text.contains(myName)))) continue
            val place = WALK_PLACE.find(r.text)?.groupValues?.get(1)?.trim()?.removeSuffix(" outpost")?.removeSuffix(" station")?.removeSuffix(" base")?.removeSuffix(" colony")?.trim() ?: continue
            if (place.isEmpty()) continue
            val until = WALK_UNTIL.find(r.text)?.groupValues?.get(1) ?: ""
            walkOffs.remove(place)
            walkOffs[place] = until to nowMs
            while (walkOffs.size > 20) walkOffs.remove(walkOffs.keys.first())
        }
    }

    /** [myName] may be unknown (null): then only lines tagged with our company id count. */
    fun update(rows: List<NewsRow>, myId: Long?, myName: String?, nowMs: Long): List<Alert> {
        if (myId == null || rows.isEmpty()) return emptyList()
        noteWalkOffs(rows, myId, myName, nowMs)
        if (seeded) noteSabotage(rows, myId, myName, nowMs) // only lines that arrive while we watch: an old one's age is unknown
        val newest = rows.maxOf { it.id }
        if (!seeded) {
            seeded = true
            lastId = newest
            return emptyList()
        }
        val out = ArrayList<Alert>()
        dark = rows.filter { it.id > lastId && (it.kind == "inactive" || it.kind == "return") }.sortedBy { it.id }.take(MAX_DARK_PER_LOOK)
        for (r in rows.filter { it.id > lastId }.sortedBy { it.id }) {
            val title = TITLES[r.kind] ?: continue
            if (r.kind == "segment" && !r.text.contains("lapsed")) continue // other segment news is tax and permit announcements
            val named = r.companyId == myId || (!myName.isNullOrBlank() && r.text.contains(myName))
            if (!named) continue
            out += Alert(
                if (r.kind == "project_honor") "news_honor" else "news_hit", Priority.NORMAL, title, r.text,
                r.day, nowMs, "news:${r.id}", "/news", "Company",
            )
        }
        if (newest > lastId) lastId = newest
        return out.take(MAX_PER_LOOK)
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("lastId", lastId).put(
        "walk", JSONArray().also { a -> walkOffs.forEach { (p, v) -> a.put(JSONObject().put("p", p).put("u", v.first).put("t", v.second)) } },
    ).put("sab", JSONArray().also { a -> sabotages.forEach { (p, t) -> a.put(JSONObject().put("p", p).put("t", t)) } }).toString()

    companion object {
        const val MAX_PER_LOOK = 6
        /** d55: dark / back-from-dark lines taken in one look (it was 6 and the rest were lost). */
        const val MAX_DARK_PER_LOOK = 25
        /** News kinds worth an alert when they name us. Combat, craft and badge lines are left out: those have their own alerts. */
        val TITLES = mapOf(
            "strike" to "Sabotage against us",
            "raid" to "Raid on our station",
            "crew_lost" to "Crew lost",
            "colony_evacuated" to "Colony evacuated",
            "launch_failure" to "Launch failed",
            "project_honor" to "Project honour",
            "clear_sky" to "Crews walked off the job",
            "segment" to "Claim lapsed",
        )
        const val WALK_OFF_KEEP_MS = 24L * 3_600_000L
        /** 3 game days = 3 real hours. */
        const val SABOTAGE_KEEP_MS = 3L * 3_600_000L
        private val SABOTAGE_PLACE = Regex(" at (.+?)\\.?$")
        private val WALK_PLACE = Regex("[’']s (.+?) walked off")
        private val WALK_UNTIL = Regex("until ([0-9]{4}-[0-9]{2}-[0-9]{2})")

        fun restore(json: String): NewsWatcher = NewsWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                w.lastId = o.optLong("lastId")
                o.optJSONArray("sab")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { e -> w.sabotages[e.getString("p")] = e.optLong("t") } }
                o.optJSONArray("walk")?.let { a ->
                    for (i in 0 until a.length()) a.getJSONObject(i).let { e -> w.walkOffs[e.getString("p")] = e.optString("u") to e.optLong("t") }
                }
            }
        }
    }
}
