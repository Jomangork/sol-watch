package local.solwatch.app.watch

import org.json.JSONObject

/**
 * The backup file: one plain text (JSON) file with the app's settings, the notification levels and any logo pictures you chose.
 * It never contains the game key, the alert history or the calendar. Whether the watcher is on is not part of it either, so
 * restoring never starts the watcher by itself. Pure logic (no Android types), so JVM tests cover it.
 */
object Backup {
    const val APP = "sol-watch-remake"
    const val VERSION = 1

    /** Settings keys that are left out of a backup. */
    private val LEFT_OUT = setOf("watching")

    class Parsed(val settings: JSONObject, val policy: String?, val images: Map<String, String>, val savedMs: Long)

    sealed class Problem(val message: String) {
        object NotABackup : Problem("That file is not a Sol Watch backup.")
        object TooNew : Problem("That backup was made by a newer version of the app. Update the app first.")
    }

    /** [images] are logo pictures already as base64 text, by slot ("company", "alliance"). */
    fun make(settingsJson: String, policyJson: String?, images: Map<String, String>, nowMs: Long): String {
        val settings = runCatching { JSONObject(settingsJson) }.getOrDefault(JSONObject())
        LEFT_OUT.forEach { settings.remove(it) }
        val o = JSONObject()
            .put("app", APP)
            .put("version", VERSION)
            .put("savedMs", nowMs)
            .put("settings", settings)
        policyJson?.let { runCatching { o.put("policy", JSONObject(it)) } }
        o.put("images", JSONObject(images))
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
        return Parsed(settings, o.optJSONObject("policy")?.toString(), images, o.optLong("savedMs", 0)) to null
    }
}
