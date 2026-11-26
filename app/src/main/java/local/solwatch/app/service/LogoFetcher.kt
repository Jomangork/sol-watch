package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.HttpTransport
import local.solwatch.app.data.KeyFile
import local.solwatch.app.data.MemoryEtagCache
import local.solwatch.app.data.MonotonicTime
import local.solwatch.app.data.RateLimiter
import local.solwatch.app.data.SolApi
import local.solwatch.app.watch.GameLogo
import org.json.JSONObject

/**
 * Gets the company and alliance logos from the game's data feed, on demand (a button, three small reads: `/me`, `/companies`,
 * `/alliance`). The logos come with their real colours. Blocking: call from a background thread.
 */
object LogoFetcher {
    data class Outcome(val company: Boolean, val alliance: Boolean, val message: String)

    fun fetch(context: Context): Outcome {
        val keys = KeyFile(context)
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
        fun body(path: String): Pair<String?, String?> = when (val r = api.get(path)) {
            is ApiResult.Ok -> r.body to null
            is ApiResult.NotModified -> r.body to null
            is ApiResult.SectionMissing -> null to "The key cannot read $path: ${r.message}"
            is ApiResult.Paused -> null to "Not sent: the app is waiting (key missing, rejected, or rate limit)."
            is ApiResult.KeyRejected -> null to "The game rejected the key."
            is ApiResult.NetworkError -> null to "No connection: ${r.message}"
            else -> null to "The game did not answer $path."
        }

        val (me, meProblem) = body("/me")
        if (me == null) return Outcome(false, false, meProblem ?: "Could not read your company.")
        val o = runCatching { JSONObject(me) }.getOrNull() ?: return Outcome(false, false, "Could not read your company.")
        val companyId = o.optLong("id", -1)
        val allianceId = if (o.isNull("allianceId")) null else o.optLong("allianceId", -1).takeIf { it >= 0 }

        var company = false
        var alliance = false
        val notes = ArrayList<String>()

        val (companies, cProblem) = body("/companies")
        val companyLogo = companies?.let { GameLogo.companyFrom(it, companyId) }
        if (companyLogo != null) {
            Logos.setCode(context, Logos.COMPANY, companyLogo)
            company = true
        } else notes += cProblem ?: "Your company has no logo set in the game."

        if (allianceId == null) {
            notes += "Your company is not in an alliance."
        } else {
            val (al, aProblem) = body("/alliance")
            al?.let { GameLogo.allianceNameFrom(it, allianceId) }?.let { Graph.setAllianceName(context, it) }
            val allianceLogo = al?.let { GameLogo.allianceFrom(it, allianceId) }
            if (allianceLogo != null) {
                Logos.setCode(context, Logos.ALLIANCE, allianceLogo)
                alliance = true
            } else notes += aProblem ?: "Your alliance has no logo set."
        }
        val done = listOfNotNull(if (company) "company" else null, if (alliance) "alliance" else null)
        val head = if (done.isEmpty()) "No logo loaded." else "Loaded the " + done.joinToString(" and ") + " logo."
        return Outcome(company, alliance, (listOf(head) + notes).joinToString(" "))
    }
}
