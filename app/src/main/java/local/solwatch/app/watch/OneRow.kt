package local.solwatch.app.watch

/** Colour choice for the one-row widget's bold line (the widget maps it to its palette). */
enum class OneRowTone { WARN, AMBER, INK, STRONG, GOOD }

/** [note] goes in front of the small status line (e.g. "Last urgent 12:39 AM"). */
data class OneRowLine(val text: String, val tone: OneRowTone, val note: String? = null)

/**
 * What the one-row widget's bold line says, from the widget's own settings (Settings > Widget). Texts arrive already formatted
 * (times in the user's chosen style), so this stays plain logic.
 *
 *  - Offline: "Can't tell right now".
 *  - Exactly one of the seven items switched on: only that item, with its own "nothing" wording.
 *  - Several on: the first with something to say, in this order: a fresh urgent alert, what needs attention, the next coming-up
 *    event, the next world event, money, research, break-ins, craft arrivals; else "All quiet".
 */
object OneRow {
    data class Input(
        val offline: Boolean,
        val showUrgent: Boolean, val showAttention: Boolean, val showNextEvent: Boolean, val showMoney: Boolean,
        val showResearch: Boolean, val showBreakIn: Boolean, val showArrivals: Boolean,
        /** A fresh urgent alert's title, if there is one. */
        val urgentFresh: String?,
        /** The last urgent alert of the day: its title and its time as text ("12:39 AM"), if any. */
        val lastUrgent: String?,
        val lastUrgentWhen: String?,
        val attention: List<String>,
        /** The soonest dated thing in the next 24 hours ("11:07 PM  Ready: ..."). */
        val coming: String?,
        /** The soonest big world date ("Sun 6:02 PM  Landing and lift-off rules"). */
        val nextEvent: String?,
        /** "$62.4B  +$650M/day". */
        val money: String?,
        /** "Deep-Space Navigation, done 6:15 PM" or null when nothing is being researched. */
        val research: String?,
        /** "Break-ins: 3 of 6 files, next try in 2h"; null when hidden or complete. */
        val breakIn: String?,
        /** "Next arrival: Name to Place, 2h". */
        val arrival: String?,
    )

    fun pick(i: Input): OneRowLine {
        if (i.offline) return OneRowLine("Can't tell right now", OneRowTone.AMBER)
        val urgentLine = i.urgentFresh?.let { OneRowLine(it, OneRowTone.WARN) }
        val attentionLine = i.attention.firstOrNull()?.let {
            OneRowLine("Needs attention: " + it + if (i.attention.size > 1) " (+${i.attention.size - 1})" else "", OneRowTone.WARN)
        }
        val others = listOf(i.showAttention, i.showNextEvent, i.showMoney, i.showResearch, i.showBreakIn, i.showArrivals)
        val on = (if (i.showUrgent) 1 else 0) + others.count { it }
        if (on == 1) {
            return when {
                i.showUrgent -> urgentLine ?: i.lastUrgent?.let { OneRowLine(it, OneRowTone.INK, "Last urgent " + (i.lastUrgentWhen ?: "")) } ?: OneRowLine("All quiet", OneRowTone.STRONG)
                i.showAttention -> attentionLine ?: OneRowLine("Nothing needs attention", OneRowTone.STRONG)
                i.showNextEvent -> i.nextEvent?.let { OneRowLine(it, OneRowTone.INK) } ?: OneRowLine("No big date ahead", OneRowTone.STRONG)
                i.showMoney -> OneRowLine(i.money ?: "-", OneRowTone.GOOD)
                i.showResearch -> OneRowLine(i.research ?: "Nothing being researched", OneRowTone.INK)
                i.showBreakIn -> OneRowLine(i.breakIn ?: "No break-in files to collect", OneRowTone.STRONG)
                else -> OneRowLine(i.arrival ?: "No craft under way", OneRowTone.INK)
            }
        }
        if (i.showUrgent && urgentLine != null) return urgentLine
        if (i.showAttention && attentionLine != null) return attentionLine
        i.coming?.let { return OneRowLine(it, OneRowTone.INK) }
        if (i.showNextEvent && i.nextEvent != null) return OneRowLine(i.nextEvent, OneRowTone.INK)
        if (i.showMoney && i.money != null) return OneRowLine(i.money, OneRowTone.GOOD)
        if (i.showResearch && i.research != null) return OneRowLine(i.research, OneRowTone.INK)
        if (i.showBreakIn && i.breakIn != null) return OneRowLine(i.breakIn, OneRowTone.INK)
        if (i.showArrivals && i.arrival != null) return OneRowLine(i.arrival, OneRowTone.INK)
        return OneRowLine("All quiet", OneRowTone.STRONG)
    }
}
