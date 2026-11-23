package local.solwatch.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.ContractFilter

/**
 * Which new offers on the contract board go into the digest alert. Every ticked filter must pass, so ticking more
 * narrows the digest; nothing ticked lets every offer through. Repair offers have their own alert kinds.
 */
@Composable
fun ContractsCard() {
    val context = LocalContext.current
    val f by Graph.contractFilterState
    fun set(n: ContractFilter) = Graph.setContractFilter(context, n)
    var rewardText by remember(f.minRewardM == null) { mutableStateOf(f.minRewardM?.let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() } ?: "") }

    Section("Contracts digest") {
        Text(
            "Which new offers on the contract board go into the digest alert. Every ticked filter must pass, so ticking more " +
                "narrows it; nothing ticked lets everything through. Levels for these alerts are under Levels by category, Contracts.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.minRewardM != null, onCheckedChange = { on -> if (on) { rewardText = "100"; set(f.copy(minRewardM = 100.0)) } else set(f.copy(minRewardM = null)) })
            Text("Minimum reward")
        }
        if (f.minRewardM != null) {
            OutlinedTextField(
                value = rewardText,
                onValueChange = { t ->
                    rewardText = t
                    t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }?.let { set(f.copy(minRewardM = it)) }
                },
                label = { Text("Dollars, in millions") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.requireRp, onCheckedChange = { set(f.copy(requireRp = it)) })
            Text("Only offers that also pay research points")
        }
        Text("Tiers (none picked means all)", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ContractFilter.TIER_CHOICES.forEach { t ->
                FilterChip(
                    selected = t in f.tiers,
                    onClick = { set(f.copy(tiers = if (t in f.tiers) f.tiers - t else f.tiers + t)) },
                    label = { Text(t.replaceFirstChar { it.uppercase() }) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = f.wonKindsOnly, onCheckedChange = { set(f.copy(wonKindsOnly = it)) })
            Text("Only kinds I have won before")
        }
        if (f.wonKindsOnly) Text(
            "Matched by the first word of the title (Deliver, Launch, Survey ...) against the contracts your company has won.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
