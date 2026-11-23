package local.solwatch.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.ClockMode
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.QuietHours
import local.solwatch.app.watch.ThemeMode
import local.solwatch.app.watch.WidgetSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real save and restore of settings on the real database: change settings, make a backup, change them again, restore, and
 * check the first set came back. The user's own settings are saved first and put back at the end.
 */
@RunWith(AndroidJUnit4::class)
class BackupDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var original: String

    @Before
    fun saveOriginal() {
        Graph.store(context)
        original = Graph.backupText(context)
    }

    @After
    fun putOriginalBack() {
        Graph.restoreBackup(context, original)
    }

    @Test
    fun settingsComeBackAfterARestore() {
        Graph.setLook(context, Graph.look.copy(mode = ThemeMode.LIGHT, accent = "violet", clock = ClockMode.H12))
        Graph.setWidget(context, WidgetSettings(5, false))
        Graph.setQuiet(context, QuietHours(enabled = true, startMin = 23 * 60, endMin = 6 * 60))
        Graph.setCategory(context, "Chat", NotifyLevel.LOUD)
        Graph.setHistoryDays(context, 14)
        val backup = Graph.backupText(context)

        Graph.setLook(context, Graph.look.copy(mode = ThemeMode.DARK, accent = "teal", clock = ClockMode.H24))
        Graph.setWidget(context, WidgetSettings(2, true))
        Graph.setQuiet(context, QuietHours(enabled = false))
        Graph.setCategory(context, "Chat", null)
        Graph.setHistoryDays(context, 30)
        assertEquals(ThemeMode.DARK, Graph.look.mode)

        val message = Graph.restoreBackup(context, backup)
        assertTrue(message, message.startsWith("Restored"))
        assertEquals(ThemeMode.LIGHT, Graph.look.mode)
        assertEquals("violet", Graph.look.accent)
        assertEquals(ClockMode.H12, Graph.look.clock)
        assertEquals(WidgetSettings(5, false), Graph.widget)
        assertTrue(Graph.quiet.enabled)
        assertEquals(23 * 60, Graph.quiet.startMin)
        assertEquals(NotifyLevel.LOUD, Graph.notifyPolicy.categoryLevel("Chat"))
        assertEquals(14, Graph.historyDays)
    }

    @Test
    fun theWatcherSwitchIsLeftAloneByARestore() {
        val before = Graph.watchingWanted
        Graph.restoreBackup(context, Graph.backupText(context))
        assertEquals(before, Graph.watchingWanted)
    }

    @Test
    fun aFileThatIsNotABackupChangesNothing() {
        val look = Graph.look
        val message = Graph.restoreBackup(context, "{\"hello\":1}")
        assertFalse(message.startsWith("Restored"))
        assertEquals(look, Graph.look)
    }

    @Test
    fun theBackupNeverHoldsTheKey() {
        val text = Graph.backupText(context)
        val key = KeyFile(context).read()
        if (!key.isNullOrBlank()) assertFalse("the backup must not contain the key", text.contains(key))
    }
}
