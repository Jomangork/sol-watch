package local.solwatch.app.watch

import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The text of a crash note: when, which app version, which Android and phone, which thread, and the stack trace.
 * It never contains the game key, settings or alert history. Pure, so JVM tests cover it.
 */
object CrashReport {
    const val KEEP_FILES = 5

    fun text(nowMs: Long, appVersion: String, android: String, device: String, thread: String, error: Throwable): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ENGLISH).format(Date(nowMs))
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString().trimEnd()
        return "Sol Watch crash note\nTime: $stamp\nApp: $appVersion\nAndroid: $android\nPhone: $device\nThread: $thread\n\n$trace\n"
    }

    fun fileName(nowMs: Long): String = "crash_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ENGLISH).format(Date(nowMs)) + ".txt"
}
