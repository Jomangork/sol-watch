package local.solwatch.app.watch

/** 0.5.1d3: card lines that need a little logic of their own. */
object AttentionSources {
    /** The lab has to be idle this long before the card says so (research points are sometimes saved on purpose). */
    const val LAB_IDLE_AFTER_MS = 12 * 3_600_000L

    /** The new "idle since" time: null while research runs, otherwise when we first saw the lab idle (kept while it stays idle). */
    fun labIdleSince(before: Long?, idleNow: Boolean, nowMs: Long): Long? = if (!idleNow) null else (before ?: nowMs)

    /** Amber, with Dismiss opening a snooze menu. Comes back by itself when research starts and stops again. */
    fun labIdle(idleSinceMs: Long?, nowMs: Long): List<AttentionLine> {
        val since = idleSinceMs ?: return emptyList()
        if (nowMs - since < LAB_IDLE_AFTER_MS) return emptyList()
        return listOf(
            AttentionLine(
                "lab", "Research lab idle", "Nothing has been researching for ${TimeSpan.words(nowMs - since)}. If you are saving research points on purpose, snooze or dismiss this.",
                amber = true, key = "lab_idle", snooze = true,
            ),
        )
    }

    /** Dev build only: the saved switch behind the Dev page's "test amber line". */
    const val DEV_TEST_STATE = "dev_test_amber"

    fun devTestLine() = AttentionLine(
        "devtest", "Test amber line", "A made-up line from the Dev page, to judge how amber looks. Dismiss it, snooze it, or switch it off on the Dev page.",
        amber = true, key = "dev_test", snooze = true,
    )
}
