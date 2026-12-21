package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BandBadgeTest {
    private val body = """{"companies":[
      {"id":97,"name":"The Ashen Fleet","kind":"pirate","color":"#c0392b"},
      {"id":98,"name":"Commons Free Fleet","kind":"pirate"},
      {"id":99,"name":"Free Haulers' Navy","kind":"pirate"},
      {"id":100,"name":"Black Comet","kind":"pirate","color":"#112233"},
      {"id":42,"name":"UEG Navy","kind":"navy"},
      {"id":15,"name":"Random Sums","kind":"independent"}]}"""

    @Test fun piratesAreFoundByKind() {
        assertEquals(setOf("The Ashen Fleet", "Commons Free Fleet", "Free Haulers' Navy", "Black Comet"), GameLogo.piratesFrom(body))
        assertEquals(emptySet<String>(), GameLogo.piratesFrom("not json"))
    }

    @Test fun theThreeNamedBandsWearTheirDrawnBadgeAndAnyOtherBandTheSkull() {
        val p = GameLogo.piratesFrom(body)
        assertEquals(BandBadge.Pick.Drawn("ashen"), BandBadge.pick("The Ashen Fleet", p))
        assertEquals(BandBadge.Pick.Drawn("commons"), BandBadge.pick("Commons Free Fleet", p))
        assertEquals(BandBadge.Pick.Drawn("haulers"), BandBadge.pick("Free Haulers' Navy", p))
        assertEquals(BandBadge.Pick.Skull, BandBadge.pick("Black Comet", p))
    }

    @Test fun kindComesFirstSoANonPirateGetsNoBandBadgeAndTheAshenFleetKeepsItsEmblemEvenBeforeKindsAreKnown() {
        val p = GameLogo.piratesFrom(body)
        assertNull(BandBadge.pick("UEG Navy", p))
        assertNull(BandBadge.pick("Random Sums", p))
        assertEquals(BandBadge.Pick.Drawn("ashen"), BandBadge.pick("The Ashen Fleet", emptySet()))
        assertNull(BandBadge.pick("Black Comet", emptySet()))
    }
}
