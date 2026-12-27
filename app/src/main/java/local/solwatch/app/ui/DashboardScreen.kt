package local.solwatch.app.ui

import local.solwatch.app.watch.Route
import local.solwatch.app.watch.Tab
import local.solwatch.app.watch.TimelineView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import local.solwatch.app.R
import local.solwatch.app.watch.Band
import local.solwatch.app.watch.StandingRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Dash
import local.solwatch.app.watch.DashFactionsView
import local.solwatch.app.watch.TerraformView
import local.solwatch.app.watch.TimeSpan
import java.util.Locale

/** The faction tag colours of the game's own Standing page (matched by eye from its screenshots). */
private val TAG_COLORS = mapOf(
    "belt_compact" to Color(0xFFB9A8F2), "concord" to Color(0xFF8FE3A8), "mars_republic" to Color(0xFFF0936E),
    "morningstar" to Color(0xFFF5CF55), "wsa" to Color(0xFF86BDF5), "zvezda" to Color(0xFFF2877C), "ueg" to Color(0xFFDDE6F0),
)
private val BAR = Color(0xFFE6CF63)
private val DARK = Color(0xFF14181F)
private fun bandColor(b: Band) = when (b) {
    Band.RED -> Color(0xFFE5534B); Band.ORANGE -> Color(0xFFF0932B); Band.GREY -> Color(0xFFF2F4F7)
    Band.FRIENDLY -> Color(0xFF93DDAE); Band.TRUSTED -> Color(0xFF4CC38A); Band.TOP -> Color(0xFF1F8F5F)
}

private fun pct(f: Double) = "${(f * 100).toInt()}%"
private fun signed(v: Double) = (if (v >= 0) "+" else "\u2212") + Math.round(Math.abs(v)).toInt()
private fun money(millions: Double): String = local.solwatch.app.watch.MoneyText.amount(millions)

/** 0.5.1d8: the ledger lines follow Home's rule ("$1.23B" under $10B, "$12B", "$123B", "$1.20T"), one rule everywhere. */
private fun moneyFine(millions: Double): String = local.solwatch.app.watch.MoneyText.rate(millions)

/** d54: the game's own faction emblems (a dark disc with a ring in the faction's colour, taken from the game client; design/faction-emblems/game-factions); a faction without one shows its text tag. */
internal val FACTION_ICONS = mapOf(
    "belt_compact" to R.drawable.ic_gfaction_belt_compact, "mars_republic" to R.drawable.ic_gfaction_mars_republic,
    "concord" to R.drawable.ic_gfaction_concord, "morningstar" to R.drawable.ic_gfaction_morningstar,
    "wsa" to R.drawable.ic_gfaction_wsa, "zvezda" to R.drawable.ic_gfaction_zvezda, "ueg" to R.drawable.ic_gfaction_ueg,
)

@Composable
private fun FactionIcon(id: String, tag: String, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val res = FACTION_ICONS[id]
    if (res != null) androidx.compose.foundation.Image(painterResource(res), contentDescription = tag, modifier = Modifier.size(size))
    else Text(tag, color = tint, style = MaterialTheme.typography.labelMedium)
}

/**
 * The faction's logo in its own colour on a round disc in the theme's surface colour (dark in the dark theme, light in the light one).
 * The game's faction colours are pale, so on the light disc they are darkened enough to read.
 */
@Composable
internal fun FactionBadge(id: String, tag: String, size: androidx.compose.ui.unit.Dp = BADGE) {
    // d54: the game's emblem brings its own dark disc and coloured ring, so it is drawn as it is on both themes
    if (FACTION_ICONS.containsKey(id)) { FactionIcon(id, tag, Color.Unspecified, size); return }
    val light = MaterialTheme.colorScheme.background.luminance() >= 0.5f
    val base = TAG_COLORS[id] ?: MaterialTheme.colorScheme.onSurface
    val tint = if (light) lerp(base, Color.Black, 0.45f) else base
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
        FactionIcon(id, tag, tint, size * 17 / 24)
    }
}
private val BADGE = 24.dp

/**
 * A number chip in the band colour (red -50 and lower, orange -10 to -49.9, white (Neutral) -9.9 to 9.9, light green 10 to 49.9, green 50 and up, dark green
 * for Partner and Paragon, which also carry a star). In the dark theme the chips on the closed card are muted: a tinted fill with a
 * thin outline, so seven of them do not glow and run together.
 */
@Composable
private fun NumberChip(r: StandingRow, withTag: Boolean = false, width: androidx.compose.ui.unit.Dp? = null, maxed: Boolean = false) {
    val color = bandColor(r.band)
    val muted = withTag && MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = when {
        muted -> lerp(color, Color.White, 0.35f)
        r.band == Band.RED || r.band == Band.TOP -> Color.White
        else -> DARK
    }
    val shape = RoundedCornerShape(6.dp)
    // d46: a maxed faction (nothing more to earn today) loses its outline (dark theme) or gets a paler fill (light theme); no underline any more
    val marked = when {
        muted && maxed -> Modifier.background(color.copy(alpha = 0.20f), shape)
        muted -> Modifier.background(color.copy(alpha = 0.20f), shape).border(1.dp, color.copy(alpha = 0.85f), shape)
        maxed -> Modifier.background(color.copy(alpha = 0.45f), shape)
        else -> Modifier.background(color, shape)
    }
    // every chip the same width (the widest one's), contents centred, so the chips line up whatever they hold
    Row(
        (if (width != null) marked.width(width) else marked).padding(start = if (withTag) 3.dp else 7.dp, end = 7.dp, top = if (withTag) 1.dp else 2.dp, bottom = if (withTag) 1.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (withTag) FactionBadge(r.id, r.tag)
        Text(local.solwatch.app.watch.HomeText.chipText(r.value, r.mark), color = ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/** A simple emblem for the UEG (a globe in a ring), drawn here; the game's own artwork is not copied. */
@Composable
private fun UegEmblem(size: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(Color(0xFF9FD3F2), radius = r - 1f, style = Stroke(width = r * 0.18f))
        drawCircle(Color(0xFF2F78B8), radius = r * 0.62f)
        drawCircle(Color(0xFF58B36B), radius = r * 0.24f, center = Offset(this.size.width * 0.42f, this.size.height * 0.46f))
    }
}

/** One compact card: title and a one-line summary; the small arrow (or the whole card, when it has no link) opens the details. */
@Composable
private fun DashCard(
    id: String, title: String, summary: String, bar: Float? = null, alert: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth(),
    onOpen: (() -> Unit)? = null, summaryContent: (@Composable () -> Unit)? = null, hideSummaryWhenOpen: Boolean = false, details: (@Composable () -> Unit)? = null,
    titleExtra: String? = null,
    /** d24: a small icon right after the title (the Research flask), its colour, and "until 10:02" shown after the title extra while a solar flare lasts. */
    titleIcon: Int? = null, titleIconTint: Color = Color.Unspecified, flareUntil: String? = null,
    /** d31: the open state lives outside (details shown elsewhere, full width); the card only shows the arrow and calls [onOpen]. */
    expanded: Boolean? = null,
    /** d43: a small link at the right end of the title line (before the arrow), shown only while the card is open. */
    titleAction: (@Composable () -> Unit)? = null,
    /** d9: nothing to show: the card shrinks to one line (title and the short text), in its place. */
    oneLine: Boolean = false,
    /** 0.5.1d3: worth a look, not urgent: a warm tint instead of the red one (the card's amber lines). */
    amber: Boolean = false,
) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    val colors = if (alert) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    else if (amber) CardDefaults.cardColors(containerColor = Color(0xFFF0B23C).copy(alpha = 0.22f).compositeOver(MaterialTheme.colorScheme.surface))
    else CardDefaults.cardColors()
    val tap: (() -> Unit)? = onOpen ?: details?.let { { open = !open } }
    if (oneLine) {
        // wrapContentHeight: next to a taller half-width card this one keeps its one-line height (top aligned) instead of stretching
        Card(modifier = modifier.wrapContentHeight(Alignment.Top).let { if (onOpen != null) it.clickable { onOpen() } else it }, colors = colors) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("  \u00B7  $summary", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        return
    }
    Card(modifier = modifier.let { if (tap != null) it.clickable { tap() } else it }, colors = colors) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (alert) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary, modifier = if (titleExtra == null) Modifier.weight(1f) else Modifier)
                if (titleIcon != null) Icon(painterResource(titleIcon), contentDescription = null, tint = titleIconTint, modifier = Modifier.padding(start = 4.dp).size(18.dp))
                if (flareUntil == null) {
                    if (titleExtra != null) Text("  $titleExtra", style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.weight(1f))
                } else {
                    // d24: "0 RP +880/day [sun] until 10:02"; when that does not fit on one line the time goes and the sun stays (the owner, 15 Dec 2026)
                    var timeFits by remember(flareUntil) { mutableStateOf(true) }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        if (titleExtra != null) Text("  $titleExtra", style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false,
                            modifier = Modifier.weight(1f, fill = false), onTextLayout = { if (it.hasVisualOverflow) timeFits = false })
                        Icon(painterResource(R.drawable.ic_flare_sun), contentDescription = "Solar flare", tint = readable(FLARE_ORANGE), modifier = Modifier.padding(start = 6.dp).size(16.dp))
                        if (timeFits) Text(" $flareUntil", style = MaterialTheme.typography.bodyMedium, color = readable(FLARE_ORANGE), maxLines = 1, softWrap = false)
                        Spacer(Modifier.weight(1f, fill = false))
                    }
                }
                if (open && titleAction != null) titleAction()
                if (details != null) Text(if (open) "\u25B4" else "\u25BE", modifier = Modifier.clickable { open = !open }.padding(horizontal = 10.dp, vertical = 2.dp), style = MaterialTheme.typography.titleMedium)
                else if (expanded != null) Text(if (expanded) "\u25B4" else "\u25BE", modifier = Modifier.clickable { onOpen?.invoke() }.padding(horizontal = 10.dp, vertical = 2.dp), style = MaterialTheme.typography.titleMedium)
            }
            if (summaryContent != null) { if (!(open && hideSummaryWhenOpen)) summaryContent() } else if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodyMedium)
            if (bar != null) LinearProgressIndicator(progress = { bar.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            if (open && details != null) { Spacer(Modifier.size(2.dp)); details() }
        }
    }
}

@Composable
private fun BarRow(label: String, value: String, fraction: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Text(value, style = MaterialTheme.typography.bodySmall) }
        LinearProgressIndicator(progress = { fraction.coerceIn(0.0, 1.0).toFloat() }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun TerraformDetails(t: TerraformView) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("From space", style = MaterialTheme.typography.labelLarge)
        BarRow("Mapping", pct(Dash.fraction(t.mapping)), Dash.fraction(t.mapping))
        BarRow("Subsurface radar", pct(Dash.fraction(t.radar)), Dash.fraction(t.radar))
        BarRow("Radio survey", pct(Dash.fraction(t.radio)), Dash.fraction(t.radio))
        BarRow("Atmosphere sampling", pct(Dash.fraction(t.atmosphere)), Dash.fraction(t.atmosphere))
        Text("From the ground", style = MaterialTheme.typography.labelLarge)
        val z = t.zones.coerceAtLeast(1)
        BarRow("Prospecting", "${t.prospect} of ${t.zones} zones", t.prospect.toDouble() / z)
        BarRow("Drilling", "${t.drill} of ${t.zones} zones", t.drill.toDouble() / z)
        BarRow("Seismic listening", "${t.seismic} of ${t.zones} zones", t.seismic.toDouble() / z)
        Text("Survey research", style = MaterialTheme.typography.labelLarge)
        BarRow("Research", "${String.format(Locale.ROOT, "%,.0f", t.rp)} of ${String.format(Locale.ROOT, "%,.0f", t.rpNeeded)} RP", t.researchFraction)
        BarRow("Money", "${money(t.money)} of ${money(t.moneyNeeded)}", t.moneyFraction)
        t.ourShare?.let { Text("Our share of the giving: ${pct(it)}", style = MaterialTheme.typography.bodyMedium) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StandingChips(rows: List<StandingRow>, pace: Map<String, Double>? = null) {
    val w = chipWidth(rows, withIcon = true)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { NumberChip(it, withTag = true, width = w, maxed = pace != null && local.solwatch.app.watch.StandingPace.isMaxed(local.solwatch.app.watch.StandingPace.left(it.id, pace))) }
    }
}

/** The width of the widest chip: its text (measured in the chip's own font) plus the icon, gaps, padding and border. */
@Composable
private fun chipWidth(rows: List<StandingRow>, withIcon: Boolean): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val textPx = rows.maxOfOrNull { measurer.measure(local.solwatch.app.watch.HomeText.chipText(it.value, it.mark), style).size.width } ?: 0
    return with(density) { textPx.toDp() } + (if (withIcon) BADGE + 4.dp else 0.dp) + 16.dp
}

/** d30: everything that can sit under a faction: community projects, Ambitions, UEG projects (under UEG) and terraforming. */
private class FactionExtras(
    val projects: List<local.solwatch.app.watch.ProjectView>,
    val ambitions: List<local.solwatch.app.watch.AmbitionView>,
    val ueg: List<local.solwatch.app.watch.UegProjectView>,
    val terraform: List<TerraformView>,
) {
    fun has(id: String) = projects.any { it.faction == id } || ambitions.any { it.faction == id } ||
        (id == "ueg" && ueg.isNotEmpty()) || terraform.any { TERRAFORM_LEADS[it.world] == id }
    val any get() = projects.isNotEmpty() || ambitions.isNotEmpty() || ueg.isNotEmpty() || terraform.isNotEmpty()
}

/** Which faction leads terraforming on a world: Mars is the FMR's (the owner, 7 Dec 2026; the API and glossary don't name it). */
private val TERRAFORM_LEADS = mapOf("mars" to "mars_republic")

@Composable
private fun ExtrasFor(id: String, ex: FactionExtras, nowMs: Long) {
    if (id == "ueg") ex.ueg.forEach { UegLine(it) }
    ex.terraform.filter { TERRAFORM_LEADS[it.world] == id }.forEach { TerraformLine(it) }
    ex.projects.filter { it.faction == id }.forEach { ProjectLine(it) }
    ex.ambitions.filter { it.faction == id }.forEach { AmbitionLine(it, nowMs) }
}

/** One note per symbol in use, under the table or the Projects card. */
@Composable
private fun ExtrasLegend(ex: FactionExtras) {
    @Composable fun note(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (ex.ueg.isNotEmpty()) note("$UEG_MARK UEG project: an installation the UEG is building. Companies deliver its parts and are paid for them.")
        if (ex.terraform.isNotEmpty()) note("$TF_MARK Terraforming: remaking a whole world, one stage at a time, over years. The bar is the current step.")
        if (ex.projects.isNotEmpty()) note("$PROJECT_MARK Community project: each faction's own Earth project. Only the project of the faction holding the Secretary-General moves; the others slip back slowly.")
        if (ex.ambitions.isNotEmpty()) note("$AMBITION_MARK Ambition: the faction's colony goal at a world it wants. Any company can do the next stage for pay; the faction gives up when time runs out.")
    }
}

@Composable
private fun FactionPill(r: StandingRow) {
    Row(
        Modifier.background(TAG_COLORS[r.id] ?: Color.Gray, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (FACTION_ICONS.containsKey(r.id)) FactionIcon(r.id, r.tag, DARK, 18.dp)
        Text(r.tag, color = DARK, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

/**
 * d38: one line per faction ("tag  symbols  used/cap  number  arrow", d40); a tap opens that faction (rank, what is left today, the next rank,
 * its projects). "Expand all" opens every line. Which lines are open is remembered across restarts. [pace] is the usable read of the
 * standing used today (null: no "used/cap" and no "left today"); [resetMs] puts the reset line at the bottom.
 */
@Composable
private fun StandingTable(
    rows: List<StandingRow>, ex: FactionExtras? = null, nowMs: Long = System.currentTimeMillis(),
    pace: Map<String, Double>? = null, resetMs: Long? = null,
    open: Set<String> = emptySet(), change: (Set<String>) -> Unit = {},
) {
    val w = chipWidth(rows, withIcon = false)
    // d47: no gap between the rows: the space is padding INSIDE each tappable row, so a tap between two rows opens or closes one of them
    // instead of falling through to the card (which collapsed the whole Factions card)
    Column {
        rows.forEach { r ->
            val isOpen = r.id in open
            Column(Modifier.fillMaxWidth().clickable { change(if (isOpen) open - r.id else open + r.id) }.padding(vertical = 2.5.dp)) {
                // d40: fixed columns "faction | project symbols | used/cap | standing | arrow"; when the row is too narrow the symbols go first, nothing wraps
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val showMarks = maxWidth >= 122.dp + 64.dp + 72.dp + w + 32.dp
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(122.dp)) { FactionPill(r) }
                        val marks = if (ex == null) "" else local.solwatch.app.watch.StandingRank.symbols(marksFor(r.id, ex))
                        val rawLeft = local.solwatch.app.watch.StandingPace.left(r.id, pace)
                        if (showMarks && !isOpen) Text(marks, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, modifier = Modifier.width(64.dp).padding(start = 6.dp))
                        // d46: one number, what is left today: closed = "3.9 left" / "maxed today"; open = the same plus about what it adds
                        val head = if (isOpen) local.solwatch.app.watch.StandingRank.leftHead(r.id, rawLeft, r.value) else local.solwatch.app.watch.StandingRank.leftShort(rawLeft)
                        Text(head ?: "", style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f).padding(start = 6.dp, end = 8.dp))
                        NumberChip(r, width = w)
                        Text(if (isOpen) "\u25BE" else "\u25B8", Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (isOpen) {
                    Column(Modifier.padding(start = 8.dp, top = 3.dp, bottom = 3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // d32 (the owner): the rank word on the left; on the same line, right-aligned, "Next rank" (below Trusted) or what Partner and
                        // Paragon still need (Trusted and up). The two never both apply, so one slot serves both.
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(local.solwatch.app.watch.StandingRank.rankLine(r.id, r.rank, r.mark, r.value), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
                            val right = local.solwatch.app.watch.StandingRank.nextStep(r.id, r.value)?.let { "Next rank: $it" }
                                ?: local.solwatch.app.watch.StandingRank.shareSteps(r.id, r.value, r.shares)
                            Text(
                                right ?: "", style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                modifier = Modifier.weight(1f).padding(start = 8.dp, end = 8.dp),
                            )
                        }
                        // d28-d30: what the faction is working on, each kind with its own symbol
                        if (ex != null) androidx.compose.runtime.CompositionLocalProvider(LocalExtrasIndent provides 0.dp) { ExtrasFor(r.id, ex, nowMs) }
                    }
                }
            }
        }
        if (ex != null) ExtrasLegend(ex)
        if (pace != null && rows.any { it.id in open }) Text(local.solwatch.app.watch.StandingRank.HEAD_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        if (resetMs != null) {
            val dist = TimeText.dayDistance(resetMs, nowMs)
            Text(
                local.solwatch.app.watch.StandingRank.resetLine(dist, TimeText.stamp(resetMs, date = false), TimeText.relative(resetMs - nowMs)),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** d40: how far the project lines are indented; the open Factions rows set 0 so they line up with the rank text. */
private val LocalExtrasIndent = androidx.compose.runtime.compositionLocalOf { 12.dp }

/** d38: one symbol per available project of a faction, in the order UEG, terraforming, community, ambition. */
private fun marksFor(id: String, ex: FactionExtras): List<String> =
    (if (id == "ueg") ex.ueg.map { UEG_MARK } else emptyList()) +
        ex.terraform.filter { TERRAFORM_LEADS[it.world] == id }.map { TF_MARK } +
        ex.projects.filter { it.faction == id }.map { PROJECT_MARK } +
        ex.ambitions.filter { it.faction == id }.map { AMBITION_MARK }

/** d30: the Projects card, used when projects are not shown under their factions: the same lines, grouped under faction tags. */
@Composable
private fun ProjectsByFaction(rows: List<StandingRow>, ex: FactionExtras, nowMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        rows.filter { ex.has(it.id) }.forEach { r ->
            Row(Modifier.padding(top = 2.dp)) { FactionPill(r) }
            ExtrasFor(r.id, ex, nowMs)
        }
        ExtrasLegend(ex)
    }
}

/** Symbols for the kinds of things under a faction. */
private const val UEG_MARK = "◆"
private const val TF_MARK = "♁︎"

@Composable
private fun UegLine(v: local.solwatch.app.watch.UegProjectView) {
    Column(Modifier.padding(start = LocalExtrasIndent.current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$UEG_MARK ${v.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            local.solwatch.app.watch.UegProjects.rankText(v)?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
        v.fraction?.let { f -> LinearProgressIndicator(progress = { f.toFloat() }, modifier = Modifier.fillMaxWidth()) }
        Text(local.solwatch.app.watch.UegProjects.partsLine(v), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TerraformLine(t: TerraformView) {
    val world = t.world.replaceFirstChar { it.uppercase() }
    val research = t.phase == "research"
    Column(Modifier.padding(start = LocalExtrasIndent.current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$TF_MARK Terraforming $world", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text("${Dash.stepName(t.step)} (${t.step + 1} of ${Dash.STEP_NAMES.size})", style = MaterialTheme.typography.labelMedium)
        }
        // a bar only where the share is known: the current step's research (the owner: "use a progress bar if you can see a % complete")
        if (research) LinearProgressIndicator(progress = { t.researchFraction.toFloat() }, modifier = Modifier.fillMaxWidth())
        Text(
            if (research) "Research ${pct(t.researchFraction)}, money ${pct(t.moneyFraction)}" else t.phase.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The symbol that marks a community project under its faction (other kinds, such as Ambitions, get their own). */
private const val PROJECT_MARK = "⚙︎"

/** The symbol that marks a faction's Ambition (colony goal) under its faction. */
private const val AMBITION_MARK = "⚑︎"

@Composable
private fun AmbitionLine(a: local.solwatch.app.watch.AmbitionView, nowMs: Long) {
    val total = a.stages.size.coerceAtLeast(1)
    val right = buildString {
        a.next?.let { append("Next: ").append(it.replaceFirstChar { c -> c.uppercase() }) }
        a.endsMs?.let { ms -> if (ms > nowMs) append(if (isEmpty()) "" else ", ").append(local.solwatch.app.watch.ResearchQueueEstimate.short(ms - nowMs)).append(" left") }
    }
    Column(Modifier.padding(start = LocalExtrasIndent.current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$AMBITION_MARK ${a.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(right, style = MaterialTheme.typography.labelMedium)
        }
        LinearProgressIndicator(progress = { a.done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ProjectLine(p: local.solwatch.app.watch.ProjectView) {
    Column(Modifier.padding(start = LocalExtrasIndent.current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$PROJECT_MARK ${Dash.projectName(p.id)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text((if (p.building) "Building" else "Paused") + " " + pct(p.share), style = MaterialTheme.typography.labelMedium)
        }
        LinearProgressIndicator(progress = { p.share.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    }
}

internal val FLARE_ORANGE = Color(0xFFFF9800)

/** d55: an amber, orange or green that reads on the dark theme is darkened on the light one (it was about 2:1 on a light card). */
@Composable
internal fun readable(c: Color): Color = if (MaterialTheme.colorScheme.background.luminance() >= 0.5f) lerp(c, Color.Black, 0.45f) else c

@Composable
private fun ResearchRow(name: String, doneMs: Long?, progress: Double?, nowMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(doneMs?.let { TimeText.smart(it, nowMs) } ?: "", style = MaterialTheme.typography.bodyMedium)
        }
        if (progress != null) LinearProgressIndicator(progress = { progress.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    }
}

/** The red strip at the top of Home. Lines about the key or a stopped watcher open Settings > Setup. */
@Composable
private fun WarningStrip(lines: List<local.solwatch.app.watch.HomeWarnings.Line>, onOpenSetup: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEach { l ->
                Text(
                    l.text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (l.opensSetup) FontWeight.Bold else null,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().let { if (l.opensSetup) it.clickable { onOpenSetup() } else it }.padding(vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * "Needs you now" opened. Red lines first (they cannot be dismissed), then amber ones ("worth a look") with Dismiss; a dismissed amber line
 * leaves the count and the colour and waits in the grey "Dismissed" fold, where Restore brings it back (0.5.1d3).
 */
@Composable
internal fun NeedsDetails(
    lines: List<local.solwatch.app.watch.AttentionLine>, dismissed: Map<String, Long>, nowMs: Long, checkedAtMs: Long, running: Boolean, offline: Boolean,
    onDismiss: (String, Long) -> Unit, onRestore: (String) -> Unit,
) {
    val D = local.solwatch.app.watch.AttentionDismissals
    val checked = TimeText.smart(checkedAtMs)
    val hiddenLines = lines.filter { it.amber && D.hidden(dismissed, it.id, nowMs) }
    val shown = lines - hiddenLines.toSet()
    var fold by rememberSaveable { mutableStateOf(false) }
    val amberColor = Color(0xFFF0B23C)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            shown.isEmpty() && offline -> Text("Can't tell right now. The last clear check was at $checked.", style = MaterialTheme.typography.bodyMedium)
            shown.isEmpty() -> Text("All clear: nothing needs attention right now.", style = MaterialTheme.typography.bodyMedium)
            else -> (shown.filter { !it.amber } + shown.filter { it.amber }).forEach { l ->
                var menu by remember { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (l.amber) Text("\u25CF ", color = amberColor, style = MaterialTheme.typography.titleSmall)
                        Text(l.title, style = MaterialTheme.typography.titleSmall)
                    }
                    Text(l.text, style = MaterialTheme.typography.bodyMedium)
                    if (l.amber) Box {
                        TextButton(onClick = { if (l.snooze) menu = true else onDismiss(l.id, 0L) }) { Text("Dismiss") }
                        if (l.snooze) androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            listOf("1 day" to D.DAY_MS, "3 days" to 3 * D.DAY_MS, "7 days" to 7 * D.DAY_MS).forEach { (label, ms) ->
                                androidx.compose.material3.DropdownMenuItem(text = { Text("Snooze $label") }, onClick = { menu = false; onDismiss(l.id, System.currentTimeMillis() + ms) })
                            }
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Until I start research") }, onClick = { menu = false; onDismiss(l.id, 0L) })
                        }
                    }
                }
            }
        }
        if (hiddenLines.isNotEmpty()) {
            Text(
                (if (fold) "\u25B4 " else "\u25BE ") + "Dismissed (${hiddenLines.size})", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable { fold = !fold }.padding(vertical = 4.dp),
            )
            if (fold) hiddenLines.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val until = dismissed[l.id] ?: 0L
                        Text(if (until > 0L) "Snoozed until ${TimeText.smart(until, nowMs)}" else "Hidden until it clears", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onRestore(l.id) }) { Text("Restore") }
                }
            }
        }
        if (!(shown.isEmpty() && offline)) Text(local.solwatch.app.watch.HomeWarnings.checkedTail(checked, running), style = MaterialTheme.typography.bodyMedium)
    }
}

/** d32: Earth's policies, how long each has run or ran, and the next Security Council session. */
@Composable
private fun PolicyDetails(p: local.solwatch.app.watch.PolicyView, nowMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("In force (up to 3; the oldest lapses when another passes)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (p.inForce.isEmpty()) Text("None.", style = MaterialTheme.typography.bodyMedium)
        p.inForce.forEach { Text("${it.name}: since ${TimeText.smart(it.startMs, nowMs)}, ${TimeSpan.words(nowMs - it.startMs)} so far.", style = MaterialTheme.typography.bodyMedium) }
        if (p.ended.isNotEmpty()) {
            Text("Lapsed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            p.ended.forEach { r -> Text("${r.name}: ran ${TimeSpan.words((r.endMs ?: nowMs) - r.startMs)}, until ${TimeText.smart(r.endMs ?: nowMs, nowMs)}.", style = MaterialTheme.typography.bodyMedium) }
        }
        p.nextSessionMs?.takeIf { it > nowMs }?.let { Text("Next Security Council session ${TimeText.smart(it, nowMs)}, in ${TimeSpan.words(it - nowMs)}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** d31: the UEG tax line (with the tax cut agreement), then what makes up the income rate: money in left, money out right. */
@Composable
private fun MoneyDetails(g: local.solwatch.app.watch.Glance, deal: local.solwatch.app.watch.TaxDealView?, rates: local.solwatch.app.watch.MoneyRatesView?, nowMs: Long) {
    val T = local.solwatch.app.watch.UegTax
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val sc = g.score
        if (sc != null) {
            val running = deal?.running(nowMs) == true
            val sales = T.pct(T.salesRate(sc.toDouble(), g.uegTier, g.uegStanding, running))
            val space = T.pct(T.spaceRate(sc.toDouble(), g.uegTier, g.uegStanding))
            Text("UEG tax", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            when {
                running -> Text("$sales on Earth sales: tax cut until ${TimeText.smart(deal!!.endMs, nowMs)}. $space on space income.", style = MaterialTheme.typography.bodyMedium)
                deal?.lapsedRecently(nowMs) == true -> Text(
                    "\u26A0 The tax cut ended ${TimeText.smart(deal.endMs, nowMs)}. $sales on Earth sales until you renew it in ${local.solwatch.app.watch.TaxDeal.WHERE}.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                )
                else -> Text("$sales on Earth sales and space income. A tax cut agreement (${local.solwatch.app.watch.TaxDeal.WHERE}) halves it on Earth sales.", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (rates != null) {
            val lines = rates.lines(g.incomePerDayMillions)
            @Composable
            fun line(label: String, v: Double, bold: Boolean = false) = Row(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else null, modifier = Modifier.weight(1f))
                Text((if (v >= 0) "+" else "\u2212") + moneyFine(Math.abs(v)), style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else null)
            }
            Text("Income rate, per game day", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("In", style = MaterialTheme.typography.labelLarge)
                    lines.filter { it.second > 0 }.forEach { line(it.first, it.second) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Out", style = MaterialTheme.typography.labelLarge)
                    lines.filter { it.second < 0 }.forEach { line(it.first, it.second) }
                }
            }
            g.incomePerDayMillions?.let { line("Net (your income rate)", it, bold = true) }
            Text("Live rates; Other is satellites, colonies, crew, overhead and the rest.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun DashboardScreen(padding: PaddingValues, onOpen: (Route) -> Unit, onOpenSetup: () -> Unit, onShowOnMap: ((String) -> Unit)? = null, onOpenIntel: (() -> Unit)? = null) {
    val context = LocalContext.current
    val g by Graph.glance
    val running by Graph.running
    val status by Graph.status
    val keys = remember { local.solwatch.app.data.KeyFile(context) }
    var keySaved by remember { mutableStateOf(keys.exists()) }
    var attention by remember { mutableStateOf<Pair<Long, List<local.solwatch.app.watch.AttentionLine>>?>(null) }
    var dismissed by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var view by remember { mutableStateOf<DashFactionsView?>(null) }
    var uegProjects by remember { mutableStateOf<List<local.solwatch.app.watch.UegProjectView>>(emptyList()) }
    var recent by remember { mutableStateOf<List<local.solwatch.app.watch.StoredAlert>>(emptyList()) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var shipCard by remember { mutableStateOf<List<local.solwatch.app.watch.CardPlace>?>(null) }
    var intelView by remember { mutableStateOf<local.solwatch.app.watch.IntelView?>(null) }
    var fightMs by remember { mutableStateOf<Long?>(null) }
    var layout by remember { mutableStateOf(local.solwatch.app.watch.DashLayout.default()) }
    var glanceJson by remember { mutableStateOf<String?>(null) }
    var scoreCounts by remember { mutableStateOf<String?>(null) }
    var scoreParts by remember { mutableStateOf<String?>(null) }
    var taxDeal by remember { mutableStateOf<local.solwatch.app.watch.TaxDealView?>(null) }
    var policies by remember { mutableStateOf<local.solwatch.app.watch.PolicyView?>(null) }
    var rates by remember { mutableStateOf<local.solwatch.app.watch.MoneyRatesView?>(null) }
    var statusOpen by rememberSaveable { mutableStateOf(false) }
    var moneyOpen by rememberSaveable { mutableStateOf(false) }
    var scoreOpen by rememberSaveable { mutableStateOf(false) }
    // d34: the company name is remembered, so the title never falls back to "Home" while the first reads run
    val dashPrefs = remember { context.getSharedPreferences("dash", android.content.Context.MODE_PRIVATE) }
    var savedName by remember { mutableStateOf(dashPrefs.getString("company", "").orEmpty()) }
    LaunchedEffect(g.company) {
        if (g.company.isNotBlank() && g.company != savedName) { savedName = g.company; dashPrefs.edit().putString("company", g.company).apply() }
    }
    // d34: watching, but the first reads since the app started have not come in yet: say "Reading…" instead of a guess
    val reading = running && g.offline == null && g.moneyMillions == null && g.company.isBlank()
    val readingText = "Reading\u2026"
    var gameVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(g, running, status) {
        keySaved = keys.exists()
        attention = withContext(Dispatchers.IO) {
            Graph.store(context).loadState(local.solwatch.app.watch.AttentionBoard.STATE)?.let { local.solwatch.app.watch.AttentionParse.parse(it) }
        }
        dismissed = withContext(Dispatchers.IO) { local.solwatch.app.watch.AttentionDismissals.parse(Graph.store(context).loadState(local.solwatch.app.watch.AttentionDismissals.STATE)) }
        layout = withContext(Dispatchers.IO) { local.solwatch.app.watch.DashLayout.parse(Graph.store(context).loadState(local.solwatch.app.watch.DashLayout.STATE)) }
        fightMs = withContext(Dispatchers.IO) { Dash.fightMs(Graph.store(context).loadState(Dash.EVENTS_STATE)) }
        glanceJson = withContext(Dispatchers.IO) { runCatching { Graph.store(context).loadState(local.solwatch.app.watch.GlanceD7.STATE) }.getOrNull() }
        scoreCounts = withContext(Dispatchers.IO) { runCatching { Graph.store(context).loadState(local.solwatch.app.watch.ScoreBreakdown.STATE) }.getOrNull() }
        scoreParts = withContext(Dispatchers.IO) { runCatching { Graph.store(context).loadState(local.solwatch.app.watch.ScoreParts.STATE) }.getOrNull() }
        nowMs = System.currentTimeMillis()
        view = withContext(Dispatchers.IO) { Dash.parse(Graph.store(context).loadState(Dash.STATE)) }
        uegProjects = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.UegProjects.parse(Graph.store(context).loadState(local.solwatch.app.watch.UegProjects.STATE)) }.getOrDefault(emptyList()) }
        intelView = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.Intel.parse(Graph.store(context).loadState(local.solwatch.app.watch.Intel.STATE)) }.getOrNull() }
        recent = withContext(Dispatchers.IO) { Graph.store(context).recentAlerts(local.solwatch.app.watch.RecentCount.CHOICES.last()) }
        shipCard = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.YardCard.parse(Graph.store(context).loadState(local.solwatch.app.watch.YardCard.STATE)) }.getOrNull() }
        taxDeal = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.TaxDeal.parse(Graph.store(context).loadState(local.solwatch.app.watch.TaxDeal.STATE)) }.getOrNull() }
        policies = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.PolicyWatcher.viewOf(Graph.store(context).loadState(local.solwatch.app.watch.Runner.STATE_POLICIES)) }.getOrNull() }
        rates = withContext(Dispatchers.IO) { runCatching { local.solwatch.app.watch.MoneyRates.parse(Graph.store(context).loadState(local.solwatch.app.watch.MoneyRates.STATE)) }.getOrNull() }
        gameVersion = withContext(Dispatchers.IO) {
            runCatching { Graph.store(context).loadState(local.solwatch.app.watch.Runner.STATE_GAMEVERSION)?.let { org.json.JSONObject(it).optString("version").ifEmpty { null } } }.getOrNull()
        }
    }

    HomePullRefresh {
    TopList(padding) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // light mode: a dark tile behind the company logo so its white letters show (the alliance logo has its own dark square)
                val light = MaterialTheme.colorScheme.background.luminance() >= 0.5f
                Box(if (light) Modifier.background(MaterialTheme.colorScheme.inverseSurface).padding(3.dp) else Modifier) {
                    LogoImage(local.solwatch.app.service.Logos.COMPANY, 44.dp)
                }
                // d31: the Status card moved here: a mark beside the name (shape and color), tap the name for the line
                val (mark, markColor) = when {
                    !running -> "\u25A0" to MaterialTheme.colorScheme.error
                    g.offline != null -> "\u25D0" to Color(0xFFE0A000)
                    else -> "\u25CF" to Color(0xFF2E9E4F)
                }
                // d32: the name centred between the logos (two lines for a long name), the mark right after its last word
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append(g.company.ifBlank { savedName }.ifBlank { "Home" })
                        append("\u00A0")
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = markColor))
                        append(mark)
                        pop()
                    },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).clickable { statusOpen = !statusOpen },
                )
                LogoImage(local.solwatch.app.service.Logos.ALLIANCE, 44.dp)
            }
        }
        // d22: when the watcher last checked the game, so an old figure is easy to spot (pull down to check now)
        status?.lastStepWallMs?.let { at -> item(key = "checkedat") {
            Text("Checked ${TimeText.smart(at, nowMs)}  \u00B7  pull down to refresh", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
        } }
        if (statusOpen) item(key = "statusline") { // a stop or an outage already shows in the warning strip below
            // d34: app and game version, since when and on which settings, the last check with a day's reads, quiet hours
            val now = System.currentTimeMillis()
            val day = Graph.powerLog.totals(now - 24 * 3_600_000L)
            val appVersion = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?" }
            val lines = local.solwatch.app.watch.StatusLines.lines(
                local.solwatch.app.watch.StatusLines.Input(
                    appVersion, gameVersion, running, g.offline != null, Graph.startedAtMs, Graph.isMetered(context), Graph.network,
                    status?.lastStepWallMs, day.reads, day.wifiBytes + day.mobileBytes, Graph.quiet, Graph.quiet.isQuiet(now),
                ),
            ) { TimeText.smart(it, now, seconds = true) }
            Column(Modifier.fillMaxWidth().let { if (!running) it.clickable { onOpenSetup() } else it }.padding(start = 4.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
            }
        }
        // Always on, not part of Home layout: what the Watch tab used to warn about. Absent when all is fine.
        val warnings = local.solwatch.app.watch.HomeWarnings.lines(
            keySaved, running, g.offline?.let { local.solwatch.app.watch.ConnectionText.line(it) { ms -> TimeText.smart(ms, seconds = true) } },
            status?.stoppedBecause, status?.storeError, status?.loopError,
        )
        if (warnings.isNotEmpty()) item(key = "warnings") { WarningStrip(warnings, onOpenSetup) }
        val cards = linkedMapOf<String, androidx.compose.foundation.lazy.LazyListScope.() -> Unit>()

        cards["next"] = {
            // Global dated events: the game's "fighting opens near Earth" banner (`earthFightDay`) and the ballot closing.
            item(key = "next") {
                val fight = fightMs?.takeIf { it > nowMs }
                val ballot = view?.ballotCloseMs?.takeIf { it > nowMs }
                val pol = policies
                if (fight != null || ballot != null || pol != null) {
                    val lines = listOfNotNull(
                        fight?.let { it to "⚔ Fighting opens near Earth ${TimeText.smart(it, nowMs)}, in ${TimeSpan.words(it - nowMs)}. Each attack there costs 25 UEG standing." },
                        ballot?.let { it to "Ballot closes ${TimeText.smart(it, nowMs)}, in ${TimeSpan.words(it - nowMs)}." },
                    ).sortedBy { it.first }.map { it.second } +
                        listOfNotNull(pol?.inForce?.takeIf { it.isNotEmpty() }?.let { r -> "Earth policies: " + r.joinToString(", ") { it.name } + "." })
                    DashCard("next", "Global events", "", onOpen = { onOpen(Route(Tab.TIMELINE, TimelineView.NEXT, "World")) }, summaryContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
                    }, details = pol?.let { p -> { PolicyDetails(p, nowMs) } })
                }
            }
        }

        val needsCard: @Composable (Modifier, Boolean) -> Unit = { mod, half ->
            val n = g.attention.size
            val amberShown = attention?.second.orEmpty().filter { it.amber && !local.solwatch.app.watch.AttentionDismissals.hidden(dismissed, it.id, nowMs) }
            val amberOnly = n == 0 && amberShown.isNotEmpty() && g.offline == null && !reading
            val scopeN = androidx.compose.runtime.rememberCoroutineScope()
            fun saveDismissed(m: Map<String, Long>) {
                dismissed = m
                scopeN.launch(Dispatchers.IO) { runCatching { Graph.store(context).saveState(local.solwatch.app.watch.AttentionDismissals.STATE, local.solwatch.app.watch.AttentionDismissals.json(m)) } }
            }
            DashCard(
                "needs", "Needs you now",
                when {
                    g.offline != null -> "Can't tell right now: the phone or the game is not answering."
                    reading -> readingText
                    amberOnly -> if (amberShown.size == 1) "Worth a look: ${amberShown[0].title}" else "${amberShown.size} things worth a look."
                    n == 0 -> if (half) "clear" else "Nothing needs attention."
                    n == 1 -> g.attention[0]
                    else -> "$n things need attention."
                },
                modifier = mod,
                oneLine = n == 0 && g.offline == null && !reading && !amberOnly,
                alert = n > 0 && g.offline == null,
                amber = amberOnly,
                details = attention?.let { (at, lines) ->
                    {
                        NeedsDetails(
                            lines, dismissed, nowMs, at, running, g.offline != null,
                            onDismiss = { id, until -> saveDismissed(local.solwatch.app.watch.AttentionDismissals.dismiss(dismissed, id, until)) },
                            onRestore = { id -> saveDismissed(local.solwatch.app.watch.AttentionDismissals.restore(dismissed, id)) },
                        )
                    }
                },
            )
        }
        cards["needs"] = { item { needsCard(Modifier.fillMaxWidth(), false) } }

        cards["terraform"] = {
            view?.terraform?.forEach { t ->
                item(key = "tf-${t.world}") {
                    DashCard(
                        "tf-${t.world}", "Terraforming ${t.world.replaceFirstChar { it.uppercase() }}",
                        "${Dash.stepName(t.step)} (step ${t.step + 1} of ${Dash.STEP_NAMES.size}), research ${pct(t.researchFraction)}, money ${pct(t.moneyFraction)}",
                        bar = t.researchFraction.toFloat(),
                        details = { TerraformDetails(t) },
                    )
                }
            }
        }

        val researchCard: @Composable (Modifier, Boolean) -> Unit = { mod, half ->
            val flareEnd = g.flareEndMs?.takeIf { it > nowMs }
            val r = g.research
            val idle = @Composable { Text("Idle: pick a project", style = MaterialTheme.typography.bodyMedium, color = readable(Color(0xFFF0B23C))) }
            val rpText = g.rp?.let { rp -> String.format(Locale.ROOT, "%,.0f RP", rp) + (g.rpPerDay?.let { String.format(Locale.ROOT, "  +%,.0f/day", it) } ?: "") }
            // d9: both slots idle = one word in the header instead of two "Idle slot" lines (the income is always shown)
            val bothIdle = !reading && r == null && (!g.slot2 || g.research2 == null)
            val idleWord = if (g.slot2) "both slots idle" else "idle"
            val flaskNow = FlaskForce.state ?: local.solwatch.app.watch.Flask.pick(flareEnd != null, !bothIdle)
            DashCard(
                // a tap opens the queue, like the other cards (Timeline's Research chip still lists research dates)
                "research", "Research", "",
                modifier = mod,
                // d24: "Research [flask] \u00B7 0 RP +880/day [sun] until 10:02": the flask is blue normally and orange while a solar flare cuts the income
                titleExtra = if (half) null else ("\u00B7  " + (rpText?.let { it + if (bothIdle) "  \u00B7  $idleWord" else "" } ?: if (bothIdle) idleWord else "")).trim().takeIf { it != "\u00B7" },
                titleIcon = if (reading && FlaskForce.state == null) R.drawable.ic_widget_flask else FlaskIcons.res(flaskNow),
                titleIconTint = if (FlaskForce.isFlare(flaskNow)) readable(FLARE_ORANGE) else MaterialTheme.colorScheme.primary,
                flareUntil = flareEnd?.let { "until " + TimeText.smart(it, nowMs) },
                summaryContent = if (!half && bothIdle) null else ({
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (half) {
                            g.rp?.let { Text(String.format(Locale.ROOT, "%,.0f RP", it), style = MaterialTheme.typography.bodyMedium) }
                            g.rpPerDay?.let { Text(String.format(Locale.ROOT, "+%,.0f/day", it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        if (reading) Text(readingText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else if (bothIdle) Text(idleWord.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else {
                            if (r == null) idle() else ResearchRow(r.name, r.doneMs, r.progress, nowMs)
                            if (g.slot2) { val r2 = g.research2; if (r2 == null) idle() else ResearchRow(r2.name, r2.doneMs, r2.progress, nowMs) }
                        }
                    }
                }),
                // the research queue in the game's order; it feeds whichever slot frees first, so only the queue is numbered
                details = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (flareEnd != null) Text("Solar flare until " + TimeText.smart(flareEnd, nowMs) + ": craft in safe mode earn no RP, so the income is reduced.", style = MaterialTheme.typography.bodyMedium, color = readable(FLARE_ORANGE))
                        Text("Queue", style = MaterialTheme.typography.labelLarge)
                        if (g.researchQueue.isEmpty()) Text("Nothing queued.", style = MaterialTheme.typography.bodyMedium)
                        g.researchQueue.forEachIndexed { i, q ->
                            Row {
                                Text("${i + 1} \u00B7 ${q.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                q.takesMs?.let { Text("about ${local.solwatch.app.watch.ResearchQueueEstimate.short(it)}", style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                    }
                },
            )
        }
        cards["research"] = { item { researchCard(Modifier.fillMaxWidth(), false) } }

        val comingCard: @Composable (Modifier, Boolean) -> Unit = { mod, half ->
            val next = g.tripsAll.firstOrNull()
            DashCard(
                "coming", "Coming up",
                if (reading) readingText else if (next == null) (if (half) "none" else "Nothing upcoming.") else "${g.tripsUnderWay} in flight. Next: ${next.name} to ${next.to}, ${TimeText.smart(next.atMs, nowMs)}",
                modifier = mod,
                oneLine = !reading && next == null,
                details = if (g.tripsAll.size > 1 || (onShowOnMap != null && g.tripsAll.isNotEmpty())) ({
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        g.tripsAll.forEach { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text("${it.name} to ${it.to}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis); if (onShowOnMap != null && it.toId.isNotEmpty()) { val id = it.toId; MapLink { onShowOnMap(id) } }; Text(TimeText.smart(it.atMs, nowMs), style = MaterialTheme.typography.bodyMedium) } }
                        if (g.tripsUnderWay > g.tripsAll.size) Text("and ${g.tripsUnderWay - g.tripsAll.size} more", style = MaterialTheme.typography.labelMedium)
                    }
                }) else null,
            )
        }
        cards["coming"] = { item { comingCard(Modifier.fillMaxWidth(), false) } }

        cards["ships"] = {
            item {
                val places = shipCard
                val top = places.orEmpty().take(3)
                val more = places.orEmpty().drop(3)
                DashCard(
                    "ships", "Ships being built",
                    oneLine = places != null && places.isEmpty(),
                    summary = if (places == null) (if (reading) readingText else "Not read yet.") else if (places.isEmpty()) "No ships being built." else "",
                    summaryContent = if (places.isNullOrEmpty()) null else ({
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { top.forEach { ShipsPlaceBlock(it, nowMs, onShowOnMap) } }
                    }),
                    details = if (more.isNotEmpty()) ({
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${more.size} more ${if (more.size == 1) "place" else "places"}", style = MaterialTheme.typography.labelMedium)
                            more.forEach { ShipsPlaceBlock(it, nowMs, onShowOnMap) }
                        }
                    }) else null,
                )
            }
        }

        // d30: what each faction is working on (community projects, Ambitions, UEG projects, terraforming), under its row or in a Projects card
        val extras = view?.let { v ->
            FactionExtras(v.projects.takeIf { it.isNotEmpty() }?.let { Dash.currentProjects(it) }.orEmpty(), v.ambitions, uegProjects, v.terraform)
        }
        cards["standing"] = {
            view?.takeIf { it.standing.isNotEmpty() }?.let { v ->
                item(key = "standing") {
                    val rows = Dash.standingRows(v)
                    val ex = extras?.takeIf { layout.projectsUnder && it.any }
                    val projLine = ex?.let { e ->
                        listOfNotNull(
                            if (e.ueg.isEmpty()) null else "${e.ueg.size} UEG projects building.",
                            if (e.ambitions.isEmpty()) null else "${e.ambitions.size} ambitions open.",
                        ).joinToString(" ").ifEmpty { null }
                    }
                    val pace = local.solwatch.app.watch.StandingPace.usable(v.paceUsed, v.paceResetMs, nowMs)
                    // d43: which faction lines are open lives here (remembered across restarts), so "Expand all" can sit on the title line
                    val standingScope = androidx.compose.runtime.rememberCoroutineScope()
                    var standingOpen by remember { mutableStateOf(emptySet<String>()) }
                    LaunchedEffect(Unit) {
                        standingOpen = withContext(Dispatchers.IO) { local.solwatch.app.watch.StandingRank.parseOpen(runCatching { Graph.store(context).loadState(local.solwatch.app.watch.StandingRank.OPEN_STATE) }.getOrNull()) }
                    }
                    val changeStanding: (Set<String>) -> Unit = { next ->
                        standingOpen = next
                        standingScope.launch(Dispatchers.IO) { runCatching { Graph.store(context).saveState(local.solwatch.app.watch.StandingRank.OPEN_STATE, local.solwatch.app.watch.StandingRank.openText(next)) } }
                    }
                    val allStandingOpen = rows.isNotEmpty() && rows.all { it.id in standingOpen }
                    DashCard(
                        "standing", "Factions", "",
                        summaryContent = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { StandingChips(rows, pace); projLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium) } } },
                        hideSummaryWhenOpen = true,
                        details = { StandingTable(rows, ex, nowMs, pace, v.paceResetMs?.takeIf { pace != null }, standingOpen, changeStanding) },
                        titleAction = {
                            Text(
                                if (allStandingOpen) "Collapse all" else "Expand all", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { changeStanding(if (allStandingOpen) emptySet() else rows.map { it.id }.toSet()) }.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        },
                    )
                }
            }
        }

        cards["projects"] = {
            val v = view
            val ex = extras
            if (v != null && ex != null && !layout.projectsUnder && ex.any) item(key = "projects") {
                val building = ex.projects.count { it.building }
                DashCard(
                    "projects", "Projects",
                    listOfNotNull(
                        if (ex.ueg.isEmpty()) null else "${ex.ueg.size} UEG",
                        if (ex.terraform.isEmpty()) null else "${ex.terraform.size} terraforming",
                        if (ex.projects.isEmpty()) null else "${ex.projects.size} community ($building building)",
                        if (ex.ambitions.isEmpty()) null else "${ex.ambitions.size} ambitions",
                    ).joinToString(", ") + ".",
                    details = { ProjectsByFaction(Dash.standingRows(v), ex, nowMs) },
                )
            }
        }

        cards["moneystatus"] = {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    val lapsed = taxDeal?.lapsedRecently(nowMs) == true
                    DashCard(
                        "money", if (lapsed) "Money \u26A0" else "Money",
                        if (reading) readingText else
                            (g.moneyMillions?.let { money(it) } ?: "unknown") + (g.incomePerDayMillions?.let { " (${if (it >= 0) "+" else "-"}${local.solwatch.app.watch.MoneyText.rate(Math.abs(it))}/day)" } ?: ""),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onOpen = { moneyOpen = !moneyOpen }, expanded = moneyOpen,
                    )
                    DashCard(
                        "score", "Score",
                        // d43: the change may be negative ("\u221240 today"); a second line says which counts moved (operation levels, active craft)
                        g.score?.let { sc ->
                            String.format(Locale.ROOT, "%,d", sc) + (g.scoreBase?.let { b -> " (" + local.solwatch.app.watch.ScoreBreakdown.signedScore(sc - b) + " today)" } ?: "") +
                                (scoreCounts?.let { local.solwatch.app.watch.ScoreBreakdown.text(it, nowMs) }?.let { "\n$it" } ?: "")
                        } ?: (if (reading) readingText else "unknown"),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onOpen = { scoreOpen = !scoreOpen }, expanded = scoreOpen,
                    )
                }
            }
        }

        if (scoreOpen) cards["scoredetails"] = {
            // d44: "how score works", full width under the Money and Score row like the Money details
            item(key = "scoredetails") {
                Card(Modifier.fillMaxWidth().clickable { scoreOpen = false }) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val parts = local.solwatch.app.watch.ScoreParts.lines(scoreParts)
                        val total = local.solwatch.app.watch.ScoreParts.total(parts)
                        Text("How your score is made", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        parts.forEach { l ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(l.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(l.detail, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(l.points?.let { String.format(Locale.ROOT, "%,d", it) } ?: "\u2013", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (total != null) {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text("Total of the parts", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text(String.format(Locale.ROOT, "%,d", total), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                            g.score?.let { sc ->
                                val gap = sc - total
                                Text(
                                    if (gap == 0L) "Matches the game's score exactly." else "The game's score is " + String.format(Locale.ROOT, "%,d", sc) + ", " + String.format(Locale.ROOT, "%,d", Math.abs(gap)) + (if (gap > 0) " more" else " less") + " than the parts (a part is new to us or a count is late).",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        } else Text("Some parts have not been read yet; they fill in as the app reads the game.", style = MaterialTheme.typography.bodySmall)
                        Text("Fleet ships count while flying too. The score can fall when levels are lost.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        if (moneyOpen) cards["moneydetails"] = {
            // full width under the Money and Score row, so the Score card does not stretch with it
            item(key = "moneydetails") {
                Card(Modifier.fillMaxWidth().clickable { moneyOpen = false }) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { MoneyDetails(g, taxDeal, rates, nowMs) }
                }
            }
        }

        cards["breakins"] = {
            // moved from the Calendar in d20; the UEG standing line is left out here (the Faction standing card shows UEG)
            val lines = glanceLines(glanceJson, ownNowDay(Graph.calendar.value, nowMs)).filterNot { it.startsWith("UEG standing") }
            if (lines.isNotEmpty() && !breakInsDone(glanceJson, ownNowDay(Graph.calendar.value, nowMs))) item(key = "breakins") {
                DashCard("breakins", "Break-ins", "", summaryContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
                })
            }
        }

        val recentCard: @Composable (Modifier, Boolean) -> Unit = { mod, half ->
            run {
                // d33: the list length is the Settings choice (5 or 10); the newest alert is the one-line summary. Urgent ones are in the warning colour.
                val shown = recent.take(local.solwatch.app.watch.RecentCount.load(context))
                DashCard(
                    "recent", "Recent alerts",
                    modifier = mod, oneLine = shown.isEmpty(), summary =
                    if (shown.isEmpty()) (if (half) "none yet" else "No alerts yet.") else shown.first().alert.title + ", " + TimeText.happened(shown.first().alert.realMs, nowMs),
                    // d36: a tap on the card or on a row opens that alert's full text; "Open Alerts" goes to Earlier
                    onOpen = { shown.firstOrNull()?.let { Graph.alertView.value = listOf(it.alert.key) } ?: onOpen(Route(Tab.TIMELINE, TimelineView.PAST)) },
                    details = if (shown.size > 1) ({
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            shown.forEach {
                                val urgent = it.alert.priority == local.solwatch.app.watch.Priority.URGENT
                                Row(Modifier.fillMaxWidth().clickable { Graph.alertView.value = listOf(it.alert.key) }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AlertBadge(it.alert, 22.dp) // d39/d40: the badge of whoever the alert is about (nothing when it names no one)
                                    Text(
                                        it.alert.title + ", " + TimeText.happened(it.alert.realMs, nowMs),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (urgent) MaterialTheme.colorScheme.error else Color.Unspecified,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            Text("Open Alerts", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().clickable { onOpen(Route(Tab.TIMELINE, TimelineView.PAST)) }.padding(vertical = 3.dp))
                        }
                    }) else null,
                )
            }
        }
        cards["recent"] = { item { recentCard(Modifier.fillMaxWidth(), false) } }
        cards["intel"] = {
            item(key = "intel") {
                val hc = local.solwatch.app.watch.Intel.homeCard(intelView, nowMs)
                DashCard(
                    "intel", "Intel", modifier = Modifier.fillMaxWidth(), summary = hc.summary,
                    onOpen = { onOpenIntel?.invoke() },
                    details = if (hc.rows.isNotEmpty()) ({
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            hc.rows.forEach { r ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OneBadge(local.solwatch.app.watch.Who.Ref.Company(r.company), 24.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(local.solwatch.app.watch.Intel.title(r), style = MaterialTheme.typography.titleSmall)
                                        Text(local.solwatch.app.watch.Intel.lead(r), style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                        Text(local.solwatch.app.watch.Intel.status(if (r.extra == "dark" || r.place.contains("\u2192") || r.text.contains(" to ")) "move" else "build", r, nowMs), style = MaterialTheme.typography.bodyMedium)
                                        if (r.units.isNotEmpty()) Text(r.units, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                            Text("Open Intel", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().clickable { onOpenIntel?.invoke() })
                        }
                    }) else null,
                )
            }
        }
        // d9: two half-width cards next to each other (in the shown order) share one row; a lone half-width card stays full width
        val halfCards = mapOf("coming" to comingCard, "recent" to recentCard, "needs" to needsCard)
        local.solwatch.app.watch.DashLayout.rows(layout).forEach { row ->
            if (row.size == 2 && row.all { halfCards[it] != null }) {
                item(key = "pair-" + row.joinToString("-")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        row.forEach { halfCards.getValue(it).invoke(Modifier.weight(1f).fillMaxHeight(), true) }
                    }
                }
            } else row.forEach { id ->
                cards[id]?.invoke(this)
                if (id == "moneystatus") { cards["moneydetails"]?.invoke(this); cards["scoredetails"]?.invoke(this) }
            }
        }
    }
    }
}


/** d22: pull down on Home to wake the watcher, like the widget's Refresh button (same 30 s guard: extra pulls only redraw). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun HomePullRefresh(content: @Composable () -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            val now = System.currentTimeMillis()
            if (local.solwatch.app.watch.RefreshGate.accepts(now, homePullMs)) { homePullMs = now; Graph.wakeWatcher?.invoke() }
            refreshing = true
            scope.launch { kotlinx.coroutines.delay(1500); refreshing = false }
        },
    ) { content() }
}

private var homePullMs = 0L
