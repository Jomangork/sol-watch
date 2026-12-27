package local.solwatch.app.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import local.solwatch.app.MainActivity
import local.solwatch.app.R
import local.solwatch.app.ui.TimeText
import local.solwatch.app.watch.Accents
import local.solwatch.app.watch.GlanceText
import local.solwatch.app.watch.RefreshGate
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.ThemeMode
import local.solwatch.app.watch.Glance
import local.solwatch.app.watch.WidgetFit
import local.solwatch.app.watch.MuteSpan
import local.solwatch.app.watch.WidgetSettings
import local.solwatch.app.watch.Timeline

/**
 * The home-screen widget. It picks a layout from the size it is given:
 *  - one row: the company logo, name, whether the watcher runs and the last check, and how many alerts today;
 *  - medium (about 3x2): that header and the next dated things in the coming 24 hours;
 *  - large (about 3x3 and up): the old widget's layout: the header, an urgent or "All quiet" card, the next big calendar date,
 *    money with income, current research with progress, and the next craft arrivals.
 * It reads only what the app already holds, so it costs no extra reads beyond the "Money and income" check. It follows the Look page
 * (Dark or Light, accent colour, clock) and redraws after each watcher turn (at most every 30 s) and when a setting changes.
 */
class SolWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, build(context, heightOf(manager, it), widthOf(manager, it))) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> {
                val now = System.currentTimeMillis()
                if (RefreshGate.accepts(now, lastTapMs)) {
                    lastTapMs = now
                    Graph.wakeWatcher?.invoke() // the watcher runs the checks that are due, now
                    refreshingUntilMs = now + REFRESHING_MS
                    android.os.Handler(android.os.Looper.getMainLooper()).apply {
                        postDelayed({ refresh(context, force = true) }, REFRESHING_MS + 500)
                        postDelayed({ refresh(context, force = true) }, RefreshGate.GAP_MS + 500) // the button is bright again
                    }
                }
                refresh(context, force = true) // always redraw: the countdowns come from stored end times
            }
            ACTION_MUTE -> {
                Graph.store(context) // loads the saved settings if the app was not running
                val now = System.currentTimeMillis()
                Graph.setMute(context, if (Graph.muteUntilMs > now) 0L else MuteSpan.untilMs(Graph.widget.muteMode, now))
                refresh(context, force = true)
            }
            ACTION_TICK -> refresh(context, force = true) // the safety redraw: shows a stale check time when the watcher has stopped
            else -> super.onReceive(context, intent)
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        manager.updateAppWidget(id, build(context, heightOf(manager, id), widthOf(manager, id)))
    }

    private enum class Size { ONE_ROW, MEDIUM, LARGE, XL }

    companion object {
        private const val MIN_GAP_MS = 30_000L
        const val ACTION_REFRESH = "local.solwatch.app.widget.REFRESH"
        const val ACTION_MUTE = "local.solwatch.app.widget.MUTE"
        private const val COOLING_ALPHA = 0.35f // the Refresh button while it is resting
        private const val OLD_ALPHA = 0.5f // cards are drawn at this strength while the data is old (offline or stale)
        private const val TAP_GAP_MS = 30_000L // the Refresh button wakes the watcher at most this often
        private const val REFRESHING_MS = 6_000L // how long the status line says "Refreshing..." after a tap
        private const val SAFETY_DP = 2 // kept free below the measured content, for rounding and the launcher's own padding
        private const val TWO_LINE_MIN_DP = 66 // a one-row widget this tall or taller gives the bold line two lines
        private const val STALE_MS = 10 * 60_000L // a last check older than this turns the status line amber
        private const val TICK_MS = 11 * 60_000L // the widget redraws itself at least this often, even if the watcher has died
        const val ACTION_TICK = "local.solwatch.app.widget.TICK"
        @Volatile private var refreshingUntilMs = 0L
        private const val URGENT_FRESH_MS = 3 * 3_600_000L // an urgent alert older than this is shown as "last urgent", not as the card itself
        @Volatile private var lastTapMs = 0L
        @Volatile private var lastMs = 0L
        private val rows = listOf(
            Triple(R.id.w_row0, R.id.w_time0, R.id.w_text0), Triple(R.id.w_row1, R.id.w_time1, R.id.w_text1),
            Triple(R.id.w_row2, R.id.w_time2, R.id.w_text2), Triple(R.id.w_row3, R.id.w_time3, R.id.w_text3),
            Triple(R.id.w_row4, R.id.w_time4, R.id.w_text4),
        )

        /** Redraws every placed widget. Skips if one was drawn in the last 30 s, unless [force] (a setting changed). */
        fun refresh(context: Context, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastMs < MIN_GAP_MS) return
            lastMs = now
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, SolWidget::class.java))
                ids.forEach { manager.updateAppWidget(it, build(context, heightOf(manager, it), widthOf(manager, it))) }
                if (ids.isNotEmpty()) scheduleTick(context, now)
            }
        }

        /** An inexact alarm (no permission needed) that redraws the widget in about 11 minutes; every redraw sets the next one. */
        private fun scheduleTick(context: Context, now: Long) {
            val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                context, 30, Intent(context, SolWidget::class.java).setAction(ACTION_TICK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.setAndAllowWhileIdle(android.app.AlarmManager.RTC, now + TICK_MS, pi)
        }

        /** The height the widget really has on the screen, in dp (the launcher's portrait height; the "min" figure is its landscape height). */
        private fun heightOf(manager: AppWidgetManager, id: Int): Int {
            val o = manager.getAppWidgetOptions(id)
            return o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        }

        private fun widthOf(manager: AppWidgetManager, id: Int): Int {
            val o = manager.getAppWidgetOptions(id)
            return o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0).takeIf { it > 0 } ?: o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        }

        private fun sizeFor(heightDp: Int): Size = when {
            heightDp in 1..119 -> Size.ONE_ROW
            heightDp >= 440 -> Size.XL
            heightDp >= 200 -> Size.LARGE
            else -> Size.MEDIUM
        }

        /** The height of the first widget placed on the home screen, in dp, or null when none is placed (for the in-app preview). */
        fun placedHeightDp(context: Context): Int? = runCatching {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, SolWidget::class.java)).firstOrNull()?.let { heightOf(manager, it) }?.takeIf { it > 0 }
        }.getOrNull()

        /** The widget as it would be drawn at [heightDp], for the in-app preview. Same code as the real widget. */
        fun preview(context: Context, heightDp: Int, widthDp: Int): RemoteViews = build(context, heightDp, widthDp)

        private class Palette(val dark: Boolean, val accent: Int) {
            val ink = if (dark) 0xFFE6E9F0.toInt() else 0xFF14171F.toInt()
            val soft = if (dark) 0xFFA9B1C3.toInt() else 0xFF4A5164.toInt()
            val strong = if (dark) accent else darker(accent)
            val rp = if (dark) 0xFF6CB0FF.toInt() else 0xFF1D5DB8.toInt()
            val good = if (dark) 0xFF69DB9B.toInt() else 0xFF1F7A45.toInt()
            val warn = if (dark) 0xFFFF8A80.toInt() else 0xFFB3261E.toInt()
            /** Needs you, but not an emergency (red is for urgent alerts). */
            val amber = if (dark) 0xFFFFC857.toInt() else 0xFF9A6700.toInt()
            val track = if (dark) 0xFF2B344D.toInt() else 0xFFC9CEDB.toInt()
            val bg = if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light
            val card = if (dark) R.drawable.widget_card_dark else R.drawable.widget_card_light
        }

        private fun palette(context: Context): Palette {
            val look = Graph.look
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = when (look.mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> night }
            return Palette(dark, 0xFF000000.toInt() or look.accentRgb)
        }

        /** The widget at [heightDp] by [widthDp]. For the large size it draws each candidate (see [WidgetFit.steps]) and keeps the first whose MEASURED height fits. */
        private fun build(context: Context, heightDp: Int, widthDp: Int = 0): RemoteViews {
            val natural = sizeFor(heightDp)
            if (widthDp <= 0 || natural == Size.ONE_ROW) return draw(context, heightDp, null, null, null)
            if (natural == Size.XL) {
                // the full-screen widget: all sections, then without Industry watch, then without Recent alerts, then as the large widget
                for (stage in 0..2) {
                    val v = draw(context, heightDp, null, null, null, null, stage)
                    val h = measureDp(context, v, widthDp) ?: return draw(context, heightDp, null, null, null)
                    if (h <= heightDp - SAFETY_DP) return v
                }
            }
            if (natural == Size.MEDIUM) {
                // the medium widget: as many Coming up rows as really fit, at least one
                Graph.store(context); Graph.book(context)
                var lastM: RemoteViews? = null
                for (n in Graph.widget.items downTo 1) {
                    val v = draw(context, heightDp, null, null, n)
                    lastM = v
                    val h = measureDp(context, v, widthDp) ?: return draw(context, heightDp, null, null, null)
                    if (h <= heightDp - SAFETY_DP) return v
                }
                return lastM ?: draw(context, heightDp, null, null, null)
            }
            Graph.store(context); Graph.book(context)
            val now = System.currentTimeMillis()
            val alertsToday = runCatching { Graph.store(context).alertsSinceExceptChat(now - 24 * 3_600_000L).map { it.alert } }.getOrDefault(emptyList())
            val coming = Timeline.next(now, Graph.calendar.value, Graph.forecasts.value, Graph.widget.items).size
            val want = wantFor(Graph.widget, Graph.glance.value, alertsToday, now, coming)
            var last: RemoteViews? = null
            for (step in WidgetFit.steps(want)) {
                val v = draw(context, heightDp, step, alertsToday, null, Size.LARGE)
                last = v
                val h = measureDp(context, v, widthDp) ?: return draw(context, heightDp, null, alertsToday, null) // cannot measure: use the estimates
                if (h <= heightDp - SAFETY_DP) return v
            }
            return last ?: draw(context, heightDp, null, alertsToday, null)
        }

        /** The height the views really take at [widthDp], in dp, rounded up; null if they cannot be drawn off-screen here. */
        private fun measureDp(context: Context, views: RemoteViews, widthDp: Int): Int? = runCatching {
            val density = context.resources.displayMetrics.density
            val v = views.apply(context, android.widget.FrameLayout(context))
            v.measure(View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            Math.ceil(v.measuredHeight / density.toDouble()).toInt()
        }.getOrNull()

        private fun draw(context: Context, heightDp: Int, forced: WidgetFit.Want?, alertsIn: List<local.solwatch.app.watch.Alert>?, mediumRows: Int? = null, sizeOverride: Size? = null, xlStage: Int = 0): RemoteViews {
            val size = sizeOverride ?: sizeFor(heightDp)
            Graph.store(context) // loads the saved settings if the app was not running
            TimeText.phone24 = android.text.format.DateFormat.is24HourFormat(context)
            Graph.book(context) // loads the saved calendar entries into memory if the app had been stopped
            val p = palette(context)
            val now = System.currentTimeMillis()
            val settings = Graph.widget
            val dayAgo = now - 24 * 3_600_000L
            val alertsToday = alertsIn ?: runCatching {
                Graph.store(context).alertsSinceExceptChat(dayAgo).map { it.alert }
            }.getOrDefault(emptyList())

            val layout = when (size) { Size.ONE_ROW -> R.layout.widget_compact; Size.MEDIUM -> R.layout.widget_sol; Size.LARGE -> R.layout.widget_large; Size.XL -> R.layout.widget_xl }
            val views = RemoteViews(context.packageName, layout)
            views.setInt(R.id.w_root, "setBackgroundResource", p.bg)

            // header (all sizes)
            val glance = Graph.glance.value
            views.setTextColor(R.id.w_title, p.ink)
            views.setTextViewText(R.id.w_title, glance.company.ifBlank { "Sol Watch" })
            val last = Graph.status.value?.lastStepWallMs
            val running = Graph.running.value
            val stale = running && last != null && last > 0 && now - last > STALE_MS
            val offline = glance.offline
            views.setTextColor(R.id.w_status, if (!running || stale || offline != null) p.amber else p.soft)
            val statusText = (if (Graph.muteUntilMs > now) (if (clockMode()) "Muted until ${TimeText.clockOf(Graph.muteUntilMs, now)} \u00b7 " else "Muted ${TimeText.span(Graph.muteUntilMs - now)} \u00b7 ") else "") + when {
                    !running -> "Not watching. Open the app to start."
                    offline != null -> local.solwatch.app.watch.ConnectionText.shortWithData(offline) { TimeText.smart(it) }
                    now < refreshingUntilMs -> "Refreshing…"
                    stale -> "Last check ${TimeText.span(now - last!!)} ago"
                    last != null && last > 0 -> "Watching. Checked ${TimeText.stamp(last, date = false)}"
                    else -> "Watching"
                }
            views.setTextViewText(R.id.w_status, statusText)
            val needs = glance.attention.size
            val countText = if (offline != null) "Unknown" else if (needs == 0) "All clear" else "$needs need attention"
            views.setTextViewText(R.id.w_count, countText)
            views.setTextColor(R.id.w_count, if (offline != null) p.amber else if (needs == 0) p.soft else p.warn)
            val bitmap = if (settings.showLogo) Logos.bitmap(context, Logos.COMPANY) else null
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.w_logo, bitmap)
                views.setViewVisibility(R.id.w_logo, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.w_logo, View.GONE)
            }

            when (size) {
                Size.ONE_ROW -> fillOneRow(context, views, p, now, glance, alertsToday, offline, countText, statusText, healthy = running && !stale && offline == null, heightDp = heightDp)
                Size.MEDIUM -> fillMedium(views, p, now, mediumRows ?: settings.items)
                Size.LARGE -> {
                    // what fits in the height: the lowest blocks drop out instead of being cut off
                    val show = forced ?: WidgetFit.fit(heightDp, wantFor(settings, glance, alertsToday, now, settings.items))
                    fillLarge(views, p, now, alertsToday, show)
                    val cu = show.comingRows > 0
                    views.setViewVisibility(R.id.w_sec1, if (cu) View.VISIBLE else View.GONE)
                    if (cu) fillMedium(views, p, now, show.comingRows)
                    else { views.setViewVisibility(R.id.w_empty, View.GONE); rows.forEach { views.setViewVisibility(it.first, View.GONE) } }
                    views.setTextColor(R.id.w_sec1, p.soft)
                }
                Size.XL -> {
                    fillLarge(views, p, now, alertsToday, wantFor(settings, glance, alertsToday, now, 0).copy(attentionLines = 2.coerceAtMost(glance.attention.size)))
                    fillMedium(views, p, now, 4, withForecasts = false) // the forecasts get their own section below
                    fillXl(views, p, now, alertsToday, showRecent = xlStage < 2, showIndustry = xlStage < 1)
                }
            }
            // old data: while offline or stale the figures are not live, so the cards are dimmed and the urgent red is grayed
            val old = offline != null || stale
            (listOf(R.id.w_alert_card, R.id.w_att_card, R.id.w_next_card, R.id.w_money_card, R.id.w_res_card, R.id.w_empty) + rows.map { it.first })
                .forEach { views.setFloat(it, "setAlpha", if (old) OLD_ALPHA else 1f) }
            if (old && size != Size.ONE_ROW) {
                views.setInt(R.id.w_alert_bar, "setBackgroundColor", p.soft)
                views.setTextColor(R.id.w_alert_title, p.soft)
            }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.w_root, open)
            run {
                val muted = Graph.muteUntilMs > now
                views.setViewVisibility(R.id.w_btn_refresh, if (settings.showRefresh) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.w_btn_mute, if (settings.showMute) View.VISIBLE else View.GONE)
                views.setInt(R.id.w_btn_refresh, "setColorFilter", p.soft)
                views.setFloat(R.id.w_btn_refresh, "setAlpha", if (RefreshGate.cooling(now, lastTapMs)) COOLING_ALPHA else 1f)
                views.setInt(R.id.w_btn_mute, "setColorFilter", if (muted) p.warn else p.soft)
                views.setImageViewResource(R.id.w_btn_mute, if (muted) R.drawable.ic_widget_bell_off else R.drawable.ic_widget_bell)
                views.setContentDescription(R.id.w_btn_mute, if (muted) "Muted for ${TimeText.span(Graph.muteUntilMs - now)}. Tap to end." else "Mute alerts for ${MuteSpan.label(settings.muteMode)}")
                fun tap(action: String, code: Int) = PendingIntent.getBroadcast(
                    context, code, Intent(context, SolWidget::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.w_btn_refresh, tap(ACTION_REFRESH, 11))
                views.setOnClickPendingIntent(R.id.w_btn_mute, tap(ACTION_MUTE, 12))
            }
            if (size == Size.LARGE || size == Size.XL) {
                // each block opens the part of the app it belongs to
                // a route text (watch/TabRoute.kt); request codes 21 to 24 stay the same
                fun go(route: String, code: Int) = PendingIntent.getActivity(
                    context, code,
                    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.w_res_card, go("timeline/next?topic=Research", 21))
                // d36: the alert on the card opens its full text; with no fresh urgent alert the card still opens Timeline > Urgent
                fun alertFull(key: String, code: Int) = PendingIntent.getActivity(
                    context, code,
                    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ALERTS, local.solwatch.app.watch.AlertFull.pack(listOf(key)))
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val freshUrgent = alertsToday.filter { it.priority == Priority.URGENT }.maxByOrNull { it.realMs }?.takeIf { now - it.realMs < URGENT_FRESH_MS }
                views.setOnClickPendingIntent(R.id.w_alert_card, if (freshUrgent != null) alertFull(freshUrgent.key, 22) else go("timeline/past?topic=Urgent", 22))
                if (size == Size.XL) { // the recent-alert rows (filled in fillXl, same order) each open their own alert
                    val recentRows = listOf(R.id.w_rrow0, R.id.w_rrow1, R.id.w_rrow2, R.id.w_rrow3)
                    alertsToday.sortedByDescending { it.realMs }.take(3).forEachIndexed { i, a -> views.setOnClickPendingIntent(recentRows[i], alertFull(a.key, 41 + i)) }
                }
                views.setOnClickPendingIntent(R.id.w_att_card, go("home", 23)) // the attention card: Home, where Needs you now and the warning strip live
                views.setOnClickPendingIntent(R.id.w_next_card, go("timeline/next?topic=World", 24))
            }
            return views
        }

        /** What the large widget would show with all room: the switches, and what there is to show. */
        private fun wantFor(w: WidgetSettings, g: Glance, alertsToday: List<local.solwatch.app.watch.Alert>, now: Long, coming: Int): WidgetFit.Want {
            val latest = alertsToday.filter { it.priority == Priority.URGENT }.maxByOrNull { it.realMs }
            val b = g.breakIn
            return WidgetFit.Want(
                urgentFresh = latest != null && now - latest.realMs < URGENT_FRESH_MS,
                urgent = w.showUrgent,
                attentionLines = if (w.showAttention) g.attention.size.coerceAtMost(2) else 0,
                next = w.showNextEvent && Graph.calendar.value.any { it.major && it.atMs > now },
                money = w.showMoney, research = w.showResearch, slot2 = w.showResearch && g.slot2,
                breakIn = w.showBreakIn && b != null && !b.complete,
                arrivalLines = if (!w.showArrivals) 0 else if (g.trips.size > 1) 2 else 1,
                comingRows = coming,
            )
        }

        /** A row's time: a short countdown ("1h 39m") or the clock time it lands, as the Widget settings say. */
        private fun clockMode() = Graph.widget.comingTimes == WidgetSettings.CLOCK

        /** The countdown ("3h"), or the clock time it lands, as the Widget settings say. */
        private fun leftOrAt(atMs: Long, now: Long): String = if (clockMode()) TimeText.clockOf(atMs, now) else GlanceText.left(atMs - now)

        /** When research ends: the time left, or "done 4:21 PM" in clock mode. */
        private fun doneText(atMs: Long, now: Long): String = if (clockMode()) "done " + TimeText.clockOf(atMs, now) else GlanceText.left(atMs - now)

        private fun comingTime(atMs: Long, now: Long): String =
            if (Graph.widget.comingTimes == WidgetSettings.CLOCK) TimeText.clockOf(atMs, now) else TimeText.compact(atMs - now)

        /**
         * The one-row strip: no company name (the logo says whose it is). The bold line follows the widget settings (see [OneRow]): with one item
         * switched on it shows only that item, with several it shows the most important one that has something to say. The small line keeps
         * the watching status and the all-clear count.
         */
        private fun fillOneRow(context: Context, views: RemoteViews, p: Palette, now: Long, glance: local.solwatch.app.watch.Glance, alertsToday: List<local.solwatch.app.watch.Alert>, offline: local.solwatch.app.watch.ConnectionProblem?, countText: String, statusText: String, healthy: Boolean, heightDp: Int) {
            val w = Graph.widget
            val latestUrgent = alertsToday.filter { it.priority == Priority.URGENT }.maxByOrNull { it.realMs }
            val freshUrgent = latestUrgent?.takeIf { now - it.realMs < URGENT_FRESH_MS }
            val lastUrgentWhen = latestUrgent?.let { TimeText.stamp(it.realMs, date = !local.solwatch.app.watch.UrgentWhen.recent(it.realMs, now)) }
            val coming = Timeline.next(now, Graph.calendar.value, Graph.forecasts.value, 1).firstOrNull()
                ?.let { comingTime(it.atMs, now) + "  " + (if (it.detail.isBlank()) it.title else it.title + " " + it.detail) }
            val nextEvent = Graph.calendar.value.filter { it.major && it.atMs > now }.minByOrNull { it.atMs }?.let { comingTime(it.atMs, now) + "  " + it.title }
            val money = glance.moneyMillions?.let { GlanceText.money(it) + (glance.incomePerDayMillions?.let { r -> "  " + GlanceText.income(r) } ?: "") }
            val research = glance.research?.let { r ->
                r.name + (r.doneMs?.let { d -> if (clockMode()) ", " + doneText(d, now) else ", " + GlanceText.left(d - now) + " left" } ?: "")
            }
            val b = glance.breakIn
            val breakIn = if (b != null && !b.complete) "Break-ins: ${b.held} of ${b.total} files" else null
            val trip = glance.trips.firstOrNull()?.let { "Next arrival: " + it.name + " to " + it.to + ", " + leftOrAt(it.atMs, now) }
            val line = local.solwatch.app.watch.OneRow.pick(
                local.solwatch.app.watch.OneRow.Input(
                    offline != null, w.showUrgent, w.showAttention, w.showNextEvent, w.showMoney, w.showResearch, w.showBreakIn, w.showArrivals,
                    freshUrgent?.title, latestUrgent?.title, lastUrgentWhen, glance.attention, coming, nextEvent, money, research, breakIn, trip,
                ),
            )
            views.setTextViewText(R.id.w_title, line.text)
            views.setTextColor(
                R.id.w_title,
                when (line.tone) {
                    local.solwatch.app.watch.OneRowTone.WARN -> p.warn
                    local.solwatch.app.watch.OneRowTone.AMBER -> p.amber
                    local.solwatch.app.watch.OneRowTone.INK -> p.ink
                    local.solwatch.app.watch.OneRowTone.STRONG -> p.strong
                    local.solwatch.app.watch.OneRowTone.GOOD -> p.good
                },
            )
            // A note (e.g. "Last urgent 12:39 AM") takes the place of "Watching. Checked ..." while all is well; a problem always shows the status.
            val small = if (line.note != null && healthy) line.note else (line.note?.let { it + " · " + statusText.removePrefix("Watching. ") } ?: statusText)
            views.setTextViewText(R.id.w_status, small + " · " + countText)
            // Tall enough for it: the bold line may use two lines (smaller type, less padding) so a long text is not cut off.
            val d = context.resources.displayMetrics.density
            if (heightDp >= TWO_LINE_MIN_DP) {
                views.setInt(R.id.w_title, "setMaxLines", 2)
                views.setTextViewTextSize(R.id.w_title, android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                views.setViewPadding(R.id.w_root, (10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            }
            views.setViewVisibility(R.id.w_count, View.GONE)
        }

        private fun fillMedium(views: RemoteViews, p: Palette, now: Long, count: Int, withForecasts: Boolean = true) {
            val items = Timeline.next(now, Graph.calendar.value, if (withForecasts) Graph.forecasts.value else emptyList(), count)
            views.setTextColor(R.id.w_empty, p.soft)
            views.setViewVisibility(R.id.w_empty, if (items.isEmpty()) View.VISIBLE else View.GONE)
            rows.forEachIndexed { i, (row, time, text) ->
                val item = items.getOrNull(i)
                if (item == null) {
                    views.setViewVisibility(row, View.GONE)
                } else {
                    views.setViewVisibility(row, View.VISIBLE)
                    views.setTextViewText(time, comingTime(item.atMs, now))
                    views.setTextColor(time, p.strong)
                    views.setTextViewText(text, if (item.detail.isBlank()) item.title else item.title + "  " + item.detail)
                    views.setTextColor(text, p.ink)
                }
            }
        }

        /** The extra sections a full-screen widget has room for: recent alerts, industry forecasts and a third craft line. */
        private fun fillXl(views: RemoteViews, p: Palette, now: Long, alertsToday: List<local.solwatch.app.watch.Alert>, showRecent: Boolean = true, showIndustry: Boolean = true) {
            listOf(R.id.w_sec0, R.id.w_sec1, R.id.w_sec2, R.id.w_sec3).forEach { views.setTextColor(it, p.soft) }
            val recent = alertsToday.sortedByDescending { it.realMs }.take(3)
            val recentRows = listOf(
                Triple(R.id.w_rrow0, R.id.w_rtime0, R.id.w_rtext0), Triple(R.id.w_rrow1, R.id.w_rtime1, R.id.w_rtext1),
                Triple(R.id.w_rrow2, R.id.w_rtime2, R.id.w_rtext2), Triple(R.id.w_rrow3, R.id.w_rtime3, R.id.w_rtext3),
            )
            recentRows.forEachIndexed { i, (row, time, text) ->
                val a = recent.getOrNull(i)
                views.setViewVisibility(row, if (a == null) View.GONE else View.VISIBLE)
                if (a != null) {
                    views.setTextViewText(time, if (clockMode()) TimeText.clockOf(a.realMs, now) else TimeText.compact(now - a.realMs) + " ago")
                    views.setTextColor(time, p.strong)
                    views.setTextViewText(text, a.title)
                    views.setTextColor(text, p.ink)
                }
            }
            val forecasts = Graph.forecasts.value.filter { it.atMs > now }.sortedBy { it.atMs }.take(3)
            val indRows = listOf(
                Triple(R.id.w_irow0, R.id.w_itime0, R.id.w_itext0), Triple(R.id.w_irow1, R.id.w_itime1, R.id.w_itext1),
                Triple(R.id.w_irow2, R.id.w_itime2, R.id.w_itext2),
            )
            indRows.forEachIndexed { i, (row, time, text) ->
                val f = forecasts.getOrNull(i)
                views.setViewVisibility(row, if (f == null) View.GONE else View.VISIBLE)
                if (f != null) {
                    views.setTextViewText(time, comingTime(f.atMs, now))
                    views.setTextColor(time, p.strong)
                    views.setTextViewText(text, f.title)
                    views.setTextColor(text, p.ink)
                }
            }
            if (!showRecent) (listOf(R.id.w_sec0) + listOf(R.id.w_rrow0, R.id.w_rrow1, R.id.w_rrow2, R.id.w_rrow3)).forEach { views.setViewVisibility(it, View.GONE) }
            if (!showIndustry) listOf(R.id.w_sec2, R.id.w_irow0, R.id.w_irow1, R.id.w_irow2).forEach { views.setViewVisibility(it, View.GONE) }
            val third = Graph.glance.value.trips.getOrNull(2)
            views.setViewVisibility(R.id.w_arrrow2, if (third == null) View.GONE else View.VISIBLE)
            if (third != null) {
                views.setTextViewText(R.id.w_arrt2, leftOrAt(third.atMs, now))
                views.setTextColor(R.id.w_arrt2, p.strong)
                views.setTextViewText(R.id.w_arr2, "Then: " + third.name + " to " + third.to)
                views.setTextColor(R.id.w_arr2, p.ink)
            }
        }

        private fun fillLarge(views: RemoteViews, p: Palette, now: Long, alertsToday: List<local.solwatch.app.watch.Alert>, s: WidgetFit.Want) {
            val glance = Graph.glance.value
            val w = Graph.widget
            listOf(R.id.w_alert_card, R.id.w_next_card, R.id.w_money_card, R.id.w_res_card, R.id.w_att_card).forEach { views.setInt(it, "setBackgroundResource", p.card) }

            // urgent or all quiet: an urgent alert is the card only while it is fresh; later it is just "last urgent"
            val latest = alertsToday.filter { it.priority == Priority.URGENT }.maxByOrNull { it.realMs }
            val urgent = latest?.takeIf { now - it.realMs < URGENT_FRESH_MS }
            views.setViewVisibility(R.id.w_alert_card, if (s.urgent) View.VISIBLE else View.GONE)
            val cantTell = urgent == null && glance.offline != null // offline: "All quiet" would be a guess
            views.setInt(R.id.w_alert_bar, "setBackgroundColor", if (urgent != null || cantTell) p.warn else p.strong)
            views.setTextViewText(R.id.w_alert_title, urgent?.title ?: if (cantTell) "Can't tell right now" else "All quiet")
            views.setTextColor(R.id.w_alert_title, if (urgent != null || cantTell) p.warn else p.strong)
            // the time of the urgent alert is always shown, on its own line, so a long text can shorten but the time never does
            views.setViewVisibility(R.id.w_alert_time, if (urgent != null && !s.urgentCompact) View.VISIBLE else View.GONE)
            if (urgent != null) {
                views.setTextViewText(R.id.w_alert_time, local.solwatch.app.watch.UrgentWhen.text(now, urgent.realMs) { at, withDate -> TimeText.stamp(at, date = withDate) })
                views.setTextColor(R.id.w_alert_time, p.soft)
            }
            views.setTextViewText(
                R.id.w_alert_text,
                urgent?.text?.lineSequence()?.firstOrNull()
                    ?: latest?.let { "Last urgent: ${it.title}" }
                    ?: "No urgent alerts in the last 24 hours",
            )
            views.setTextColor(R.id.w_alert_text, p.ink)
            // the "last urgent" time sits at the right edge of the line, in the same bold accent as every other time
            val lastWhen = if (urgent == null) latest?.let { if (clockMode()) TimeText.clockOf(it.realMs, now) else "${TimeText.span(now - it.realMs)} ago" } else null
            views.setViewVisibility(R.id.w_alert_when, if (lastWhen != null) View.VISIBLE else View.GONE)
            if (lastWhen != null) {
                views.setTextViewText(R.id.w_alert_when, lastWhen)
                views.setTextColor(R.id.w_alert_when, p.strong)
            }
            views.setViewVisibility(R.id.w_alert_row, if (s.urgentCompact) View.GONE else View.VISIBLE)

            // what needs attention right now (the Watch tab's card)
            val att = glance.attention
            views.setViewVisibility(R.id.w_att_card, if (s.attentionLines > 0) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.w_att_head, "Needs attention \u00b7 ${att.size}")
            views.setTextColor(R.id.w_att_head, p.amber)
            views.setTextViewText(R.id.w_att0, att.getOrNull(0) ?: "")
            views.setTextColor(R.id.w_att0, p.ink)
            views.setViewVisibility(R.id.w_att1, if (s.attentionLines > 1) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.w_att1, att.getOrNull(1) ?: "")
            views.setTextColor(R.id.w_att1, p.ink)

            // the next world event: the earliest major calendar date
            val next = Graph.calendar.value.filter { it.major && it.atMs > now }.minByOrNull { it.atMs }
            views.setViewVisibility(R.id.w_next_card, if (next == null || !s.next) View.GONE else View.VISIBLE)
            views.setTextColor(R.id.w_next_label, p.soft)
            if (next != null && s.next) {
                views.setTextViewText(R.id.w_next_title, next.title)
                views.setTextColor(R.id.w_next_title, p.ink)
                views.setTextViewText(R.id.w_next_date, if (clockMode()) TimeText.stamp(next.atMs) + " \u00b7 in " + TimeText.compact(next.atMs - now) else TimeText.stamp(next.atMs))
                views.setTextColor(R.id.w_next_date, p.soft)
                views.setTextViewText(R.id.w_next_left, if (clockMode()) TimeText.clockOf(next.atMs, now) else TimeText.span(next.atMs - now).replace(" d ", "d ").replace(" h", "h"))
                views.setTextColor(R.id.w_next_left, p.strong)
            }

            // money
            views.setViewVisibility(R.id.w_money_card, if (s.money) View.VISIBLE else View.GONE)
            // with one research row the money box is short, so $ and RP sit side by side; with two rows they are stacked
            val side = !s.slot2
            views.setViewVisibility(R.id.w_money_stack, if (side) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.w_money_side, if (side) View.VISIBLE else View.GONE)
            val noData = glance.offline?.let { it.lastGoodMs == null } == true // offline since the start: nothing was read, so say Unknown, not empty
            val rate = glance.incomePerDayMillions
            val moneyText = glance.moneyMillions?.let { GlanceText.money(it) } ?: if (noData) "Unknown" else "-"
            val rpText = glance.rp?.let { GlanceText.rp(it) } ?: ""
            // d24: a solar flare cuts the RP income: the flask and the rate turn orange and say until when
            val flareOn = glance.flareEndMs?.takeIf { it > now }
            val rpRateText = (glance.rpPerDay?.let { GlanceText.rpRate(it) } ?: "") + (flareOn?.let { " \u2600\uFE0E until " + TimeText.smart(it, now) } ?: "")
            val flareOrange = 0xFFFF9800.toInt()
            for (suffix in listOf(0, 1)) {
                val (mv, mr, rv, rr, ri) = if (suffix == 0) listOf(R.id.w_money_value, R.id.w_money_rate, R.id.w_rp_value, R.id.w_rp_rate, R.id.w_rp_icon)
                else listOf(R.id.w_money_value_s, R.id.w_money_rate_s, R.id.w_rp_value_s, R.id.w_rp_rate_s, R.id.w_rp_icon_s)
                views.setTextViewText(mv, moneyText)
                views.setTextColor(mv, p.good)
                views.setTextViewText(mr, rate?.let { GlanceText.income(it) } ?: "")
                views.setTextColor(mr, if ((rate ?: 0.0) >= 0) p.good else p.warn)
                views.setTextViewText(rv, rpText)
                views.setTextColor(rv, p.rp)
                views.setTextViewText(rr, rpRateText)
                views.setTextColor(rr, if (flareOn != null) flareOrange else p.rp)
                views.setViewVisibility(ri, if (glance.rp == null) View.GONE else View.VISIBLE)
                // 0.5.1d5: half-filled in a flare, bubbles while a job runs, a cork while idle (d6: the Dev page can force one)
                val flask = local.solwatch.app.ui.FlaskForce.state
                    ?: local.solwatch.app.watch.Flask.pick(flareOn != null, glance.research != null || (glance.slot2 && glance.research2 != null))
                views.setInt(ri, "setColorFilter", if (local.solwatch.app.ui.FlaskForce.isFlare(flask)) flareOrange else p.rp)
                views.setImageViewResource(ri, local.solwatch.app.ui.FlaskIcons.res(flask))
                if (suffix == 1) {
                    // side by side the box is narrow: very large figures get a smaller font instead of being cut
                    val size = when { moneyText.length + rpText.length >= 17 -> 12f; moneyText.length + rpText.length >= 14 -> 14f; else -> 16f }
                    views.setTextViewTextSize(mv, android.util.TypedValue.COMPLEX_UNIT_SP, size)
                    views.setTextViewTextSize(rv, android.util.TypedValue.COMPLEX_UNIT_SP, size)
                }
            }

            // research: the first slot, and the second one only when the slot exists
            views.setViewVisibility(R.id.w_res_card, if (s.research) View.VISIBLE else View.GONE)
            val r = glance.research
            views.setTextColor(R.id.w_res_label, p.soft)
            views.setTextViewText(R.id.w_res_label, if (r == null) "Research" else "Research" + (r.progress?.let { " \u00b7 ${(it * 100).toInt()}%" } ?: ""))
            val when1 = r?.doneMs?.let { doneText(it, now) }
            views.setViewVisibility(R.id.w_res_when, if (when1 != null) View.VISIBLE else View.GONE)
            if (when1 != null) {
                views.setTextViewText(R.id.w_res_when, when1)
                views.setTextColor(R.id.w_res_when, p.strong)
            }
            views.setTextViewText(R.id.w_res_name, r?.name ?: if (noData) "Unknown" else "Idle: pick a project")
            views.setTextColor(R.id.w_res_name, if (r == null && !noData) p.amber else p.ink)
            views.setImageViewBitmap(R.id.w_res_bar, bar(r?.progress ?: 0.0, p.strong, p.track))
            views.setViewVisibility(R.id.w_res_bar, if (r?.progress != null) View.VISIBLE else View.INVISIBLE)
            val r2 = glance.research2
            val showSlot2 = s.slot2
            views.setViewVisibility(R.id.w_res2_head, if (showSlot2) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.w_res2_name, if (showSlot2) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.w_res2_bar, if (showSlot2 && r2?.progress != null) View.VISIBLE else View.GONE)
            if (showSlot2) {
                views.setTextViewText(R.id.w_res2_label, "2nd slot" + (r2?.progress?.let { " \u00b7 ${(it * 100).toInt()}%" } ?: ""))
                views.setTextColor(R.id.w_res2_label, p.soft)
                val when2 = r2?.doneMs?.let { doneText(it, now) }
                views.setViewVisibility(R.id.w_res2_when, if (when2 != null) View.VISIBLE else View.GONE)
                if (when2 != null) {
                    views.setTextViewText(R.id.w_res2_when, when2)
                    views.setTextColor(R.id.w_res2_when, p.strong)
                }
                views.setTextViewText(R.id.w_res2_name, r2?.name ?: if (noData) "Unknown" else "Idle: pick a project")
                views.setTextColor(R.id.w_res2_name, if (r2 == null) p.amber else p.ink)
                if (r2?.progress != null) views.setImageViewBitmap(R.id.w_res2_bar, bar(r2.progress, p.strong, p.track))
            }

            // break-in files, only while some are still missing
            val b = glance.breakIn
            val showBreak = s.breakIn && b != null
            views.setViewVisibility(R.id.w_break, if (showBreak) View.VISIBLE else View.GONE)
            if (showBreak && b != null) {
                val tries = when {
                    b.triesLeft > 0 -> "a try is ready"
                    b.nextTryMs != null -> if (clockMode()) "next try ${TimeText.clockOf(b.nextTryMs, now)}" else "next try in ${GlanceText.left(b.nextTryMs - now)}"
                    else -> "no tries left"
                }
                views.setTextViewText(R.id.w_break, "Break-ins: ${b.held} of ${b.total} files \u00b7 $tries")
                views.setTextColor(R.id.w_break, p.soft)
            }

            // craft arrivals
            val trips = glance.trips
            fun lineText(i: Int): String? = trips.getOrNull(i)?.let { t ->
                val more = glance.tripsUnderWay - trips.size
                (if (i == 0) "Next arrival: " else "Then: ") + t.name + " to " + t.to + (if (i == 0 && more > 0) " (+$more more)" else "")
            }
            views.setViewVisibility(R.id.w_arrrow0, if (s.arrivalLines > 0) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.w_arr0, lineText(0) ?: "No craft under way")
            views.setTextColor(R.id.w_arr0, p.ink)
            views.setViewVisibility(R.id.w_arrt0, if (trips.isEmpty()) View.GONE else View.VISIBLE)
            trips.getOrNull(0)?.let {
                views.setTextViewText(R.id.w_arrt0, leftOrAt(it.atMs, now))
                views.setTextColor(R.id.w_arrt0, p.strong)
            }
            val second = trips.getOrNull(1)
            views.setViewVisibility(R.id.w_arrrow1, if (second == null || s.arrivalLines < 2) View.GONE else View.VISIBLE)
            if (second != null) {
                views.setTextViewText(R.id.w_arr1, lineText(1))
                views.setTextColor(R.id.w_arr1, p.ink)
                views.setTextViewText(R.id.w_arrt1, leftOrAt(second.atMs, now))
                views.setTextColor(R.id.w_arrt1, p.strong)
            }
        }

        /** A thin progress bar as a picture, so the fill takes the accent colour. */
        private fun bar(progress: Double, fill: Int, track: Int): Bitmap {
            val w = 240
            val h = 10
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = track
            c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
            paint.color = fill
            val right = (w * progress.coerceIn(0.0, 1.0)).toFloat().coerceAtLeast(if (progress > 0) h.toFloat() else 0f)
            if (right > 0f) c.drawRoundRect(RectF(0f, 0f, right, h.toFloat()), h / 2f, h / 2f, paint)
            return bmp
        }

        private fun darker(argb: Int): Int {
            val r = ((argb shr 16) and 0xff) * 55 / 100
            val g = ((argb shr 8) and 0xff) * 55 / 100
            val b = (argb and 0xff) * 55 / 100
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
