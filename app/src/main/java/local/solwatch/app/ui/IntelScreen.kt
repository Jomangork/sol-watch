package local.solwatch.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Intel
import local.solwatch.app.watch.IntelRow
import local.solwatch.app.watch.IntelView
import local.solwatch.app.watch.Who

private const val SHOWN = 8
private const val FOLD_STATE = "intel_folded"

/** DEV BUILD: the Intel tab (d43). Rival builds, moves and fights from the fleet feed the app already reads, split Corps / Dark / Navies / NPC / Holdouts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntelScreen(padding: PaddingValues, onShowOnMap: ((String) -> Unit)? = null, backTo: String? = null, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    var view by remember { mutableStateOf<IntelView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var tab by rememberSaveable { mutableStateOf(Intel.CORP) }
    val running by Graph.running
    val keySaved = remember { local.solwatch.app.data.KeyFile(context).exists() }
    // d53: which cards are folded up (remembered between visits)
    var folded by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) { folded = withContext(Dispatchers.IO) { Graph.store(context).loadState(FOLD_STATE) }.orEmpty().split('|').filter { it.isNotEmpty() }.toSet() }
    val toggle: (String) -> Unit = { t ->
        folded = if (t in folded) folded - t else folded + t
        val save = folded.joinToString("|")
        Graph.store(context).saveState(FOLD_STATE, save)
    }
    LaunchedEffect(Unit) {
        while (true) {
            view = withContext(Dispatchers.IO) { Intel.parse(Graph.store(context).loadState(Intel.STATE)) }
            loaded = true
            now = System.currentTimeMillis()
            delay(20_000)
        }
    }
    TopList(padding) {
        if (backTo != null) item { androidx.compose.material3.TextButton(onClick = onBack) { Text("Back to $backTo") } }
        item { Text("Intel", style = MaterialTheme.typography.headlineSmall) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == Intel.CORP, onClick = { tab = Intel.CORP }, label = { Text("Corps") })
                FilterChip(selected = tab == Intel.DARK, onClick = { tab = Intel.DARK }, label = { Text("Dark") })
                FilterChip(selected = tab == Intel.NAVY, onClick = { tab = Intel.NAVY }, label = { Text("Navies") })
                FilterChip(selected = tab == Intel.NPC, onClick = { tab = Intel.NPC }, label = { Text("NPC") })
                FilterChip(selected = tab == Intel.HOLDOUT, onClick = { tab = Intel.HOLDOUT }, label = { Text("Holdouts") })
            }
        }
        if (tab == Intel.DARK) item { Text("Player companies that went dark after 14 days without activity. They go back to Corps when they return.", style = MaterialTheme.typography.bodySmall) }
        val v = view
        if (v == null) {
            item { Text(if (loaded) local.solwatch.app.watch.SetupSteps.emptyReason(keySaved, running, "No fleet read saved yet. It appears after the next check (every few minutes).") else "Loading...", style = MaterialTheme.typography.bodyMedium) }
        } else {
            item { Text("From the fleet feed, read ${ago(now - v.atMs)} ago. Our own company is not listed.", style = MaterialTheme.typography.bodySmall) }
            section("Building", "build", v.building.filter { it.group == tab }, "Nothing being built.", now, onShowOnMap, folded, toggle)
            section("Moving", "move", v.moving.filter { it.group == tab }, "Nothing moving.", now, onShowOnMap, folded, toggle)
            section("Parked fleets", "park", v.parked.filter { it.group == tab }, "No fleets parked.", now, onShowOnMap, folded, toggle)
            section("Finished builds (kept 3 days)", "done", v.finished.filter { it.group == tab }, "None seen finishing yet. The app notes a rival build when it sees it, and lists it here when it completes.", now, onShowOnMap, folded, toggle)
            section("Recent fights", "fight", v.fights.filter { it.group == tab }, "No fights listed.", now, onShowOnMap, folded, toggle)
        }
    }
}

private fun ago(ms: Long): String = TimeText.compact(ms.coerceAtLeast(0))

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String, kind: String, all: List<IntelRow>, empty: String, now: Long, onMap: ((String) -> Unit)?,
    folded: Set<String>, onToggle: (String) -> Unit,
) {
    item(key = "sec-$kind") {
        var more by rememberSaveable(title) { mutableStateOf(false) }
        var older by rememberSaveable(title, "older") { mutableStateOf(false) }
        val fights = kind == "fight"
        // fights: the last 7 days, the rest behind "See older"; a line says so when nothing happened in the last 24 hours
        val week = if (fights) all.filter { (it.timeMs ?: 0L) >= now - Intel.WEEK_MS } else all
        val rest = if (fights) all - week.toSet() else emptyList()
        val lastLine = if (fights) Intel.lastConflictLine(all, now) else null
        val shown = if (fights && older) all else week
        val open = title !in folded
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().clickable { onToggle(title) }, verticalAlignment = Alignment.CenterVertically) {
                    Text("$title (${week.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(if (open) "\u25BE" else "\u25B8", style = MaterialTheme.typography.titleMedium)
                }
                if (open) {
                    if (lastLine != null) Text(lastLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    if (shown.isEmpty() && !fights) Text(empty, style = MaterialTheme.typography.bodyMedium)
                    for (r in if (fights || more) shown else shown.take(SHOWN)) {
                        val link = onMap != null && r.placeId.isNotEmpty()
                        Row(
                            Modifier.fillMaxWidth().let { m -> if (link) m.clickable { onMap!!(r.placeId) } else m },
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OneBadge(Who.Ref.Company(r.company), 32.dp)
                            Column(Modifier.weight(1f)) {
                                Text(Intel.title(r), style = MaterialTheme.typography.titleSmall)
                                Text(Intel.lead(r), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                val accent = MaterialTheme.colorScheme.primary
                                Text(buildAnnotatedString {
                                    append(Intel.status(kind, r, now))
                                    if (link) { append("  \u00b7  "); withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium)) { append("[map]") } }
                                }, style = MaterialTheme.typography.bodyMedium)
                                if (r.units.isNotEmpty()) Text(r.units, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (!fights && shown.size > SHOWN) TextButton(onClick = { more = !more }) { Text(if (more) "Show fewer" else "Show all ${shown.size}") }
                    if (fights && rest.isNotEmpty()) TextButton(onClick = { older = !older }) { Text(if (older) "Hide older" else "See older (${rest.size})") }
                }
            }
        }
    }
}
