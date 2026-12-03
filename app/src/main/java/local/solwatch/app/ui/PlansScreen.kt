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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.service.PlansLoader
import local.solwatch.app.service.PlansResult
import local.solwatch.app.watch.ChainPlanner
import local.solwatch.app.watch.Holder
import local.solwatch.app.watch.KitCatalog
import local.solwatch.app.watch.KitPlanner
import local.solwatch.app.watch.KitSettings
import local.solwatch.app.watch.PhaseResult
import local.solwatch.app.watch.PlanFacts
import local.solwatch.app.watch.PlanModel
import local.solwatch.app.watch.StepState
import local.solwatch.app.watch.PillarCheck
import local.solwatch.app.watch.Plot
import local.solwatch.app.watch.PlotPicker
import local.solwatch.app.watch.PlotSource

private fun StepState.word() = when (this) {
    StepState.DONE -> "Done"
    StepState.BUILDING -> "Building"
    StepState.TODO -> "To do"
    StepState.UNKNOWN -> "Unknown"
}

@Composable
private fun PhaseCard(r: PhaseResult, masses: Map<String, Double>, crewLoad: Int, crewPlanned: Int, crewNow: Int, powerLevel: Int, drawMw: Double, skipped: Boolean, open: Boolean, onToggleOpen: () -> Unit, onToggleSkip: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.fillMaxWidth().clickable { onToggleOpen() }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Phase ${r.phase.id}: ${r.phase.title}", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        skipped -> "Skipped"
                        r.total == 0 -> "No steps yet"
                        r.done == r.total -> "Done (${r.done} of ${r.total} steps)"
                        else -> "${r.done} of ${r.total} steps done"
                    },
                    color = if (!skipped && r.total > 0 && r.done == r.total) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) {
                Text(r.phase.why, style = MaterialTheme.typography.bodySmall)
                if (!skipped && powerLevel > 0) Text(
                    "Power to run everything up to here: fission plant level $powerLevel (${(powerLevel * PlanModel.PLANT_MW).toInt()} MW) against about ${String.format(java.util.Locale.ROOT, "%.0f", drawMw)} MW drawn (an estimate).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!skipped && crewLoad > 0) Text(
                    "Suggested minimum crew to run everything up to here at full speed: about $crewLoad (you plan $crewPlanned; the plot has $crewNow now)." +
                        if (crewLoad > maxOf(crewPlanned, crewNow)) " That is more than the crew: refineries and factories run slower, mines are not affected." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (crewLoad > maxOf(crewPlanned, crewNow)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val remaining = PlanModel.remainingKits(r)
                if (!skipped && remaining.isNotEmpty()) {
                    val need = KitPlanner.compute(KitSettings(counts = remaining), masses, null)
                    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Still to build here: ${remaining.values.sum()} kit${if (remaining.values.sum() == 1) "" else "s"} (${KitPlanner.t(need.partsT)})", style = MaterialTheme.typography.titleSmall)
                        need.goods.forEach { g -> Text("${g.goodId.replace('_', ' ').replaceFirstChar { it.uppercase() }} x ${if (g.qty == Math.rint(g.qty)) g.qty.toLong().toString() else g.qty.toString()}  (${KitPlanner.t(g.tonnes)})", style = MaterialTheme.typography.bodySmall) }
                        Text("Power, upkeep supplies and crew are needed on top. The Kit planner above adds up a whole shipment.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                var openSteps by remember { mutableStateOf(setOf<String>()) }
                if (!skipped) r.stages.forEach { st ->
                    Text("${st.stage.title} (${st.done} of ${st.steps.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    st.steps.forEach { sr ->
                        val stepKey = r.phase.id.toString() + "|" + sr.step.title
                        val stepOpen = stepKey in openSteps
                        Column(Modifier.fillMaxWidth().clickable { openSteps = if (stepOpen) openSteps - stepKey else openSteps + stepKey }.padding(start = 8.dp, bottom = 4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(sr.step.title, modifier = Modifier.weight(1f))
                                Text(
                                    sr.state.word(),
                                    color = when (sr.state) {
                                        StepState.DONE -> MaterialTheme.colorScheme.primary
                                        StepState.BUILDING -> MaterialTheme.colorScheme.tertiary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Text(sr.now, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (sr.state != StepState.DONE && stepOpen) {
                                if (sr.step.hint.isNotEmpty()) Text("What it takes: " + sr.step.hint, style = MaterialTheme.typography.bodySmall)
                                sr.step.kit?.let { id ->
                                    val kitType = KitCatalog.ALL.firstOrNull { it.id == id }
                                    if (kitType != null) {
                                        val k = KitPlanner.compute(KitSettings(counts = mapOf(id to 1)), masses, null)
                                        Text("Kit: " + kitType.name + ": " + k.goods.joinToString(", ") { g -> g.goodId.replace('_', ' ') + " x " + (if (g.qty == Math.rint(g.qty)) g.qty.toLong().toString() else g.qty.toString()) } + " (" + KitPlanner.t(k.partsT) + ")", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = onToggleSkip) { Text(if (skipped) "Include this phase" else "Skip this phase") }
            }
        }
    }
}

internal fun Holder.label() = when (this) {
    Holder.OURS -> "ours"
    Holder.ALLIANCE -> "alliance"
    Holder.FREE -> "free"
    Holder.OTHER -> "held by others"
}

/**
 * Colony plans, first step: pick a plot. System, then Body, then Plot, with the source switch Ours, Alliance, Free, All.
 * The plan itself (pillars, steps) is not built yet: the chosen plot is shown in a card so the picker can be tried.
 */
@Composable
fun PlansScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var source by rememberSaveable { mutableStateOf(PlotSource.OURS.name) }
    var openSystem by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenId by rememberSaveable { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PlansResult?>(PlansLoader.cachedOrNull()?.let { PlansResult.Ok(it) }) }
    var loading by remember { mutableStateOf(false) }
    var openPhases by rememberSaveable { mutableStateOf(setOf<Int>()) }
    val prefs = remember { context.getSharedPreferences("plans", android.content.Context.MODE_PRIVATE) }
    var packTick by remember { mutableIntStateOf(0) }
    val kit: KitSettings = remember(chosenId, packTick) { KitSettings.decode(chosenId?.let { prefs.getString("kit:$it", null) }) }
    fun saveKit(k: KitSettings) { chosenId?.let { prefs.edit().putString("kit:$it", k.encode()).apply() } }
    val kitOpen: Boolean = remember(chosenId, packTick) { chosenId?.let { prefs.getBoolean("kitopen:$it", false) } ?: false }
    fun saveKitOpen(b: Boolean) { chosenId?.let { prefs.edit().putBoolean("kitopen:$it", b).apply() }; packTick++ }
    var openChips by rememberSaveable { mutableStateOf(setOf<String>()) }
    val skipped: Set<Int> = remember(chosenId, packTick) {
        chosenId?.let { prefs.getString("skip:$it", "") }.orEmpty().split(",").mapNotNull { it.toIntOrNull() }.toSet()
    }
    fun saveSkipped(s: Set<Int>) { chosenId?.let { prefs.edit().putString("skip:$it", s.sorted().joinToString(",")).apply() }; packTick++ }
    var placeReload by remember { mutableIntStateOf(0) }
    var placeResult by remember { mutableStateOf<PlansLoader.PlaceResult?>(null) }
    var placeLoading by remember { mutableStateOf(false) }
    // "Refresh, save and copy": tapped (pending), when, and how many place reads had finished at that moment
    val snap = remember { SnapshotUi() }

    LaunchedEffect(snap.readsDone) {
        val pr = placeResult
        if (snap.pendingSave && snap.readsDone > snap.doneAtClick && pr is PlansLoader.PlaceResult.Failed) {
            snap.snapNote = "The read failed, so nothing was saved. ${pr.message}"
            snap.pendingSave = false
        }
    }

    LaunchedEffect(reload) {
        loading = true
        val f = force
        force = false
        result = withContext(Dispatchers.IO) { PlansLoader.load(context, f) }
        loading = false
    }

    LaunchedEffect(chosenId, placeReload) {
        if (chosenId == null) { placeResult = null; return@LaunchedEffect }
        placeLoading = true
        placeResult = withContext(Dispatchers.IO) { PlansLoader.loadPlace(context) }
        placeLoading = false
        snap.readsDone++
    }

    val src = PlotSource.valueOf(source)
    val data = (result as? PlansResult.Ok)?.data
    val tree = remember(data, src) {
        data?.let { PlotPicker.build(it.places, it.bodies, it.factions, it.myId, it.friends, src, it.presence) } ?: emptyList()
    }
    // the whole plot list is built once per read of the game, and both the chosen plot and its path come from it
    val allPlots = remember(data) {
        data?.let { PlotPicker.build(it.places, it.bodies, it.factions, it.myId, it.friends, PlotSource.ALL, it.presence) } ?: emptyList()
    }
    val chosen: Plot? = remember(allPlots, chosenId) {
        val id = chosenId
        if (id == null) null else allPlots.flatMap { s -> s.bodies.flatMap { it.plots } }.firstOrNull { it.id == id }
    }
    // the reads of the chosen place come first: the plan's power uses the crew and a mass driver there, and its output factor is measured there
    val okReads = (placeResult as? PlansLoader.PlaceResult.Ok)?.reads
    val planInputs = remember(data, chosenId, okReads, kit.crew) {
        val id = chosenId
        val driver = if (id == null) null else PlanModel.driverPower(okReads?.industry, id)
        val live = if (id == null || okReads == null) null
        else ChainPlanner.liveMult(ChainPlanner.parse(data?.recipes), okReads.flows, okReads.industry, id)
        PlanModel.PlanInputs(maxOf(kit.crew, PlanModel.realCrew(okReads?.company, id ?: ""), PlanModel.DEFAULT_CREW), driver?.mw ?: 0.0, driver?.note, live ?: ChainPlanner.MULT)
    }
    val phases = remember(data, chosenId, planInputs) { if (chosenId == null) PlanModel.DEFAULT else PlanModel.build(data?.recipes, data?.places, chosenId!!, planInputs) }
    val chosenPath: String? = remember(allPlots, chosenId) {
        val id = chosenId
        if (id == null) null
        else allPlots.firstNotNullOfOrNull { s -> s.bodies.firstOrNull { b -> b.plots.any { it.id == id } }?.let { "${s.name} > ${it.name}" } }
    }

    // parsed and worked out once per read / choice, not on every redraw (scrolling, opening a phase)
    val computed = remember(chosen, okReads, kit, phases) {
        if (chosen == null || okReads == null) null
        else {
            val rep = PillarCheck.check(chosen.id, okReads.industry, okReads.flows, okReads.company)
            val f = PlanFacts.parse(chosen.id, chosen.holder == Holder.OURS, okReads.industry, okReads.company, rep, okReads.flows, kit)
            Triple(rep, f, PlanModel.evaluate(f, phases))
        }
    }
    val kitMasses = remember(data) { KitPlanner.masses(data?.goods) }

    TopList(padding) {
        item { Text("Plans", style = MaterialTheme.typography.headlineMedium) }
        item {
            Text(
                "Pick a plot to plan. The steps (what to build, in what order) come next; you get the picker, the self-sustained check, the kit planner and the phases.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (chosen != null) item(key = "chosen") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Chosen plot", style = MaterialTheme.typography.labelMedium)
                    Text(chosen.name, style = MaterialTheme.typography.titleLarge)
                    Text("$chosenPath, ${chosen.holder.label()}")
                    OutlinedButton(onClick = { chosenId = null }) { Text("Clear") }
                }
            }
        }
        if (chosen != null) item(key = "pillars") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Self-sustained check", style = MaterialTheme.typography.titleMedium)
                    when (val pr = placeResult) {
                        null -> Text(if (placeLoading) "Reading the game ..." else "Not read yet.")
                        is PlansLoader.PlaceResult.Failed -> Text(pr.message, color = MaterialTheme.colorScheme.error)
                        is PlansLoader.PlaceResult.Ok -> {
                            val report = remember(pr, chosen.id) { PillarCheck.check(chosen.id, pr.reads.industry, pr.reads.flows, pr.reads.company) }
                            PillarChips(report, openChips) { id -> openChips = if (id in openChips) openChips - id else openChips + id }
                            Text(
                                "Read at ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(pr.reads.readAtMs))}. Days are real days.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    OutlinedButton(onClick = { placeReload++ }, enabled = !placeLoading) { Text(if (placeLoading) "Reading ..." else "Refresh now") }
                    if (placeResult !is PlansLoader.PlaceResult.Ok) snap.snapNote?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (chosen != null && okReads != null && computed != null) {
            val (report, facts, results) = computed
            item(key = "kit") {
                KitPlannerCard(
                    settings = kit, open = kitOpen, masses = kitMasses, upkeepPerLevel = facts.upkeepPerLevel,
                    hasSites = facts.sites.isNotEmpty(), onOpen = { saveKitOpen(it) }, onChange = { saveKit(it); packTick++ },
                )
            }
            item(key = "plan_title") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Plan", style = MaterialTheme.typography.titleLarge)
                    Text("Power draw, crew and the levels asked for are this app's own estimates from the game's published rules, not figures the game gives. Check them in the game before you build.", style = MaterialTheme.typography.bodySmall)
                }
            }
            val nextPhase = PlanModel.next(results, skipped)
            val notes = phases.flatMap { it.notes }
            if (notes.isNotEmpty()) item(key = "plan_notes") {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Notes for this plot", style = MaterialTheme.typography.titleSmall)
                        notes.forEach { Text(it) }
                    }
                }
            }
            item(key = "plan_next") {
                Text(
                    if (nextPhase == null) "Every phase that has steps is done or skipped."
                    else "Next: Phase ${nextPhase.phase.id}, ${nextPhase.phase.title}. ${nextPhase.total - nextPhase.done} of ${nextPhase.total} steps still to do. Tap a phase to see what each step takes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(results, key = { "phase" + it.phase.id }) { pr ->
                PhaseCard(
                    pr, KitPlanner.masses(data?.goods),
                    results.filter { it.phase.id <= pr.phase.id && it.phase.id !in skipped }.sumOf { PlanModel.staffedLevels(it.phase) },
                    if (kit.crew > 0) kit.crew else 6,
                    PlanModel.realCrew(okReads?.company, chosenId ?: ""),
                    PlanModel.plantLevelFor(phases, pr.phase),
                    PlanModel.drawMwUpTo(phases, pr.phase, planInputs.crew, planInputs.driverMw),
                    pr.phase.id in skipped, pr.phase.id in openPhases,
                    onToggleOpen = { openPhases = if (pr.phase.id in openPhases) openPhases - pr.phase.id else openPhases + pr.phase.id },
                    onToggleSkip = { saveSkipped(if (pr.phase.id in skipped) skipped - pr.phase.id else skipped + pr.phase.id) },
                )
            }
            if (local.solwatch.app.BuildConfig.DEV) item(key = "snapshots") {
                SnapshotsCard(snap, chosen, chosenPath, okReads, facts, report, results, kit, skipped, placeLoading, prefs, clipboard, context, packTick, { packTick++ }, { placeReload++ })
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlotSource.values().forEach { s ->
                    FilterChip(selected = source == s.name, onClick = { source = s.name }, label = { Text(s.label) })
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { force = true; reload++ }, enabled = !loading) { Text(if (loading) "Reading ..." else "Refresh now") }
            }
        }
        when (val r = result) {
            is PlansResult.Failed -> item { Text(r.message, color = MaterialTheme.colorScheme.error) }
            else -> Unit
        }
        if (data != null && tree.isEmpty()) item {
            Text(
                when (src) {
                    PlotSource.OURS -> "You hold no plots yet (outposts and bases you founded show here)."
                    PlotSource.ALLIANCE -> "No allied plots found."
                    PlotSource.FREE -> "No free plots found."
                    PlotSource.ALL -> "No plots found."
                },
            )
        }
        items(tree, key = { it.id }) { system ->
            val open = openSystem == system.id
            Card(Modifier.fillMaxWidth().clickable { openSystem = if (open) null else system.id }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val count = system.bodies.sumOf { it.plots.size }
                    Text("${system.name}  ($count)", style = MaterialTheme.typography.titleMedium)
                    if (open) system.bodies.forEach { body ->
                        Text(body.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                        body.plots.forEach { plot ->
                            Text(
                                "${plot.name}  -  ${plot.holder.label()}",
                                color = if (plot.id == chosenId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth().clickable { chosenId = plot.id }.padding(vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
