package local.solwatch.app.data

import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Why a read was not even sent. */
enum class PauseReason { NO_KEY, KEY_REJECTED, KEY_LOCKOUT, SERVER_RATE_LIMIT, OWN_RATE_LIMIT }

/** What came back from one read. Nothing in here ever contains the API key. */
sealed interface ApiResult {
    /** A fresh reply. [wireBytes] is its size over the network (gzip). */
    data class Ok(val body: String, val wireBytes: Int) : ApiResult

    /** 304: nothing changed; [body] is the copy kept from the last full reply. */
    data class NotModified(val body: String) : ApiResult

    /** No request was made: wait until [untilMs] (a [TimeSource] time; [Long.MAX_VALUE] means until the key is changed). */
    data class Paused(val untilMs: Long, val reason: PauseReason) : ApiResult

    /** The game said slow down (429 with Retry-After). */
    data class RateLimited(val untilMs: Long) : ApiResult

    /** 429 "Too many bad keys": the key is probably wrong or revoked. Stop sending it. */
    data class KeyLockout(val untilMs: Long) : ApiResult

    /** 401. */
    data object KeyRejected : ApiResult

    /** 403: this key does not have the section the read needs. [message] is the game's own text. */
    data class SectionMissing(val message: String) : ApiResult

    data class BadRequest(val message: String) : ApiResult
    data object NotFound : ApiResult
    data class ServerError(val status: Int) : ApiResult
    data class NetworkError(val message: String) : ApiResult
}

/** The newest full reply per read, with its ETag. */
interface EtagCache {
    fun get(key: String): Entry?
    fun put(key: String, entry: Entry)
    data class Entry(val etag: String, val body: String)
}

class MemoryEtagCache : EtagCache {
    private val map = ConcurrentHashMap<String, EtagCache.Entry>()
    override fun get(key: String) = map[key]
    override fun put(key: String, entry: EtagCache.Entry) {
        map[key] = entry
    }
}

/** Per-read counters, for the data estimate and the status screen. */
data class PathStats(val reads: Int = 0, val notModified: Int = 0, val wireBytes: Long = 0)

/**
 * Reads the game's documented API (`/api/v1`) and nothing else. GET only.
 *
 * Rules built in (see DATA_LAYER_SPEC.md, API_RULES.md):
 *  - the key goes only in the Authorization header and only to an https host (or localhost, for tests);
 *  - no redirects (done by the transport), gzip on;
 *  - ETag: stored per read, sent back with the weak "W/" prefix removed (sending it with the prefix never gives a 304);
 *    never used for [NEVER_CACHED_PATHS], which change on every read;
 *  - one shared rate limiter; a 429 or a "bad keys" lockout pauses all reads, no retry loops;
 *  - a 401 stops all reads until the key is changed; a 403 names the section that is missing.
 */
class SolApi(
    private val baseUrl: String,
    private val keyProvider: () -> String?,
    private val transport: Transport,
    private val cache: EtagCache,
    private val limiter: RateLimiter,
    private val time: TimeSource,
    private val userAgent: String = "SolWatch-remake",
    private val rejected: RejectedKeyMemory = RejectedKeyMemory.inMemory(),
) {
    private val stats = ConcurrentHashMap<String, PathStats>()

    @Volatile private var pausedUntilMs = 0L
    @Volatile private var pauseReason = PauseReason.SERVER_RATE_LIMIT
    @Volatile private var lockoutsInRow = 0
    @Volatile private var lockoutKey: String? = null

    init {
        require(isAllowedBase(baseUrl)) { "The API base must be https (or localhost for tests)" }
    }

    /**
     * One read. [urgent] reads (timers, retries) may use the limiter's reserve.
     * Call from a background thread: it blocks on the network.
     */
    fun get(path: String, params: Map<String, String> = emptyMap(), urgent: Boolean = false): ApiResult {
        val key = keyProvider()?.takeIf { it.isNotBlank() } ?: return ApiResult.Paused(Long.MAX_VALUE, PauseReason.NO_KEY)
        if (rejected.isRejected(key)) return ApiResult.Paused(Long.MAX_VALUE, PauseReason.KEY_REJECTED)

        val now = time.nowMs()
        if (now < pausedUntilMs) return ApiResult.Paused(pausedUntilMs, pauseReason)

        val wait = limiter.tryAcquire(urgent)
        if (wait > 0) return ApiResult.Paused(now + wait, PauseReason.OWN_RATE_LIMIT)

        val query = params.entries.sortedBy { it.key }
            .joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val cacheKey = if (query.isEmpty()) path else "$path?$query"
        val url = baseUrl.trimEnd('/') + path + if (query.isEmpty()) "" else "?$query"

        val headers = LinkedHashMap<String, String>()
        headers["Authorization"] = "Bearer $key"
        headers["Accept"] = "application/json"
        headers["Accept-Encoding"] = "gzip"
        headers["User-Agent"] = userAgent
        val useEtag = path !in NEVER_CACHED_PATHS
        val cached = if (useEtag) cache.get(cacheKey) else null
        if (cached != null) headers["If-None-Match"] = stripWeak(cached.etag)

        val response = try {
            transport.get(url, headers)
        } catch (e: IOException) {
            return ApiResult.NetworkError(e.javaClass.simpleName)
        }

        return when (response.status) {
            200 -> {
                lockoutsInRow = 0
                val etag = response.headers["etag"]
                if (useEtag && etag != null) cache.put(cacheKey, EtagCache.Entry(etag, response.body))
                count(cacheKey, response.wireBytes, notModified = false)
                ApiResult.Ok(response.body, response.wireBytes)
            }
            304 -> {
                lockoutsInRow = 0
                count(cacheKey, response.wireBytes, notModified = true)
                if (cached != null) ApiResult.NotModified(cached.body) else ApiResult.ServerError(304)
            }
            401 -> {
                rejected.remember(key)
                ApiResult.KeyRejected
            }
            403 -> ApiResult.SectionMissing(errorText(response.body))
            404 -> ApiResult.NotFound
            400 -> ApiResult.BadRequest(errorText(response.body))
            429 -> {
                val text = errorText(response.body)
                val lockout = text.contains("bad keys", ignoreCase = true)
                val seconds = retryAfterSeconds(response.headers["retry-after"]) ?: if (lockout) 300 else 60
                val until = now + seconds * 1000L
                if (lockout) {
                    // The game paused this key for "too many bad keys". The first time is taken at its word and waited out; a second
                    // lockout in a row for the same key (nothing read fine in between) means it is a bad key, so it is treated as
                    // refused: no more tries until a key is saved again (each bad try would only extend the lockout).
                    lockoutsInRow = if (lockoutKey == key) lockoutsInRow + 1 else 1
                    lockoutKey = key
                    if (lockoutsInRow >= 2) {
                        rejected.remember(key)
                        return ApiResult.KeyRejected
                    }
                }
                pausedUntilMs = until
                pauseReason = if (lockout) PauseReason.KEY_LOCKOUT else PauseReason.SERVER_RATE_LIMIT
                if (lockout) ApiResult.KeyLockout(until) else ApiResult.RateLimited(until)
            }
            else -> ApiResult.ServerError(response.status)
        }
    }

    fun statsSnapshot(): Map<String, PathStats> = HashMap(stats)

    /** Starts the per-path counts again (the watcher does this when it starts, so the report's counts are "this run"). */
    fun resetStats() = stats.clear()

    /** Forgets a rate-limit pause or "bad keys" lockout, for when the user saves or removes a key (a new key starts clean). */
    fun resetPauses() {
        pausedUntilMs = 0L
        lockoutsInRow = 0
        lockoutKey = null
    }

    private fun count(key: String, wireBytes: Int, notModified: Boolean) {
        stats.merge(key, PathStats(1, if (notModified) 1 else 0, wireBytes.toLong())) { a, b ->
            PathStats(a.reads + b.reads, a.notModified + b.notModified, a.wireBytes + b.wireBytes)
        }
    }

    companion object {
        /** Reads that change on every call, so an ETag never matches (measured 2026-11-19). */
        val NEVER_CACHED_PATHS = setOf("/clock", "/me", "/company", "/industry")

        fun stripWeak(etag: String): String = if (etag.startsWith("W/")) etag.substring(2) else etag

        fun isAllowedBase(base: String): Boolean {
            val uri = try { URI(base) } catch (e: Exception) { return false }
            val host = uri.host ?: return false
            return when (uri.scheme) {
                "https" -> true
                "http" -> host == "localhost" || host == "127.0.0.1" || host == "[::1]"
                else -> false
            }
        }

        private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

        private val ERROR_FIELD = Regex("\"error\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** The game's `{"error": "..."}` text, or a short fallback. No JSON library needed for this one field. */
        fun errorText(body: String): String =
            ERROR_FIELD.find(body)?.groupValues?.get(1)?.replace("\\\"", "\"")?.replace("\\\\", "\\")?.take(300)
                ?: "No error text"

        fun retryAfterSeconds(header: String?): Int? =
            header?.trim()?.toIntOrNull()?.coerceIn(1, 3600)
    }
}

/**
 * Turns a stream of read results into at most one "server unreachable" event and one "recovered" event,
 * instead of one alert per failed read. Only network errors and 5xx count as failures; pauses, key problems
 * and missing sections say nothing about whether the game server is up.
 */
class OutageTracker(private val threshold: Int = 3) {
    enum class Event { NONE, WENT_DOWN, RECOVERED }

    private var failures = 0
    private var down = false

    @Synchronized
    fun record(result: ApiResult): Event {
        when (result) {
            is ApiResult.Ok, is ApiResult.NotModified -> {
                failures = 0
                if (down) {
                    down = false
                    return Event.RECOVERED
                }
            }
            is ApiResult.NetworkError, is ApiResult.ServerError -> {
                failures++
                if (!down && failures >= threshold) {
                    down = true
                    return Event.WENT_DOWN
                }
            }
            else -> Unit
        }
        return Event.NONE
    }
}
