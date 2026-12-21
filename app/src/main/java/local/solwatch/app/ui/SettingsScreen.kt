package local.solwatch.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.media.RingtoneManager
import android.net.Uri
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Check
import local.solwatch.app.watch.HistoryPolicy
import local.solwatch.app.watch.IgnoreSettings
import local.solwatch.app.watch.NetworkSettings
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.ToneOption
import local.solwatch.app.watch.Tones
import local.solwatch.app.watch.PowerText
import local.solwatch.app.watch.Preset
import local.solwatch.app.watch.QuietHours
import local.solwatch.app.watch.Presets
import local.solwatch.app.watch.Runner
import local.solwatch.app.watch.SetChoice

/**
 * How often each check runs, with separate settings for Wi-Fi and for mobile data, and the chat switches.
 * The mobile settings apply only when "separate mobile settings" is on AND Android says the network is metered.
 */
@Composable
fun ChecksPage(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    remember { Graph.store(context) } // loads the saved settings
    val network by Graph.networkState
    val chat by Graph.chatState
    val metered by rememberMetered(context)

    SettingsPage(padding, "Checks", onBack) {
        item {
            Text(
                "Right now the phone is on ${if (metered) "mobile data (metered)" else "Wi-Fi (not metered)"}, " +
                    "so the ${network.activeName(metered)} apply.",
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Chat", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = chat.first, onCheckedChange = { Graph.setChat(context, it, chat.second) })
                        Text("  Global chat")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = chat.second, onCheckedChange = { Graph.setChat(context, chat.first, it) })
                        Text("  Alliance chat (needs the Alliance chat section on your key)")
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = network.separateMobile, onCheckedChange = { Graph.setNetwork(context, network.copy(separateMobile = it)) })
                        Text("  Separate settings on mobile data")
                    }
                    Text(
                        if (network.separateMobile) "On mobile data (a metered network) the mobile settings below are used, to save data."
                        else "Off: the Wi-Fi settings are used everywhere, including on mobile data.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item {
            SetEditor("Wi-Fi", network.wifi, active = !(network.separateMobile && metered)) { Graph.setNetwork(context, network.copy(wifi = it)) }
        }
        item {
            SetEditor("Mobile data", network.mobile, active = network.separateMobile && metered, enabled = network.separateMobile) {
                Graph.setNetwork(context, network.copy(mobile = it))
            }
        }
        item {
            Text(
                "Only the checks the app watches so far are listed. Each step is Off, 15 s, 30 s, 45 s, 1 min, 2 min, 5 min, 10 min, " +
                    "15 min, 30 min, 1 h, 6 h or 24 h. The data figures are estimates; a minute can cost more when the game is busy.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SetEditor(title: String, choice: SetChoice, active: Boolean, enabled: Boolean = true, onChange: (SetChoice) -> Unit) {
    val set = choice.set()
    val estimate = Presets.estimate(set, Runner.HANDLED)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title + if (active) "  (in use now)" else if (!enabled) "  (not used)" else "", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Preset.values().forEach { p ->
                    FilterChip(
                        selected = choice.preset == p, enabled = enabled, onClick = { onChange(choice.choosePreset(p)) },
                        label = { Text(p.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
                FilterChip(selected = choice.isCustom, enabled = enabled, onClick = { onChange(choice.chooseCustom()) }, label = { Text("Custom") })
            }
            Text(
                "About %.0f MB a day when quiet, up to %.0f when busy (%.1f reads a minute)".format(
                    estimate.quietMibPerDay, estimate.busyMibPerDay, estimate.readsPerMinute,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Check.values().filter { it in Runner.HANDLED }.forEach { check ->
                val sec = set.intervalSec(check)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(check.label, modifier = Modifier.weight(1f))
                    OutlinedButton(enabled = enabled, onClick = { onChange(choice.edit(check, Presets.step(sec, slower = false))) }) { Text("-") }
                    Text(Presets.label(sec), modifier = Modifier.padding(horizontal = 8.dp))
                    OutlinedButton(enabled = enabled, onClick = { onChange(choice.edit(check, Presets.step(sec, slower = true))) }) { Text("+") }
                }
                if (sec != null) Presets.warningFor(check, sec)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** What not to hear about: companies and places that never raise an incoming-fleet alert, and companies muted in chat. */
@Composable
internal fun IgnoreCard() {
    val context = LocalContext.current
    val ignore by Graph.ignoreState
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ignore list", style = MaterialTheme.typography.titleMedium)
            Text(
                "Type a company number (the one in alerts, like #93) or a name, or a place id or name. " +
                    "Battles that involve you or your allies are never ignored.",
                style = MaterialTheme.typography.bodySmall,
            )
            IgnoreList("Companies whose fleets never alert", ignore.companies, "Company # or name") { Graph.setIgnore(context, ignore.copy(companies = it)) }
            IgnoreList("Places that never alert", ignore.places, "Place id or name") { Graph.setIgnore(context, ignore.copy(places = it)) }
            IgnoreList("Companies muted in chat", ignore.chatCompanies, "Company # or name") { Graph.setIgnore(context, ignore.copy(chatCompanies = it)) }
        }
    }
}

@Composable
private fun IgnoreList(title: String, entries: List<String>, hint: String, onChange: (List<String>) -> Unit) {
    var text by remember { mutableStateOf("") }
    Text(title, style = MaterialTheme.typography.titleSmall)
    if (entries.isEmpty()) Text("None.", style = MaterialTheme.typography.bodySmall)
    entries.forEach { entry ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(entry, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onChange(entries - entry) }) { Text("Remove") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(hint) }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onChange(IgnoreSettings.added(entries, text)); text = "" }) { Text("Add") }
    }
}

/** Plays one shipped tone through the phone's ringtone player (not a notification, so Android's cooldown does not mute it). */
private fun playTone(context: android.content.Context, tone: ToneOption) {
    runCatching {
        RingtoneManager.getRingtone(context, Uri.parse("android.resource://${context.packageName}/raw/${tone.rawName}"))?.play()
    }
}

/** One family of tones as a drop-down: the picked tone with a Play button, and every tone in its list has its own Play button. */
@Composable
internal fun ToneDropdown(title: String, options: List<ToneOption>, selected: Int, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val current = options[if (selected in options.indices) selected else 0]
    Text(title, style = MaterialTheme.typography.titleSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            OutlinedButton(onClick = { open = true }) { Text(current.label + "  ▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, tone ->
                    DropdownMenuItem(
                        text = { Text(if (tone == current) tone.label + "  ✓" else tone.label) },
                        onClick = { onPick(i); open = false },
                        trailingIcon = { TextButton(onClick = { playTone(context, tone) }) { Text("Play") } },
                    )
                }
            }
        }
        OutlinedButton(onClick = { playTone(context, current) }) { Text("Play") }
    }
}

/** A tone family each for Loud, Gentle and chat, as drop-downs; the pick decides which Android channel the alerts use. */
@Composable
internal fun ToneCard() {
    val context = LocalContext.current
    val choice by Graph.toneState
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Notification sounds", style = MaterialTheme.typography.titleMedium)
            for (level in listOf(NotifyLevel.LOUD, NotifyLevel.GENTLE)) {
                ToneDropdown(level.label, Tones.options(level), choice.indexFor(level)) { Graph.setTone(context, level, it) }
            }
            ToneDropdown("Chat", Tones.chat, choice.chatIndex()) { Graph.setChatTone(context, it) }
            Text("Chat is used by global and alliance chat when they are set to Gentle or Loud.", style = MaterialTheme.typography.bodySmall)
            Text(
                "Play uses the phone's notification volume. Each sound is also a separate notification channel, so Android's own settings can still change it.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** A daily window with no sound: Loud and Gentle alerts arrive as Silent (text only), unless the user lets Loud through. */
@Composable
internal fun QuietCard() {
    val context = LocalContext.current
    val q by Graph.quietState
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quiet hours", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = q.enabled, onCheckedChange = { Graph.setQuiet(context, q.copy(enabled = it)) })
                Text("  No sound during quiet hours")
            }
            TimeRow("From", q.startMin, q.enabled) { Graph.setQuiet(context, q.copy(startMin = it)) }
            TimeRow("To", q.endMin, q.enabled) { Graph.setQuiet(context, q.copy(endMin = it)) }
            Text("Days (a night counts for the day it starts on)", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuietHours.DAY_ORDER.forEach { d ->
                    FilterChip(
                        selected = d in q.days, enabled = q.enabled,
                        onClick = { Graph.setQuiet(context, q.copy(days = if (d in q.days) q.days - d else q.days + d)) },
                        label = { Text(QuietHours.DAY_LABELS.getValue(d)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = q.loudBreaksThrough, enabled = q.enabled, onCheckedChange = { Graph.setQuiet(context, q.copy(loudBreaksThrough = it)) })
                Text("  Loud alerts still make sound")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = q.criticalBreaksThrough, enabled = q.enabled, onCheckedChange = { Graph.setQuiet(context, q.copy(criticalBreaksThrough = it)) })
                Text("  Let critical warnings through during quiet hours")
            }
            Text(
                "Critical warnings are the 15-minute ones: power fuel, mechanical supplies, Helium-3 or organic supplies about to run out. Off by default.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (!q.enabled) "Off. Loud alerts always make sound."
                else "In the window, Loud and Gentle alerts arrive as Silent: still in your notifications, with no sound or vibration. Silent and None are unchanged. " +
                    "Now: ${if (q.isQuiet(System.currentTimeMillis())) "quiet" else "not quiet"}.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun TimeRow(label: String, minutes: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        OutlinedButton(enabled = enabled, onClick = { onChange(QuietHours.shifted(minutes, -1)) }) { Text("-") }
        Text(TimeText.minuteOfDay(minutes), modifier = Modifier.padding(horizontal = 8.dp))
        OutlinedButton(enabled = enabled, onClick = { onChange(QuietHours.shifted(minutes, 1)) }) { Text("+") }
    }
}

/** How many days of alert history to keep (older alerts are removed at start and every 6 hours). */
@Composable
internal fun HistoryDaysCard() {
    val context = LocalContext.current
    val days by Graph.historyDaysState
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Alert history", style = MaterialTheme.typography.titleMedium)
            Text("Keep alerts for", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryPolicy.CHOICES.forEach { d ->
                    FilterChip(selected = days == d, onClick = { Graph.setHistoryDays(context, d) }, label = { Text("$d d") })
                }
            }
            Text("Older alerts are removed. Silent and None alerts are kept too, so you can always look back. The Alerts tab and the Home Recent alerts card read from this history.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * The app's own power cost. Android gives apps no way to read their own battery share, so this shows what the app
 * itself measures (CPU time, time kept awake, data) and links to Android's own page for the figure it shows.
 */
@Composable
internal fun PowerCard() {
    val context = LocalContext.current
    val note by Graph.batteryNoteState
    val lines = PowerText.lines(Graph.powerLog, Graph.screenWindows, System.currentTimeMillis(), "").take(3)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Power", style = MaterialTheme.typography.titleMedium)
            Text("What the app itself caused (measured by the app):", style = MaterialTheme.typography.bodySmall)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")),
                    )
                }
            }) { Text("Open Android's page for this app") }
            OutlinedTextField(
                value = note, onValueChange = { Graph.setBatteryNote(context, it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Battery figure Android shows (for example 2% over 24 h)") },
            )
            Text("The report includes the full power section and this note.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
