package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

/** d33: notifications still in the shade come back after an app update; dismissed ones do not. */
class D52Test {
    private val h = 3_600_000L

    @Test fun keepsWhatIsShowingAndRestoresIt() {
        val now = 1_800_000_000_000L
        var j = ShadeList.add(null, ShadeItem(7, "Contract complete", "Paid \$600M.", emptyList(), now - h))
        j = ShadeList.add(j, ShadeItem(8, "Research finished", "Entangled Router.", emptyList(), now - 2 * h))
        j = ShadeList.add(j, ShadeItem(9, "Old one", "From yesterday.", emptyList(), now - 30 * h))
        j = ShadeList.add(j, ShadeItem(7, "Contract complete", "Paid \$600M again.", emptyList(), now - h / 2)) // same id: replaced
        // the user dismissed 8; Android still shows 7 and 9
        j = ShadeList.prune(j, setOf(7, 9, 1001), now)
        assertEquals(listOf(7), ShadeList.parse(j).map { it.id }) // 9 is too old to keep
        assertEquals("Paid \$600M again.", ShadeList.parse(j)[0].text)
        // after the update Android shows nothing of ours: 7 comes back
        assertEquals(listOf(7), ShadeList.toRestore(j, emptySet(), now + 60_000L).map { it.id })
        // already back on screen (or restored twice): nothing to do
        assertEquals(emptyList<Int>(), ShadeList.toRestore(j, setOf(7), now + 60_000L).map { it.id })
    }

    @Test fun keepsAtMostThirty() {
        var j: String? = null
        for (i in 1..40) j = ShadeList.add(j, ShadeItem(i, "t$i", "x", emptyList(), 1_000L * i))
        assertEquals((11..40).toList(), ShadeList.parse(j).map { it.id })
    }
}
