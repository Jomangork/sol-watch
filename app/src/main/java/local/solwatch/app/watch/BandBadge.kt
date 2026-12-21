package local.solwatch.app.watch

/**
 * d54: which badge a pirate band wears (rule from the API chat's note of 2026-12-20, taken from the game client): a company whose `kind` is
 * "pirate" wears its drawn badge when the client maps its name, otherwise the skull in its own colour. Kind first, name second.
 */
object BandBadge {
    /** The names the game client maps to a drawn badge (id = the emblem id in the app). */
    val DRAWN = mapOf("The Ashen Fleet" to "ashen", "Commons Free Fleet" to "commons", "Free Haulers' Navy" to "haulers")

    sealed class Pick {
        data class Drawn(val id: String) : Pick()
        object Skull : Pick()
    }

    /** null = not a pirate band (the normal logo or colour badge). The Ashen Fleet keeps its skull emblem even before the company kinds are known. */
    fun pick(name: String, pirates: Set<String>): Pick? =
        if (name in pirates) (DRAWN[name]?.let { Pick.Drawn(it) } ?: Pick.Skull)
        else DRAWN[name]?.let { Pick.Drawn(it) }
}
