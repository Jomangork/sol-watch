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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import local.solwatch.app.watch.LookSettings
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
        CustomAccent(look) { Graph.setLook(context, it) }
        AccentPreview(Color(0xFF000000.toInt() or look.accentRgb))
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

/** 0.5.1d4: type a colour code (such as FF8800) and use it as the accent. Colours too dark or too bright to read are nudged into range. */
@Composable
private fun CustomAccent(look: LookSettings, onPick: (LookSettings) -> Unit) {
    var text by remember { mutableStateOf(Accents.hex(look.customRgb)) }
    var note by remember { mutableStateOf<String?>(null) }
    val parsed = Accents.parseHex(text)
    val used = parsed?.let { Accents.readable(it) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Custom colour", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or (used ?: look.customRgb)))) {}
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(7); note = null }, singleLine = true,
                label = { Text("Colour code") }, prefix = { Text("#") },
                isError = text.isNotBlank() && parsed == null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f),
            )
            Button(enabled = parsed != null, onClick = {
                val p = parsed ?: return@Button
                val u = Accents.readable(p)
                note = if (u != (p and 0xFFFFFF)) "Too ${if (Accents.lightness(p) < 0.5) "dark" else "bright"} to read well, so it was changed to #${Accents.hex(u)}." else null
                onPick(look.copy(accent = Accents.CUSTOM, customRgb = p and 0xFFFFFF))
            }) { Text(if (look.accent == Accents.CUSTOM) "Update" else "Use it") }
        }
        Text(
            note ?: if (text.isNotBlank() && parsed == null) "Six letters or digits, 0 to 9 and A to F, like FF8800." else "Six characters, like FF8800 (orange). A short form like F80 works too.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** A small stand-in for the app's buttons and chips in the chosen colour, so a pick can be judged before leaving the page. */
@Composable
private fun AccentPreview(accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Preview", style = MaterialTheme.typography.bodySmall)
        Button(onClick = {}) { Text("Button") }
        OutlinedButton(onClick = {}) { Text("Outline") }
        FilterChip(selected = true, onClick = {}, label = { Text("Chip") })
        Row(Modifier.size(14.dp).clip(CircleShape).background(accent)) {}
    }
}
