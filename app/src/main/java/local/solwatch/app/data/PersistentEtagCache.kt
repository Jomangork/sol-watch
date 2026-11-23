package local.solwatch.app.data

import local.solwatch.app.watch.Store
import org.json.JSONObject

/**
 * The "nothing changed" cache (each read's ETag and last body) kept in the app's own store, so a restart does not
 * start from nothing: the first read of every path after a restart can be answered 304 instead of a full download.
 * Safe by design: a stale entry only ever produces a 304 when the game says it is still current, and any failure
 * to read or write simply means a normal full read. Very large bodies are not kept.
 */
class PersistentEtagCache(private val store: Store, private val maxBodyChars: Int = 300_000) : EtagCache {
    private val memory = MemoryEtagCache()

    override fun get(key: String): EtagCache.Entry? {
        memory.get(key)?.let { return it }
        val saved = runCatching {
            store.loadState(PREFIX + key)?.let { JSONObject(it).let { o -> EtagCache.Entry(o.getString("etag"), o.getString("body")) } }
        }.getOrNull() ?: return null
        memory.put(key, saved)
        return saved
    }

    override fun put(key: String, entry: EtagCache.Entry) {
        memory.put(key, entry)
        if (entry.body.length > maxBodyChars) return
        runCatching { store.saveState(PREFIX + key, JSONObject().put("etag", entry.etag).put("body", entry.body).toString()) }
    }

    companion object {
        const val PREFIX = "etag:"
    }
}
