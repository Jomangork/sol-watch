package local.solwatch.app.watch

import java.io.File
import java.util.Locale

/** What the app keeps on the phone, in plain numbers, for Settings > Data > Storage. Pure helpers: the screen passes the files in. */
object StorageUse {
    data class Usage(val databaseBytes: Long, val reportCount: Int, val reportBytes: Long, val alertCount: Int) {
        val totalBytes: Long get() = databaseBytes + reportBytes
    }

    /** Size of the database and its journal files (names start with [dbName]). */
    fun databaseBytes(dbDir: File?, dbName: String): Long =
        dbDir?.listFiles()?.filter { it.name.startsWith(dbName) }?.sumOf { it.length() } ?: 0L

    fun reports(dir: File?): Pair<Int, Long> {
        val files = dir?.listFiles()?.filter { it.isFile } ?: return 0 to 0L
        return files.size to files.sumOf { it.length() }
    }

    /** Deletes the saved report files only; returns how many were removed. */
    fun deleteReports(dir: File?): Int {
        val files = dir?.listFiles()?.filter { it.isFile && it.name.startsWith("report_") } ?: return 0
        return files.count { it.delete() }
    }

    /** "812 KB", "1.4 MB". */
    fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    }
}
