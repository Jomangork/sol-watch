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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import local.solwatch.app.ui.CalendarScreen
import local.solwatch.app.ui.HistoryScreen
import local.solwatch.app.ui.MainScreen
import local.solwatch.app.ui.PlansScreen
import local.solwatch.app.ui.SettingsScreen
import local.solwatch.app.service.Graph
import local.solwatch.app.service.WhatsNewNotes
import local.solwatch.app.ui.TimeText
import local.solwatch.app.ui.WhatsNewDialog
import local.solwatch.app.ui.theme.SolWatchTheme

class MainActivity : ComponentActivity() {
    private fun takeLink(i: android.content.Intent?) {
        val tab = i?.getIntExtra(EXTRA_TAB, -1) ?: -1
        if (tab >= 0) Graph.deepLink.value = tab to i?.getStringExtra(EXTRA_TOPIC)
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
                // after an update: the notes of the versions since the last one opened, once (nothing on a fresh install)
                var whatsNew by remember { mutableStateOf(WhatsNewNotes.pending(this@MainActivity)) }
                if (whatsNew.isNotEmpty()) WhatsNewDialog(whatsNew) { whatsNew = emptyList() }
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val link by Graph.deepLink
                androidx.compose.runtime.LaunchedEffect(link) {
                    link?.let { (t, topic) -> tab = t; Graph.calendarTopic.value = topic; Graph.deepLink.value = null }
                }
                var settingsStart by remember { mutableStateOf<String?>(null) }
                val tabs = listOf("Watch", "Calendar", "Plans", "History", "Settings")
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar {
                            val icons = listOf(NavIcons.Watch, NavIcons.Calendar, NavIcons.Plans, NavIcons.History, NavIcons.Settings)
                            tabs.forEachIndexed { i, name ->
                                NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icons[i], contentDescription = null) }, label = { Text(name) })
                            }
                        }
                    },
                ) { innerPadding ->
                    when (tab) {
                        0 -> MainScreen(innerPadding) { settingsStart = "SETUP"; tab = 4 }
                        1 -> CalendarScreen(innerPadding)
                        2 -> PlansScreen(innerPadding)
                        3 -> HistoryScreen(innerPadding)
                        else -> SettingsScreen(innerPadding, settingsStart) { settingsStart = null }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "solwatch.tab"
        const val EXTRA_TOPIC = "solwatch.topic"
    }
}
