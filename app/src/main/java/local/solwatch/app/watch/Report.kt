package local.solwatch.app.watch

import local.solwatch.app.data.PathStats
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A short, bounded memory of what the watcher did lately, for the report. Thread-safe. */
class EventLog(private val max: Int = 60) {
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(atMs: Long, text: String) {
        lines.addLast("${stamp(atMs)} $text")
        while (lines.size > max) lines.removeFirst()
    }

    /** Records a turn of the loop, but not a quiet one (no reads, no alerts, no problem). */
    fun recordStatus(s: LoopStatus) {
        val problem = listOfNotNull(s.stoppedBecause?.let { "held back: $it" }, s.storeError?.let { "save failed: $it" }, s.loopError?.let { "error: $it" })
        if (s.lastReads == 0 && s.lastAlerts == 0 && problem.isEmpty()) return
        add(s.lastStepWallMs, "turn: ${s.lastReads} reads, ${s.lastAlerts} alerts${problem.joinToString("") { ", $it" }}")
    }

    @Synchronized
    fun lines(): List<String> = lines.toList()

    /** Connection moments (phone network lost or back, game server down or back) are kept apart, so busy turns never push them out. */
    private val connection = ArrayDeque<String>()

    @Synchronized
    fun addConnection(atMs: Long, text: String) {
        connection.addLast("${stamp(atMs)} $text")
        while (connection.size > 30) connection.removeFirst()
    }

    @Synchronized
    fun connectionLines(): List<String> = connection.toList()

    private fun stamp(ms: Long) = SimpleDateFormat("d MMM HH:mm:ss", Locale.ENGLISH).format(Date(ms))
}

/** Everything the report needs, gathered by the caller. Nothing here is the API key. */
class ReportInput(
    val nowMs: Long,
    val appVersion: String,
    val device: String,
    val metered: Boolean,
    val running: Boolean,
    val startedAtMs: Long?,
    val status: LoopStatus?,
    val stats: Map<String, PathStats>,
    val network: NetworkSettings,
    val chatGlobal: Boolean,
    val chatAlliance: Boolean,
    val ignore: IgnoreSettings,
    val policy: NotifyPolicy,
    val calendar: List<CalendarEntry>,
    val recentAlerts: List<StoredAlert>,
    val events: List<String>,
    val keyPresent: Boolean,
    val quiet: QuietHours = QuietHours(),
    /** Lines for the Power section (what the app itself causes); empty = no section. */
    val powerLines: List<String> = emptyList(),
    /** Phone network and game server moments, oldest first; empty = no section. */
    val connectionLines: List<String> = emptyList(),
    /** The shape of data the app does not read yet (field names only, never values); empty = no section. */
    val seenLines: List<String> = emptyList(),
    /** Raw battle evidence saved by the app (see [BattleEvidence]); empty = no section. */
    val evidenceLines: List<String> = emptyList(),
)

/**
 * Builds the plain-text "Report for Claude": what ran, what it cost, what the settings are, what was sent, and any
 * problem, so a long run can be read afterwards. It never contains the API key: [build] removes every string in
 * `secrets` and anything that follows "Bearer ".
 */
object ReportBuilder {
    fun build(i: ReportInput, secrets: List<String> = emptyList()): String {
        val b = StringBuilder()
        fun line(t: String = "") { b.append(t).append('\n') }
        fun title(t: String) { line(); line("== $t ==") }

        line("SOL WATCH REPORT")
        line("Generated ${full(i.nowMs)}. App ${i.appVersion}. ${i.device}.")
        line("Network now: ${if (i.metered) "mobile data (metered)" else "Wi-Fi (not metered)"}. API key saved: ${if (i.keyPresent) "yes" else "NO"} (never included here).")

        title("Watching")
        val up = i.startedAtMs?.let { i.nowMs - it }
        line("Running: ${if (i.running) "yes" else "no"}${up?.let { ", for ${span(it)} (since ${full(i.startedAtMs!!)})" } ?: ""}")
        val s = i.status
        if (s == null) {
            line("No turn has run yet.")
        } else {
            line("Last turn: ${full(s.lastStepWallMs)}, ${s.lastReads} reads, ${s.lastAlerts} new alerts. Reads since start: ${s.totalReads}.")
            s.stoppedBecause?.let { line("HELD BACK: $it") }
            s.storeError?.let { line("SAVE PROBLEM: $it") }
            s.loopError?.let { line("ERROR: $it") }
        }

        title("Reads by path (this run)")
        if (i.stats.isEmpty()) line("None.") else {
            var reads = 0; var cached = 0; var bytes = 0L
            for ((path, st) in i.stats.toSortedMap()) {
                line("%-22s reads %4d, unchanged (304) %4d, %8.1f KiB on the wire".format(Locale.ROOT, path, st.reads, st.notModified, st.wireBytes / 1024.0))
                reads += st.reads; cached += st.notModified; bytes += st.wireBytes
            }
            line("TOTAL: $reads reads, $cached unchanged, ${"%.2f".format(Locale.ROOT, bytes / 1048576.0)} MiB")
            if (up != null && up >= 600_000) line("At this rate: about ${"%.0f".format(Locale.ROOT, bytes / 1048576.0 / up * 86_400_000)} MiB a day (response bodies and headers counted by the app, not the phone's own meter).")
        }

        title("Settings")
        line("In use now: ${i.network.activeName(i.metered)}. Separate mobile settings: ${if (i.network.separateMobile) "on" else "off"}.")
        line("Chat: global ${onOff(i.chatGlobal)}, alliance ${onOff(i.chatAlliance)}.")
        for ((name, choice) in listOf("Wi-Fi" to i.network.wifi, "Mobile" to i.network.mobile)) {
            line("$name: ${choice.preset?.name?.lowercase() ?: "custom"}")
            val set = choice.set()
            line("  " + Check.values().filter { it in Runner.HANDLED }.joinToString(", ") { "${it.label} ${Presets.label(set.intervalSec(it))}" })
        }
        line("Ignore: companies ${i.ignore.companies}, places ${i.ignore.places}, chat muted ${i.ignore.chatCompanies}, Earth/Moon ${onOff(i.ignore.earthMoon)}.")
        line("Quiet hours: " + if (i.quiet.enabled) "on, ${QuietHours.label(i.quiet.startMin)} to ${QuietHours.label(i.quiet.endMin)}, Loud alerts ${if (i.quiet.loudBreaksThrough) "still ring" else "come as Silent"}, Gentle come as Silent; quiet right now: ${if (i.quiet.isQuiet(i.nowMs)) "yes" else "no"}." else "off.")
        line("Category levels: " + AlertKinds.categories.joinToString(", ") { "$it=${i.policy.categoryLevel(it).label}${if (it in i.policy.categories) " (changed)" else ""}" })
        val own = AlertKinds.all.filter { it.id in i.policy.overrides }
        line("Alerts with their own level: " + if (own.isEmpty()) "none" else own.joinToString(", ") { "${it.id}=${i.policy.overrides[it.id]?.label}" })

        if (i.powerLines.isNotEmpty()) {
            title("Power (what the app itself caused: measured by the app, not Android's own battery figure)")
            i.powerLines.forEach { line(it) }
        }

        title("Calendar")
        val passed = i.calendar.count { it.atMs < i.nowMs }
        line("${i.calendar.size} entries: $passed waiting to be dismissed, ${i.calendar.size - passed} coming up.")
        i.calendar.filter { it.atMs >= i.nowMs }.take(5).forEach { line("  ${full(it.atMs)}  ${it.title}") }

        title("Recent alerts (newest first, up to 25)")
        if (i.recentAlerts.isEmpty()) line("None.")
        i.recentAlerts.take(25).forEach { line("${full(it.alert.realMs)} [${it.alert.kind}] ${it.alert.title}: ${it.alert.text}") }

        if (i.connectionLines.isNotEmpty()) {
            title("Connection (phone network and game server, this run)")
            i.connectionLines.takeLast(30).forEach { line(it) }
        }

        if (i.seenLines.isNotEmpty()) {
            title("Seen in the game data (the shape only: field names, no values)")
            i.seenLines.forEach { line(it) }
        }

        if (i.evidenceLines.isNotEmpty()) {
            title("Battle evidence (raw game lists about our fleets' orders and fights; it holds your own fleet names and numbers, never the key: look before pasting it anywhere public)")
            i.evidenceLines.takeLast(600).forEach { line(it) }
        }

        title("Recent activity (turns with reads, alerts or problems)")
        if (i.events.isEmpty()) line("None.")
        i.events.takeLast(40).forEach { line(it) }

        return scrub(b.toString(), secrets)
    }

    /** Removes the key (exact text) and anything after "Bearer ". */
    fun scrub(text: String, secrets: List<String>): String {
        var out = text
        for (s in secrets) if (s.length >= 6) out = out.replace(s, "[key removed]")
        return out.replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [key removed]")
    }

    private fun onOff(b: Boolean) = if (b) "on" else "off"
    private fun full(ms: Long) = SimpleDateFormat("d MMM yyyy HH:mm:ss", Locale.ENGLISH).format(Date(ms))
    private fun span(ms: Long): String {
        val m = ms / 60_000
        return if (m < 120) "$m min" else "${m / 60} h ${m % 60} min"
    }
}
