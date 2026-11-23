package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test
    fun versionsCompareByNumberNotByText() {
        assertTrue(UpdateCheck.isNewer("v1.10.0", "1.9.3"))
        assertTrue(UpdateCheck.isNewer("1.0.1", "1.0"))
        assertFalse(UpdateCheck.isNewer("v1.0.0", "1.0"))
        assertFalse(UpdateCheck.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateCheck.isNewer("v0.9", "1.0"))
        assertTrue(UpdateCheck.isNewer("v2.0.0-beta1", "1.9"))
        assertFalse("garbage is never newer", UpdateCheck.isNewer("latest", "1.0"))
        assertEquals(listOf(1, 10, 2), UpdateCheck.versionParts("v1.10.2-beta+5"))
    }

    @Test
    fun aRealLookingReplyIsParsedAndOtherThingsAreIgnored() {
        val body = """{"tag_name":"v1.1.0","name":"Sol Watch 1.1","html_url":"https://github.com/Jomangork/sol-watch/releases/tag/v1.1.0","body":"New: My alerts.","draft":false,"prerelease":false}"""
        val r = UpdateCheck.parse(body)!!
        assertEquals("v1.1.0", r.tag)
        assertEquals("Sol Watch 1.1", r.name)
        assertEquals("New: My alerts.", r.notes)
        assertTrue(UpdateCheck.safeUrl(r.url))
        assertNull(UpdateCheck.parse("""{"tag_name":"v1.2.0","draft":true}"""))
        assertNull(UpdateCheck.parse("""{"tag_name":"v1.2.0","prerelease":true}"""))
        assertNull(UpdateCheck.parse("""{"tag_name":"nightly"}"""))
        assertNull(UpdateCheck.parse("not json"))
    }

    @Test
    fun aPageOutsideTheRepositoryIsNeverOpened() {
        val evil = UpdateCheck.parse("""{"tag_name":"v9.0","html_url":"https://evil.example/download"}""")!!
        assertTrue("replaced by the repository's own release list", UpdateCheck.safeUrl(evil.url))
        assertTrue(evil.url.startsWith("https://github.com/Jomangork/sol-watch/"))
        assertFalse(UpdateCheck.safeUrl("https://evil.example/x"))
        assertFalse(UpdateCheck.safeUrl("http://github.com/Jomangork/sol-watch/releases"))
        assertNotNull(UpdateCheck.API_URL)
        assertTrue(UpdateCheck.API_URL.startsWith("https://api.github.com/repos/"))
    }

    @Test
    fun theScheduleIsTwiceADayOnWifiOnceOnMobileAndRetriesAfterAFailure() {
        val h = 3_600_000L
        val never = UpdateState()
        assertTrue("first time", UpdateSchedule.due(100 * h, true, never, metered = false))
        assertFalse("switched off", UpdateSchedule.due(100 * h, false, never, metered = false))
        val ok = UpdateState(okMs = 100 * h, tryMs = 100 * h)
        assertFalse(UpdateSchedule.due(111 * h, true, ok, metered = false))
        assertTrue(UpdateSchedule.due(112 * h, true, ok, metered = false))
        assertFalse(UpdateSchedule.due(123 * h, true, ok, metered = true))
        assertTrue(UpdateSchedule.due(124 * h, true, ok, metered = true))
        val failed = UpdateState(okMs = 90 * h, tryMs = 100 * h)
        assertFalse(UpdateSchedule.due(105 * h, true, failed, metered = false))
        assertTrue(UpdateSchedule.due(106 * h, true, failed, metered = false))
    }

    @Test
    fun theRememberedStateRoundTripsAndDamageIsHarmless() {
        val s = UpdateState(5L, 6L, "v1.2", "https://github.com/Jomangork/sol-watch/releases", "notes", "v1.2")
        assertEquals(s, UpdateState.fromJson(s.toJson()))
        assertEquals(UpdateState(), UpdateState.fromJson("garbage"))
        assertEquals(UpdateState(), UpdateState.fromJson(null))
        assertTrue(AlertKinds.all.any { it.id == "app_update" && it.category == "Server" })
    }

    @Test
    fun devBuildsComeBeforeTheReleaseTheyLeadUpTo() {
        assertTrue(UpdateCheck.isNewer("0.2.0", "0.2.0d3"))
        assertTrue(!UpdateCheck.isNewer("0.2.0d3", "0.2.0"))
        assertTrue(UpdateCheck.isNewer("0.2.0d1", "0.2.0d0"))
        assertTrue(!UpdateCheck.isNewer("0.2.0d0", "0.2.0d1"))
        assertTrue(UpdateCheck.isNewer("0.2.1d0", "0.2.0"))
        assertTrue(UpdateCheck.isNewer("0.2.0d0", "0.1.16"))
        assertTrue(!UpdateCheck.isNewer("0.2.0d0", "0.2.0d0"))
        assertEquals(3, UpdateCheck.devPart("0.2.0d3"))
        assertEquals(null, UpdateCheck.devPart("0.2.0"))
    }
}
