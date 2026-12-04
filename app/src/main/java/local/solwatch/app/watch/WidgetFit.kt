package local.solwatch.app.watch

/**
 * Decides which blocks of the large widget fit in the height it has, so nothing is cut off mid-line. Pure arithmetic on estimated block
 * heights in dp (the in-app preview measures the real height, so the estimates can be checked). The lowest-priority blocks go first.
 */
object WidgetFit {
    /** What the user switched on and what there is to show. */
    data class Want(
        val urgentFresh: Boolean,
        val urgent: Boolean = true,
        val attentionLines: Int = 0,
        val next: Boolean = true,
        val money: Boolean = true,
        val research: Boolean = true,
        val slot2: Boolean = false,
        val breakIn: Boolean = false,
        val arrivalLines: Int = 1,
        val comingRows: Int = 0,
        /** Last resorts for very big text on a small widget: the urgent card shows only its title. */
        val urgentCompact: Boolean = false,
    )

    // estimated heights in dp, each including its 4 dp gap above
    const val CHROME = 62 // padding and the header line
    const val URGENT_QUIET = 66
    const val URGENT_FRESH = 82
    private const val ATTENTION_BASE = 31
    private const val ATTENTION_LINE = 17
    const val NEXT = 62
    const val ROW = 69
    const val ROW_SLOT2 = 97
    const val BREAK = 20
    const val ARRIVAL_LINE = 18
    private const val COMING_HEAD = 18
    const val COMING_ROW = 30

    fun height(w: Want): Int {
        var h = CHROME
        if (w.urgent) h += (if (w.urgentFresh) URGENT_FRESH else URGENT_QUIET) - if (w.urgentCompact) 30 else 0
        if (w.attentionLines > 0) h += ATTENTION_BASE + ATTENTION_LINE * w.attentionLines
        if (w.next) h += NEXT
        if (w.money || w.research) h += if (w.research && w.slot2) ROW_SLOT2 else ROW
        if (w.breakIn) h += BREAK
        h += ARRIVAL_LINE * w.arrivalLines + if (w.arrivalLines > 0) 4 else 0
        if (w.comingRows > 0) h += COMING_HEAD + COMING_ROW * w.comingRows
        return h
    }

    /**
     * Every state from "all of it" to "as little as can go", dropping the lowest block each time: the coming-up rows one by one, then the second
     * arrival, the break-in line, the arrivals, the second research slot, the second attention line, the next world event, the attention card.
     * Urgent and research stay as long as anything can: only when even they do not fit (very big text on a small widget) does the urgent card shrink to its title, then money and RP go, then research. The widget draws each state and keeps the first one whose measured height fits.
     */
    fun steps(want: Want): List<Want> {
        val out = ArrayList<Want>()
        var w = want
        out += w
        fun next(c: Want) { if (c != w) { w = c; out += w } }
        while (w.comingRows > 0) next(w.copy(comingRows = w.comingRows - 1))
        if (w.arrivalLines > 1) next(w.copy(arrivalLines = 1))
        if (w.breakIn) next(w.copy(breakIn = false))
        if (w.arrivalLines > 0) next(w.copy(arrivalLines = 0))
        if (w.slot2) next(w.copy(slot2 = false))
        if (w.attentionLines > 1) next(w.copy(attentionLines = 1))
        if (w.next) next(w.copy(next = false))
        if (w.attentionLines > 0) next(w.copy(attentionLines = 0))
        // very big text on a small widget: the urgent card shrinks to its title, then money and RP go, and only as the very last thing research
        if (w.urgent) next(w.copy(urgentCompact = true))
        if (w.money) next(w.copy(money = false))
        if (w.research) next(w.copy(research = false))
        return out
    }

    /** The first state of [steps] whose ESTIMATED height fits [availableDp] (the fallback when the real height cannot be measured). */
    fun fit(availableDp: Int, want: Want): Want {
        val all = steps(want)
        return all.firstOrNull { height(it) <= availableDp } ?: all.last()
    }
}
