package local.solwatch.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.solwatch.app.service.EmblemDesk
import local.solwatch.app.watch.CustomColours
import local.solwatch.app.watch.EmblemArt
import local.solwatch.app.watch.EmblemBook
import local.solwatch.app.watch.EmblemDesign
import local.solwatch.app.watch.EmblemFolders
import local.solwatch.app.watch.Logo
import local.solwatch.app.watch.SavedEmblem

private const val NO_COPY = "The phone did not accept the copy. Try again."

/** The window that is open over the list, and the emblem or folder it is about. */
private enum class Ask { RENAME, DELETE, MOVE, NUMBER, COLOURS }

/** The saved emblems in their folders (the design notes, builds 1, 2 and 4). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MyEmblems(padding: PaddingValues, art: EmblemArt, onBack: () -> Unit) {
    val context = LocalContext.current
    val saved = EmblemDesk.saved
    val folders = EmblemDesk.folders
    var folder by rememberSaveable { mutableStateOf<String?>(null) } // null = all of them
    var ask by rememberSaveable { mutableStateOf<Ask?>(null) }
    var askId by rememberSaveable { mutableStateOf<String?>(null) }
    var menuId by remember { mutableStateOf<String?>(null) }
    var copiedId by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var colouring by rememberSaveable { mutableStateOf(false) }
    val custom = EmblemDesk.gameColours(art)
    BackHandler { if (colouring) colouring = false else if (comparing) comparing = false else if (picking) picking = false else onBack() }

    if (comparing) return Comparison(padding, art, saved.filter { it.id in picked }, custom) { comparing = false }
    if (colouring) saved.firstOrNull { it.id == askId }?.let { e ->
        return CustomScreen(padding, art, remember(e.id) { art.pixels(e) }, e.custom ?: custom, "My emblems", { EmblemDesk.change(context, e.copy(custom = it)) }) { colouring = false }
    }
    val here = if (folder == null) saved else saved.filter { it.folder == folder }
    fun done(ok: Boolean, said: String?) { problem = if (ok) null else "That was not stored. Try again."; note = if (ok) said else null; ask = null }

    TopList(padding) {
        item { PageTitle("My emblems", "the builder", onBack) }
        item(key = "top") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (picking) {
                        Button(onClick = { comparing = true }, enabled = saved.count { it.id in picked } >= 2) { Text("Show side by side") }
                        TextButton(onClick = { picking = false }) { Text("Cancel") }
                    } else {
                        OutlinedButton(onClick = { loading = true; note = null }) { Text("Load a code") }
                        OutlinedButton(onClick = { picking = true; picked = emptyList(); note = null }, enabled = saved.size >= 2) { Text("Compare") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(folder == null, { folder = null; note = null }, { Text("All (${saved.size})") })
                    folders.forEach { (id, name) -> FilterChip(folder == id, { folder = id; note = null }, { Text("$name (${saved.count { it.folder == id }})") }) }
                }
                if (folder != null && !picking) TextButton(onClick = { naming = true }) { Text("Rename folder") }
                note?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium) }
                problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
                Text(
                    when {
                        picking -> "Tick two or more emblems."
                        saved.isEmpty() -> "Nothing saved yet. Make an emblem and tap Save, or load a code from the game."
                        here.isEmpty() -> "This folder is empty. Under All, tap More on an emblem, then Move to folder."
                        folder == EmblemFolders.LOGO -> "Only your company logo can use colours other than Classic, the standard ones: tap More, then Logo colours. Alliance, fleet and ground forces emblems cannot."
                        else -> "Saved on this phone. To keep them safe, save a backup in Settings: they are in that file too."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        here.forEach { e ->
            item(key = e.id) {
                val on = e.id in picked
                Card(if (picking) Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { picked = if (on) picked - e.id else picked + e.id } else Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (picking) Checkbox(on, null)
                            Emblem(remember(e, custom) { art.shown(e, custom) }, 56.dp, Modifier.padding(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name, style = MaterialTheme.typography.titleMedium)
                                val about = listOfNotNull(
                                    folders[e.folder].takeIf { folder == null }, art.paletteOf(e)?.let { "$it colours" }, if (e.design == null) "loaded from a code" else null,
                                ).joinToString(", ").replaceFirstChar { it.uppercaseChar() }
                                if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!picking) FlowRow {
                            TextButton(onClick = { EmblemDesk.open(context, e); onBack() }) { Text("Open") }
                            TextButton(onClick = { note = null; if (copyCode(context, art.code(e))) copiedId = e.id else problem = NO_COPY }) { Text("Copy code") }
                            Box {
                                TextButton(onClick = { menuId = e.id }) { Text("More") }
                                DropdownMenu(menuId == e.id, { menuId = null }) {
                                    listOfNotNull(
                                        "Number" to Ask.NUMBER, "Move to folder" to Ask.MOVE, ("Logo colours" to Ask.COLOURS).takeIf { e.folder == EmblemFolders.LOGO },
                                        ("Custom colours" to null).takeIf { art.paletteOf(e) == CustomColours.NAME },
                                        "Rename" to Ask.RENAME, "Delete" to Ask.DELETE,
                                    ).forEach { (t, a) -> DropdownMenuItem({ Text(t) }, { menuId = null; note = null; askId = e.id; ask = a; if (a == null) colouring = true }) }
                                }
                            }
                        }
                        if (copiedId == e.id && !picking) Text(
                            "Copied. $PASTE_HELP" + (art.paletteOf(e)?.let { " Then choose the $it colours there too. They are only for your company logo." } ?: ""),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
    if (loading) LoadDialog(art, onSave = { code, name ->
        loading = false
        done(EmblemDesk.load(context, name, code, folder), "Saved as ${EmblemBook.name(name)}.")
    }) { loading = false }
    folder?.takeIf { naming }?.let { id -> FolderDialog(folders, id, { EmblemDesk.nameFolder(context, id, it); note = null; naming = false }) { naming = false } }
    val e = saved.firstOrNull { it.id == askId } ?: return
    val close = { ask = null }
    when (ask) {
        null -> Unit
        Ask.RENAME -> NameDialog("Rename emblem", e.name, "Rename", onDone = { done(EmblemDesk.rename(context, e, it), null) }, onCancel = close)
        Ask.DELETE -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Delete ${e.name}?") },
            text = { Text("It is removed from My emblems. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { done(EmblemDesk.delete(context, e), null) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
        Ask.MOVE -> PickDialog("Move ${e.name}", listOf(null to "No folder") + folders.toList(), e.folder, "Only emblems in ${folders[EmblemFolders.LOGO]} can show other colours than Classic, the standard ones.", onPick = { to ->
            done(EmblemDesk.change(context, e.copy(folder = to)), if (to == null) "${e.name} is in no folder now." else "${e.name} is in ${folders[to]} now.")
        }, onCancel = close)
        Ask.COLOURS -> PickDialog(
            "Logo colours", art.looks.map { it to (it ?: "Classic (standard)") }, art.paletteOf(e),
            "$LOGO_ONLY\n\nThe code stays the same: choose the same colours for your logo in the game too. Custom is 15 colours of your own for this logo.", { Emblem(remember(e, it) { art.inPalette(art.pixels(e), it, e.custom ?: custom) }, 48.dp, Modifier.padding(4.dp)) },
            { done(EmblemDesk.change(context, e.copy(palette = it, custom = if (it == CustomColours.NAME) e.custom ?: custom else e.custom)), null); if (it == CustomColours.NAME) colouring = true }, close,
        )
        Ask.NUMBER -> NumberDialog(art, e, close)
    }
}

/** A list with one choice; tapping a line chooses it. */
@Composable
private fun PickDialog(
    title: String, choices: List<Pair<String?, String>>, now: String?, help: String? = null, picture: (@Composable (String?) -> Unit)? = null,
    onPick: (String?) -> Unit, onCancel: () -> Unit,
) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (help != null) Text(help, Modifier.padding(bottom = 8.dp))
            choices.forEach { (id, name) ->
                Row(
                    Modifier.fillMaxWidth().selectable(id == now, role = Role.RadioButton) { onPick(id) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(id == now, null)
                    picture?.invoke(id)
                    Text(name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderDialog(names: Map<String, String>, id: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(names.getValue(id)) }
    val stock = EmblemFolders.STOCK.getValue(id)
    val taken = EmblemFolders.taken(names, id, name.ifBlank { stock })
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Rename folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it.take(EmblemFolders.MAX_NAME) }, label = { Text("Name") }, singleLine = true, isError = taken,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                )
                if (taken) Text("Another folder has that name.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (name != stock) TextButton(onClick = { name = stock }) { Text("Back to \"$stock\"") }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = !taken) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Number my units: the same emblem with 1 or 2 letters or numbers. It stays open after Save, so a set goes quickly. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NumberDialog(art: EmblemArt, e: SavedEmblem, onClose: () -> Unit) {
    val context = LocalContext.current
    val old = e.design?.takeIf { e.code == null }
    val custom = EmblemDesk.gameColours(art)
    val swatches = remember(e, custom) { art.swatches(art.paletteOf(e), e.custom ?: custom) }
    var text by rememberSaveable { mutableStateOf("") }
    var ink by rememberSaveable { mutableStateOf((old?.ink ?: 'W').toString()) }
    var dx by rememberSaveable { mutableIntStateOf(old?.takeIf { it.text.isNotEmpty() }?.dx ?: 0) }
    var dy by rememberSaveable { mutableIntStateOf(old?.takeIf { it.text.isNotEmpty() }?.dy ?: 0) }
    var note by remember(text, ink, dx, dy) { mutableStateOf<String?>(null) }
    val new = remember(e, text, ink, dx, dy) { art.numbered(e, text, ink[0], dx, dy) }
    // "Scouts 7" with an 8 becomes "Scouts 8"
    val name = EmblemBook.name(e.name.removeSuffix(" ${old?.text}").take(EmblemBook.MAX_NAME - 3) + " " + text)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Number ${e.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Emblem(remember(e, new) { art.shown(new ?: e, custom) }, 80.dp, Modifier.padding(6.dp), "The emblem with its number")
                    OutlinedTextField(
                        text, { text = EmblemDesign.cleanText(it) }, Modifier.weight(1f), label = { Text("Number") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    )
                }
                val say = note ?: when {
                    text.isEmpty() -> if (old != null) "Type 1 or 2 letters or numbers. They take the place of the symbol." else "Type 1 or 2 letters or numbers. They are drawn over the middle."
                    new == null -> "That is one colour too many for a code. Pick a colour the emblem already has."
                    art.hardToRead(e, text, ink[0], dx, dy, custom) -> "Hard to see against the colour behind. Try another colour."
                    else -> null
                }
                if (say != null) Text(say, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                FlowRow {
                    swatches.forEach { c ->
                        val on = ink == c.key.toString()
                        val shape = RoundedCornerShape(8.dp)
                        Box(
                            Modifier.size(44.dp).border(3.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, shape).clickable(role = Role.Button) { ink = c.key.toString() }
                                .semantics { contentDescription = c.name; selected = on }.padding(6.dp)
                                .background(Color(c.shown), RoundedCornerShape(5.dp)).border(1.dp, Color.Gray, RoundedCornerShape(5.dp)),
                        )
                    }
                }
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    Text("Move")
                    listOf(Triple("←", "left", -1 to 0), Triple("↑", "up", 0 to -1), Triple("↓", "down", 0 to 1), Triple("→", "right", 1 to 0)).forEach { (sign, way, by) ->
                        TextButton(onClick = {
                            dx = (dx + by.first).coerceIn(-EmblemDesign.MOVE, EmblemDesign.MOVE); dy = (dy + by.second).coerceIn(-EmblemDesign.MOVE, EmblemDesign.MOVE)
                        }, Modifier.width(48.dp).semantics { contentDescription = "Move $way" }, contentPadding = PaddingValues(0.dp)) { Text(sign, fontSize = 20.sp) }
                    }
                }
            }
        },
        confirmButton = {
            FlowRow {
                TextButton(onClick = onClose) { Text("Close") }
                TextButton(onClick = { new?.let { note = if (copyCode(context, art.code(it))) "Copied. $PASTE_HELP" else NO_COPY } }, enabled = new != null) { Text("Copy code") }
                TextButton(onClick = {
                    val n = new ?: return@TextButton
                    val twin = EmblemDesk.saved.firstOrNull { art.pixels(it).contentEquals(art.pixels(n)) }
                    note = when {
                        twin != null -> "You already have this one: ${twin.name}."
                        EmblemDesk.addNew(context, n.copy(name = name)) -> "Saved as $name. Type the next one, or tap Close."
                        else -> "Not saved. Try again."
                    }
                }, enabled = new != null) { Text("Save") }
            }
        },
    )
}

/** The ticked emblems next to each other, large and in the game's sizes, on the game's dark colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Comparison(padding: PaddingValues, art: EmblemArt, items: List<SavedEmblem>, custom: List<Int>, onBack: () -> Unit) = TopList(padding) {
    item { PageTitle("Compare", "My emblems", onBack) }
    item(key = "all") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { e ->
                Column(Modifier.width(156.dp).background(GAME_DARK, RoundedCornerShape(10.dp)).padding(10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    val px = remember(e, custom) { art.shown(e, custom) }
                    Emblem(px, 112.dp)
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { listOf(48.dp, 32.dp, 16.dp).forEach { Emblem(px, it) } }
                    Text(e.name, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Paste a code from the game, see what it is, name it and save it. A damaged code or one that is already saved says so. */
@Composable
private fun LoadDialog(art: EmblemArt, onSave: (code: String, name: String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("Loaded emblem") }
    var empty by remember(text) { mutableStateOf(false) }
    val (code, wrong) = remember(text) { if (text.isBlank()) null to null else Logo.checked(text) }
    val pixels = remember(code) { code?.let { Logo.decode(it) }?.pixels() }
    val twin = remember(pixels, EmblemDesk.saved) { pixels?.let { p -> EmblemDesk.saved.firstOrNull { art.pixels(it).contentEquals(p) } } }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Load a code") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("In the game, open an emblem and tap Copy code. Then tap Paste here.")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text, { text = it.take(MAX_PASTE) }, Modifier.weight(1f), label = { Text("Code") }, singleLine = true, isError = wrong != null,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    )
                    TextButton(onClick = { pasted(context).let { if (it.isBlank()) { empty = true } else text = it.take(MAX_PASTE) } }) { Text("Paste") }
                }
                val say = if (empty) "There is no text to paste. Copy the code first." else wrong ?: twin?.let { "You already have this one: ${it.name}." }
                if (say != null) Text(say, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (pixels != null) Emblem(pixels, 96.dp, Modifier.padding(6.dp), "The emblem in this code")
                if (pixels != null && !art.gameTakes(pixels)) Text("The game refuses codes with these colours. For a logo, custom colours are set in the game's own swatches, not in the code.")
                if (pixels != null && twin == null) OutlinedTextField(
                    name, { name = it.take(EmblemBook.MAX_NAME) }, label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                )
            }
        },
        confirmButton = { TextButton(onClick = { code?.let { onSave(it, name) } }, enabled = code != null && twin == null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

private const val MAX_PASTE = 4000

internal fun pasted(context: Context): String = runCatching {
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}.getOrNull().orEmpty()
