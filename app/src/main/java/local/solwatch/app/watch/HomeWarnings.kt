package local.solwatch.app.watch

/**
 * The always-on warning strip at the top of Home (Timeline plan, Step 2). It is not a Home layout card, so it cannot be hidden:
 * the problems the Watch tab used to show must stay visible after that tab goes. Empty when all is fine.
 */
object HomeWarnings {
    enum class Kind { NO_KEY, STOPPED, OFFLINE, HELD_BACK, NOT_SAVED, PROBLEM }

    data class Line(val kind: Kind, val text: String) {
        /** No key and Stopped are fixed in Settings > Setup, so a tap goes there. */
        val opensSetup: Boolean get() = kind == Kind.NO_KEY || kind == Kind.STOPPED
    }

    /** [offlineLine] is the full words from [ConnectionText.line], or null when the phone and the game are fine. */
    fun lines(
        keySaved: Boolean, running: Boolean, offlineLine: String?,
        stoppedBecause: String?, storeError: String?, loopError: String?,
    ): List<Line> = buildList {
        if (!keySaved) add(Line(Kind.NO_KEY, "No game key yet. Tap to add one."))
        else if (!running) add(Line(Kind.STOPPED, "Stopped. Tap to start watching."))
        offlineLine?.takeIf { it.isNotBlank() }?.let { add(Line(Kind.OFFLINE, it)) }
        stoppedBecause?.takeIf { it.isNotBlank() }?.let { add(Line(Kind.HELD_BACK, "Held back: $it")) }
        storeError?.takeIf { it.isNotBlank() }?.let { add(Line(Kind.NOT_SAVED, "Could not save: $it")) }
        loopError?.takeIf { it.isNotBlank() }?.let { add(Line(Kind.PROBLEM, "Problem: $it")) }
    }

    /** The last line under "Needs you now" details: when it was checked, and a caution when watching is stopped. */
    fun checkedTail(checkedText: String, running: Boolean): String =
        if (running) "Checked $checkedText." else "Last checked $checkedText. Watching is stopped, so this may be out of date."
}
