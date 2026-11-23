package local.solwatch.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The small bits of state the dev snapshot tools share with the Plans screen: "Refresh, save and copy" tapped (pending), when, how
 * many place reads had finished at that moment, and the note shown under the buttons. Plain state, no dev code: the public build
 * carries this class but none of the tools that use it.
 */
class SnapshotUi {
    var pendingSave by mutableStateOf(false)
    var clickedAt by mutableLongStateOf(0L)
    var readsDone by mutableIntStateOf(0)
    var doneAtClick by mutableIntStateOf(0)
    var snapNote by mutableStateOf<String?>(null)
}
