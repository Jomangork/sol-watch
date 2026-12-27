package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.HttpTransport
import local.solwatch.app.data.KeyFile
import local.solwatch.app.data.MemoryEtagCache
import local.solwatch.app.data.MonotonicTime
import local.solwatch.app.data.RateLimiter
import local.solwatch.app.data.RejectedKeyMemory
import local.solwatch.app.data.SolApi
import local.solwatch.app.watch.CombatParse
import local.solwatch.app.watch.GlanceParse

/** What the Plans screen needs from the game: the raw replies and who we are. Kept until the app process ends or Refresh. */
class PlansData(
    val places: String, val bodies: String, val factions: String, val myId: Long, val friends: Set<Long>, val readAtMs: Long,
    /** Places where we hold something (from `/company`), so an allied plot we have founded on counts as ours. */
    val presence: Set<String> = emptySet(),
    /** `/reference/goods` (for the weight of each good), or null if it could not be read. */
    val goods: String? = null,
    /** `/reference/recipes` (to work out the mines and refineries a plot needs), or null if it could not be read. */
    val recipes: String? = null,
)

sealed interface PlansResult {
    class Ok(val data: PlansData) : PlansResult
    class Failed(val message: String) : PlansResult
}

/**
 * Reads what the plot picker needs, on demand (blocking: call from a background thread): `/me` (our company id), `/alliance`
 * (our allies), `/factions` (who holds each plot) and the two reference lists (places and bodies). Five small reads, only
 * when the Plans tab opens or Refresh is pressed. Reference lists are kept for the life of the app process.
 */
object PlansLoader {
    @Volatile private var cached: PlansData? = null

    fun cachedOrNull(): PlansData? = cached

    private const val NO_KEY = "No key is saved yet. Add your game key in Settings first."

    private fun newApi(context: Context): SolApi? {
        val keys = KeyFile(context)
        if (keys.read() == null) return null
        return Graph.api(context)
    }

    /** A read that gives the body or plain words saying why not. */
    private fun reader(api: SolApi): (String) -> Pair<String?, String?> = { path ->
        // the watcher's own start-up reads can use up the game's per-minute allowance: wait and ask again (up to about 40 s)
        var r = api.get(path)
        var tries = 0
        while (tries < 5 && (r is ApiResult.RateLimited || (r is ApiResult.Paused && (r.reason == local.solwatch.app.data.PauseReason.SERVER_RATE_LIMIT || r.reason == local.solwatch.app.data.PauseReason.OWN_RATE_LIMIT)))) {
            Thread.sleep(8_000)
            r = api.get(path)
            tries++
        }
        when (r) {
            is ApiResult.Ok -> r.body to null
            is ApiResult.NotModified -> r.body to null
            is ApiResult.KeyRejected -> null to "The game rejected the key."
            is ApiResult.RateLimited, is ApiResult.KeyLockout, is ApiResult.Paused -> null to "The game asked the app to wait. Try again in a minute."
            is ApiResult.SectionMissing -> null to "Your key does not cover $path. Add that section to the key in the game."
            is ApiResult.NetworkError -> null to "No connection to the game."
            else -> null to "The game did not answer $path as expected."
        }
    }

    /** `/reference/goods` alone, for the Kit planner page (blocking): the body, or plain words saying why not. One read, and none when it is already here. */
    fun loadGoods(context: Context): Pair<String?, String?> {
        (cached?.goods ?: goodsOnly)?.let { return it to null }
        val api = newApi(context) ?: return null to NO_KEY
        return reader(api)("/reference/goods").also { r -> r.first?.let { goodsOnly = it } }
    }

    @Volatile private var goodsOnly: String? = null

    /** The three live replies the pillar checklist needs for one place. */
    class PlaceReads(val industry: String, val flows: String, val company: String, val readAtMs: Long, val clock: String? = null)

    sealed interface PlaceResult {
        class Ok(val reads: PlaceReads) : PlaceResult
        class Failed(val message: String) : PlaceResult
    }

    /** `/industry`, `/industry/flows` and `/company` (blocking; the Plans screen calls it when a plot is chosen or on Refresh). */
    fun loadPlace(context: Context): PlaceResult {
        val api = newApi(context) ?: return PlaceResult.Failed(NO_KEY)
        val read = reader(api)
        val industry = read("/industry"); industry.second?.let { return PlaceResult.Failed(it) }
        val flows = read("/industry/flows"); flows.second?.let { return PlaceResult.Failed(it) }
        val company = read("/company"); company.second?.let { return PlaceResult.Failed(it) }
        val clock = read("/clock").first // optional: the snapshot says "not readable" without it
        return PlaceResult.Ok(PlaceReads(industry.first!!, flows.first!!, company.first!!, System.currentTimeMillis(), clock))
    }

    fun load(context: Context, force: Boolean): PlansResult {
        if (!force) cached?.let { return PlansResult.Ok(it) }
        val api = newApi(context) ?: return PlansResult.Failed(NO_KEY)
        val read = reader(api)
        val me = read("/me"); me.second?.let { return PlansResult.Failed(it) }
        val alliance = read("/alliance"); alliance.second?.let { return PlansResult.Failed(it) }
        val factions = read("/factions"); factions.second?.let { return PlansResult.Failed(it) }
        val places = read("/reference/places"); places.second?.let { return PlansResult.Failed(it) }
        val bodies = read("/reference/bodies"); bodies.second?.let { return PlansResult.Failed(it) }
        val company = read("/company"); company.second?.let { return PlansResult.Failed(it) }
        val goods = read("/reference/goods").first
        val recipes = read("/reference/recipes").first
        val myId = GlanceParse.me(me.first!!)?.id ?: return PlansResult.Failed("The game's company reply was not understood.")
        val friends = runCatching { CombatParse.alliance(alliance.first!!).memberIds }.getOrDefault(emptySet())
        val presence = runCatching { CombatParse.ourPlaces(company.first!!) }.getOrDefault(emptySet())
        val data = PlansData(places.first!!, bodies.first!!, factions.first!!, myId, friends, System.currentTimeMillis(), presence, goods, recipes)
        cached = data
        return PlansResult.Ok(data)
    }
}
