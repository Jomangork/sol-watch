package local.solwatch.app.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import local.solwatch.app.service.Graph

/** Whether the phone is on a metered network (mobile data), re-checked every few seconds so the screen follows a switch. */
@Composable
fun rememberMetered(context: Context): State<Boolean> = produceState(initialValue = Graph.isMetered(context), context) {
    while (true) {
        value = Graph.isMetered(context)
        delay(4_000)
    }
}
