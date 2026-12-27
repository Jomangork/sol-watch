package local.solwatch.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.service.PlansLoader
import local.solwatch.app.watch.KitPlanner
import local.solwatch.app.watch.KitSettings

/** The Kit planner as its own page (NAV_REDESIGN.md, step 2): the card from Plans without a plot, with its own saved numbers. */
@Composable
fun KitPlannerScreen(padding: PaddingValues, backTo: String? = null, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("plans", Context.MODE_PRIVATE) }
    var kit by remember { mutableStateOf(KitSettings.decode(prefs.getString(KitSettings.STANDALONE_KEY, null))) }
    var masses by remember { mutableStateOf(KitPlanner.masses(PlansLoader.cachedOrNull()?.goods)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        if (masses.isNotEmpty()) return@LaunchedEffect
        loading = true
        val (body, why) = withContext(Dispatchers.IO) { PlansLoader.loadGoods(context) }
        masses = KitPlanner.masses(body)
        problem = if (masses.isEmpty()) why ?: "The game's list of goods was not understood." else null
        loading = false
    }
    TopList(padding) {
        item { PageTitle("Kit planner", backTo, onBack) }
        if (masses.isEmpty()) item(key = "weights") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (loading) "Reading the weights from the game ..."
                    else "The totals below are estimates: the weights could not be read, so the app uses its own. ${problem.orEmpty()}",
                    style = MaterialTheme.typography.bodyMedium, color = if (loading) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
                if (!loading) OutlinedButton(onClick = { tries++ }) { Text("Try again") }
            }
        }
        item(key = "kit") {
            KitPlannerCard(
                settings = kit, open = true, masses = masses, upkeepPerLevel = null, hasSites = false, onOpen = {},
                onChange = { kit = it; prefs.edit().putString(KitSettings.STANDALONE_KEY, it.encode()).apply() }, standalone = true,
            )
        }
    }
}
