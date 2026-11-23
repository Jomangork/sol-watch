package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val settings = """{"look":{"mode":"LIGHT","accent":"violet","clock":"H12"},"historyDays":14,"watching":true,
        "logos":{"company":"GAME:x:y"},"widget":{"items":4,"showLogo":false},"batteryNote":"2% over 24 h"}"""
    private val policy = """{"v":2,"overrides":{"incoming_fleet":"LOUD"},"categories":{"Chat":"NONE"}}"""

    @Test
    fun aBackupComesBackAsItWasMade() {
        val text = Backup.make(settings, policy, mapOf("alliance" to "iVBORw0KGgo="), 1234L)
        val (parsed, problem) = Backup.parse(text)
        assertNull(problem)
        parsed!!
        assertEquals("LIGHT", parsed.settings.getJSONObject("look").getString("mode"))
        assertEquals(14, parsed.settings.getInt("historyDays"))
        assertEquals("violet", parsed.settings.getJSONObject("look").getString("accent"))
        assertEquals("LOUD", JSONObject(parsed.policy!!).getJSONObject("overrides").getString("incoming_fleet"))
        assertEquals(mapOf("alliance" to "iVBORw0KGgo="), parsed.images)
        assertEquals(1234L, parsed.savedMs)
    }

    @Test
    fun whetherTheWatcherIsOnIsNeverBackedUpOrRestored() {
        val text = Backup.make(settings, policy, emptyMap(), 1L)
        assertFalse(JSONObject(text).getJSONObject("settings").has("watching"))
        // even a hand-edited file cannot switch it on
        val edited = JSONObject(text).also { it.getJSONObject("settings").put("watching", true) }.toString()
        assertFalse(Backup.parse(edited).first!!.settings.has("watching"))
    }

    @Test
    fun theFileNeverMentionsAKey() {
        val text = Backup.make(settings, policy, emptyMap(), 1L).lowercase()
        assertFalse(text.contains("apikey"))
        assertFalse(text.contains("sol_key"))
        assertFalse(text.contains("bearer"))
    }

    @Test
    fun somethingThatIsNotABackupIsRefused() {
        assertEquals(Backup.Problem.NotABackup, Backup.parse("hello").second)
        assertEquals(Backup.Problem.NotABackup, Backup.parse("{}").second)
        assertEquals(Backup.Problem.NotABackup, Backup.parse("{\"app\":\"other\",\"version\":1,\"settings\":{}}").second)
        assertEquals(Backup.Problem.NotABackup, Backup.parse("{\"app\":\"sol-watch-remake\",\"version\":1}").second)
    }

    @Test
    fun aNewerBackupIsRefusedPolitely() {
        val newer = "{\"app\":\"sol-watch-remake\",\"version\":99,\"settings\":{}}"
        assertEquals(Backup.Problem.TooNew, Backup.parse(newer).second)
    }

    @Test
    fun aBackupWithoutAPolicyOrPicturesStillWorks() {
        val (parsed, problem) = Backup.parse(Backup.make("{}", null, emptyMap(), 5L))
        assertNull(problem)
        assertNull(parsed!!.policy)
        assertTrue(parsed.images.isEmpty())
        assertNotNull(parsed.settings)
    }
}
