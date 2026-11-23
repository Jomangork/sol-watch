package local.solwatch.app.data

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.AndroidNotifier
import local.solwatch.app.watch.ToneChoice
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.Notifier
import local.solwatch.app.watch.NotifyPolicy
import local.solwatch.app.watch.Priority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Posts real notifications on an Android runtime: one Loud, one Gentle, one bundle. Skipped when the app may not
 * post (on Android 13+ run `adb shell pm grant local.solwatch.app android.permission.POST_NOTIFICATIONS` first).
 * Leaves the three notifications showing so they can be looked at; the next run replaces them.
 */
@RunWith(AndroidJUnit4::class)
class NotificationTest {
    private fun alert(kind: String, p: Priority, key: String, title: String, text: String) =
        Alert(kind, p, title, text, 12_000.0, System.currentTimeMillis(), key, "/research", "Research")

    @Test
    fun loudGentleAndABundleAreShown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val notifier = AndroidNotifier(ctx)
        assumeTrue("notifications not allowed for the app", notifier.canPost())
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        val n = Notifier(NotifyPolicy(), notifier)
        val loud = n.deliver(listOf(alert("incoming_fleet", Priority.URGENT, "t-loud", "Incoming fleet", "TEST: Alpha fleet is heading for Lapland.")), 0)!!
        val gentle = n.deliver(listOf(alert("research_finished", Priority.NORMAL, "t-gentle", "Research finished", "TEST: Beta finished.")), 0)!!
        val bundle = n.deliver(
            listOf(
                alert("research_finished", Priority.NORMAL, "t-b1", "Research finished", "TEST: Gamma finished."),
                alert("research_ending_soon", Priority.NORMAL, "t-b2", "Research ending soon", "TEST: Delta completes in about 4 minutes."),
            ),
            0,
        )!!

        // posting is asynchronous: wait up to 3 s for all three to appear
        var active = nm.activeNotifications
        val deadline = System.currentTimeMillis() + 3_000
        while (active.size < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
            active = nm.activeNotifications
        }
        assertEquals("three notifications showing", 3, active.size)
        val byId = active.associateBy { it.id }
        assertEquals(AndroidNotifier.channelFor(NotifyLevel.LOUD, ToneChoice()), byId.getValue(loud.id).notification.channelId)
        assertEquals(AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice()), byId.getValue(gentle.id).notification.channelId)
        assertEquals(AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice()), byId.getValue(bundle.id).notification.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(AndroidNotifier.channelFor(NotifyLevel.LOUD, ToneChoice())).importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, nm.getNotificationChannel(AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice())).importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel(AndroidNotifier.CHANNEL_SILENT).importance)
        assertTrue("Loud vibrates", nm.getNotificationChannel(AndroidNotifier.channelFor(NotifyLevel.LOUD, ToneChoice())).shouldVibrate())
        assertFalse("Gentle does not vibrate", nm.getNotificationChannel(AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice())).shouldVibrate())
        assertFalse("Silent does not vibrate", nm.getNotificationChannel(AndroidNotifier.CHANNEL_SILENT).shouldVibrate())
        assertNull("Silent has no sound", nm.getNotificationChannel(AndroidNotifier.CHANNEL_SILENT).sound)
        assertTrue(byId.getValue(bundle.id).notification.extras.getCharSequence("android.title").toString().startsWith("2 SOL alerts"))
    }
}
