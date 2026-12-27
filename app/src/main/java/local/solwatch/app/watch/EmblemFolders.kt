package local.solwatch.app.watch

import org.json.JSONObject

/** The three folders of My emblems. The player can rename them; an emblem keeps the id, so a new name never moves anything. */
object EmblemFolders {
    const val LOGO = "logo"
    const val MAX_NAME = 20
    val STOCK = linkedMapOf("fleets" to "Fleets", "ground" to "Ground forces", LOGO to "Company logo")

    /** [saved] holds only the renamed ones. Every folder is in the result, in the fixed order. */
    fun read(saved: String?): Map<String, String> {
        val o = runCatching { JSONObject(saved.orEmpty()) }.getOrNull()
        return STOCK.mapValues { (id, stock) -> clean(o?.optString(id).orEmpty()).ifEmpty { stock } }
    }

    fun write(names: Map<String, String>): String = JSONObject(names.filter { (id, n) -> id in STOCK && n != STOCK[id] }).toString()

    private fun clean(typed: String) = typed.trim().take(MAX_NAME).trim()

    /** [names] with folder [id] called [typed]; an empty name gives the stock one back. */
    fun rename(names: Map<String, String>, id: String, typed: String): Map<String, String> = names + (id to clean(typed).ifEmpty { STOCK.getValue(id) })

    /** Whether another folder already has this name. */
    fun taken(names: Map<String, String>, id: String, typed: String): Boolean = names.any { it.key != id && it.value.equals(clean(typed), ignoreCase = true) }
}
