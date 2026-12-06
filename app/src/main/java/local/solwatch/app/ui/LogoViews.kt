package local.solwatch.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.service.Logos
import local.solwatch.app.watch.Logo
import local.solwatch.app.watch.LogoSize

/** A saved logo drawn crisp (no smoothing, so the game's pixel art stays sharp). Draws nothing when the slot is empty. */
@Composable
fun LogoImage(which: String, size: Dp) {
    val context = LocalContext.current
    val version by Graph.logoVersion
    val bitmap = remember(which, version) { Logos.bitmap(context, which) } ?: return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = if (which == Logos.COMPANY) "Company logo" else "Alliance logo",
        filterQuality = FilterQuality.None,
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(size).clip(RoundedCornerShape(6.dp)),
    )
}

/** The logos come from the game by themselves (see LogoRefresh); this shows them, when they were last loaded, and an "Update now" button. */
@Composable
fun LogosCard() {
    val context = LocalContext.current
    val keySaved = remember { local.solwatch.app.data.KeyFile(context).exists() }
    val busy by Graph.logoBusy
    val message by Graph.logoMessage
    val okAt by Graph.logoOkState
    val version by Graph.logoVersion
    val metered = remember { Graph.isMetered(context) }
    val hasCompany = remember(version) { Graph.logoCodes[Logos.COMPANY] != null || Logos.hasImage(context, Logos.COMPANY) }
    val hasAlliance = remember(version) { Graph.logoCodes[Logos.ALLIANCE] != null || Logos.hasImage(context, Logos.ALLIANCE) }
    Section("Logos") {
        Text(
            "Your company and alliance logos come from the game by themselves, in the game's own colours: when you start watching, " +
                "then once a night on Wi-Fi, or once a week on mobile data. There is nothing to type or paste.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LogoImage(Logos.COMPANY, 56.dp)
                Text(if (hasCompany) "Company" else "No company logo yet", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LogoImage(Logos.ALLIANCE, 56.dp)
                Text(if (hasAlliance) "Alliance" else "No alliance logo yet", style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(
            (if (okAt > 0) "Last updated: ${TimeText.smart(okAt)}. " else "Not loaded yet. ") + local.solwatch.app.watch.LogoSchedule.nextText(metered),
            style = MaterialTheme.typography.bodySmall,
        )
        androidx.compose.material3.Button(
            enabled = keySaved && !busy,
            onClick = { local.solwatch.app.service.LogoRefresh.runNow(context) },
        ) { Text(if (busy) "Updating..." else "Update logos now") }
        if (!keySaved) Text("Add your game key first (Settings, Setup).", style = MaterialTheme.typography.bodySmall)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("Each update makes three small reads (about 100 KB in all).", style = MaterialTheme.typography.bodySmall)
    }
}
