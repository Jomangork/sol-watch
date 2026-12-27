package local.solwatch.app.watch

/**
 * The first-install checklist at the top of Settings > Setup: what is still needed before the app works. Pure logic.
 * It is gone once every step is done, and comes back if one is undone later (key removed, watching stopped, a permission taken away).
 */
object SetupSteps {
    enum class Id(val title: String, val why: String) {
        KEY("Add your game key", "Paste it in the box below. The steps for making one are under it."),
        WATCH("Start watching", "Nothing is read from the game until this is on."),
        NOTIFY("Allow notifications", "Without this you will see no alerts."),
        BACKGROUND("Allow background use", "Without this, Android may pause the app when the phone sleeps."),
    }

    data class Step(val id: Id, val done: Boolean)

    fun list(keySaved: Boolean, running: Boolean, canPost: Boolean, unrestricted: Boolean): List<Step> = listOf(
        // the watcher does nothing without a key, so it does not count as on until there is one
        Step(Id.KEY, keySaved), Step(Id.WATCH, keySaved && running), Step(Id.NOTIFY, canPost), Step(Id.BACKGROUND, unrestricted),
    )

    fun show(steps: List<Step>): Boolean = steps.any { !it.done }

    /** The one step to do now: the first that is not done. Its button is the filled one. */
    fun next(steps: List<Step>): Id? = steps.firstOrNull { !it.done }?.id

    fun title(steps: List<Step>): String = "Getting started: ${steps.count { it.done }} of ${steps.size} done"

    /** Why a page that fills from the watcher's reads is still empty. */
    fun emptyReason(keySaved: Boolean, running: Boolean, otherwise: String): String = when {
        !keySaved -> "No game key yet. Add one in Settings, Setup."
        !running -> "Watching is off, so nothing has been read yet. Turn it on in Settings, Setup."
        else -> otherwise
    }
}
