package local.solwatch.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ClipboardManager
import local.solwatch.app.service.PlansLoader
import local.solwatch.app.watch.KitSettings
import local.solwatch.app.watch.PhaseResult
import local.solwatch.app.watch.PillarReport
import local.solwatch.app.watch.PlanFacts
import local.solwatch.app.watch.Plot

/** PUBLIC BUILD: the snapshot tools are not part of it. This stand-in shows nothing; the real card lives in src/dev. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun SnapshotsCard(
    ui: SnapshotUi, chosen: Plot, chosenPath: String?, okReads: PlansLoader.PlaceReads, facts: PlanFacts, report: PillarReport,
    results: List<PhaseResult>, kit: KitSettings, skipped: Set<Int>, placeLoading: Boolean, prefs: SharedPreferences,
    clipboard: ClipboardManager, context: Context, packTick: Int, onPackChanged: () -> Unit, onRefresh: () -> Unit,
) {
}
