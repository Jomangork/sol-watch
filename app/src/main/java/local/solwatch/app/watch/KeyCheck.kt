package local.solwatch.app.watch

import org.json.JSONObject

/**
 * Reads the `/api/v1` index (works with any key; its `sections[]` lists only the sections THIS key can read) and says,
 * in plain words, which parts of the app that key will and will not feed. Pure logic.
 * The exact section ids are not written down anywhere we have (the notes only show `["company"]`), so names are compared
 * loosely (letters and digits only, lower case). A section is called missing only when the list was understood: at least
 * one entry matched something the app knows. Otherwise the answer is "could not tell", never a wrong "missing".
 */
object KeyCheck {
    /** What the app uses, the loose names a section may go by, and what is lost without it. */
    data class Need(val label: String, val names: Set<String>, val lost: String, val required: Boolean)

    val NEEDS = listOf(
        Need("Company", setOf("company"), "money, queues, supplies, construction and the calendar", true),
        Need("Research", setOf("research"), "research alerts", true),
        Need("Industry", setOf("industry"), "storage, stock, site and power alerts", true),
        Need("Launches and craft", setOf("craft", "launchesandcraft", "launches"), "craft arrival alerts", true),
        Need("Fleets", setOf("fleets"), "incoming fleet and battle alerts", true),
        Need("Account", setOf("account"), "the daily gift reminder", false),
        Need("Contracts", setOf("contracts"), "contract board and alliance job alerts", false),
        Need("Factions and deals", setOf("factions", "factionsanddeals", "deals"), "deal offers and ship broker alerts", false),
        Need("Alliance", setOf("alliance"), "ally and hostile marks (incoming-fleet alerts may include friends)", false),
        Need("Public chat", setOf("chat", "publicchat"), "global chat", false),
        Need("Alliance chat", setOf("alliancechat", "chatalliance"), "alliance chat", false),
    )

    data class Result(val sections: List<String>?, val missing: List<Need>, val understood: Boolean)

    /** The `sections` list of the index reply, or null when the reply has none. */
    fun sectionsOf(body: String): List<String>? = runCatching {
        val arr = JSONObject(body).optJSONArray("sections") ?: return null
        // Seen live (2026-11-20): each entry is an object {id, title, endpoints[]}, e.g. id "company", title "Company".
        // A plain string is accepted too. Each section is kept as "id|title" so either name can match.
        (0 until arr.length()).mapNotNull { i ->
            when (val e = arr.opt(i)) {
                is JSONObject -> listOf(e.optString("id"), e.optString("title")).filter { it.isNotBlank() }.joinToString("|").takeIf { it.isNotEmpty() }
                is String -> e.takeIf { it.isNotBlank() }
                else -> null
            }
        }
    }.getOrNull()

    fun check(sections: List<String>?): Result {
        if (sections == null) return Result(null, emptyList(), false)
        val have = sections.flatMap { it.split("|") }.map(::norm).toSet()
        val known = NEEDS.flatMap { it.names }.toSet()
        val understood = have.any { it in known }
        val missing = if (understood) NEEDS.filter { n -> n.names.none { it in have } } else emptyList()
        return Result(sections, missing, understood)
    }

    /** The lines for the Settings screen. */
    fun describe(r: Result): String {
        if (r.sections == null) return "The key works, but the game did not say which sections it has, so I cannot check them."
        if (!r.understood) return "The key works. Its sections: ${r.sections.joinToString(", ") { it.substringAfter("|") }.ifEmpty { "none listed" }}. I could not match them to the app's needs."
        if (r.missing.isEmpty()) return "The key works and can read everything the app uses."
        val req = r.missing.filter { it.required }
        val opt = r.missing.filterNot { it.required }
        val lines = ArrayList<String>()
        lines += "The key works, but some sections are missing."
        if (req.isNotEmpty()) lines += "Needed, missing: " + req.joinToString("; ") { "${it.label} (no ${it.lost})" } + "."
        if (opt.isNotEmpty()) lines += "Optional, missing: " + opt.joinToString("; ") { "${it.label} (no ${it.lost})" } + "."
        lines += "Change a key's sections in the game under Settings, Account, API keys."
        return lines.joinToString(" ")
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
}
