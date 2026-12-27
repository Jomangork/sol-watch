package local.solwatch.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.EmblemDesk
import local.solwatch.app.watch.EmblemArt
import local.solwatch.app.watch.PixelTools
import kotlin.math.floor

private const val DRAW = "Draw"
private const val ERASE = "Erase"
private const val FILL = "Fill"
private const val PICK = "Pick"

/**
 * Edit pixels (the design notes, build 3): draws on the emblem on the desk itself, so the builder keeps its one Save and one
 * Copy code. Every stroke is one step of the builder's own Undo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PixelScreen(padding: PaddingValues, art: EmblemArt, onCustom: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val draft = EmblemDesk.draft
    val pixels = remember(draft) { EmblemDesk.pixels(art, draft) }
    var tool by rememberSaveable { mutableStateOf(DRAW) }
    var colour by rememberSaveable { mutableIntStateOf(0xff000000.toInt() or art.rgb('W')) }
    var mirror by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val look = EmblemDesk.palette(art)
    val custom = EmblemDesk.custom(art)
    val shown = remember(pixels, look, custom) { art.inPalette(pixels, look, custom) }
    val usual = remember(look, custom) { art.swatches(look, custom) }
    // colours a loaded emblem brought along; they stay on offer here after their last pixel is gone
    val own = remember { LinkedHashSet<Int>() }
    own += PixelTools.colours(pixels.toList()) - art.classic.toSet()
    BackHandler(onBack = onDone)

    /** Shows [next] unless it has more colours than a code can hold. */
    fun put(next: List<Int>, first: Boolean): Boolean {
        val d = EmblemDesk.draft
        if (next == EmblemDesk.pixels(art, d).toList()) return false
        if (PixelTools.colours(next).size > PixelTools.MAX_COLOURS) {
            note = "The game allows ${PixelTools.MAX_COLOURS} colours in one emblem. Remove one before you add another."
            return false
        }
        note = null
        EmblemDesk.set(context, d.copy(drawn = next), undo = first)
        return true
    }

    val grid: @Composable (Modifier) -> Unit = { m ->
        Canvas(
            m.systemGestureExclusion().background(GAME_DARK).semantics { contentDescription = "Your emblem, 16 by 16 squares. Touch the squares to use the chosen tool." }
                .pointerInput(tool, colour, mirror) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun cell(p: Offset) = floor(p.x * EmblemArt.SIZE / size.width).toInt() to floor(p.y * EmblemArt.SIZE / size.height).toInt()
                        fun now() = EmblemDesk.pixels(art).toList()
                        var last = cell(down.position)
                        val (x, y) = last
                        if (x !in 0 until EmblemArt.SIZE || y !in 0 until EmblemArt.SIZE) return@awaitEachGesture
                        when (tool) {
                            FILL -> put(PixelTools.fill(now(), x, y, colour, mirror), true)
                            PICK -> now()[y * EmblemArt.SIZE + x].let { if (it == 0) note = "That square is empty." else { note = null; colour = it; tool = DRAW } }
                            else -> {
                                val ink = if (tool == ERASE) 0 else colour
                                var first = !put(PixelTools.paint(now(), listOf(last), ink, mirror), true)
                                while (true) {
                                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    c.consume()
                                    // with the points between two reports, and the one where the finger lifts, so a quick stroke is whole
                                    val way = (c.historical.map { it.position } + c.position).map(::cell)
                                    val cells = (listOf(last) + way).zipWithNext { p, q -> PixelTools.line(p, q) }.flatten()
                                    if (way.any { it != last } && put(PixelTools.paint(now(), cells, ink, mirror), first)) first = false
                                    last = way.last()
                                    if (!c.pressed) break
                                }
                            }
                        }
                    }
                },
        ) {
            val s = size.width / EmblemArt.SIZE
            shown.forEachIndexed { i, c -> if (c != 0) drawRect(Color(c), Offset(i % EmblemArt.SIZE * s, i / EmblemArt.SIZE * s), Size(s, s)) }
            for (i in 0..EmblemArt.SIZE) {
                val line = Color.White.copy(alpha = if (i == EmblemArt.SIZE / 2) 0.5f else 0.16f)
                drawLine(line, Offset(i * s, 0f), Offset(i * s, size.height), 1.dp.toPx())
                drawLine(line, Offset(0f, i * s), Offset(size.width, i * s), 1.dp.toPx())
            }
        }
    }
    val header = @Composable {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            FitText("Edit pixels", 24)
            Button(onClick = onDone) { Text("Done") }
        }
    }
    val tools = @Composable {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            note?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            LogoColours(art, onCustom = onCustom) {
                OutlinedButton(onClick = { note = null; EmblemDesk.undo(context) }, enabled = EmblemDesk.canUndo) { Text("Undo") }
                // no question first: it is one step of Undo
                OutlinedButton(onClick = { put(List(pixels.size) { 0 }, true); if (tool != FILL) tool = DRAW }, enabled = pixels.any { it != 0 }) { Text("Clear") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DRAW, ERASE, FILL).forEach { t -> FilterChip(tool == t, { tool = t; note = null }, { Text(t) }) }
                FilterChip(mirror, { mirror = !mirror }, { Text(if (mirror) "Mirror on" else "Mirror off") })
                FilterChip(tool == PICK, { tool = PICK; note = null }, { Text(PICK) })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                (usual + own.mapIndexed { i, c -> EmblemArt.Swatch(' ', "Own colour ${i + 1}", c, c) }).forEach { s ->
                    val c = s.rgb
                    val on = colour == c
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        Modifier.size(48.dp).border(3.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                            .clickable(role = Role.Button) { colour = c; note = null; if (tool == ERASE || tool == PICK) tool = DRAW }
                            .semantics { contentDescription = s.name; selected = on }.padding(6.dp)
                            .background(Color(s.shown), RoundedCornerShape(6.dp)).border(1.dp, Color.Gray, RoundedCornerShape(6.dp)),
                    )
                }
            }
            Row(Modifier.background(GAME_DARK, RoundedCornerShape(6.dp)).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(48.dp, 32.dp, 16.dp).forEach { Emblem(shown, it) }
                Text("Sizes in the game", color = Color(0xFFA9B4C8), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    // clear of the phone's Back swipe at the sides, or a stroke from the edge inward would leave the page
    val swipe = WindowInsets.systemGestures.asPaddingValues()
    val left = swipe.calculateLeftPadding(LayoutDirection.Ltr) + 4.dp
    val right = swipe.calculateRightPadding(LayoutDirection.Ltr) + 4.dp
    BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
        val high = maxHeight
        val wide = maxWidth
        if (wide > high) Row(Modifier.fillMaxSize()) {
            grid(Modifier.padding(start = maxOf(left, 24.dp), top = 4.dp, bottom = 4.dp).size(minOf(high - 8.dp, wide * 0.5f)))
            Column(Modifier.fillMaxHeight().weight(1f).verticalScroll(rememberScrollState())) { header(); tools() }
        } else {
            val side = minOf(wide - maxOf(left, right, 16.dp) * 2, high * 0.55f)
            Column(Modifier.fillMaxSize()) {
                header()
                grid(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(side))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { tools() }
            }
        }
    }
}
