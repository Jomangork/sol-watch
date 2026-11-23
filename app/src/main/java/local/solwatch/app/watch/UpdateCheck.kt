package local.solwatch.app.watch

import org.json.JSONObject

/**
 * The app's own update check. It reads the newest release of the app's GitHub repository (one small public read of
 * `api.github.com`, no key, no account, nothing about the user is sent) and says whether it is newer than the installed
 * version. It never downloads or installs anything: the person opens the release page and installs it themselves.
 * Pure logic. NOTE: a private repository cannot be read without a token, which the app must never carry, so until the
 * releases are public the check answers "no release page yet".
 */
data class ReleaseInfo(val tag: String, val name: String, val url: String, val notes: String)

/** What is remembered between checks (kept on the phone, not part of the settings backup). */
data class UpdateState(
    val okMs: Long = 0L,
    val tryMs: Long = 0L,
    val tag: String = "",
    val url: String = "",
    val notes: String = "",
    /** The release tag already announced with an alert, so it is announced once. */
    val notifiedTag: String = "",
) {
    fun toJson(): String = JSONObject().put("okMs", okMs).put("tryMs", tryMs).put("tag", tag).put("url", url).put("notes", notes)
        .put("notifiedTag", notifiedTag).toString()

    companion object {
        fun fromJson(json: String?): UpdateState = runCatching {
            val o = JSONObject(json ?: return UpdateState())
            UpdateState(o.optLong("okMs"), o.optLong("tryMs"), o.optString("tag"), o.optString("url"), o.optString("notes"), o.optString("notifiedTag"))
        }.getOrDefault(UpdateState())
    }
}

object UpdateCheck {
    /** The GitHub account and repository the app looks at. Change here if the repository is named differently. */
    const val REPO = "Jomangork/sol-watch"
    const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PAGE_PREFIX = "https://github.com/$REPO/"

    /** The newest release in a `releases/latest` reply, or null when it has no usable tag. Drafts and pre-releases are ignored. */
    fun parse(body: String): ReleaseInfo? = runCatching {
        val o = JSONObject(body)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val tag = o.optString("tag_name").trim()
        if (tag.isEmpty() || versionParts(tag).isEmpty()) return null
        val url = o.optString("html_url").trim().let { if (it.startsWith(PAGE_PREFIX)) it else PAGE_PREFIX + "releases" }
        ReleaseInfo(tag, o.optString("name").ifBlank { tag }, url, o.optString("body").trim().take(1500))
    }.getOrNull()

    /** The numbers in a version: "v1.10.2-beta" gives [1, 10, 2]. */
    fun versionParts(v: String): List<Int> =
        Regex("\\d+").findAll(v.trim().removePrefix("v").removePrefix("V").substringBefore("-").substringBefore("+")).map { it.value.toIntOrNull() ?: 0 }.toList()

    /** The dev number of a dev version: "0.2.0d3" gives 3, a release gives null. A dev build comes before the release it leads up to. */
    fun devPart(v: String): Int? = Regex("\\d+d(\\d+)\\s*$").find(v.trim().removePrefix("v").removePrefix("V"))?.groupValues?.get(1)?.toIntOrNull()

    /** The release numbers of a version without any dev part: "0.2.0d3" gives [0, 2, 0]. */
    private fun baseParts(v: String): List<Int> = versionParts(v.trim().replace(Regex("d\\d+\\s*$"), ""))

    /** True when [latest] is a higher version than [current] ("1.0" and "1.0.0" are the same; "0.2.0d1" is before "0.2.0" and after "0.2.0d0"). */
    fun isNewer(latest: String, current: String): Boolean {
        val a = baseParts(latest)
        val b = baseParts(current)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        val da = devPart(latest); val db = devPart(current)
        return when {
            da == null && db == null -> false
            da == null -> true // a release is newer than a dev build of the same number
            db == null -> false
            else -> da > db
        }
    }

    /** Only a page of our own repository may be opened from the app. */
    fun safeUrl(url: String): Boolean = url.startsWith(PAGE_PREFIX)
}

/** When to look: twice a day on Wi-Fi, once a day on mobile data, and again after six hours when the last try failed. */
object UpdateSchedule {
    const val WIFI_MS = 12 * 3_600_000L
    const val MOBILE_MS = 24 * 3_600_000L
    const val RETRY_MS = 6 * 3_600_000L

    fun due(nowMs: Long, enabled: Boolean, state: UpdateState, metered: Boolean): Boolean {
        if (!enabled) return false
        val every = if (metered) MOBILE_MS else WIFI_MS
        val failedLast = state.tryMs > state.okMs
        if (failedLast) return nowMs - state.tryMs >= RETRY_MS
        return nowMs - state.okMs >= every
    }
}
