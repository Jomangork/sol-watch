package local.solwatch.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.solwatch.app.service.Draft
import local.solwatch.app.service.EmblemDesk
import local.solwatch.app.watch.EmblemArt
import local.solwatch.app.watch.EmblemBook
import local.solwatch.app.watch.EmblemDesign
import local.solwatch.app.watch.EmblemFolders

/** The game shows emblems on a dark page, so they sit on this colour here too, in the light look as well. */
internal val GAME_DARK = Color(0xFF0D121C)
internal const val PASTE_HELP = "In the game, open an emblem, tap Paste code, paste it, then tap Load."
private const val EMPTY_NOTE = "The emblem is empty. Draw or choose something first."
private val TABS = listOf("Start", "Shape", "Pattern", "Symbol", "Colour")

/**
 * The Emblem builder (the design notes, builds 1 to 4): pick a shape, pattern, symbol and colours, then copy the game's code.
 * The emblem is always on top and Save and Copy always at the bottom; only the choices scroll.
 */
@Composable
fun EmblemScreen(padding: PaddingValues, backTo: String? = null, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val art = remember { EmblemDesk.art(context) }
    if (art == null) return TopList(padding) {
        item { PageTitle("Emblem builder", backTo, onBack) }
        item { Text("The emblem parts are missing from this version of the app.") }
    }
    var mine by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var colouring by rememberSaveable { mutableStateOf(false) }
    val onCustom = { colouring = true }
    when {
        colouring -> {
            BackHandler { colouring = false }
            CustomScreen(
                padding, art, remember(EmblemDesk.draft) { EmblemDesk.pixels(art) }, EmblemDesk.custom(art), if (editing) "Edit pixels" else "the builder",
                { EmblemDesk.setLook(context, EmblemDesk.draft.palette, it) },
            ) { colouring = false }
        }
        mine -> MyEmblems(padding, art) { mine = false }
        editing -> PixelScreen(padding, art, onCustom) { editing = false }
        else -> Build(padding, art, backTo, onBack, onEdit = { editing = true }, onCustom) { mine = true }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Build(padding: PaddingValues, art: EmblemArt, backTo: String?, onBack: () -> Unit, onEdit: () -> Unit, onCustom: () -> Unit, onMine: () -> Unit) {
    val context = LocalContext.current
    val draft = EmblemDesk.draft
    val design = draft.design
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var naming by rememberSaveable { mutableStateOf(false) }
    // a line about the last Save or Copy; it goes away with the next change of the design or drawing (not of the draft: saving changes that itself)
    var note by remember(design, draft.drawn) { mutableStateOf<String?>(null) }
    var copied by remember(design, draft.drawn) { mutableStateOf(false) }
    // a choice draws the emblem anew, so it asks before a drawing made by hand is replaced
    var replaceBy by remember { mutableStateOf<EmblemDesign?>(null) }
    val change = { d: EmblemDesign -> if (draft.drawn != null) replaceBy = d else EmblemDesk.set(context, draft.copy(design = d)) }
    val pixels = remember(design, draft.drawn) { EmblemDesk.pixels(art, draft) }

    val look = EmblemDesk.palette(art)
    val custom = EmblemDesk.custom(art)
    val paint = remember(look, custom) { { px: IntArray -> art.inPalette(px, look, custom) } }
    val shown = remember(pixels, paint) { paint(pixels) }

    val header = @Composable {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            // wraps to a second line with very large text, so the title keeps its size
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                if (backTo != null) TextButton(onClick = onBack) { Text("Back to $backTo") }
                Row {
                    TextButton(onClick = { EmblemDesk.undo(context) }, enabled = EmblemDesk.canUndo) { Text("Undo") }
                    TextButton(onClick = onMine) { Text("My emblems") }
                }
            }
            FitText("Emblem builder", 24, Modifier.padding(start = 4.dp, bottom = 8.dp))
        }
    }
    val choices: @Composable ColumnScope.() -> Unit = {
        PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            TABS.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, modifier = Modifier.height(48.dp)) { FitText(t, 14, Modifier.padding(horizontal = 3.dp)) } }
        }
        Box(Modifier.weight(1f)) {
            key(tab) { Choices(tab, art, design, remember(look, custom) { art.swatches(look, custom) }, paint, change) }
            if (copied) Card(
                Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().clickable(onClickLabel = "Close") { copied = false },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), elevation = CardDefaults.cardElevation(6.dp),
            ) {
                Column(Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text("Copied", style = MaterialTheme.typography.titleMedium)
                    Text(PASTE_HELP + if (look == null) "" else " Then choose the $look colours there too. They are only for your company logo.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Footer(art, design, shown, draft.drawn != null, look == null, note, onSilver = { change(design.copy(rim = 'G')) }, onEdit = onEdit, onSave = {
            val open = EmblemDesk.saved.firstOrNull { it.id == draft.openId }
            when {
                pixels.all { it == 0 } -> note = EMPTY_NOTE
                open != null && EmblemDesk.isSavedAs(art, open) -> note = "Already saved as ${open.name}."
                else -> naming = true
            }
        }) {
            val code = EmblemDesk.code(art)
            if (code == null) note = EMPTY_NOTE else if (copyCode(context, code)) copied = true else note = "The phone did not accept the copy. Try again."
        }
    }
    BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
        val big = (maxHeight * 0.22f).coerceIn(96.dp, 176.dp)
        // on its side there is no height for everything on top of each other
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxHeight().weight(0.8f).verticalScroll(rememberScrollState())) {
                header()
                Top(shown, draft, 96.dp, Modifier) { change(art.surprise()) }
                LogoColours(art, Modifier.padding(horizontal = 16.dp), onCustom)
            }
            Column(Modifier.fillMaxHeight().weight(1f), content = choices)
        } else Column(Modifier.fillMaxSize()) {
            header()
            Top(shown, draft, big, Modifier) { change(art.surprise()) }
            LogoColours(art, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), onCustom)
            choices()
        }
    }
    replaceBy?.let { d ->
        AlertDialog(
            onDismissRequest = { replaceBy = null },
            title = { Text(if (draft.loaded) "Replace this emblem?" else "Remove your pixel changes?") },
            text = {
                Text(
                    if (draft.loaded) "This emblem was loaded as a picture. Your choice starts a new emblem in its place. Undo brings it back."
                    else "Your choice draws the emblem again without your pixel changes. Undo brings them back.",
                )
            },
            confirmButton = { TextButton(onClick = { replaceBy = null; EmblemDesk.set(context, draft.copy(design = d, drawn = null, loaded = false)) }) { Text(if (draft.loaded) "Replace" else "Remove") } },
            dismissButton = { TextButton(onClick = { replaceBy = null }) { Text("Keep") } },
        )
    }
    if (naming) {
        val open = EmblemDesk.saved.firstOrNull { it.id == draft.openId }
        fun save(name: String, asNew: Boolean) {
            naming = false
            val ok = EmblemDesk.save(context, name, asNew)
            note = if (ok) "Saved as ${EmblemBook.name(name)}. Find it under My emblems" + (if (look == null) "." else ", in ${EmblemDesk.folders[EmblemFolders.LOGO]}.") else "Not saved. Try again."
        }
        NameDialog(
            if (open == null) "Name your emblem" else "Save your changes", open?.name ?: if (draft.loaded) "My emblem" else art.nameFor(design), if (open == null) "Save" else "Update it",
            onDone = { save(it, false) }, other = if (open == null) null else "Save as copy" to { save(it, true) },
        ) { naming = false }
    }
}

/** The emblem on the game's dark colour, large (drag to move the symbol) and in the three sizes the game uses. */
@Composable
private fun Top(pixels: IntArray, draft: Draft, big: Dp, modifier: Modifier, onSurprise: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().background(GAME_DARK).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Emblem(
            pixels, big,
            Modifier.pointerInput(Unit) {
                var from = EmblemDesign()
                var total = Offset.Zero
                var first = true
                detectDragGestures(onDragStart = { from = EmblemDesk.draft.design; total = Offset.Zero; first = true }) { event, by ->
                    event.consume()
                    total += by
                    if (EmblemDesk.draft.drawn != null || from.sym.isEmpty() && from.text.isEmpty()) return@detectDragGestures
                    val cell = size.width / EmblemArt.SIZE.toFloat()
                    val now = EmblemDesk.draft
                    val next = now.copy(design = now.design.moved(from.dx + Math.round(total.x / cell), from.dy + Math.round(total.y / cell)))
                    if (next != now) { EmblemDesk.set(context, next, undo = first); first = false }
                }
            },
            if (draft.drawn != null) "Your emblem, drawn by hand." else "Your emblem. Drag to move the symbol, or use the Move buttons under Symbol.",
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                listOf(48.dp, 32.dp, 16.dp).forEach { Emblem(pixels, it) }
            }
            Text("Sizes in the game", color = Color(0xFFA9B4C8), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = onSurprise,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            ) { Text("Surprise me", maxLines = 1) }
        }
    }
}

@Composable
private fun Footer(art: EmblemArt, design: EmblemDesign, pixels: IntArray, drawn: Boolean, standard: Boolean, note: String?, onSilver: () -> Unit, onEdit: () -> Unit, onSave: () -> Unit, onCopy: () -> Unit) {
    val dark = remember(pixels) { art.darkEdge(pixels) }
    val hard = remember(design, drawn) { !drawn && art.hardToSee(design) }
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (dark || hard) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (dark) "The edge is too dark to see in the game."
                    else (if (design.text.isEmpty()) "The symbol is" else "The letters are") + " hard to see against the colour behind.",
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                if (dark && standard && !drawn && design.rim != 'G') TextButton(onClick = onSilver) { Text("Use a silver edge") }
            }
            if (note != null) Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tight = PaddingValues(horizontal = 8.dp)
                OutlinedButton(onClick = onEdit, Modifier.weight(1.2f), contentPadding = tight) { FitText("Edit pixels", 14) }
                OutlinedButton(onClick = onSave, Modifier.weight(0.8f), contentPadding = tight) { FitText("Save", 14) }
                Button(onClick = onCopy, Modifier.weight(1.3f), contentPadding = tight) { FitText("Copy code", 14) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(tab: Int, art: EmblemArt, d: EmblemDesign, swatches: List<EmblemArt.Swatch>, paint: (IntArray) -> IntArray, change: (EmblemDesign) -> Unit) {
    var part by rememberSaveable { mutableStateOf("Edge") }
    val focus = LocalFocusManager.current
    // each choice is shown as the player's own emblem with that one part changed
    fun LazyGridScope.choices(names: List<String>, label: (String) -> String = { it }, chosen: ((String) -> Boolean)?, to: (String) -> EmblemDesign) =
        items(names, key = { it }) { n ->
            val next = to(n)
            Choice(label(n), chosen?.invoke(n), { focus.clearFocus(); change(next) }) { val g = art.grid(next); Emblem(remember(g, paint) { paint(art.pixels(g)) }, 48.dp, Modifier.padding(6.dp)) }
        }
    fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key = "wide:$key", span = { GridItemSpan(maxLineSpan) }) { content() }

    LazyVerticalGrid(
        GridCells.Adaptive(if (tab == 4) 64.dp else 76.dp), Modifier.fillMaxSize(), rememberLazyGridState(), PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (tab) {
            0 -> choices(art.templates.keys.toList(), chosen = null) { art.templates.getValue(it) }
            1 -> choices(art.shapes.keys.toList(), chosen = { it == d.shape }) { d.copy(shape = it) }
            2 -> choices(art.patterns.keys.toList(), chosen = { it == d.back }) { d.copy(back = it) }
            3 -> {
                wide("letters") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = d.text,
                            onValueChange = { v ->
                                val t = EmblemDesign.cleanText(v)
                                if (t != d.text) change(if (d.text.isEmpty()) d.copy(text = t, dx = 0, dy = 0) else d.copy(text = t))
                            },
                            modifier = Modifier.weight(1f), singleLine = true, label = { Text("Letters, numbers") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        )
                        TextButton(onClick = { change(d.copy(text = "")) }, enabled = d.text.isNotEmpty()) { Text("Clear") }
                    }
                }
                wide("move") {
                    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                        Text("Move", Modifier.padding(end = 8.dp))
                        listOf(Triple("←", "left", -1 to 0), Triple("↑", "up", 0 to -1), Triple("↓", "down", 0 to 1), Triple("→", "right", 1 to 0)).forEach { (sign, name, by) ->
                            TextButton(onClick = { change(d.moved(d.dx + by.first, d.dy + by.second)) }, Modifier.semantics { contentDescription = "Move $name" }) { Text(sign, fontSize = 20.sp) }
                        }
                        TextButton(onClick = { change(d.moved(0, 0)) }) { Text("Centre") }
                    }
                }
                art.groups.forEachIndexed { i, (title, names) ->
                    wide(title) { Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall) }
                    choices(if (i == 0) listOf("") + names else names, { if (it.isEmpty()) "No symbol" else EmblemArt.label(it) }, { d.text.isEmpty() && it == d.sym }) { d.copy(sym = it, text = "") }
                }
            }
            else -> {
                // only the parts that show in this emblem, so no colour ever does nothing
                val parts = listOfNotNull(
                    "Edge" to d.rim, "Background" to d.body, ("Pattern" to d.pat).takeIf { d.back != "Plain" },
                    ((if (d.text.isEmpty()) "Symbol" else "Letters") to d.ink).takeIf { d.text.isNotEmpty() || d.sym.isNotEmpty() },
                    ("Detail" to d.second).takeIf { art.usesDetail(d) },
                )
                val on = parts.firstOrNull { it.first == part } ?: parts.first()
                wide("parts") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        parts.forEach { (name, c) -> Choice(name, name == on.first, { part = name }, Modifier.width(88.dp)) { Swatch(swatches.first { it.key == c }) } }
                    }
                }
                wide("hint") { Text("Pick a part above, then its colour here.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(swatches, key = { it.name }) { c ->
                    Choice(c.name, c.key == on.second, {
                        change(when (on.first) {
                            "Edge" -> d.copy(rim = c.key)
                            "Background" -> d.copy(body = c.key)
                            "Pattern" -> d.copy(pat = c.key)
                            "Detail" -> d.copy(second = c.key)
                            else -> d.copy(ink = c.key)
                        })
                    }) { Swatch(c) }
                }
            }
        }
    }
}

/** One tappable choice: a picture with its name under it. [chosen] is null where nothing stays chosen. */
@Composable
private fun Choice(name: String, chosen: Boolean?, onClick: () -> Unit, modifier: Modifier = Modifier, picture: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.background(if (chosen == true) scheme.secondaryContainer else scheme.surfaceVariant, shape)
            .border(2.dp, if (chosen == true) scheme.primary else Color.Transparent, shape)
            .clickable(role = Role.Button, onClick = onClick).semantics { if (chosen != null) selected = chosen }.padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        picture()
        FitText(name, 12, color = if (chosen == true) scheme.onSecondaryContainer else scheme.onSurfaceVariant)
    }
}

@Composable
private fun Swatch(c: EmblemArt.Swatch) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(36.dp).background(Color(c.shown), shape).border(1.dp, Color.Gray, shape))
}

/** One line of text that gets smaller before it is cut off, for narrow places and the phone's large text setting. */
@Composable
internal fun FitText(text: String, size: Int, modifier: Modifier = Modifier, color: Color = Color.Unspecified) = Text(
    text, modifier, color = color, maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
    autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = size.sp, stepSize = 0.5.sp),
)

/** A drawing shown sharp on the game's dark colour. Without [about] it is decoration and screen readers skip it. */
@Composable
internal fun Emblem(pixels: IntArray, size: Dp, modifier: Modifier = Modifier, about: String? = null) {
    val picture = remember(pixels) { Bitmap.createBitmap(pixels, EmblemArt.SIZE, EmblemArt.SIZE, Bitmap.Config.ARGB_8888).asImageBitmap() }
    Box(Modifier.background(GAME_DARK, RoundedCornerShape(6.dp)).then(modifier).then(if (about == null) Modifier.clearAndSetSemantics {} else Modifier)) {
        Image(picture, about, Modifier.size(size), filterQuality = FilterQuality.None)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NameDialog(title: String, start: String, done: String, onDone: (String) -> Unit, other: Pair<String, (String) -> Unit>? = null, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it.take(EmblemBook.MAX_NAME) }, label = { Text("Name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone(name) }),
            )
        },
        confirmButton = {
            FlowRow {
                if (other != null) TextButton(onClick = { other.second(name) }) { Text(other.first) }
                TextButton(onClick = { onDone(name) }) { Text(done) }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

internal fun copyCode(context: Context, code: String, what: String = "Emblem code"): Boolean =
    runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(what, code)) }.isSuccess
