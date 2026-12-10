package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.AlertFull

/**
 * d36: the full text of one alert (or of every alert in a bundled notification), opened by a tap on a notification, a Timeline
 * or Home alert row, or the widget's alert. Scrollable and selectable, so nothing is cut off. Not unit-testable (UI); the lookup is in [AlertFull].
 */
@Composable
fun AlertFullDialog(keys: List<String>, onClose: () -> Unit) {
    val context = LocalContext.current
    var found by remember(keys) { mutableStateOf<List<Alert>?>(null) }
    LaunchedEffect(keys) { found = withContext(Dispatchers.IO) { runCatching { AlertFull.find(Graph.store(context), keys) }.getOrDefault(emptyList()) } }
    val list = found ?: return // still reading the few rows: nothing yet
    val now = System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text(if (list.size == 1) list[0].title else if (list.isEmpty()) "Alert" else "${list.size} alerts") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (list.isEmpty()) Text(AlertFull.GONE, style = MaterialTheme.typography.bodyLarge)
                        list.forEach { a ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (list.size > 1) Text(a.title, style = MaterialTheme.typography.titleSmall)
                                if (a.text.isNotBlank()) Text(a.text, style = MaterialTheme.typography.bodyLarge)
                                Text(TimeText.smart(a.realMs, now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
    )
}
