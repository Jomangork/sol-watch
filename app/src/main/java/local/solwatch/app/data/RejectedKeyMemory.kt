package local.solwatch.app.data

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Remembers which keys the game has already refused (401), so a restart of the watcher, a press of "Check my key" or a new
 * app process never sends the same refused key again: the game answers repeated bad keys with a "too many bad keys"
 * lockout that could also stop a good key. Only a one-way fingerprint (SHA-256) of the key is kept, never the key.
 * A different key is never affected; saving the same key again calls [forget].
 */
interface RejectedKeyMemory {
    fun isRejected(key: String): Boolean
    fun remember(key: String)
    fun forget()

    companion object {
        fun inMemory(): RejectedKeyMemory = MemoryRejected()
        fun persistent(context: Context): RejectedKeyMemory = FileRejected(File(context.noBackupFilesDir, "rejected_key.sha"))

        internal fun fingerprint(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

class MemoryRejected : RejectedKeyMemory {
    private val seen = HashSet<String>()
    @Synchronized override fun isRejected(key: String) = RejectedKeyMemory.fingerprint(key) in seen
    @Synchronized override fun remember(key: String) { seen += RejectedKeyMemory.fingerprint(key) }
    @Synchronized override fun forget() = seen.clear()
}

/** The same, kept in a small private file (the last five fingerprints, one per line). */
class FileRejected(private val file: File) : RejectedKeyMemory {
    @Synchronized override fun isRejected(key: String): Boolean =
        RejectedKeyMemory.fingerprint(key) in load()

    @Synchronized override fun remember(key: String) {
        val all = (load() + RejectedKeyMemory.fingerprint(key)).distinct().takeLast(5)
        runCatching { file.parentFile?.mkdirs(); file.writeText(all.joinToString("\n")) }
    }

    @Synchronized override fun forget() {
        file.delete()
    }

    private fun load(): List<String> = runCatching { file.readLines().map { it.trim() }.filter { it.isNotEmpty() } }.getOrDefault(emptyList())
}
