package local.solwatch.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import local.solwatch.app.BuildConfig
import local.solwatch.app.watch.Nav

/** One screen as the bar and the More page show it. */
data class NavItem(val key: String, val label: String, val icon: ImageVector, val about: String, /** For the bar, where a long name does not fit. */ val short: String = label)

object NavItems {
    /** Every screen of this build that can be on the bar or on the More page. */
    val ALL = listOf(
        NavItem(Nav.HOME, "Home", NavIcons.Dashboard, ""),
        NavItem(Nav.ALERTS, "Alerts", NavIcons.Bell, "Coming up, earlier alerts and the month"),
        NavItem(Nav.PLANS, "Plans", NavIcons.Plans, "Plot picker, self-sustained check and phases"),
        NavItem(Nav.SETTINGS, "Settings", NavIcons.Settings, "Setup, look, notifications, widget and data"),
    ) + listOf(
        NavItem(Nav.INTEL, "Intel", NavIcons.IntelRadar, "Rivals, NPCs and Corps"),
        NavItem(Nav.MAP, "Map", NavIcons.Map, "The live map"),
        NavItem(Nav.KIT, "Kit planner", NavIcons.Kit, "Kits, crew and tonnage for a launch"),
        NavItem(Nav.EMBLEM, "Emblem builder", NavIcons.Emblem, "Make an emblem and copy its code into the game", "Emblems"),
        NavItem(Nav.MORE, "More", NavIcons.More, ""),
    )
    val KNOWN = ALL.map { it.key }
    fun of(key: String) = ALL.first { it.key == key }
}

/** The More page: every screen that is not on the bottom bar, one row each. */
@Composable
fun MoreScreen(padding: PaddingValues, items: List<NavItem>, onOpen: (String) -> Unit) {
    TopList(padding) {
        item { Text("More", style = MaterialTheme.typography.headlineMedium) }
        items.forEach { i ->
            item(key = i.key) {
                Card(modifier = Modifier.fillMaxWidth().clickable { onOpen(i.key) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Icon(i.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(i.label, style = MaterialTheme.typography.titleMedium)
                            Text(i.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(">", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}
