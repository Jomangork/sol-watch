package local.solwatch.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Accents
import local.solwatch.app.watch.ClockMode
import local.solwatch.app.watch.ThemeMode
import local.solwatch.app.watch.WidgetSettings

/** Theme (Dark, Light, System), accent colour (the game's six names) and clock style. Changes apply at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookCard() {
    val context = LocalContext.current
    val look by Graph.lookState
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Section("Theme") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.values().forEach { m ->
                FilterChip(selected = look.mode == m, onClick = { Graph.setLook(context, look.copy(mode = m)) }, label = { Text(m.label) })
            }
        }
        Text("System follows the phone's own dark or light setting.", style = MaterialTheme.typography.bodySmall)
    }
    Section("Accent colour") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Accents.all.forEach { a ->
                FilterChip(
                    selected = look.accent == a.id,
                    onClick = { Graph.setLook(context, look.copy(accent = a.id)) },
                    leadingIcon = { Row(Modifier.size(14.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or a.rgb))) {} },
                    label = { Text(a.label) },
                )
            }
        }
        Text("The colour names are the game's own interface themes.", style = MaterialTheme.typography.bodySmall)
    }
    Section("Clock and times") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ClockMode.values().forEach { c ->
                FilterChip(selected = look.clock == c, onClick = { Graph.setLook(context, look.copy(clock = c)) }, label = { Text(c.label) })
            }
        }
        Text("Used for every time the app shows: alerts, the calendar, quiet hours and Home.", style = MaterialTheme.typography.bodySmall)
        Text("Show times as", style = MaterialTheme.typography.bodyMedium)
        val w by Graph.widgetState
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = w.comingTimes == WidgetSettings.COUNTDOWN, onClick = { Graph.setWidget(context, w.copy(comingTimes = WidgetSettings.COUNTDOWN)) }, label = { Text("Countdown (1h 39m)") })
            FilterChip(selected = w.comingTimes == WidgetSettings.CLOCK, onClick = { Graph.setWidget(context, w.copy(comingTimes = WidgetSettings.CLOCK)) }, label = { Text("Clock (${TimeText.clockOf(System.currentTimeMillis() + 5_400_000L)})") })
        }
        Text("Applies to the phone widget and the Coming up list in Alerts. On the widget the clock choice is used in every list: \"5:42 PM\" for anything within 23 hours of now, \"Sat 5:42 PM\" within a week, \"8 Dec\" further away. Across midnight, a time within 23 hours gets a marker like on a flight arrival: \"1:15 AM +1\" is tomorrow, \"11:10 PM -1\" is yesterday. In Alerts it decides which comes first, the countdown or the clock time.", style = MaterialTheme.typography.bodySmall)
    }
    }
}
