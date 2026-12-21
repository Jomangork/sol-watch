package local.solwatch.app.watch

import kotlin.math.abs

/** d38: the plain rules behind the "who" badge (a company's logo, or a circle in its colour). Kept apart from the drawing so they can be tested. */
object WhoBadgeRules {
    /** "#rrggbb" as 0xFFRRGGBB; null for anything else (missing, "None", wrong length). */
    fun parseColor(text: String?): Int? {
        val t = text?.trim() ?: return null
        if (t.length != 7 || t[0] != '#') return null
        val v = t.substring(1).toIntOrNull(16) ?: return null
        return 0xFF000000.toInt() or v
    }

    /** Rough brightness 0 (black) to 1 (white), good enough to tell "too close to the page colour". */
    fun luminance(argb: Int): Double {
        val r = (argb shr 16 and 0xFF) / 255.0
        val g = (argb shr 8 and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** A colour close in brightness to the page (white on the light theme, near-black on the dark one) gets a thin outline so the circle never vanishes. */
    fun needsRing(argb: Int, pageLuminance: Double): Boolean = abs(luminance(argb) - pageLuminance) < 0.28

    /** What the badge shows when a company has neither logo nor colour (the owner, d39: a question mark, not a letter). */
    const val UNKNOWN = "?"
}
