package local.solwatch.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import local.solwatch.app.ui.DashboardScreen
import local.solwatch.app.ui.TimelineScreen
import local.solwatch.app.ui.EmblemScreen
import local.solwatch.app.ui.KitPlannerScreen
import local.solwatch.app.ui.MoreScreen
import local.solwatch.app.ui.NavItems
import local.solwatch.app.ui.PlansScreen
import local.solwatch.app.ui.SettingsScreen
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Route
import local.solwatch.app.watch.Nav
import local.solwatch.app.watch.NavOrder
import local.solwatch.app.watch.NavStack
import local.solwatch.app.service.WhatsNewNotes
import local.solwatch.app.ui.TimeText
import local.solwatch.app.ui.WhatsNewDialog
import local.solwatch.app.ui.theme.SolWatchTheme

class MainActivity : ComponentActivity() {
    private fun takeLink(i: android.content.Intent?) {
        // new links carry a route text; widgets placed before d16 still send an old tab number (0..5), read through Route.fromLegacy
        val text = i?.getStringExtra(EXTRA_ROUTE)
        val tab = i?.getIntExtra(EXTRA_TAB, -1) ?: -1
        when {
            text != null -> Graph.deepLink.value = Route.parse(text)
            tab >= 0 -> Graph.deepLink.value = Route.fromLegacy(tab, i?.getStringExtra(EXTRA_TOPIC))
        }
        i?.getStringArrayExtra(EXTRA_ALERTS)?.toList()?.takeIf { it.isNotEmpty() }?.let { Graph.alertView.value = it }
        i?.removeExtra(EXTRA_ALERTS)
        i?.removeExtra(EXTRA_ROUTE)
        i?.removeExtra(EXTRA_TAB)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        takeLink(intent)
        enableEdgeToEdge()
        setContent {
            remember { Graph.store(this) } // loads the saved look before the first screen is drawn
            TimeText.phone24 = android.text.format.DateFormat.is24HourFormat(this)
            val look by Graph.lookState
            SolWatchTheme(look) {
                // d36: the full text of an alert tapped in a notification, the Timeline, Home or the widget
                val viewKeys by Graph.alertView
                viewKeys?.let { local.solwatch.app.ui.AlertFullDialog(it) { Graph.alertView.value = null } }
                // after an update: the notes of the versions since the last one opened, once (nothing on a fresh install)
                var whatsNew by remember { mutableStateOf(WhatsNewNotes.pending(this@MainActivity)) }
                if (whatsNew.isNotEmpty()) WhatsNewDialog(whatsNew) { whatsNew = emptyList() }
                // The open screens (home > intel > map), saved by name; the last one is shown and Back drops it.
                var saved by rememberSaveable(key = "nav") { mutableStateOf(NavStack.save(NavStack.START)) }
                val stack = NavStack.parse(saved, NavItems.KNOWN)
                val screen = stack.last()
                fun go(s: List<String>) { saved = NavStack.save(s) }
                remember { Graph.loadNavOrder(this@MainActivity) }
                val order by Graph.navOrder
                val bar = barOf(order)
                // Before the Scaffold and always present, so a page's own Back (Settings pages, an open alert, the map's card) goes first.
                BackHandler(enabled = stack.size > 1) { go(NavStack.back(stack)) }
                // d49: the phone's clock and battery icons follow the app's own theme (dark icons on a light page), not the phone's setting;
                // the Map is always dark, so it keeps light icons.
                val pageIsLight = androidx.compose.material3.MaterialTheme.colorScheme.background.let { androidx.compose.ui.graphics.Color(it.value).luminance() } > 0.5f
                val barView = androidx.compose.ui.platform.LocalView.current
                androidx.compose.runtime.SideEffect {
                    val c = androidx.core.view.WindowCompat.getInsetsController(window, barView)
                    c.isAppearanceLightStatusBars = pageIsLight && screen != Nav.MAP
                    c.isAppearanceLightNavigationBars = pageIsLight
                }
                fun open(r: Route, link: Boolean = false) {
                    val to = Nav.screenOf(r)
                    go(if (link) NavStack.jump(to) else NavStack.open(stack, to))
                    r.timelineOpen()?.let { Graph.timelineOpen.value = it }
                }
                val link by Graph.deepLink
                androidx.compose.runtime.LaunchedEffect(link) { link?.let { open(it, link = true); Graph.deepLink.value = null } }
                var settingsStart by remember { mutableStateOf<String?>(null) }
                val toSetup = { settingsStart = "SETUP"; go(NavStack.open(stack, Nav.SETTINGS)) }
                val showOnMap: ((String) -> Unit)? = { id -> Graph.mapTarget.value = id; go(NavStack.open(stack, Nav.MAP)) }
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar {
                            bar.map { NavItems.of(it) }.forEach { i ->
                                NavigationBarItem(
                                    selected = Nav.barKey(screen, bar) == i.key, onClick = { go(NavStack.jump(i.key)) },
                                    icon = { Icon(i.icon, contentDescription = null) }, label = { Text(i.short, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    val back = { go(NavStack.back(stack)) }
                    // a page that is not on the bar says where its Back button goes
                    val backTo = if (screen in bar) null else NavItems.of(NavStack.back(stack).last()).label
                    when (screen) {
                        Nav.HOME -> DashboardScreen(innerPadding, onOpen = { open(it) }, onOpenSetup = toSetup, onShowOnMap = showOnMap,
                            onOpenIntel = { go(NavStack.open(stack, Nav.INTEL)) })
                        Nav.ALERTS -> TimelineScreen(innerPadding, backTo, back)
                        Nav.KIT -> KitPlannerScreen(innerPadding, backTo, back)
                        Nav.EMBLEM -> EmblemScreen(innerPadding, backTo, back)
                        Nav.PLANS -> PlansScreen(innerPadding, backTo, back)
                        Nav.MAP -> local.solwatch.app.ui.MapScreen(innerPadding, backTo, back)
                        Nav.INTEL -> local.solwatch.app.ui.IntelScreen(innerPadding, showOnMap, backTo, back)
                        Nav.MORE -> MoreScreen(innerPadding, NavOrder.more(order).map { NavItems.of(it) }) { go(NavStack.open(stack, it)) }
                        else -> SettingsScreen(innerPadding, settingsStart, backTo, back) { settingsStart = null }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "solwatch.tab"     // old tab number, still sent by widgets placed before d16
        const val EXTRA_TOPIC = "solwatch.topic" // goes with EXTRA_TAB 1
        const val EXTRA_ALERTS = "solwatch.alerts" // d36: the alert keys (string array) whose full text to show
        const val EXTRA_ROUTE = "solwatch.route" // route text, e.g. "timeline/past?topic=Urgent" (watch/TabRoute.kt)

        private fun barOf(order: List<String>) = NavOrder.bar(order)
    }
}
