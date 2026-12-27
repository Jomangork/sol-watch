package local.solwatch.app.watch

/**
 * The 15 Custom swatches of a company logo, in the game's order (see EMBLEM_CUSTOM_COLOURS.md). They only change how the logo looks:
 * a code never carries them, so the player enters them in the game one by one. No Android types here.
 */
object CustomColours {
    const val NAME = "Custom"
    const val COUNT = 15
    private const val OPAQUE = 0xff shl 24
    private val HEX = Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{6}(?![0-9a-fA-F])")

    fun hex(c: Int): String = "#%06x".format(java.util.Locale.ROOT, c and 0xffffff)

    /** One typed colour, with or without '#'; null while it is not one. */
    fun one(typed: String): Int? = typed.trim().removePrefix("#").takeIf { it.matches(HEX) }?.let { it.toInt(16) or OPAQUE }

    fun write(colours: List<Int>): String = colours.joinToString(" ") { hex(it) }

    /** Exactly 15 colour codes from [text], whatever stands between them; null for any other number. */
    fun all(text: String?): List<Int>? = HEX.findAll(text.orEmpty()).map { it.value.toInt(16) or OPAQUE }.toList().takeIf { it.size == COUNT }

    /** The colours of a logo the game sent ([saved]: see [GameLogo.save]); null when it uses the usual Classic ones or there is none. */
    fun ofGameLogo(saved: String?): List<Int>? =
        saved?.takeIf { GameLogo.isSaved(it) }?.substringAfter(':')?.substringBefore(':')?.let(::all)?.takeIf { it != all(GameLogo.CLASSIC.joinToString(" ")) }
}
