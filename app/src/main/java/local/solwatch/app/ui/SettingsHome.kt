package local.solwatch.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.data.KeyFile
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Accents

/** Which page of Settings is open. Each page has one parent, so Back always goes one step up. */
private enum class Page(val title: String, val parent: Page?) {
    HOME("Settings", null),
    SETUP("Setup", HOME),
    LOOK("Look", HOME),
    NOTIFY("Notify", HOME),
    LEVELS("Levels by category", NOTIFY),
    MYALERTS("My alerts", NOTIFY),
    CHECKS("Checks", HOME),
    WIDGET("Phone widget", HOME),
    HOMELAYOUT("Home tab", HOME),
    DATA("Data", HOME),
    DEV("DEV", HOME), // dev build only: mock-ups with fake data
}

/** A Settings page: a Back button, the title, then the page's items. The system Back button works too. */
@Composable
fun SettingsPage(padding: PaddingValues, title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    BackHandler(onBack = onBack)
    TopList(padding) {
        item {
            Column {
                TextButton(onClick = onBack) { Text("Back to Settings") }
                Text(title, style = MaterialTheme.typography.headlineMedium)
            }
        }
        content()
    }
}

/** Settings: a list of rows, each with a one-line summary of what is set now. Tap a row to open its page. */
@Composable
fun SettingsScreen(padding: PaddingValues, startPage: String? = null, onStartPageUsed: () -> Unit = {}) {
    var page by rememberSaveable { mutableStateOf(Page.HOME.name) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var keySaved by remember { mutableStateOf(KeyFile(context).exists()) }
    // the Watch tab can send you straight to a page (its status line opens Setup)
    androidx.compose.runtime.LaunchedEffect(startPage) {
        if (startPage != null) { page = startPage; onStartPageUsed() }
    }
    val current = Page.valueOf(page)
    val up = { page = (current.parent ?: Page.HOME).name }
    when (current) {
        Page.HOME -> SettingsHome(padding) { page = it.name }
        Page.SETUP -> SettingsPage(padding, current.title, up) {
            item { KeyCard(keySaved) { keySaved = it } }
            if (!keySaved) item { KeyGuideCard() }
            item { PermissionsCard() }
            item { WatchingCard(keySaved) }
            item { PowerCard() }
        }
        Page.LOOK -> SettingsPage(padding, current.title, up) {
            item { LookCard() }
            item { LogosCard() }
        }
        Page.NOTIFY -> SettingsPage(padding, current.title, up) {
            item { LevelsLinkCard { page = Page.LEVELS.name } }
            item { MyAlertsLinkCard { page = Page.MYALERTS.name } }
            item { ContractsCard() }
            item { DailyStatusCard() }
            item { QuietCard() }
            item { ToneCard() }
            item { TestNotifyCard() }
            item { IgnoreCard() }
        }
        Page.LEVELS -> NotifyLevelsPage(padding, up)
        Page.MYALERTS -> SettingsPage(padding, current.title, up) {
            item { MyAlertsCard() }
        }
        Page.CHECKS -> ChecksPage(padding, up)
        Page.WIDGET -> SettingsPage(padding, current.title, up) {
            item { WidgetCard() }
        }
        Page.HOMELAYOUT -> SettingsPage(padding, current.title, up) {
            item { HomeLayoutCard() }
        }
        Page.DEV -> SettingsPage(padding, current.title, up) {
            item { DevLabCard() }
        }
        Page.DATA -> SettingsPage(padding, current.title, up) {
            item { UpdatesCard() }
            item { HistoryDaysCard() }
            item { ReportCard() }
            item { BackupCard() }
            item { StorageCard() }
            item { CrashCard() }
        }
    }
}

@Composable
private fun LevelsLinkCard(open: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Levels by category", style = MaterialTheme.typography.titleMedium)
            Text(
                "Pick Loud, Gentle, Silent or None for each kind of alert, or for one alert inside it.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun MyAlertsLinkCard(open: () -> Unit) {
    val rules by Graph.myRulesState
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = open)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("My alerts", style = MaterialTheme.typography.titleMedium)
            Text(
                if (rules.isEmpty()) "Your own lines to watch: money, income, stock, organic supplies, research." else "${rules.count { it.on }} of ${rules.size} rules on.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SettingsHome(padding: PaddingValues, open: (Page) -> Unit) {
    val context = LocalContext.current
    remember { Graph.store(context) } // loads the saved settings
    val quiet by Graph.quietState
    val network by Graph.networkState
    val days by Graph.historyDaysState
    val look by Graph.lookState
    val widget by Graph.widgetState
    val keySaved = remember { KeyFile(context).exists() }

    val rows = listOf(
        Triple(Page.SETUP, "Setup", if (keySaved) "Key saved" else "No key yet: add one here"),
        Triple(Page.LOOK, "Look", "${look.mode.label}, ${Accents.byId(look.accent).label}"),
        Triple(
            Page.NOTIFY, "Notify",
            if (quiet.enabled) "Quiet ${TimeText.minuteOfDay(quiet.startMin)} to ${TimeText.minuteOfDay(quiet.endMin)}" else "Quiet hours off",
        ),
        Triple(Page.CHECKS, "Checks", "Wi-Fi: ${(network.wifi.preset?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Custom")}"),
        Triple(Page.WIDGET, "Phone widget", "Preview, blocks to show, logo ${if (widget.showLogo) "on" else "off"}"),
        Triple(Page.HOMELAYOUT, "Home tab", "Cards, their order, and the Recent alerts count"),
        Triple(Page.DATA, "Data", "History kept $days days"),
    ) + (if (local.solwatch.app.BuildConfig.DEV) listOf(Triple(Page.DEV, "DEV", "Mock-ups and ideas with fake data (this build only)")) else emptyList())
    TopList(padding) {
        item { Text("Settings", style = MaterialTheme.typography.headlineMedium) }
        rows.forEach { (page, title, summary) ->
            item(key = page.name) {
                Card(modifier = Modifier.fillMaxWidth().clickable { open(page) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(">", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}
