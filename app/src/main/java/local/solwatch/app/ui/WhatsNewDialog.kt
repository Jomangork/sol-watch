package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import local.solwatch.app.watch.WhatsNew

/** The release notes of one or more versions, one after another, in a pop-up. */
@Composable
fun WhatsNewDialog(notes: List<Pair<String, String>>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Got it") } },
        title = { Text("What's new in Sol Watch") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((version, text) in notes) {
                    Text(version, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    for (line in WhatsNew.lines(text)) {
                        Text(
                            buildAnnotatedString {
                                append(if (line.indent > 0) "- " else "• ")
                                for ((run, bold) in line.runs) {
                                    if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(run) } else append(run)
                                }
                            },
                            Modifier.padding(start = (line.indent * 16).dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
    )
}
