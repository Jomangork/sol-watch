package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Nav
import local.solwatch.app.watch.NavOrder

/** Settings, Tabs and More: one list of screens with arrows. The first three are on the bottom bar, the rest on the More page. */
@Composable
fun NavOrderCard() {
    val context = LocalContext.current
    val order by Graph.navOrder
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Use the arrows to put the screens in your own order. The first ${NavOrder.ON_BAR} are on the bar at the bottom, the rest are on the More page. Home and More always stay where they are.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("On the bar", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            Fixed(Nav.HOME, "always first")
            order.forEachIndexed { i, key ->
                if (i == NavOrder.ON_BAR) {
                    Fixed(Nav.MORE, "always last")
                    Text("On the More page", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                }
                val item = NavItems.of(key)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Arrow("\u25B2", "Move ${item.label} up", i > 0) { Graph.setNavOrder(context, NavOrder.move(order, key, -1)) }
                    Arrow("\u25BC", "Move ${item.label} down", i < order.size - 1) { Graph.setNavOrder(context, NavOrder.move(order, key, 1)) }
                }
            }
            OutlinedButton(onClick = { Graph.setNavOrder(context, NavOrder.DEFAULT) }, enabled = order != NavOrder.DEFAULT) { Text("Reset to the default order") }
        }
    }
}

@Composable
private fun Arrow(sign: String, about: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = about }) { Text(sign) }
}

@Composable
private fun Fixed(key: String, note: String) {
    val item = NavItems.of(key)
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
