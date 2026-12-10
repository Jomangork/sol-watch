package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the user does not want to hear about. An entry for a company is its number ("#93" or "93", the number shown
 * in alerts such as "Company #93") or its name (matched without regard to capital letters against the names the app
 * knows: your alliance members and chat speakers). An entry for a place is its id ("ganymede/b") or its name.
 *
 *  - [companies]: fleets of these companies never raise an "incoming fleet" alert;
 *  - [places]: nothing incoming to these places raises an alert;
 *  - [earthMoon]: NOT READ since d25 (kept so saved settings load); Earth and Moon space now follows the game's rules in Combat.kt;
 *  - [chatCompanies]: chat messages from these companies are not alerted.
 * Ignoring never touches battles that involve us: those always come through.
 */
data class IgnoreSettings(
    val companies: List<String> = emptyList(),
    val places: List<String> = emptyList(),
    val earthMoon: Boolean = true,
    val chatCompanies: List<String> = emptyList(),
) {
    fun companyIgnored(id: Long, names: Map<Long, String>): Boolean = matchesCompany(companies, id, names)
    fun chatMuted(id: Long, name: String?): Boolean = matchesCompany(chatCompanies, id, name?.let { mapOf(id to it) } ?: emptyMap())

    fun placeIgnored(placeId: String, names: Map<String, String>): Boolean {
        val name = names[placeId]
        return places.any { it.equals(placeId, ignoreCase = true) || (name != null && it.equals(name, ignoreCase = true)) }
    }

    fun toJson(): String = JSONObject()
        .put("companies", JSONArray(companies)).put("places", JSONArray(places))
        .put("earthMoon", earthMoon).put("chatCompanies", JSONArray(chatCompanies)).toString()

    companion object {
        const val MAX_ENTRIES = 50
        const val MAX_LENGTH = 60

        /** Tidies what the user typed: trimmed, one space between words, not too long. Null if nothing usable is left. */
        fun clean(input: String): String? {
            val t = input.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH)
            return t.ifEmpty { null }
        }

        /** The list with [input] added, unless it is empty, a duplicate (ignoring capitals) or the list is full. */
        fun added(list: List<String>, input: String): List<String> {
            val e = clean(input) ?: return list
            return if (list.size >= MAX_ENTRIES || list.any { it.equals(e, ignoreCase = true) }) list else list + e
        }

        private fun matchesCompany(entries: List<String>, id: Long, names: Map<Long, String>): Boolean {
            val name = names[id]
            return entries.any { e ->
                val digits = e.removePrefix("#").trim()
                if (digits.isNotEmpty() && digits.all { it.isDigit() }) digits.toLongOrNull() == id
                else name != null && e.equals(name, ignoreCase = true)
            }
        }

        /** A damaged or missing saved value gives the defaults (nothing ignored, Earth and Moon ignored). */
        fun fromJson(json: String?): IgnoreSettings = runCatching {
            val o = JSONObject(json ?: return@runCatching IgnoreSettings())
            IgnoreSettings(strings(o.optJSONArray("companies")), strings(o.optJSONArray("places")), o.optBoolean("earthMoon", true), strings(o.optJSONArray("chatCompanies")))
        }.getOrDefault(IgnoreSettings())

        private fun strings(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { clean(a.optString(it)) }.distinctBy { it.lowercase() }.take(MAX_ENTRIES)
    }
}
