package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far down the list must be before the "Top" button can show (in rows). */
internal const val TOP_BUTTON_AFTER_ITEMS = 2

/** How long the button stays after the reader stops scrolling up. */
internal const val TOP_BUTTON_SHOWN_MS = 5_000L

/** Space left under the last row so it can scroll clear of the button. */
internal val TOP_LIST_BOTTOM_SPACE = 88.dp

/** True when the list has scrolled far enough that a way back to the top is useful. */
internal fun showTopButton(firstVisibleItemIndex: Int): Boolean = firstVisibleItemIndex >= TOP_BUTTON_AFTER_ITEMS

/** 1 when the reader moved down the list, -1 when up, 0 when nothing moved. */
internal fun scrollDirection(prevIndex: Int, prevOffset: Int, index: Int, offset: Int): Int = when {
    index > prevIndex || (index == prevIndex && offset > prevOffset) -> 1
    index < prevIndex || (index == prevIndex && offset < prevOffset) -> -1
    else -> 0
}

/** The button appears while the reader scrolls UP (a sign they want the top), hides while they read down, and never shows near the top. */
internal fun nextTopButtonVisible(visible: Boolean, direction: Int, firstVisibleItemIndex: Int): Boolean = when {
    !showTopButton(firstVisibleItemIndex) -> false
    direction < 0 -> true
    direction > 0 -> false
    else -> visible
}

/**
 * The standard scrolling page: a list with the app's usual spacing and a "Back to top" button in the bottom corner. The button
 * shows while the reader scrolls up and goes away when they scroll down or after a few seconds, so it never sits on the text
 * they are reading; the list also keeps space under its last row so the final line can always be scrolled clear of it.
 */
@Composable
fun TopList(
    padding: PaddingValues,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    var visible by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        var pi = state.firstVisibleItemIndex
        var po = state.firstVisibleItemScrollOffset
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (i, o) ->
            visible = nextTopButtonVisible(visible, scrollDirection(pi, po, i, o), i)
            pi = i
            po = o
        }
    }
    LaunchedEffect(visible, state.isScrollInProgress) {
        if (visible && !state.isScrollInProgress) {
            delay(TOP_BUTTON_SHOWN_MS)
            visible = false
        }
    }
    val scope = rememberCoroutineScope()
    Box(Modifier.padding(padding)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = TOP_LIST_BOTTOM_SPACE),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        if (visible) {
            ExtendedFloatingActionButton(
                onClick = { scope.launch { state.animateScrollToItem(0) }; visible = false },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) { Text("Back to top") }
        }
    }
}
