package local.solwatch.app.watch

/**
 * d34: the lines under the company name when it is tapped. Everything here is already known to the app (no extra reads).
 * [time] formats a moment the way the screen does; it is passed in so this stays testable.
 */
object StatusLines {
    data class Input(
        val appVersion: String,
        val gameVersion: String?,
        val running: Boolean,
        val offline: Boolean,
        val startedAtMs: Long?,
        val metered: Boolean,
        val network: NetworkSettings,
        val lastCheckMs: Long?,
        val reads24h: Int,
        val bytes24h: Long,
        val quiet: QuietHours,
        val quietNow: Boolean,
    )

    fun lines(i: Input, time: (Long) -> String): List<String> {
        val out = ArrayList<String>()
        out += "Sol Watch ${i.appVersion}" + (i.gameVersion?.let { " · game version $it" } ?: "")
        if (!i.running) {
            out += "Not watching. Tap here for Setup."
        } else {
            val how = if (i.network.separateMobile && i.metered) "mobile data, ${presetName(i.network.mobile.preset)} settings"
            else "Wi-Fi, ${presetName(i.network.wifi.preset)} settings"
            out += (if (i.offline) "Watching, but the phone or the game is not answering" else "Watching") +
                (i.startedAtMs?.let { " since ${time(it)}" } ?: "") + " · $how"
            i.lastCheckMs?.takeIf { it > 0 }?.let { last ->
                out += "Last check ${time(last)} · " + String.format(java.util.Locale.ROOT, "%,d reads, %s in 24 h", i.reads24h, size(i.bytes24h))
            }
        }
        if (i.quiet.enabled) {
            out += "Quiet hours ${QuietHours.label(i.quiet.startMin)}–${QuietHours.label(i.quiet.endMin)} (${if (i.quietNow) "quiet now" else "not now"})"
        }
        return out
    }

    fun presetName(p: Preset?): String = when (p) {
        Preset.FAST -> "Fast"
        Preset.SAVER -> "Saver"
        Preset.BALANCED -> "Balanced"
        null -> "custom"
    }

    fun size(bytes: Long): String = if (bytes >= 1_048_576L) String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_048_576.0)
    else String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024.0)
}

/** d34: money amounts on Home. */
object MoneyText {
    /** Balance: "$217B", "$950M", "$2.67T" (trillions from $1,000B up, 0.5.1d9). */
    fun amount(millions: Double): String = when {
        millions >= 999_500 -> String.format(java.util.Locale.ROOT, "$%.2fT", millions / 1_000_000)
        millions >= 1_000 -> String.format(java.util.Locale.ROOT, "$%.0fB", millions / 1_000)
        else -> String.format(java.util.Locale.ROOT, "$%.0fM", millions)
    }

    /** Income per day: two decimals under $10B ("$1.23B"), otherwise as [amount]. */
    fun rate(millions: Double): String =
        if (millions >= 1_000 && millions < 9_995) String.format(java.util.Locale.ROOT, "$%.2fB", millions / 1_000) else amount(millions)
}
