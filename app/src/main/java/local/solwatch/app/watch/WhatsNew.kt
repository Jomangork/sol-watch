package local.solwatch.app.watch

/**
 * "What's new": after an update, the release notes of every version since the one last opened (bundled in the app as
 * `assets/whats_new/<version>.md`), shown once. A fresh install shows nothing. Pure logic, as in the old Sol Watch.
 */
object WhatsNew {
    /** The first released version, which had no "what's new" memory: an install with settings but no memory is an update from it. */
    const val FIRST_RELEASE = "0.1.0"

    data class Decision(val show: List<String>, val newSeen: String)

    /** Versions above [seen] up to and including [current], newest first. */
    fun between(available: List<String>, seen: String, current: String): List<String> =
        available.filter { UpdateCheck.isNewer(it, seen) && !UpdateCheck.isNewer(it, current) }
            .sortedWith { a, b -> if (a == b) 0 else if (UpdateCheck.isNewer(a, b)) -1 else 1 }

    /**
     * What to show now and what to remember as seen.
     *  - nothing remembered and no settings yet: a fresh install, show nothing;
     *  - nothing remembered but settings exist: an update from [FIRST_RELEASE];
     *  - otherwise: the versions between what was seen and now.
     */
    fun decide(seen: String?, existingInstall: Boolean, current: String, available: List<String>): Decision {
        val from = seen ?: if (existingInstall) FIRST_RELEASE else current
        return Decision(between(available, from, current), current)
    }

    /** One line of a notes file: its indent (0 for a top bullet, 1 for a sub-bullet) and its text split into plain and bold runs. */
    data class Line(val indent: Int, val runs: List<Pair<String, Boolean>>)

    /** "- **Bold.** text" lines as bullets, two spaces or more of indent as a sub-bullet, `**x**` as bold. Blank lines are skipped. */
    fun lines(text: String): List<Line> = text.lines().filter { it.isNotBlank() }.map { raw ->
        val indent = if (raw.takeWhile { it == ' ' }.length >= 2) 1 else 0
        Line(indent, boldRuns(raw.trim().removePrefix("- ").removePrefix("* ")))
    }

    fun boldRuns(s: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        var bold = false
        for (part in s.split("**")) {
            if (part.isNotEmpty()) out += part to bold
            bold = !bold
        }
        return out
    }
}
