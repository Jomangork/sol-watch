package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * The backup file: one plain text (JSON) file with the app's settings, the notification levels, any logo pictures you chose and your saved emblems.
 * It never contains the game key, the alert history or the calendar. Whether the watcher is on is not part of it either, so
 * restoring never starts the watcher by itself. Pure logic (no Android types), so JVM tests cover it.
 */
object Backup {
    const val APP = "sol-watch-remake"
    const val VERSION = 1

    /** Settings keys that are left out of a backup. */
    private val LEFT_OUT = setOf("watching")

    class Parsed(val settings: JSONObject, val policy: String?, val images: Map<String, String>, val savedMs: Long, val navOrder: String? = null, val emblems: String? = null, val emblemFolders: String? = null)

    sealed class Problem(val message: String) {
        object NotABackup : Problem("That file is not a Sol Watch backup.")
        object TooNew : Problem("That backup was made by a newer version of the app. Update the app first.")
    }

    /** [images] are logo pictures already as base64 text, by slot ("company", "alliance"). */
    fun make(settingsJson: String, policyJson: String?, images: Map<String, String>, nowMs: Long, navOrder: String? = null, emblems: String? = null, emblemFolders: String? = null): String {
        val settings = runCatching { JSONObject(settingsJson) }.getOrDefault(JSONObject())
        LEFT_OUT.forEach { settings.remove(it) }
        val o = JSONObject()
            .put("app", APP)
            .put("version", VERSION)
            .put("savedMs", nowMs)
            .put("settings", settings)
        policyJson?.let { runCatching { o.put("policy", JSONObject(it)) } }
        o.put("images", JSONObject(images))
        navOrder?.let { o.put("navOrder", it) } // an extra part: older versions ignore it, and a backup without it leaves the order alone
        emblems?.let { e -> runCatching { o.put("emblems", JSONArray(e)) } } // an extra part too
        emblemFolders?.let { f -> runCatching { o.put("emblemFolders", JSONObject(f)) } }
        return o.toString(2)
    }

    /** Either the parsed backup or why it cannot be used. */
    fun parse(text: String): Pair<Parsed?, Problem?> {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null to Problem.NotABackup
        if (o.optString("app") != APP) return null to Problem.NotABackup
        if (o.optInt("version", 0) > VERSION) return null to Problem.TooNew
        val settings = o.optJSONObject("settings") ?: return null to Problem.NotABackup
        LEFT_OUT.forEach { settings.remove(it) }
        val images = o.optJSONObject("images")?.let { im -> im.keys().asSequence().associateWith { im.optString(it) }.filterValues { it.isNotBlank() } } ?: emptyMap()
        return Parsed(settings, o.optJSONObject("policy")?.toString(), images, o.optLong("savedMs", 0), o.optString("navOrder").takeIf { it.isNotBlank() }, o.optJSONArray("emblems")?.toString(), o.optJSONObject("emblemFolders")?.toString()) to null
    }
}
