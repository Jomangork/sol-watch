package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.HttpTransport
import local.solwatch.app.data.KeyFile
import local.solwatch.app.data.MemoryEtagCache
import local.solwatch.app.data.MonotonicTime
import local.solwatch.app.data.RateLimiter
import local.solwatch.app.data.SolApi
import local.solwatch.app.watch.KeyCheck

/**
 * "Check my key": one small read of the API index (it works with any key and lists the key's own sections), then
 * [KeyCheck] turns that into plain words. Blocking: call from a background thread. The key never appears in the text.
 */
object KeyChecker {
    fun check(context: Context): String {
        val keys = KeyFile(context)
        if (keys.read() == null) return "No key is saved yet."
        val api = SolApi(
            baseUrl = "https://solthegame.com/api/v1",
            keyProvider = { keys.read() },
            transport = HttpTransport(),
            cache = MemoryEtagCache(),
            limiter = RateLimiter(MonotonicTime),
            time = MonotonicTime,
            userAgent = "SolWatch-remake",
            rejected = local.solwatch.app.data.RejectedKeyMemory.persistent(context),
        )
        return when (val r = api.get("")) {
            is ApiResult.Ok -> KeyCheck.describe(KeyCheck.check(KeyCheck.sectionsOf(r.body)))
            is ApiResult.NotModified -> KeyCheck.describe(KeyCheck.check(KeyCheck.sectionsOf(r.body)))
            is ApiResult.KeyRejected -> REJECTED
            is ApiResult.KeyLockout -> "The game has paused this key after too many bad tries. That only happens to wrong or revoked keys, so this key is almost certainly refused. Make a new key in the game under Settings, Account, API keys."
            is ApiResult.RateLimited -> "The game says to slow down. Try again in a minute."
            is ApiResult.Paused -> when (r.reason) {
                local.solwatch.app.data.PauseReason.KEY_REJECTED -> "$REJECTED (The game already refused this key, so it was not sent again.)"
                local.solwatch.app.data.PauseReason.NO_KEY -> "No key is saved yet."
                local.solwatch.app.data.PauseReason.KEY_LOCKOUT -> "The game has locked this key out for a while after too many bad tries. Wait a few minutes."
                else -> "Not sent: the app is waiting (a rate limit). Try again in a minute."
            }
            is ApiResult.NetworkError -> "No connection to the game (${r.message}). The key was not tested."
            else -> "The game did not answer as expected, so the key was not tested."
        }
    }

    private const val REJECTED = "The game rejected this key. It may be wrong, revoked or unused for 90 days. Make a new key in the game under Settings, Account, API keys."
}
