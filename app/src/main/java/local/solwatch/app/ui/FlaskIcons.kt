package local.solwatch.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import local.solwatch.app.R
import local.solwatch.app.watch.FlaskState

/** The drawable for each flask state (0.5.1d5). */
object FlaskIcons {
    fun res(s: FlaskState): Int = when (s) {
        FlaskState.RUNNING -> R.drawable.ic_flask_running
        FlaskState.IDLE -> R.drawable.ic_flask_idle
        FlaskState.FLARE_RUNNING -> R.drawable.ic_flask_flare_running
        FlaskState.FLARE_IDLE -> R.drawable.ic_flask_flare_idle
    }
}

/** Dev build only: the Dev page can force a flask on Home and the widget to review every state. null = follow the game. Not saved: a restart clears it. */
object FlaskForce {
    var state by mutableStateOf<FlaskState?>(null)

    fun isFlare(s: FlaskState) = s == FlaskState.FLARE_RUNNING || s == FlaskState.FLARE_IDLE
}
