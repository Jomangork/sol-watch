package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** d30: UEG projects under construction, live standing order, and the projects switch. */
class D49Test {
    // the two open projects from the 7 Dec /ueg sample (the API host), plus a built one and an unknown one
    private val ueg = """{"projects":[
        {"stationId":"pearson","builtDay":12584.0,"contributors":[]},
        {"stationId":"clarke_ring","builtDay":null,"elevator":{"pools":{"rails":{"nanotube_ribbon":583.75},"truss":{"iron_nickel":200000},"arrays":{"power_unit":3000}}},
         "contributors":[{"companyId":22,"paid":7150.21},{"companyId":67,"paid":135.92}]},
        {"stationId":"ground_launcher","builtDay":null,"elevator":{"pools":{"research":{"rp":2725777}}},
         "contributors":[{"companyId":36,"paid":15310.13},{"companyId":22,"paid":10721.62},{"companyId":67,"paid":7225.67},{"companyId":5,"paid":6729.29},{"companyId":1,"paid":3180}]},
        {"stationId":"new-thing","builtDay":null,"elevator":{"pools":{"hull":{"steel":50}}},"contributors":[]}]}"""

    @Test fun openProjectsWithGameNumbers() {
        val v = UegProjects.parse(UegProjects.json(ueg, 22L))
        assertEquals(listOf("Clarke Ring", "Llullaillaco Launcher", "New Thing"), v.map { it.name })
        val ring = v[0]
        assertEquals("Rails 14% · Truss 100% · Solar arrays 100%", UegProjects.partsLine(ring))
        assertEquals(0.7148, ring.fraction!!, 0.001) // the game's overall bar, about 71%
        assertEquals("You: top contributor", UegProjects.rankText(ring))
        val launcher = v[1]
        assertEquals("Research 16% · Track 0%", UegProjects.partsLine(launcher))
        assertEquals(0.084, launcher.fraction!!, 0.001) // game shows about 8%
        assertEquals("You: 2nd of 5", UegProjects.rankText(launcher))
        assertNull(v[2].fraction)                        // unknown goal: no bar
        assertEquals("Hull 50 in", UegProjects.partsLine(v[2]))
        assertNull(UegProjects.rankText(v[2]))
    }

    @Test fun tiesAlphabeticalAndUegLast() {
        val v = DashFactionsView(
            listOf("zvezda" to 13.2, "concord" to 12.6, "wsa" to 61.0, "belt_compact" to -76.0), 91.0, "guardian", emptyList(), emptyList(), 0L,
        )
        // 13.2 and 12.6 both show as 13: alphabetical by tag puts C-7 before Zvezda
        assertEquals(listOf("wsa", "concord", "zvezda", "belt_compact", "ueg"), Dash.standingRows(v).map { it.id })
    }

    @Test fun projectsSwitchIsSavedAndHidesTheProjectsCardFromTheList() {
        val off = DashLayout.default().copy(projectsUnder = false)
        val back = DashLayout.parse(DashLayout.json(off))
        assertFalse(back.projectsUnder)
        assertEquals(true, "projects" in DashLayout.listed(back))
        assertFalse("projects" in DashLayout.listed(DashLayout.default()))
        assertFalse(DashLayout.reset(off).projectsUnder) // reset keeps the switch
    }
}
