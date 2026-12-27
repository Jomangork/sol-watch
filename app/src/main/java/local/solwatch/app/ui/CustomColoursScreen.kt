package local.solwatch.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.EmblemDesk
import local.solwatch.app.watch.CustomColours
import local.solwatch.app.watch.EmblemArt

/** Said wherever a look can be chosen. */
internal const val LOGO_ONLY = "Only for your company logo. Alliance, fleet and ground forces emblems can only use Classic, the standard colours."

/** The look of the emblem on the desk: a button that goes through the game's colour sets, and what each is for. [before]: buttons that share its line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogoColours(art: EmblemArt, modifier: Modifier = Modifier, onCustom: () -> Unit, before: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val look = EmblemDesk.palette(art)
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            before()
            if (EmblemDesk.canBeLogo) OutlinedButton(
                onClick = { EmblemDesk.setLook(context, art.looks.let { it[(it.indexOf(look) + 1) % it.size] }) },
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) { Text("Colours: ${look ?: "Classic"}") }
            if (look == CustomColours.NAME) OutlinedButton(onClick = onCustom) { Text("Change colours") }
        }
        Text(
            when {
                !EmblemDesk.canBeLogo -> "Colours: Classic, the standard colours. Only your company logo can use others; alliance, fleet and ground forces emblems cannot."
                look == null -> "The standard colours, for every emblem. The others are only for your company logo."
                else -> LOGO_ONLY
            },
            style = MaterialTheme.typography.bodySmall, color = if (look == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
    }
}

/** The 15 Custom colours of one company logo in the game's order, seen on its drawing [drawing]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomScreen(padding: PaddingValues, art: EmblemArt, drawing: IntArray, colours: List<Int>, backTo: String, onChange: (List<Int>) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val game = remember { EmblemDesk.gameCustom() }
    val start = game ?: art.classic
    val used = remember(drawing) { drawing.toSet().let { px -> art.classic.map { it in px } } }
    var changing by rememberSaveable { mutableStateOf<Int?>(null) }
    var note by remember(colours) { mutableStateOf<String?>(null) }
    fun copy(text: String, said: String) { note = if (copyCode(context, text, "Colour code")) said else "The phone did not accept the copy. Try again." }
    TopList(padding) {
        item { PageTitle("Custom colours", backTo, onBack) }
        item(key = "top") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val px = remember(drawing, colours) { art.inPalette(drawing, CustomColours.NAME, colours) }
                Row(
                    Modifier.fillMaxWidth().background(GAME_DARK, RoundedCornerShape(10.dp)).padding(12.dp),
                    Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) { listOf(112.dp, 48.dp, 32.dp, 16.dp).forEach { Emblem(px, it) } }
                Text(LOGO_ONLY, color = MaterialTheme.colorScheme.primary)
                Text("In the game, choose Custom for your logo and enter these 15 colours in the same order. The emblem code itself stays the same.")
                Text(
                    when {
                        colours == game -> "These are the colours your logo has in the game now."
                        colours == start -> "The game has not sent custom colours for your logo, so these are the Classic ones to start from."
                        else -> "These belong to this logo only. The game does not know them until you enter them there."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { copy(CustomColours.write(colours), "All 15 are copied, in order.") }) { Text("Copy all 15") }
                    OutlinedButton(onClick = {
                        val new = CustomColours.all(pasted(context))
                        if (new == null) note = "Copy exactly 15 colour codes first, like #ff8a3d, in the order of the swatches." else onChange(new)
                    }) { Text("Paste 15") }
                    if (colours != start) TextButton(onClick = { onChange(start) }) { Text(if (game != null) "Use the game's colours" else "Back to Classic") }
                }
                note?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        }
        colours.forEachIndexed { i, c ->
            item(key = "c$i") {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", Modifier.widthIn(min = 22.dp), style = MaterialTheme.typography.titleMedium)
                        Swatch(c)
                        Column {
                            Text(CustomColours.hex(c))
                            if (!used[i]) Text("not in this logo", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row {
                        TextButton(onClick = { copy(CustomColours.hex(c), "Colour ${i + 1} is copied.") }, Modifier.semantics { contentDescription = "Copy colour ${i + 1}" }) { Text("Copy") }
                        TextButton(onClick = { changing = i }, Modifier.semantics { contentDescription = "Change colour ${i + 1}" }) { Text("Change") }
                    }
                }
            }
        }
    }
    changing?.let { i ->
        var typed by rememberSaveable { mutableStateOf(CustomColours.hex(colours[i])) }
        val new = CustomColours.one(typed)
        AlertDialog(
            onDismissRequest = { changing = null },
            title = { Text("Colour ${i + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Swatch(new ?: 0)
                        OutlinedTextField(
                            typed, { typed = it.take(9) }, Modifier.weight(1f), label = { Text("Colour code") }, singleLine = true, isError = new == null,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        )
                    }
                    if (new == null) Text("A colour code is 6 numbers or letters from A to F, like ff8a3d.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    else Emblem(remember(new) { art.inPalette(drawing, CustomColours.NAME, colours.toMutableList().also { it[i] = new }) }, 96.dp, Modifier.padding(6.dp))
                }
            },
            confirmButton = { TextButton(onClick = { new?.let { n -> onChange(colours.toMutableList().also { it[i] = n }) }; changing = null }, enabled = new != null) { Text("Use it") } },
            dismissButton = { TextButton(onClick = { changing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Swatch(c: Int) = Box(Modifier.size(36.dp).background(Color(c), RoundedCornerShape(7.dp)).border(1.dp, Color.Gray, RoundedCornerShape(7.dp)))
