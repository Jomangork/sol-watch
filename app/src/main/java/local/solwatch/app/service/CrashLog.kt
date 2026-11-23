package local.solwatch.app.service

import android.content.Context
import android.os.Build
import local.solwatch.app.watch.CrashReport
import java.io.File

/**
 * Writes a short crash note to the app's private files (files/crashes/, the newest 5 kept) when something crashes, then lets
 * Android handle the crash as usual. Nothing is sent anywhere: the note is read in Settings, Data, Crash notes, where
 * it can be copied or deleted. The note holds the time, versions, phone model and the stack trace only.
 */
object CrashLog {
    fun dir(context: Context) = File(context.filesDir, "crashes")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val now = System.currentTimeMillis()
                val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"
                val d = dir(app).apply { mkdirs() }
                File(d, CrashReport.fileName(now)).writeText(
                    CrashReport.text(now, version, "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", "${Build.MANUFACTURER} ${Build.MODEL}", thread.name, error),
                )
                d.listFiles()?.sortedByDescending { it.name }?.drop(CrashReport.KEEP_FILES)?.forEach { it.delete() }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The newest crash note as (file, text), or null. */
    fun latest(context: Context): Pair<File, String>? =
        dir(context).listFiles()?.filter { it.isFile }?.maxByOrNull { it.name }?.let { it to it.readText() }

    fun count(context: Context): Int = dir(context).listFiles()?.count { it.isFile } ?: 0

    /** Deletes all crash notes; returns how many were removed. */
    fun deleteAll(context: Context): Int = dir(context).listFiles()?.count { it.delete() } ?: 0
}
