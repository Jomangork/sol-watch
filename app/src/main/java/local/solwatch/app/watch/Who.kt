package local.solwatch.app.watch

/** d40: the "who" an alert can carry. Saved as text so it fits one column: "c:Name" for a company (looked up by name, like chat senders), "f:id" for a faction. */
object Who {
    sealed class Ref {
        data class Company(val name: String) : Ref()
        data class Faction(val id: String) : Ref()
    }

    fun company(name: String?): String = name?.trim()?.takeIf { it.isNotEmpty() }?.let { "c:$it" } ?: ""
    fun faction(id: String?): String = id?.trim()?.takeIf { it.isNotEmpty() }?.let { "f:$it" } ?: ""

    /** d41: two sides of a fight in one text, the first side first, one per line ("c:Attacker\nc:Defender"). Empty parts are dropped. */
    fun join(vararg parts: String): String = parts.filter { it.isNotEmpty() }.joinToString("\n")

    /** The first [Ref] in the text (the only one for a single who), or null. */
    fun parse(text: String?): Ref? = parseAll(text).firstOrNull()

    /** Every [Ref] in the text, in order: one for most alerts, two (attacker, defender) for a fight. */
    fun parseAll(text: String?): List<Ref> = (text ?: "").split('\n').mapNotNull { one ->
        val t = one.trim()
        if (t.length < 3) return@mapNotNull null
        val rest = t.substring(2).trim()
        if (rest.isEmpty()) return@mapNotNull null
        when (t.substring(0, 2)) {
            "c:" -> Ref.Company(rest)
            "f:" -> Ref.Faction(rest)
            else -> null
        }
    }
}
