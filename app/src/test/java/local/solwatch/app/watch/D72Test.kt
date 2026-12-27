package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The player's own order of tabs, and its place in the backup file (NAV_REDESIGN.md, step 4). */
class D72Test {
    private val d = NavOrder.DEFAULT

    @Test fun movingAcrossTheLineSwapsBarAndMore() {
        assertEquals(listOf(Nav.ALERTS, Nav.INTEL, Nav.MAP), d.take(NavOrder.ON_BAR))
        val o = NavOrder.move(d, Nav.KIT, -1)
        assertEquals(listOf(Nav.HOME, Nav.ALERTS, Nav.INTEL, Nav.KIT, Nav.MORE), NavOrder.bar(o))
        assertEquals(Nav.MAP, NavOrder.more(o).first())
        assertEquals(d, NavOrder.move(o, Nav.KIT, 1))
    }

    @Test fun movingPastTheEndsOrAFixedScreenChangesNothing() {
        assertEquals(d, NavOrder.move(d, d.first(), -1))
        assertEquals(d, NavOrder.move(d, d.last(), 1))
        assertEquals(d, NavOrder.move(d, Nav.HOME, 1))
        assertEquals(d, NavOrder.move(d, Nav.MORE, -1))
    }

    @Test fun noMoveEverLosesAScreen() {
        d.forEach { s -> listOf(-1, 1).forEach { assertEquals(d.toSet(), NavOrder.move(d, s, it).toSet()) } }
    }

    @Test fun theBackupCarriesTheOrder() {
        val o = listOf(Nav.SETTINGS, Nav.INTEL, Nav.ALERTS, Nav.MAP, Nav.KIT, Nav.EMBLEM, Nav.PLANS)
        val back = Backup.parse(Backup.make("{}", null, emptyMap(), 1L, NavOrder.save(o))).first!!
        assertEquals(o, NavOrder.parse(back.navOrder))
    }

    @Test fun anOldBackupHasNoOrderAndStillReads() {
        val old = Backup.parse(Backup.make("{}", null, emptyMap(), 1L)).first!!
        assertNull(old.navOrder)
        assertEquals(1, Backup.VERSION) // unchanged, so older versions of the app can still read a new backup
    }
}
