package local.solwatch.app.service

import android.content.Context
import android.os.Build
import local.solwatch.app.data.KeyFile
import local.solwatch.app.watch.ReportBuilder
import local.solwatch.app.watch.ReportInput

/** Gathers what the Report for Claude needs from the running app. The key is only used to make sure it is scrubbed. */
object ReportCollector {
    fun build(context: Context): String {
        val store = Graph.store(context)
        val keys = KeyFile(context)
        val version = runCatching {
            val p = context.packageManager.getPackageInfo(context.packageName, 0)
            "${p.versionName} (${p.longVersionCode})"
        }.getOrDefault("unknown")
        val input = ReportInput(
            nowMs = System.currentTimeMillis(),
            appVersion = version,
            device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            metered = Graph.isMetered(context),
            running = Graph.running.value,
            startedAtMs = Graph.startedAtMs,
            status = Graph.status.value,
            stats = Graph.statsProvider?.invoke() ?: emptyMap(),
            network = Graph.network,
            chatGlobal = Graph.chatGlobal,
            chatAlliance = Graph.chatAlliance,
            ignore = Graph.ignore,
            policy = Graph.notifyPolicy,
            calendar = Graph.book(context).visible(),
            recentAlerts = runCatching { store.recentAlerts(25) }.getOrDefault(emptyList()),
            events = Graph.events.lines(),
            connectionLines = Graph.events.connectionLines(),
            seenLines = runCatching { Graph.seenProvider?.invoke() }.getOrNull().orEmpty(),
            evidenceLines = (Graph.evidenceFile ?: local.solwatch.app.watch.EvidenceFile(java.io.File(context.filesDir, "battle_evidence.txt"))).lines(),
            keyPresent = keys.exists(),
            quiet = Graph.quiet,
            powerLines = local.solwatch.app.watch.PowerText.lines(Graph.powerLog, Graph.screenWindows, System.currentTimeMillis(), Graph.batteryNote),
        )
        return ReportBuilder.build(input, secrets = listOfNotNull(keys.read()))
    }
}
