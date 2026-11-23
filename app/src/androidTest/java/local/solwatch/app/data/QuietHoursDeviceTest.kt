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
import local.solwatch.app.watch.QuietHours
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar
import java.util.TimeZone

/**
 * Real notifications with a pretend clock: an urgent (Loud) alert during quiet hours must land on the Gentle channel
 * (no sound), by day on the Loud channel, and with "Loud alerts still make sound" on, on the Loud channel at night.
 * Needs the notification permission (`adb shell pm grant local.solwatch.app android.permission.POST_NOTIFICATIONS`).
 */
@RunWith(AndroidJUnit4::class)
class QuietHoursDeviceTest {
    private val zone = TimeZone.getTimeZone("UTC")
    private fun at(h: Int) = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, 10, h, 0, 0) }.timeInMillis

    @Test
    fun aLoudAlertAtNightArrivesOnTheGentleChannelAndByDayOnTheLoudOne() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val notifier = AndroidNotifier(ctx)
        assumeTrue("notifications not allowed for the app", notifier.canPost())
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        var now = at(23)
        val n = Notifier(NotifyPolicy(), notifier, nowMs = { now }, zone = zone)
        n.quiet = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)

        fun channelOf(key: String): String {
            val plan = n.deliver(listOf(Alert("incoming_fleet", Priority.URGENT, "Incoming fleet", "TEST $key", 1.0, System.currentTimeMillis(), key, "/x", "Combat")), 0)!!
            var found: String? = null
            val deadline = System.currentTimeMillis() + 3_000
            while (found == null && System.currentTimeMillis() < deadline) {
                found = nm.activeNotifications.firstOrNull { it.id == plan.id }?.notification?.channelId
                if (found == null) Thread.sleep(100)
            }
            return found ?: "none"
        }

        assertEquals("night: text only", AndroidNotifier.CHANNEL_SILENT, channelOf("night"))
        now = at(12)
        assertEquals("day: rings", AndroidNotifier.channelFor(NotifyLevel.LOUD, ToneChoice()), channelOf("day"))
        now = at(23)
        n.quiet = n.quiet.copy(loudBreaksThrough = true)
        assertEquals("night but allowed through: rings", AndroidNotifier.channelFor(NotifyLevel.LOUD, ToneChoice()), channelOf("through"))

        // an alert whose own time is missing (1970) must still be shown
        val old = n.deliver(listOf(Alert("incoming_fleet", Priority.URGENT, "Incoming fleet", "TEST old time", 1.0, 1L, "oldtime", "/x", "Combat")), 0)!!
        var shown = false
        val until = System.currentTimeMillis() + 3_000
        while (!shown && System.currentTimeMillis() < until) {
            shown = nm.activeNotifications.any { it.id == old.id }
            if (!shown) Thread.sleep(100)
        }
        assertEquals("an alert stamped 1970 is still shown", true, shown)
        nm.cancelAll()
    }
}
