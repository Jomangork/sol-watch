package local.solwatch.app.watch

/**
 * d36: the full-text view of alerts. A notification, a Timeline or Home row and the widget all carry the [Alert.key]s;
 * the app looks them up in the saved history and shows title plus whole body (all bullets of a grouped alert).
 * Pure logic (the dialog itself is in ui/AlertFullDialog.kt).
 */
object AlertFull {
    /** A catch-up summary can hold many alerts; an intent stays small. */
    const val MAX_KEYS = 40

    fun pack(keys: List<String>): Array<String> = keys.take(MAX_KEYS).toTypedArray()

    /** The saved alerts for [keys], in the order of [keys]; the ones that are no longer saved (cleared, past the history days) are left out. */
    fun find(store: Store, keys: List<String>): List<Alert> = keys.take(MAX_KEYS).mapNotNull { store.alertByKey(it)?.alert }

    const val GONE = "This alert is no longer saved."
}
