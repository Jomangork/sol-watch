package local.solwatch.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Icon
import local.solwatch.app.ui.NavIcons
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
import local.solwatch.app.ui.PlansScreen
import local.solwatch.app.ui.SettingsScreen
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Route
import local.solwatch.app.watch.Tab
import local.solwatch.app.watch.TimelineView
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
                // The screen shown, saved by name (not number) under its own key, so an old saved tab number is simply not read back.
                var screen by rememberSaveable(key = "screen") { mutableStateOf(S_HOME) }
                // d49: the phone's clock and battery icons follow the app's own theme (dark icons on a light page), not the phone's setting;
                // the Map is always dark, so it keeps light icons.
                val pageIsLight = androidx.compose.material3.MaterialTheme.colorScheme.background.let { androidx.compose.ui.graphics.Color(it.value).luminance() } > 0.5f
                val barView = androidx.compose.ui.platform.LocalView.current
                androidx.compose.runtime.SideEffect {
                    val c = androidx.core.view.WindowCompat.getInsetsController(window, barView)
                    c.isAppearanceLightStatusBars = pageIsLight && screen != S_MAP
                    c.isAppearanceLightNavigationBars = pageIsLight
                }
                androidx.compose.runtime.LaunchedEffect(screen) { if (bar().none { it.first == screen }) screen = S_HOME } // so the bar marks Home too
                fun open(r: Route) {
                    screen = screenOf(r)
                    r.timelineOpen()?.let { Graph.timelineOpen.value = it }
                }
                val link by Graph.deepLink
                androidx.compose.runtime.LaunchedEffect(link) { link?.let { open(it); Graph.deepLink.value = null } }
                var settingsStart by remember { mutableStateOf<String?>(null) }
                val toSetup = { settingsStart = "SETUP"; screen = S_SETTINGS }
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar {
                            bar().forEach { (key, label, icon) ->
                                NavigationBarItem(selected = screen == key, onClick = { screen = key }, icon = { Icon(icon, contentDescription = null) }, label = { Text(label) })
                            }
                        }
                    },
                ) { innerPadding ->
                    // a name no longer in the bar ("watch" saved before d18) shows Home
                    when (if (bar().any { it.first == screen }) screen else S_HOME) {
                        S_HOME -> DashboardScreen(innerPadding, onOpen = { open(it) }, onOpenSetup = toSetup,
                            onShowOnMap = if (BuildConfig.DEV) ({ id -> Graph.mapTarget.value = id; screen = S_MAP }) else null,
                            onOpenIntel = if (BuildConfig.DEV) ({ screen = S_INTEL }) else null)
                        S_TIMELINE -> TimelineScreen(innerPadding)
                        S_PLANS -> PlansScreen(innerPadding)
                        S_MAP -> local.solwatch.app.ui.MapScreen(innerPadding) { screen = S_HOME }
                        S_INTEL -> local.solwatch.app.ui.IntelScreen(innerPadding, if (BuildConfig.DEV) ({ id -> Graph.mapTarget.value = id; screen = S_MAP }) else null)
                        else -> SettingsScreen(innerPadding, settingsStart) { settingsStart = null }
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

        // Screens of the bottom bar during the Timeline steps (4 since d20: Home, Timeline, Plans, Settings). Bar order as before d16.
        private const val S_HOME = "home"
        private const val S_TIMELINE = "timeline"
        private const val S_PLANS = "plans"
        private const val S_SETTINGS = "settings"
        private const val S_MAP = "map" // dev build only (the public build has no Map tab)
        private const val S_INTEL = "intel" // dev build only for now: rivals, NPCs and Corps
        private val BAR = listOf(
            Triple(S_HOME, "Home", NavIcons.Dashboard),
            Triple(S_TIMELINE, "Alerts", NavIcons.Bell),
            Triple(S_PLANS, "Plans", NavIcons.Plans),
            Triple(S_SETTINGS, "Settings", NavIcons.Settings),
        )

        /** The bar: in the dev build Intel sits between Alerts and Plans, and Map between Plans and Settings. */
        private fun bar() = if (BuildConfig.DEV) BAR.take(2) + Triple(S_INTEL, "Intel", NavIcons.IntelRadar) + BAR[2] + Triple(S_MAP, "Map", NavIcons.Map) + BAR.drop(3) else BAR

        /** Which of today's screens a route opens: every Timeline view is the Timeline tab. */
        private fun screenOf(r: Route): String = when (r.tab) {
            Tab.HOME -> S_HOME
            Tab.PLANS -> S_PLANS
            Tab.SETTINGS -> S_SETTINGS
            Tab.TIMELINE -> S_TIMELINE
        }
    }
}
