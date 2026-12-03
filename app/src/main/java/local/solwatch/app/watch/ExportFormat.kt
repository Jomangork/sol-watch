package local.solwatch.app.watch

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The plain-text alert list the dev build copies to Downloads: one line per alert, newest first, local time. No key, no chat. */
object ExportFormat {
    fun alertsText(alerts: List<StoredAlert>, nowMs: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
        val sb = StringBuilder("SOL WATCH ALERTS, written ${f.format(Date(nowMs))} local time, ${alerts.size} alerts (chat left out), newest first.\n")
        for (s in alerts) {
            val a = s.alert
            sb.append(f.format(Date(a.realMs))).append(" [").append(a.kind).append("] [").append(a.priority.name).append("] ")
                .append(a.title).append(": ").append(a.text.replace('\n', ' ')).append('\n')
        }
        return sb.toString()
    }
}
