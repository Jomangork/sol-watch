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
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.ThemeMode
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
        ids.forEach { manager.updateAppWidget(it, build(context, sizeOf(manager, it))) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        manager.updateAppWidget(id, build(context, sizeOf(manager, id)))
    }

    private enum class Size { ONE_ROW, MEDIUM, LARGE_LITE, LARGE, XL }

    companion object {
        private const val MIN_GAP_MS = 30_000L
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
                ids.forEach { manager.updateAppWidget(it, build(context, sizeOf(manager, it))) }
            }
        }

        /** The height the widget really has on the screen (the launcher's portrait height; the "min" figure is its landscape height). */
        private fun sizeOf(manager: AppWidgetManager, id: Int): Size {
            val o = manager.getAppWidgetOptions(id)
            val heightDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            return when {
                heightDp in 1..119 -> Size.ONE_ROW
                heightDp >= 440 -> Size.XL
                heightDp >= 260 -> Size.LARGE
                heightDp >= 200 -> Size.LARGE_LITE
                else -> Size.MEDIUM
            }
        }

        private class Palette(val dark: Boolean, val accent: Int) {
            val ink = if (dark) 0xFFE6E9F0.toInt() else 0xFF14171F.toInt()
            val soft = if (dark) 0xFFA9B1C3.toInt() else 0xFF4A5164.toInt()
            val strong = if (dark) accent else darker(accent)
            val good = if (dark) 0xFF69DB9B.toInt() else 0xFF1F7A45.toInt()
            val warn = if (dark) 0xFFFF8A80.toInt() else 0xFFB3261E.toInt()
            val track = if (dark) 0xFF2B344D.toInt() else 0xFFC9CEDB.toInt()
            val bg = if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light
            val card = if (dark) R.drawable.widget_card_dark else R.drawable.widget_card_light
        }

        private fun palette(context: Context): Palette {
            val look = Graph.look
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = when (look.mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> night }
            return Palette(dark, 0xFF000000.toInt() or Accents.byId(look.accent).rgb)
        }

        private fun build(context: Context, size: Size): RemoteViews {
            Graph.store(context) // loads the saved settings if the app was not running
            TimeText.phone24 = android.text.format.DateFormat.is24HourFormat(context)
            Graph.book(context) // loads the saved calendar entries into memory if the app had been stopped
            val p = palette(context)
            val now = System.currentTimeMillis()
            val settings = Graph.widget
            val dayAgo = now - 24 * 3_600_000L
            val alertsToday = runCatching {
                Graph.store(context).recentAlerts(400).map { it.alert }.filter { it.realMs >= dayAgo && !it.topic.equals("Chat", ignoreCase = true) }
            }.getOrDefault(emptyList())

            val layout = when (size) { Size.ONE_ROW -> R.layout.widget_compact; Size.MEDIUM -> R.layout.widget_sol; Size.LARGE, Size.LARGE_LITE -> R.layout.widget_large; Size.XL -> R.layout.widget_xl }
            val views = RemoteViews(context.packageName, layout)
            views.setInt(R.id.w_root, "setBackgroundResource", p.bg)

            // header (all sizes)
            val glance = Graph.glance.value
            views.setTextColor(R.id.w_title, p.ink)
            views.setTextViewText(R.id.w_title, glance.company.ifBlank { "Sol Watch" })
            views.setTextColor(R.id.w_status, p.soft)
            val last = Graph.status.value?.lastStepWallMs
            views.setTextViewText(
                R.id.w_status,
                when {
                    !Graph.running.value -> "Not watching. Open the app to start."
                    last != null && last > 0 -> "Watching. Checked ${TimeText.stamp(last, date = false)}"
                    else -> "Watching"
                },
            )
            views.setTextColor(R.id.w_count, p.soft)
            views.setTextViewText(R.id.w_count, "${alertsToday.size} today")
            val bitmap = if (settings.showLogo) Logos.bitmap(context, Logos.COMPANY) else null
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.w_logo, bitmap)
                views.setViewVisibility(R.id.w_logo, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.w_logo, View.GONE)
            }

            when (size) {
                Size.ONE_ROW -> Unit
                Size.MEDIUM -> fillMedium(views, p, now, settings.items)
                Size.LARGE -> fillLarge(views, p, now, alertsToday, lite = false)
                Size.LARGE_LITE -> fillLarge(views, p, now, alertsToday, lite = true)
                Size.XL -> {
                    fillLarge(views, p, now, alertsToday, lite = false)
                    fillMedium(views, p, now, 4, withForecasts = false) // the forecasts get their own section below
                    fillXl(views, p, now, alertsToday)
                }
            }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.w_root, open)
            return views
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
                    views.setTextViewText(time, "in " + TimeText.span(item.atMs - now))
                    views.setTextColor(time, p.strong)
                    views.setTextViewText(text, if (item.detail.isBlank()) item.title else item.title + "  " + item.detail)
                    views.setTextColor(text, p.ink)
                }
            }
        }

        /** The extra sections a full-screen widget has room for: recent alerts, industry forecasts and a third craft line. */
        private fun fillXl(views: RemoteViews, p: Palette, now: Long, alertsToday: List<local.solwatch.app.watch.Alert>) {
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
                    views.setTextViewText(time, TimeText.span(now - a.realMs) + " ago")
                    views.setTextColor(time, p.soft)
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
                    views.setTextViewText(time, "in " + TimeText.span(f.atMs - now))
                    views.setTextColor(time, p.strong)
                    views.setTextViewText(text, f.title)
                    views.setTextColor(text, p.ink)
                }
            }
            val third = Graph.glance.value.trips.getOrNull(2)
            views.setViewVisibility(R.id.w_arr2, if (third == null) View.GONE else View.VISIBLE)
            if (third != null) {
                views.setTextViewText(R.id.w_arr2, "Then: " + third.name + " to " + third.to + " \u00b7 " + GlanceText.left(third.atMs - now))
                views.setTextColor(R.id.w_arr2, p.soft)
            }
        }

        private fun fillLarge(views: RemoteViews, p: Palette, now: Long, alertsToday: List<local.solwatch.app.watch.Alert>, lite: Boolean) {
            val glance = Graph.glance.value
            listOf(R.id.w_alert_card, R.id.w_next_card, R.id.w_money_card, R.id.w_res_card).forEach { views.setInt(it, "setBackgroundResource", p.card) }

            // urgent or all quiet
            val urgent = alertsToday.filter { it.priority == Priority.URGENT }.maxByOrNull { it.realMs }
            views.setInt(R.id.w_alert_bar, "setBackgroundColor", if (urgent != null) p.warn else p.strong)
            views.setTextViewText(R.id.w_alert_title, urgent?.title ?: "All quiet")
            views.setTextColor(R.id.w_alert_title, if (urgent != null) p.warn else p.strong)
            // the time of the urgent alert is always shown, on its own line, so a long text can shorten but the time never does
            views.setViewVisibility(R.id.w_alert_time, if (urgent != null) View.VISIBLE else View.GONE)
            if (urgent != null) {
                views.setTextViewText(R.id.w_alert_time, local.solwatch.app.watch.UrgentWhen.text(now, urgent.realMs) { at, withDate -> TimeText.stamp(at, date = withDate) })
                views.setTextColor(R.id.w_alert_time, p.soft)
            }
            views.setTextViewText(R.id.w_alert_text, urgent?.text?.lineSequence()?.firstOrNull() ?: "No urgent alerts in the last 24 hours")
            views.setTextColor(R.id.w_alert_text, p.ink)

            // the next big date on the calendar
            val next = Graph.calendar.value.filter { it.major && it.atMs > now }.minByOrNull { it.atMs }
            views.setViewVisibility(R.id.w_next_card, if (next == null || lite) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.w_alert_text, if (lite) View.GONE else View.VISIBLE)
            if (next != null && !lite) {
                views.setTextViewText(R.id.w_next_title, next.title)
                views.setTextColor(R.id.w_next_title, p.ink)
                views.setTextViewText(R.id.w_next_date, TimeText.stamp(next.atMs))
                views.setTextColor(R.id.w_next_date, p.soft)
                views.setTextViewText(R.id.w_next_left, TimeText.span(next.atMs - now).replace(" d ", "d ").replace(" h", "h"))
                views.setTextColor(R.id.w_next_left, p.strong)
            }

            // money
            views.setTextColor(R.id.w_money_label, p.soft)
            views.setTextViewText(R.id.w_money_value, glance.moneyMillions?.let { GlanceText.money(it) } ?: "-")
            views.setTextColor(R.id.w_money_value, p.ink)
            val rate = glance.incomePerDayMillions
            views.setTextViewText(R.id.w_money_rate, rate?.let { GlanceText.income(it) } ?: "")
            views.setTextColor(R.id.w_money_rate, if ((rate ?: 0.0) >= 0) p.good else p.warn)

            // research
            val r = glance.research
            views.setTextColor(R.id.w_res_label, p.soft)
            views.setTextViewText(
                R.id.w_res_label,
                if (r == null) "Research" else "Research" + (r.progress?.let { " · ${(it * 100).toInt()}%" } ?: "") + (r.doneMs?.let { " · ${GlanceText.left(it - now)}" } ?: ""),
            )
            views.setTextViewText(R.id.w_res_name, r?.name ?: "Nothing being researched")
            views.setTextColor(R.id.w_res_name, p.ink)
            views.setImageViewBitmap(R.id.w_res_bar, bar(r?.progress ?: 0.0, p.strong, p.track))
            views.setViewVisibility(R.id.w_res_bar, if (r?.progress != null) View.VISIBLE else View.INVISIBLE)

            // craft arrivals
            val trips = glance.trips
            fun line(i: Int): String? = trips.getOrNull(i)?.let { t ->
                (if (i == 0) "Next arrival: " else "Then: ") + t.name + " to " + t.to + " · " + GlanceText.left(t.atMs - now) +
                    (if (i == 0) " (${glance.tripsUnderWay} under way)" else "")
            }
            views.setTextViewText(R.id.w_arr0, line(0) ?: "No craft under way")
            views.setTextColor(R.id.w_arr0, p.soft)
            val second = line(1)
            views.setViewVisibility(R.id.w_arr1, if (second == null || lite) View.GONE else View.VISIBLE)
            if (second != null) {
                views.setTextViewText(R.id.w_arr1, second)
                views.setTextColor(R.id.w_arr1, p.soft)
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
