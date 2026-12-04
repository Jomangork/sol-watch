package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import android.view.View
import android.widget.FrameLayout
import local.solwatch.app.service.SolWidget
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.WidgetSettings
import local.solwatch.app.watch.MuteSpan
import androidx.compose.runtime.snapshots.Snapshot

/** What the home-screen widget lists, and how to put it on the home screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetCard() {
    val context = LocalContext.current
    val w by Graph.widgetState
    Section("Home-screen widget") {
        Text(
            "To add it: press and hold an empty spot on your home screen, choose Widgets, then Sol Watch. " +
                "It shows your company logo, whether the watcher is running, and the next things coming up in the next 24 hours " +
                "(construction ready, research done, storage full, stock running out). It uses what the app already knows, so it costs no extra reads of the game.",
        )
        Text("Most rows in the \"Coming up\" list (the widget shows as many as fit, up to this)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (WidgetSettings.MIN_ITEMS..WidgetSettings.MAX_ITEMS).forEach { n ->
                FilterChip(selected = w.items == n, onClick = { Graph.setWidget(context, w.copy(items = n)) }, label = { Text("$n") })
            }
        }
        Text("Countdown or clock time, and 12 or 24 hour, are chosen under Settings > Look (currently: ${if (w.comingTimes == WidgetSettings.CLOCK) "clock time first" else "countdown first"}).", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = w.showLogo, onCheckedChange = { Graph.setWidget(context, w.copy(showLogo = it)) })
            Text("  Show my company logo")
        }
        Text("What the large widget shows", style = MaterialTheme.typography.titleSmall)
        @Composable fun toggle(label: String, on: Boolean, set: (WidgetSettings, Boolean) -> WidgetSettings) {
            // one row per block: a switch and its name
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = on, onCheckedChange = { Graph.setWidget(context, set(w, it)) })
                Text("  $label")
            }
        }
        toggle("Urgent alert (or \"All quiet\")", w.showUrgent) { x, v -> x.copy(showUrgent = v) }
        toggle("Needs attention", w.showAttention) { x, v -> x.copy(showAttention = v) }
        toggle("Next world event (the soonest big date)", w.showNextEvent) { x, v -> x.copy(showNextEvent = v) }
        toggle("Money and income", w.showMoney) { x, v -> x.copy(showMoney = v) }
        toggle("Research, with the second slot once you have it", w.showResearch) { x, v -> x.copy(showResearch = v) }
        toggle("Break-in files (hides itself when you hold them all)", w.showBreakIn) { x, v -> x.copy(showBreakIn = v) }
        toggle("Craft arrivals", w.showArrivals) { x, v -> x.copy(showArrivals = v) }
        toggle("Refresh button (top right)", w.showRefresh) { x, v -> x.copy(showRefresh = v) }
        toggle("Mute button (top right)", w.showMute) { x, v -> x.copy(showMute = v) }
        Text("Mute lasts", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MuteSpan.MODES.forEach { m ->
                FilterChip(selected = w.muteMode == m, onClick = { Graph.setWidget(context, w.copy(muteMode = m)) }, label = { Text(MuteSpan.label(m)) })
            }
        }
        Text(
            "Refresh redraws the widget and asks the watcher to run its checks that are due (at most every 30 seconds). " +
                "Mute turns Loud and Gentle alerts into Silent for the time chosen above; tap the red bell again to end it early. Tapping a block on the widget opens the part of the app it belongs to.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("The widget follows the Look page: Dark or Light, and the accent colour.", style = MaterialTheme.typography.bodySmall)
        Text("Preview", style = MaterialTheme.typography.titleSmall)
        WidgetPreview(w)
    }
}

/** The real widget drawn inside the app at a chosen height, with a line saying whether its content fits. Taps on it do nothing. */
@Composable
private fun WidgetPreview(w: WidgetSettings) {
    val context = LocalContext.current
    var placed by remember { mutableStateOf(SolWidget.placedHeightDp(context)) } // read again on Refresh widget and when the list opens: you may have resized the real widget
    val placedNow: Int? = placed
    val options = remember(placedNow) {
        buildList<Pair<String, Int>> {
            if (placedNow != null) add("Like my home-screen widget (about $placedNow dp tall)" to placedNow)
            add("1 row (about 70 dp)" to 70)
            add("2 rows (about 145 dp)" to 145)
            add("3 rows (about 220 dp)" to 220)
            add("4 rows (about 296 dp)" to 296)
            add("5 rows (about 370 dp)" to 370)
            add("Full screen (about 460 dp)" to 460)
        }
    }
    var pick by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(0) }
    var usedDp by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) } // bumped by the Refresh button: the only thing, besides the size, that redraws the preview
    val height = options[pick.coerceIn(0, options.lastIndex)].second
    val density = LocalDensity.current.density
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box {
        OutlinedButton(onClick = { placed = SolWidget.placedHeightDp(context); open = true }) { Text(options[pick.coerceIn(0, options.lastIndex)].first) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, (label, _) -> DropdownMenuItem(text = { Text(label) }, onClick = { pick = i; open = false }) }
        }
      }
    }
    OutlinedButton(onClick = { placed = SolWidget.placedHeightDp(context); tick++ }) { Text("Refresh widget") }
    Box(Modifier.fillMaxWidth().height(height.dp).onSizeChanged { widthPx = it.width }) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { FrameLayout(it) },
            update = { frame ->
                val redraw = tick // read here so a tap on Refresh widget redraws; the live data is not watched (withoutReadObservation below)
                val v = Snapshot.withoutReadObservation { SolWidget.preview(context, height, (widthPx / density).toInt()) }.apply(context, frame)
                frame.removeAllViews() // the new picture is built first, so there is no blank frame
                frame.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                if (widthPx > 0) {
                    v.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    val used = (v.measuredHeight / density).toInt()
                    if (used != usedDp) usedDp = used
                }
            },
        )
        // swallows taps so the preview's buttons do not run the real Refresh or Mute
        Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {})
    }
    Text(
        if (usedDp <= 0) "" else if (usedDp <= height) "Fits: the content uses about $usedDp of $height dp." else "Too tall by about ${usedDp - height} dp: this size would cut off.",
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        "The real widget drops its lowest blocks when it is short (the Coming up rows first, then the second arrival, break-ins, arrivals, the second research slot, the next world event). " +
            "Long entries wrap onto two lines, so fewer rows may fit than you chose; the widget measures itself, so what the preview shows is what the widget does.",
        style = MaterialTheme.typography.bodySmall,
    )
}
