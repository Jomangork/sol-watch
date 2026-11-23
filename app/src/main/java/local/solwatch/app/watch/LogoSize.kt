package local.solwatch.app.watch

/**
 * What to do with a chosen logo picture, decided from its size alone.
 *  - Much larger than a logo (over [REJECT_ABOVE] px on a side): refuse it. Logos are tiny pixel art, so a photo or a full
 *    screenshot is almost certainly the wrong file.
 *  - Large (over [SHRINK_ABOVE] px): shrink it smoothly to [SHRINK_ABOVE].
 *  - Tiny pixel art (under [ENLARGE_BELOW] px, such as the game's 16 px logos): enlarge it by a whole number without
 *    smoothing, so the squares stay sharp instead of going blurry.
 *  - Anything between: keep as it is.
 */
sealed class LogoSizePlan {
    object Reject : LogoSizePlan()
    object Keep : LogoSizePlan()
    data class Enlarge(val factor: Int) : LogoSizePlan()
    data class Shrink(val width: Int, val height: Int) : LogoSizePlan()
}

object LogoSize {
    const val REJECT_ABOVE = 512
    const val SHRINK_ABOVE = 256
    const val ENLARGE_BELOW = 128

    fun plan(width: Int, height: Int): LogoSizePlan {
        val longest = maxOf(width, height)
        return when {
            width <= 0 || height <= 0 -> LogoSizePlan.Reject
            longest > REJECT_ABOVE -> LogoSizePlan.Reject
            longest > SHRINK_ABOVE -> LogoSizePlan.Shrink(
                (width * SHRINK_ABOVE / longest).coerceAtLeast(1), (height * SHRINK_ABOVE / longest).coerceAtLeast(1),
            )
            longest < ENLARGE_BELOW -> LogoSizePlan.Enlarge(ENLARGE_BELOW / longest)
            else -> LogoSizePlan.Keep
        }
    }
}
