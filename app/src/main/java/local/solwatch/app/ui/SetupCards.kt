package local.solwatch.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import local.solwatch.app.data.KeyFile
import local.solwatch.app.service.Graph
import local.solwatch.app.service.WatchService
import local.solwatch.app.watch.SetupSteps
import local.solwatch.app.service.ReportCollector
import local.solwatch.app.watch.AndroidNotifier
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.PlannedNotification

/** First-run help: how to make a key in the game. Shown on the Setup page until a key is saved. */
@Composable
fun KeyGuideCard() {
    Section("How to get a key") {
        Text("The app reads your own company through a key you make in the game. It can only read: it cannot play for you.")
        Text("1. In the game, open Settings (the gear at the top right), then the Account tab.")
        Text("2. Under API keys, tap Generate API key and give it a name, for example Sol Watch.")
        Text("3. Tap All to tick every section, so every alert works (a section you leave out only switches off the alerts that need it), then tap Generate.")
        Text("4. Tap Copy key. The game shows the key only once.")
        Text("5. Come back here, paste it into the box above, tap Save key, then Check my key. Then finish the steps at the top of this page.")
        Text("You can revoke the key in the same place at any time.", style = MaterialTheme.typography.bodySmall)
    }
}

/** The game key: paste, save, remove. The key is never shown again after saving. */
@Composable
fun KeyCard(keySaved: Boolean, onKeySaved: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keys = remember { KeyFile(context) }
    var keyInput by remember { mutableStateOf("") }
    var keyMessage by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    Section("Game key") {
        Text(
            if (keySaved) "A key is saved on this phone, ${if (keys.isEncrypted()) "encrypted with the phone's own Keystore" else "in the app's private storage (not encrypted: this phone's Keystore could not be used)"}. It is never shown again."
            else "No key yet. Paste the read-only key from the game.",
        )
        OutlinedTextField(
            value = keyInput, onValueChange = { keyInput = it; keyMessage = null },
            label = { Text("Paste key here") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        )
        keyMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val problem = keys.save(keyInput)
                if (problem == null) { Graph.keyChanged(context); keyInput = ""; onKeySaved(true); keyMessage = null; checkResult = null } else keyMessage = problem
            }) { Text("Save key") }
            if (keySaved) OutlinedButton(onClick = { keys.clear(); Graph.keyChanged(context); onKeySaved(false); checkResult = null }) { Text("Remove key") }
        }
        if (keySaved) {
            OutlinedButton(enabled = !checking, onClick = {
                checking = true; checkResult = null
                val app = context.applicationContext
                scope.launch {
                    val text = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { local.solwatch.app.service.KeyChecker.check(app) }.getOrDefault("The check failed. Try again.")
                    }
                    checkResult = text; checking = false
                }
            }) { Text(if (checking) "Checking..." else "Check my key") }
            Text("One small read of the game's index. It says which parts of the game this key can read.")
            checkResult?.let { Text(it) }
        }
    }
}

/** Start or stop the watcher, and how it is doing. The Watch tab shows a one-line version of this. */
@Composable
fun WatchingCard(keySaved: Boolean) {
    val context = LocalContext.current
    val running by Graph.running
    val status by Graph.status
    Section("Watching") {
        Text(if (running) "Running." else "Stopped.")
        Button(
            enabled = keySaved,
            onClick = {
                if (running) {
                    Graph.setWatching(context, false)
                    WatchService.stop(context)
                } else {
                    Graph.setWatching(context, true)
                    WatchService.start(context)
                }
            },
        ) { Text(if (running) "Stop watching" else "Start watching") }
        if (!keySaved) Text("Add your game key first (the card above).", style = MaterialTheme.typography.bodySmall)
        val network by Graph.networkState
        val metered by rememberMetered(context)
        Text("Using the ${network.activeName(metered)} right now (change them in Settings, Checks).", style = MaterialTheme.typography.bodySmall)
        status?.let { s ->
            Text("Last check: ${TimeText.smart(s.lastStepWallMs, seconds = true)}, ${s.lastReads} reads, ${s.lastAlerts} new alerts, ${s.totalReads} reads since start.")
            s.stoppedBecause?.let { Text("Held back: $it", color = MaterialTheme.colorScheme.error) }
            s.storeError?.let { Text("Could not save: $it", color = MaterialTheme.colorScheme.error) }
            s.loopError?.let { Text("Problem: $it", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Notification permission and the Android battery setting the watcher needs to keep running with the screen off. */
/** The two Android permissions the Setup page asks for, read again each time the app comes back in front (they can change in Android's own settings). */
class SetupAccess(
    val canPost: Boolean, val unrestricted: Boolean,
    val allowNotifications: () -> Unit, val allowBackground: () -> Unit,
)

@Composable
fun rememberSetupAccess(): SetupAccess {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val notifier = remember { AndroidNotifier(context) { Graph.toneChoice } }
    val power = remember { context.getSystemService(PowerManager::class.java) }
    var canPost by remember { mutableStateOf(notifier.canPost()) }
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    var refused by remember { mutableStateOf(false) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            canPost = notifier.canPost()
            unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canPost = notifier.canPost()
        refused = !granted
    }
    return SetupAccess(
        canPost, unrestricted,
        allowNotifications = {
            // after a no, Android stops showing its question, and before Android 13 there is none: open the app's notification settings instead
            if (Build.VERSION.SDK_INT >= 33 && !refused) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openSettings(context, notificationSettings(context))
        },
        allowBackground = {
            openSettings(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
        },
    )
}

private fun notificationSettings(context: Context): Intent =
    if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

/** A phone without that page gets the app's own Android page instead of a crash. */
private fun openSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
    }
}

/** The first-install checklist: a tick for each finished step, a button for each open one. The Setup page hides it once all are done. */
@Composable
fun SetupStepsCard(steps: List<SetupSteps.Step>, access: SetupAccess) {
    val context = LocalContext.current
    val next = SetupSteps.next(steps)
    val keySaved = steps.first { it.id == SetupSteps.Id.KEY }.done
    Section(SetupSteps.title(steps)) {
        steps.forEachIndexed { i, step ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (step.done) {
                    Text("\u2713 ${step.id.title}", color = MaterialTheme.colorScheme.primary)
                } else {
                    Text("${i + 1}. ${step.id.title}", fontWeight = FontWeight.Medium)
                    Text(step.id.why, style = MaterialTheme.typography.bodySmall)
                    val act: (() -> Unit)? = when (step.id) {
                        SetupSteps.Id.KEY -> null // the key box is right below
                        SetupSteps.Id.WATCH -> ({ Graph.setWatching(context, true); WatchService.start(context) })
                        SetupSteps.Id.NOTIFY -> access.allowNotifications
                        SetupSteps.Id.BACKGROUND -> access.allowBackground
                    }
                    if (act != null) {
                        val on = step.id != SetupSteps.Id.WATCH || keySaved
                        if (step.id == next) Button(enabled = on, onClick = act) { Text(step.id.title) }
                        else OutlinedButton(enabled = on, onClick = act) { Text(step.id.title) }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionsCard(access: SetupAccess) {
    Section("Permissions") {
        Text(if (access.canPost) "Notifications: allowed." else "Notifications: not allowed yet. Without this you will see no alerts.")
        if (!access.canPost) Button(onClick = access.allowNotifications) { Text("Allow notifications") }
        Text(if (access.unrestricted) "Background use: allowed." else "Background use: not allowed. Android may pause the watcher when the phone sleeps.")
        if (!access.unrestricted) OutlinedButton(onClick = access.allowBackground) { Text("Allow background use") }
    }
}

/** Sends one Loud, one Gentle and one Silent notification so each level can be heard and seen. */
@Composable
fun TestNotifyCard() {
    val context = LocalContext.current
    val notifier = remember { AndroidNotifier(context) { Graph.toneChoice } }
    Section("Test notifications") {
        Text("Sends one of each level, four seconds apart, so you can hear the difference. To hear one tone on its own, use the Play buttons under Notification sounds: they are not affected by the Pixel setting called Notification cooldown, which turns the sound down for an app that alerts several times in a row.")
        OutlinedButton(onClick = {
            val now = System.currentTimeMillis()
            // Android plays only one sound per burst, so the three are sent four seconds apart.
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            notifier.show(PlannedNotification(9001, NotifyLevel.LOUD, "Test: Loud", "This is a Loud notification. Tone, strong vibration and a pop-up.", listOf("Loud test"), now, false))
            handler.postDelayed({
                notifier.show(PlannedNotification(9002, NotifyLevel.GENTLE, "Test: Gentle", "This is a Gentle notification. A soft tone, no vibration.", listOf("Gentle test"), now, false))
            }, 4_000)
            handler.postDelayed({
                notifier.show(PlannedNotification(9003, NotifyLevel.SILENT, "Test: Silent", "This is a Silent notification. Text only, no sound.", listOf("Silent test"), now, false))
            }, 8_000)
        }) { Text("Send test notifications") }
    }
}

/** A plain-text summary of what the app did, for pasting into a chat. The key is never included. */
@Composable
fun ReportCard() {
    val context = LocalContext.current
    var copied by remember { mutableStateOf<String?>(null) }
    Section("Support report") {
        Text("Copies a plain-text summary of what the app did: reads, settings, recent alerts and any problem. The key is never included. Paste it into a bug report or a message to the developer.")
        OutlinedButton(onClick = {
            val text = ReportCollector.build(context)
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sol Watch report", text))
            runCatching { java.io.File(context.filesDir, "last_report.txt").writeText(text) } // also kept in the app's private folder
            copied = "Copied ${text.length} characters. Paste it into your bug report or message."
        }) { Text("Copy report") }
        copied?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
