package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.BreakInNames
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.GameDate
import local.solwatch.app.watch.GlanceD7
import local.solwatch.app.watch.TimeSpan
import org.json.JSONObject
import java.util.Locale

/** The text lines of the standing and break-in card, from the saved glance JSON (see [GlanceD7]). Empty when nothing is known yet. */
fun glanceLines(json: String?, nowDay: Double?): List<String> {
    val o = runCatching { JSONObject(json ?: return emptyList()) }.getOrNull() ?: return emptyList()
    val lines = ArrayList<String>()
    if (o.has("uegStanding")) {
        val tier = o.optString("uegTier", "").ifEmpty { null }
        lines += "UEG standing: ${String.format(Locale.ROOT, "%.1f", o.optDouble("uegStanding"))} of 100" + (tier?.let { " ($it)" } ?: "")
    }
    o.optJSONArray("lockouts")?.let { a ->
        for (i in 0 until a.length()) {
            val l = a.optJSONObject(i) ?: continue
            val day = l.optDouble("untilDay", Double.NaN)
            if (day.isNaN()) continue
            val left = nowDay?.let { (day - it) * 3_600_000.0 }
            if (left != null && left <= 0) continue
            lines += "${BreakInNames.station(l.optString("stationId"))} break-in lockout ends ${GameDate.format(day)}" + (left?.let { ", in about ${TimeSpan.words(it.toLong())}" } ?: "")
        }
    }
    if (o.has("triesLeft") && !o.isNull("triesLeft")) lines += "Break-in tries left: ${o.optInt("triesLeft")}"
    if (o.has("nextTryDay") && nowDay != null) {
        val left = (o.optDouble("nextTryDay") - nowDay) * 3_600_000.0
        if (left > 0) lines += "Next break-in try in about ${TimeSpan.words(left.toLong())} (one game day after the last one)"
    }
    val miss = o.optJSONArray("cameronMissing")
    if (miss != null) {
        lines += if (miss.length() == 0) "Cameron files: you know all five military techs that need one."
        else "Cameron files still needed (a break-in at Cameron Shipworks copies one): " + (0 until miss.length()).joinToString(", ") { miss.optString(it) }
    }
    return lines
}

/**
 * True when break-ins have nothing left to give: every file held, every Cameron file known, and no lockout still running.
 * Home then hides the Break-ins card (tries left alone are not worth a card). Unknown totals count as not done.
 */
fun breakInsDone(json: String?, nowDay: Double?): Boolean {
    val o = runCatching { JSONObject(json ?: return false) }.getOrNull() ?: return false
    if (!o.has("files") || !o.has("total") || o.isNull("total")) return false
    if (o.optInt("files") < o.optInt("total")) return false
    val miss = o.optJSONArray("cameronMissing") ?: return false
    if (miss.length() > 0) return false
    val locks = o.optJSONArray("lockouts")
    if (locks != null) for (i in 0 until locks.length()) {
        val day = locks.optJSONObject(i)?.optDouble("untilDay", Double.NaN) ?: continue
        if (day.isNaN()) continue
        if (nowDay == null || day > nowDay) return false
    }
    return true
}

@Composable
fun GlanceD7Card(entries: List<CalendarEntry>, nowMs: Long, version: Any?) {
    val context = LocalContext.current
    val json = remember(version, nowMs / 60_000) { runCatching { Graph.store(context).loadState(GlanceD7.STATE) }.getOrNull() }
    val lines = glanceLines(json, ownNowDay(entries, nowMs))
    if (lines.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Standing and break-ins", style = MaterialTheme.typography.titleMedium)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
