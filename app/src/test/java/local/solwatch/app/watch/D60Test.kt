package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** d37 item 3: the long game-server outage notice. */
class D60Test {
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private val stamp = { ms: Long -> "T+" + (ms - t0) / min }

    @Test fun shortFailuresNeverAnnounce() {
        val o = ServerOutage()
        assertNull(o.failed(t0, false, stamp))
        assertNull(o.failed(t0 + 14 * min, false, stamp))
        assertNull(o.worked(t0 + 14 * min + 1000, stamp))
    }

    @Test fun announcesOnceAfterFifteenMinutesWithTheRealStartTime() {
        val o = ServerOutage()
        o.failed(t0, false, stamp)
        val n = o.failed(t0 + 15 * min, false, stamp)
        assertNotNull(n)
        assertEquals("Game server down since T+0", n!!.title)
        assertNull(o.failed(t0 + 20 * min, false, stamp))
        assertNull(o.failed(t0 + 300 * min, false, stamp))
    }

    @Test fun backNoticeSaysHowLongAndOnlyOnce() {
        val o = ServerOutage()
        o.failed(t0, false, stamp)
        o.failed(t0 + 20 * min, false, stamp)
        val back = o.worked(t0 + 350 * min, stamp)!!
        assertEquals("Game server back, down 5 h 50 min", back.title)
        assertTrue(back.text, back.text.contains("T+0"))
        assertNull(o.worked(t0 + 351 * min, stamp))
    }

    @Test fun aPhoneWithoutInternetNeverTriggersIt() {
        val o = ServerOutage()
        assertNull(o.failed(t0, true, stamp))
        assertNull(o.failed(t0 + 60 * min, true, stamp))
        assertNull(o.worked(t0 + 61 * min, stamp))
    }

    @Test fun phoneOfflineBeforeTheAnnouncementRestartsTheCount() {
        val o = ServerOutage()
        o.failed(t0, false, stamp)
        o.failed(t0 + 10 * min, true, stamp) // phone lost its connection: streak cleared
        assertNull(o.failed(t0 + 20 * min, false, stamp)) // new streak starts here
        assertNotNull(o.failed(t0 + 35 * min, false, stamp))
    }

    @Test fun anAnnouncedOutageSurvivesAPhoneDropAndARestart() {
        val o = ServerOutage()
        o.failed(t0, false, stamp)
        o.failed(t0 + 16 * min, false, stamp)
        o.failed(t0 + 30 * min, true, stamp)
        val again = ServerOutage.restore(o.snapshotJson())
        assertNull(again.failed(t0 + 40 * min, false, stamp)) // not announced twice
        assertEquals("Game server back, down 1 h 10 min", again.worked(t0 + 70 * min, stamp)!!.title)
    }

    @Test fun durationWording() {
        assertEquals("40 min", ServerOutage.duration(40 * min))
        assertEquals("2 h", ServerOutage.duration(120 * min))
        assertEquals("5 h 50 min", ServerOutage.duration(350 * min))
        assertEquals("2 d 3 h", ServerOutage.duration((51 * 60) * min))
    }
}
