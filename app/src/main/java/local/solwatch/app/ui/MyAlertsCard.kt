package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.MyAlertsEngine
import local.solwatch.app.watch.MyChoices
import local.solwatch.app.watch.MyNames
import local.solwatch.app.watch.MyRule
import local.solwatch.app.watch.NotifyLevel

/** Settings, Notify, My alerts: the user's own lines to watch. List, switch, edit, delete, add. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyAlertsCard() {
    val context = LocalContext.current
    val rules by Graph.myRulesState
    val status by Graph.myAlertStatus
    val choices by Graph.myChoices
    var editing by remember { mutableStateOf<MyRule?>(null) }
    var isNew by remember { mutableStateOf(false) }
    val describer = remember { MyAlertsEngine() }
    val names = MyNames(choices.places, choices.goods)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Your own alerts, on top of the app's. Each fires once when its line is crossed, and again only after the value has gone back past it. " +
                "They are checked after every turn from reads the app makes anyway, so they add no data. A rule that is already past its line when you add it stays quiet until it crosses again.",
            style = MaterialTheme.typography.bodySmall,
        )
        editing?.let { rule ->
            RuleEditor(rule, isNew, choices, onCancel = { editing = null }) { saved ->
                val list = if (isNew) rules + saved else rules.map { if (it.id == saved.id) saved else it }
                Graph.setMyRules(context, list)
                editing = null
            }
        }
        if (editing == null) {
            Button(onClick = { isNew = true; editing = MyRule(java.util.UUID.randomUUID().toString().take(8), MyRule.MONEY_BELOW, value = 0.0) }) { Text("Add alert") }
        }
        if (rules.isEmpty() && editing == null) Text("No rules yet.", style = MaterialTheme.typography.bodyMedium)
        rules.forEach { r ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(describer.describe(r, names), style = MaterialTheme.typography.titleSmall)
                            Text(status[r.id] ?: "Waiting for the first read", style = MaterialTheme.typography.bodySmall)
                            Text("Level: ${r.level.label}", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = r.on, onCheckedChange = { on -> Graph.setMyRules(context, rules.map { if (it.id == r.id) it.copy(on = on) else it }) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { isNew = false; editing = r }) { Text("Edit") }
                        TextButton(onClick = { Graph.setMyRules(context, rules.filter { it.id != r.id }) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleEditor(start: MyRule, isNew: Boolean, choices: MyChoices, onCancel: () -> Unit, onSave: (MyRule) -> Unit) {
    var kind by remember { mutableStateOf(start.kind) }
    var valueText by remember { mutableStateOf(if (isNew) "" else numText(start.value)) }
    var good by remember { mutableStateOf(start.good) }
    var place by remember { mutableStateOf(start.place) }
    var level by remember { mutableStateOf(start.level) }
    var problem by remember { mutableStateOf<String?>(null) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (isNew) "New alert" else "Edit alert", style = MaterialTheme.typography.titleMedium)
            Text("Kind", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MyRule.KINDS.forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k; problem = null }, label = { Text(MyRule.kindLabel(k)) })
                }
            }
            if (kind == MyRule.STOCK_HOURS) {
                Text("Our stocks, from the Industry check", style = MaterialTheme.typography.bodySmall)
                Picker(
                    "Good (type to narrow it down)", choices.stockPlaces.keys.map { it to (choices.goods[it] ?: it) }.sortedBy { it.second },
                    good, { good = it; place = "" },
                    detail = { id -> val n = choices.stockPlaces[id]?.size ?: 0; "$n ${if (n == 1) "place" else "places"}" },
                )
                if (good.isNotEmpty()) {
                    Picker(
                        "Place (type to narrow it down)", (choices.stockPlaces[good] ?: emptyList()).map { it to (choices.places[it] ?: it) }.sortedBy { it.second },
                        place, { place = it },
                    )
                }
            }
            if (kind == MyRule.SUPPLIES_HOURS) {
                Text("Our crewed places, from the Company check", style = MaterialTheme.typography.bodySmall)
                Picker("Place (type to narrow it down)", choices.crewPlaces.map { it to (choices.places[it] ?: it) }.sortedBy { it.second }, place, { place = it })
            }
            OutlinedTextField(
                value = valueText, onValueChange = { valueText = it; problem = null },
                label = { Text(MyRule.valueLabel(kind)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Text("Level", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(NotifyLevel.LOUD, NotifyLevel.GENTLE, NotifyLevel.SILENT).forEach { l ->
                    FilterChip(selected = level == l, onClick = { level = l }, label = { Text(l.label) })
                }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val v = valueText.trim().replace(',', '.').toDoubleOrNull()
                    when {
                        v == null -> problem = "Type a number for the line."
                        kind == MyRule.STOCK_HOURS && (good.isEmpty() || place.isEmpty()) -> problem = "Pick a good and a place."
                        kind == MyRule.SUPPLIES_HOURS && place.isEmpty() -> problem = "Pick a place."
                        v < 0 && kind != MyRule.MONEY_BELOW && kind != MyRule.MONEY_ABOVE && kind != MyRule.INCOME_BELOW -> problem = "That cannot be below zero."
                        else -> onSave(
                            MyRule(
                                start.id, kind, if (isNew) true else start.on, v,
                                if (kind == MyRule.STOCK_HOURS || kind == MyRule.SUPPLIES_HOURS) place else "",
                                if (kind == MyRule.STOCK_HOURS) good else "", level,
                            ),
                        )
                    }
                }) { Text("Save") }
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

/** A short list to pick from: what is chosen now, a search box, and up to six matches. */
@Composable
private fun Picker(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, detail: (String) -> String = { "" }) {
    var query by remember { mutableStateOf("") }
    val chosen = options.firstOrNull { it.first == selected }?.second ?: selected
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (selected.isNotEmpty()) Text("Chosen: $chosen", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val matches = options.filter { query.isBlank() || it.second.contains(query.trim(), ignoreCase = true) }
        if (options.isEmpty()) {
            Text("Nothing to pick yet: the app has not read this part of the game. Keep watching for a few minutes.", style = MaterialTheme.typography.bodySmall)
        }
        matches.take(6).forEach { (id, name) ->
            TextButton(onClick = { onSelect(id); query = "" }) {
                Text(name + detail(id).let { if (it.isEmpty()) "" else "  ($it)" })
            }
        }
        if (matches.size > 6) Text("${matches.size - 6} more: keep typing", style = MaterialTheme.typography.bodySmall)
    }
}

private fun numText(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
