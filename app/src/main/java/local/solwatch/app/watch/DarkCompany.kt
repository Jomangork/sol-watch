package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale

/**
 * d16: a company went dark (Solar News `kind: "inactive"`). Two wordings (API chat, 12 Dec, from the news log):
 *  - allied:   "X went dark. Its assets passed to alliance leader Y."  (the leader takes the cash and the working craft)
 *  - unallied: "X went dark after two weeks of silence." (+ " N derelict spacecraft are up for salvage.")  (its craft become derelicts)
 * The salvage value is the sum of `lootValue` ($M) over `/craft/map` missions with `status: "derelict"` whose `companyId` is the dark company.
 * The dark limit is exactly 14 days without activity; the stations and sites of a dark company are hidden (not deleted) and come back if it returns.
 */
object DarkCompany {
    data class Event(val newsId: Long, val companyId: Long?, val name: String, val allied: Boolean, val leader: String?, val derelictsInText: Int?)
    data class Salvage(val count: Int, val totalMillions: Double)

    private val NAME = Regex("^(.+?) went dark")
    private val LEADER = Regex("passed to alliance leader (.+?)\\.?\\s*$")
    private val DERELICTS = Regex("([0-9]+) derelict spacecraft")

    /** The event for a `/news` row of kind "inactive", or null for anything else. */
    fun parse(r: NewsRow): Event? {
        if (r.kind != "inactive") return null
        val name = NAME.find(r.text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val leader = LEADER.find(r.text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val allied = leader != null || r.text.contains("assets passed", ignoreCase = true)
        return Event(r.id, r.companyId, name, allied, leader, DERELICTS.find(r.text)?.groupValues?.get(1)?.toIntOrNull())
    }

    /** The company named in a `/news` row of kind "return" ("X returned to business after a long silence."), or null. */
    fun parseReturn(r: NewsRow): String? =
        if (r.kind != "return") null else Regex("^(.+?) returned to business").find(r.text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun returnAlert(name: String, newsId: Long, day: Double, nowMs: Long): Alert = Alert(
        "company_return", Priority.LOW, "$name is back from dark",
        "$name returned to business after a long silence. Its stations and sites, hidden while it was dark, show again.",
        day, nowMs, "return:$newsId", "/news", "Company",
    )

    /** Alerts for changes seen in the company list that no news line told. Which alliance a company was in is not known here. More than [MANY] at once become one alert. */
    fun statusAlerts(changes: List<DarkStatus.Change>, name: (Long) -> String, salvage: (Long) -> Salvage?, day: Double, nowMs: Long): List<Alert> =
        changes.groupBy { it.dark }.flatMap { (dark, list) ->
            val kind = if (dark) "company_dark" else "company_return"
            val priority = if (dark) Priority.NORMAL else Priority.LOW
            fun key(c: DarkStatus.Change) = (if (dark) "dark" else "return") + ":s${c.id}:${c.seenMs}"
            if (list.size > MANY) listOf(Alert(
                kind, priority, if (dark) "${list.size} companies went dark" else "${list.size} companies are back from dark",
                list.map { name(it.id) }.sorted().joinToString(", ") + ". Seen in the company list since the last look.", day, nowMs, key(list[0]), "/companies", "Company",
            )) else list.map { c ->
                val n = name(c.id)
                val left = if (dark) salvage(c.id)?.takeIf { it.count > 0 }?.let { " ${it.count} derelict spacecraft are up for salvage, about ${money(it.totalMillions)} in all (the first team to arrive takes it)." } ?: "" else ""
                Alert(
                    kind, priority, if (dark) "$n went dark" else "$n is back from dark",
                    if (dark) "$n went dark after 14 days without activity.$left Its stations and sites are hidden, not lost: they come back if it returns."
                    else "$n returned to business after a long silence. Its stations and sites, hidden while it was dark, show again.",
                    day, nowMs, key(c), "/companies", "Company", who = Who.company(n),
                )
            }
        }

    private const val MANY = 4

    /** The derelicts left by [darkId] in a `/craft/map` reply: how many and their total `lootValue` in $M; null when the reply cannot be read. */
    fun salvage(craftMapBody: String, darkId: Long): Salvage? {
        val missions = runCatching { JSONObject(craftMapBody).optJSONArray("missions") }.getOrNull() ?: return null
        var n = 0
        var total = 0.0
        for (i in 0 until missions.length()) {
            val m = missions.optJSONObject(i) ?: continue
            if (m.optString("status") != "derelict" || m.optLong("companyId", -1L) != darkId || m.isNull("lootValue")) continue
            n++
            total += m.optDouble("lootValue", 0.0)
        }
        return Salvage(n, total)
    }

    /** "$1.87B", "$700M". */
    fun money(millions: Double): String =
        if (millions >= 1000.0) String.format(Locale.ROOT, "\$%.2fB", millions / 1000.0) else String.format(Locale.ROOT, "\$%.0fM", millions)

    fun alert(e: Event, salvage: Salvage?, day: Double, nowMs: Long): Alert {
        val text = if (e.allied) {
            "${e.name} went dark after 14 days without activity. Its cash and working craft passed to its alliance leader" +
                (e.leader?.let { " $it" } ?: "") + ", so there is nothing to salvage. Its stations and sites are hidden, not lost: they come back if it returns."
        } else {
            val up = when {
                salvage != null && salvage.count > 0 -> " ${salvage.count} derelict spacecraft are up for salvage, about ${money(salvage.totalMillions)} in all (the first team to arrive takes it)."
                // d55: the news line's own count wins over a craft list that has none yet (the derelicts may not be listed yet)
                e.derelictsInText != null && e.derelictsInText > 0 -> " ${e.derelictsInText} derelict spacecraft are up for salvage."
                salvage != null -> " No derelict spacecraft were seen for it."
                else -> ""
            }
            "${e.name} went dark after two weeks of silence.$up Its stations and sites are hidden, not lost: they come back if it returns."
        }
        return Alert(
            "company_dark", Priority.NORMAL, if (e.allied) "${e.name} went dark (allied)" else "${e.name} went dark",
            text, day, nowMs, "dark:${e.newsId}", "/news", "Company", who = Who.company(e.name),
        )
    }
}
