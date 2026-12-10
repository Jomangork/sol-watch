package local.solwatch.app.watch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import local.solwatch.app.MainActivity

/**
 * Shows [PlannedNotification]s with Android's notification system. One channel per level:
 *  - Loud: high importance (pop-up), one of two of our own tones, a strong vibration;
 *  - Gentle: default importance (no pop-up), one of two of our own (softer) tones, no vibration;
 *  - Silent: low importance, no sound, no vibration.
 * None never reaches here. Android has no per-notification volume, so "louder" is made from importance, a different
 * sound and vibration. Channel settings belong to the user once created (Android keeps their changes), so each sound can
 * be changed in the phone's own settings. The ids carry a version because Android cannot change an existing channel's
 * sound or importance; the older ids are removed. On Android 13+ the user must also allow
 * notifications for the app.
 */
class AndroidNotifier(
    private val context: Context,
    /** The tone picked for each audible level; read each time a notification is shown. */
    private val tones: () -> ToneChoice = { ToneChoice() },
) : NotificationSink {
    private val memory = ShadeMemory(context)

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            OLD_CHANNELS.forEach { nm.deleteNotificationChannel(it) }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            for (level in listOf(NotifyLevel.LOUD, NotifyLevel.GENTLE)) {
                Tones.options(level).forEachIndexed { i, tone ->
                    val loud = level == NotifyLevel.LOUD
                    nm.createNotificationChannel(
                        NotificationChannel(
                            channelId(level, i), "${level.label}: ${tone.label}",
                            if (loud) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
                        ).apply {
                            description = if (loud) "Alerts that should get your attention: tone, strong vibration and pop-up"
                            else "A soft tone and a quiet entry in the notification shade: no vibration, no pop-up"
                            setSound(Uri.parse("android.resource://${context.packageName}/raw/${tone.rawName}"), attrs)
                            enableVibration(loud)
                            if (loud) vibrationPattern = LOUD_VIBRATION
                        },
                    )
                }
            }
            Tones.chat.forEachIndexed { i, tone ->
                nm.createNotificationChannel(
                    NotificationChannel(chatChannelId(i), "Chat: ${tone.label}", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Global and alliance chat when set to Gentle or Loud: its own soft tone, no vibration, no pop-up"
                        setSound(Uri.parse("android.resource://${context.packageName}/raw/${tone.rawName}"), attrs)
                        enableVibration(false)
                    },
                )
            }
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SILENT, "Silent", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Text only, waits quietly in the notification shade: no sound, no vibration"
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
    }

    /** False when the app may not post (Android 13+ permission not granted, or notifications switched off). */
    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @Suppress("MissingPermission") // checked in canPost()
    override fun show(n: PlannedNotification): Boolean {
        if (n.level == NotifyLevel.NONE || !canPost()) return false
        // d36: a tap opens the app on the alert's full text (title and every line), where it is. Without keys (a test, or one brought
        // back after an update) it opens Timeline > Earlier as before. The request code differs per notification so the extras are not shared.
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (n.keys.isEmpty()) intent.putExtra(MainActivity.EXTRA_ROUTE, "timeline/past")
        else intent.putExtra(MainActivity.EXTRA_ALERTS, AlertFull.pack(n.keys))
        val open = PendingIntent.getActivity(
            context, if (n.keys.isEmpty()) 0 else n.id, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(context, channelFor(n.level, tones(), n.chat))
            .setSmallIcon(local.solwatch.app.R.drawable.ic_notify) // white-only logo (tools/logo/make_logo.py)
            .setColor(0xFFFFD45A.toInt()) // the logo's gold tints the icon in the shade
            .setContentTitle(n.title)
            .setContentText(n.text)
            .setWhen(NotificationTime.clamp(n.whenMs, System.currentTimeMillis()))
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(priorityFor(n.level))
        if (n.lines.size > 1) {
            val style = NotificationCompat.InboxStyle().setBigContentTitle(n.title)
            n.lines.take(MAX_LINES).forEach { style.addLine(it) }
            if (n.lines.size > MAX_LINES) style.setSummaryText("+${n.lines.size - MAX_LINES} more")
            b.setStyle(style)
        } else {
            b.setStyle(NotificationCompat.BigTextStyle().bigText(n.text))
        }
        NotificationManagerCompat.from(context).notify(n.id, b.build())
        runCatching { memory.remember(n) } // d33: kept so it can come back after an app update
        return true
    }

    companion object {
        const val CHANNEL_SILENT = "solwatch_silent_v3"
        private val OLD_CHANNELS = listOf(
            "solwatch_loud", "solwatch_gentle", "solwatch_loud_v2", "solwatch_gentle_v2", "solwatch_silent_v2",
            "solwatch_loud_v3", "solwatch_gentle_v3",
            "solwatch_loud_0_v4", "solwatch_loud_1_v4", "solwatch_gentle_0_v4", "solwatch_gentle_1_v4",
            "solwatch_loud_0_v5", "solwatch_loud_1_v5", "solwatch_gentle_0_v5", "solwatch_gentle_1_v5",
            "solwatch_chat_v1",
        )
        val LOUD_VIBRATION = longArrayOf(0, 500, 250, 500, 250, 500)
        private const val MAX_LINES = 6

        /** The channel id for a Loud or Gentle tone (index into [Tones]); the version is bumped when a channel must change. */
        fun channelId(level: NotifyLevel, toneIndex: Int): String = "solwatch_${level.name.lowercase()}_${toneIndex}_v6"

        fun channelFor(level: NotifyLevel, choice: ToneChoice, chat: Boolean = false): String = when (level) {
            NotifyLevel.LOUD, NotifyLevel.GENTLE -> if (chat) chatChannelId(choice.chatIndex()) else channelId(level, choice.indexFor(level))
            else -> CHANNEL_SILENT
        }

        /** Audible chat (global and alliance) has its own tones and channels (one per tone): soft, no vibration, no pop-up. */
        fun chatChannelId(toneIndex: Int): String = "solwatch_chat_${toneIndex}_v2"

        fun priorityFor(level: NotifyLevel): Int = when (level) {
            NotifyLevel.LOUD -> NotificationCompat.PRIORITY_HIGH
            NotifyLevel.GENTLE -> NotificationCompat.PRIORITY_DEFAULT
            else -> NotificationCompat.PRIORITY_LOW
        }
    }
}
