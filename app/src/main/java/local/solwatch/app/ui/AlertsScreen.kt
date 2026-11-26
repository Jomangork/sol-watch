package local.solwatch.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.AlertKinds
import local.solwatch.app.watch.NotifyLevel

/** The line under a category's name when it is closed: how many alerts it holds and how many of them have their own level. */
internal fun categorySummary(total: Int, own: Int): String =
    (if (total == 1) "1 alert" else "$total alerts") + if (own > 0) ", $own with their own level" else ""

/**
 * Alerts grouped by category. Each category has one level (Loud, Gentle, Silent or None); every alert under it follows
 * the category unless it has a choice of its own. The most specific choice wins.
 */
@Composable
fun NotifyLevelsPage(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    remember { Graph.store(context) } // loads the saved levels
    val policy by Graph.policyState
    val open = remember { mutableStateListOf<String>() } // the categories that are expanded; all start closed

    SettingsPage(padding, "Levels by category", onBack) {
        item {
            Text(
                "Loud: alarm sound, vibration and a pop-up.  Gentle: a soft sound, no vibration.  " +
                    "Silent: a text notification with no sound.  None: no notification, but it still appears in the history.  " +
                    "Pick a level for a whole category, or for one alert inside it.",
            )
        }
        AlertKinds.categories.forEach { category ->
            val catLevel = policy.categoryLevel(category)
            item(key = "cat_$category") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    val isOpen = category in open
                    val kinds = AlertKinds.all.filter { it.category == category }
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clickable { if (isOpen) open.remove(category) else open.add(category) }
                                .semantics { contentDescription = "$category, ${if (isOpen) "open" else "closed"}. Tap to ${if (isOpen) "close" else "open"}." },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(category, style = MaterialTheme.typography.titleMedium)
                                Text(categorySummary(kinds.size, kinds.count { policy.isOwnChoice(it.id) }), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(if (isOpen) "▾" else "▸", style = MaterialTheme.typography.titleLarge)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NotifyLevel.values().forEach { level ->
                                FilterChip(
                                    selected = catLevel == level,
                                    onClick = { Graph.setCategory(context, category, if (level == AlertKinds.categoryDefault(category)) null else level) },
                                    label = { Text(level.label) },
                                )
                            }
                        }
                    }
                }
            }
            items(if (category in open) AlertKinds.all.filter { it.category == category } else emptyList(), key = { it.id }) { kind ->
                val own = policy.isOwnChoice(kind.id)
                val effective = policy.overrides[kind.id] ?: policy.categories[kind.category] ?: AlertKinds.defaultLevel(kind.id)
                Card(modifier = Modifier.fillMaxWidth().padding(start = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(kind.label, style = MaterialTheme.typography.titleSmall)
                        Text(kind.about, style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (own) "Own choice: ${effective.label}" else "Follows ${kind.category} (${effective.label})",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NotifyLevel.values().forEach { level ->
                                FilterChip(
                                    selected = own && effective == level,
                                    onClick = { Graph.setLevel(context, kind.id, level) },
                                    label = { Text(level.label) },
                                )
                            }
                        }
                        if (own) TextButton(onClick = { Graph.setLevel(context, kind.id, null) }) { Text("Follow ${kind.category} again") }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = { Graph.resetLevels(context) }) { Text("Reset all to defaults") }
        }
    }
}
