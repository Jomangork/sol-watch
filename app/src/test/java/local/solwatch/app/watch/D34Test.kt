package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

/** Dev 0.3.1d4: the one-row widget follows the widget settings. */
class D34Test {
    private fun input(
        urgent: Boolean = false, attention: Boolean = false, next: Boolean = false, money: Boolean = false, research: Boolean = false,
        breakIn: Boolean = false, arrivals: Boolean = false, offline: Boolean = false,
        urgentFresh: String? = null, attentionLines: List<String> = emptyList(), coming: String? = null,
    ) = OneRow.Input(
        offline, urgent, attention, next, money, research, breakIn, arrivals,
        urgentFresh, "Platinum-group concentrate running out at Tros", "12:39 AM", attentionLines, coming,
        "Sun 6:02 PM  Landing and lift-off rules", "\$62.4B  +\$650M/day", "Deep-Space Navigation, done 6:15 PM", null, "Next arrival: Burrower to Tros, 2h",
    )

    @Test fun onlyUrgentOnShowsTheLastUrgentWhenNothingIsFresh() {
        val last = OneRow.pick(input(urgent = true))
        assertEquals("Platinum-group concentrate running out at Tros", last.text)
        assertEquals("Last urgent 12:39 AM", last.note)
        assertEquals("Crew lost", OneRow.pick(input(urgent = true, urgentFresh = "Crew lost")).text)
        assertEquals(OneRowTone.WARN, OneRow.pick(input(urgent = true, urgentFresh = "Crew lost")).tone)
    }

    @Test fun onlyOneOtherItemOnShowsOnlyThatItem() {
        assertEquals("\$62.4B  +\$650M/day", OneRow.pick(input(money = true, coming = "11:07 PM  Ready: x")).text)
        assertEquals("Deep-Space Navigation, done 6:15 PM", OneRow.pick(input(research = true, coming = "11:07 PM  Ready: x")).text)
        assertEquals("Sun 6:02 PM  Landing and lift-off rules", OneRow.pick(input(next = true)).text)
        assertEquals("Nothing needs attention", OneRow.pick(input(attention = true)).text)
        assertEquals("Needs attention: Crew at Tros (+1)", OneRow.pick(input(attention = true, attentionLines = listOf("Crew at Tros", "Gap at Burr"))).text)
        assertEquals("No break-in files to collect", OneRow.pick(input(breakIn = true)).text)
    }

    @Test fun severalOnPicksTheMostImportantThingWithSomethingToSay() {
        val all = input(urgent = true, attention = true, next = true, money = true, research = true, breakIn = true, arrivals = true)
        assertEquals("the coming-up item first", "11:07 PM  Ready: x", OneRow.pick(all.copy(coming = "11:07 PM  Ready: x")).text)
        assertEquals("a fresh urgent beats everything", "Crew lost", OneRow.pick(all.copy(urgentFresh = "Crew lost", coming = "11:07 PM  Ready: x")).text)
        assertEquals("attention beats coming up", "Needs attention: Crew at Tros", OneRow.pick(all.copy(attention = listOf("Crew at Tros"), coming = "11:07 PM  Ready: x")).text)
        assertEquals("then the next world event", "Sun 6:02 PM  Landing and lift-off rules", OneRow.pick(all).text)
        assertEquals("a stale urgent is not shown when others are on", "\$62.4B  +\$650M/day", OneRow.pick(all.copy(showNextEvent = false)).text)
    }

    @Test fun nothingToSayIsAllQuietAndOfflineWinsOverEverything() {
        assertEquals("All quiet", OneRow.pick(input(urgent = true, attention = true).copy(lastUrgent = null)).text)
        assertEquals("Can't tell right now", OneRow.pick(input(urgent = true, urgentFresh = "Crew lost", offline = true)).text)
    }
}
