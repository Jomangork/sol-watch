package local.solwatch.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.ConnectivityManager
import android.net.Network
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import local.solwatch.app.MainActivity
import local.solwatch.app.data.HttpTransport
import local.solwatch.app.data.KeyFile
import local.solwatch.app.data.PersistentEtagCache
import local.solwatch.app.data.MonotonicTime
import local.solwatch.app.data.RateLimiter
import local.solwatch.app.data.SolApi
import local.solwatch.app.watch.AndroidNotifier
import local.solwatch.app.watch.Notifier
import local.solwatch.app.watch.Runner
import local.solwatch.app.watch.WatchLoop

/**
 * The always-on part: a foreground service (it must show its own quiet "watching" notification, Android's rule for
 * work that keeps running) with one background thread that calls [WatchLoop] again and again. Stop it and the
 * thread ends. Android may still delay it while the phone is in deep sleep unless the user allows background use.
 */
class WatchService : Service() {
    private val lock = Object()
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var wakeNow = false
    private var lastReportAt: Long? = null
    private var lastPruneAt: Long? = null
    private var lastPowerSaveAt = 0L
    private var lastTurnEndMs: Long? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val wakeDecider = WakeDecider()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (!running) {
            running = true
            Graph.running.value = true
            thread = Thread({ loop() }, "solwatch-loop").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        Graph.wakeWatcher = null
        Graph.events.add(System.currentTimeMillis(), "watching stopped")
        synchronized(lock) { lock.notifyAll() }
        Graph.running.value = false
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        screenReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
        runCatching { Graph.savePower(applicationContext) }
        super.onDestroy()
    }

    private fun loop() {
        val store = Graph.store(applicationContext)
        val api = Graph.api(applicationContext)
        api.resetStats() // the report counts "this run"
        Graph.startedAtMs = System.currentTimeMillis()
        Graph.statsProvider = { api.statsSnapshot() }
        Graph.events.add(System.currentTimeMillis(), "watching started")
        val runner = Runner(
            api, MonotonicTime, { System.currentTimeMillis() }, store, Graph.book(applicationContext), Graph.reminders(applicationContext),
            ownDates = Graph.ownDates(applicationContext),
            phoneOffline = ::phoneOffline,
            connectionNote = { at, text -> Graph.events.addConnection(at, text) },
            networkChangedSince = { since -> local.solwatch.app.watch.ConnectionState.changedSince(lastNetworkChangeMs, since) },
        )
        runnerRef = runner
        val android = AndroidNotifier(applicationContext) { Graph.toneChoice }
        val notifier = Notifier(Graph.notifyPolicy, android)
        // d33: Android clears our notifications when the app is updated; show again, silently, what was still in the shade
        val shade = local.solwatch.app.watch.ShadeMemory(applicationContext)
        runCatching { shade.restoreAfterUpdate(android::show, System.currentTimeMillis()) }.getOrNull()?.takeIf { it > 0 }
            ?.let { Graph.events.add(System.currentTimeMillis(), "restored $it notifications after an update") }
        val watch = WatchLoop(runner, notifier, { Graph.network.active(Graph.isMetered(applicationContext)) }, MonotonicTime, { System.currentTimeMillis() }) {
            Graph.status.value = it
            Graph.forecasts.value = runner.forecasts()
            Graph.glance.value = runner.glance()
            Graph.myAlertStatus.value = runner.myAlertStatus()
            Graph.myChoices.value = runner.myChoices()
            SolWidget.refresh(applicationContext)
            Graph.events.recordStatus(it)
        }
        val power = getSystemService(PowerManager::class.java)
        registerNetworkCallback()
        registerScreenReceiver()
        Graph.wakeWatcher = { synchronized(lock) { wakeNow = true; lock.notifyAll() } }
        while (running) {
            // Keep the CPU awake only while a turn is actually reading (at most 2 minutes), not between turns.
            notifier.policy = Graph.notifyPolicy // the user may have changed a level since the last turn
            runner.chatGlobal = Graph.chatGlobal // and the chat switches
            runner.chatAlliance = Graph.chatAlliance
            runner.ignore = Graph.ignore
            runner.myRules = Graph.myRules
            runner.contractFilter = Graph.contractFilter
            runner.logoNames = { Graph.otherLogos.value.keys }
            runner.onLogos = { Graph.setOtherLogos(applicationContext, it) }
            runner.onColors = { Graph.setOtherColors(applicationContext, it) }
            runner.onPirates = { Graph.setPirates(applicationContext, it) }
            runner.colorsKnown = { Graph.otherColors.value.isNotEmpty() }
            runner.onAllianceName = { name -> if (Graph.allianceName.value != name) Graph.setAllianceName(applicationContext, name) }
            Graph.seenProvider = { runner.seenShapes() }
            val evidence = Graph.evidenceFile ?: local.solwatch.app.watch.EvidenceFile(java.io.File(filesDir, "battle_evidence.txt")).also { Graph.evidenceFile = it }
            runner.onEvidence = { evidence.append(it) }
            ApiSpecHook.tick(applicationContext) // dev build only: notices a change in the game's API description
            while (true) runner.external.add(Graph.externalAlerts.poll() ?: break) // e.g. a new app version
            notifier.quiet = Graph.quiet
            notifier.muteUntilMs = Graph.muteUntilMs
            val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "solwatch:step").apply { acquire(120_000) }
            val awakeFrom = SystemClock.elapsedRealtime()
            val cpuFrom = Process.getElapsedCpuTime()
            val before = totalsOf(api.statsSnapshot())
            val sleepMs = try {
                watch.runOnce()
            } finally {
                if (wake.isHeld) wake.release()
            }
            recordPower(awakeFrom, cpuFrom, before, api.statsSnapshot())
            saveReportIfDue()
            pruneHistoryIfDue(store)
            runCatching { shade.pruneIfDue(System.currentTimeMillis()) }
            LogoRefresh.maybeRun(applicationContext)
            UpdateRefresh.maybeRun(applicationContext)
            DailyStatusRun.maybeRun(applicationContext)
            synchronized(lock) {
                if (running && !wakeNow) lock.wait(sleepMs)
                wakeNow = false
            }
        }
    }

    private fun totalsOf(stats: Map<String, local.solwatch.app.data.PathStats>) =
        Triple(stats.values.sumOf { it.reads }, stats.values.sumOf { it.notModified }, stats.values.sumOf { it.wireBytes })

    /** One line of the Power log per turn: what this turn cost in CPU, time awake and data (measured, not estimated). */
    private fun recordPower(awakeFrom: Long, cpuFrom: Long, before: Triple<Int, Int, Long>, statsNow: Map<String, local.solwatch.app.data.PathStats>) {
        runCatching {
            val now = System.currentTimeMillis()
            val after = totalsOf(statsNow)
            val up = lastTurnEndMs?.let { (now - it).coerceIn(0, 10 * 60_000L) } ?: 0L
            lastTurnEndMs = now
            Graph.powerLog.record(
                now, Process.getElapsedCpuTime() - cpuFrom, SystemClock.elapsedRealtime() - awakeFrom,
                after.first - before.first, after.second - before.second, after.third - before.third, Graph.isMetered(applicationContext), up,
            )
            if (now - lastPowerSaveAt >= 10 * 60_000L) {
                lastPowerSaveAt = now
                Graph.savePower(applicationContext)
            }
        }
    }

    /** Screen on and off are only delivered to a receiver registered while the service runs. Each off-to-on stretch is logged with the battery level. */
    private fun registerScreenReceiver() {
        fun level(): Pair<Int, Boolean> {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val charging = (i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            return (if (raw < 0) 0 else raw * 100 / scale) to charging
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val (lvl, charging) = level()
                val now = System.currentTimeMillis()
                if (intent.action == Intent.ACTION_SCREEN_OFF) Graph.screenWindows.screenOff(now, lvl, charging, Graph.profileName())
                else if (intent.action == Intent.ACTION_SCREEN_ON) Graph.screenWindows.screenOn(now, lvl, charging)
                Graph.savePower(applicationContext)
            }
        }
        screenReceiver = r
        ContextCompat.registerReceiver(this, r, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        // started with the screen already off (for example after a reboot): the stretch begins now
        if (!getSystemService(PowerManager::class.java).isInteractive) {
            val (lvl, charging) = level()
            Graph.screenWindows.screenOff(System.currentTimeMillis(), lvl, charging, Graph.profileName())
        }
    }

    /** Removes alerts older than the chosen number of days, at the start and then every 6 hours. */
    private fun pruneHistoryIfDue(store: local.solwatch.app.watch.Store) {
        val now = System.currentTimeMillis()
        if (!ReportSchedule.due(lastPruneAt, now, 6 * 3_600_000L)) return
        lastPruneAt = now
        val removed = runCatching { store.pruneOlderThan(local.solwatch.app.watch.HistoryPolicy.cutoffMs(now, Graph.historyDays)) }.getOrDefault(0)
        if (removed > 0) Graph.events.add(now, "history: removed $removed alerts older than ${Graph.historyDays} days")
    }

    /** Saves the Report for Claude to `files/reports/` every 30 minutes (newest 30 kept), so a long run can be read afterwards. */
    private fun saveReportIfDue() {
        val now = System.currentTimeMillis()
        if (!ReportSchedule.due(lastReportAt, now)) return
        lastReportAt = now
        runCatching {
            val dir = java.io.File(filesDir, "reports").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ENGLISH).format(java.util.Date(now))
            val text = ReportCollector.build(applicationContext)
            java.io.File(dir, "report_$stamp.txt").writeText(text)
            ExportHook.write(applicationContext, text) // dev build only: a copy in Downloads/SolWatch that a PC can pull
            dir.listFiles()?.sortedByDescending { it.name }?.drop(ReportSchedule.KEEP_FILES)?.forEach { it.delete() }
        }
    }

    /** Wakes the loop early when the network switches between Wi-Fi and mobile data, or comes back after a loss. */
    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                lastNetworkChangeMs = System.currentTimeMillis()
                Graph.events.addConnection(System.currentTimeMillis(), "connection: phone network available (${if (Graph.isMetered(applicationContext)) "mobile data" else "Wi-Fi"})")
                maybeWake(wakeDecider.onAvailable(Graph.isMetered(applicationContext)), "network available")
            }
            override fun onCapabilitiesChanged(network: Network, caps: android.net.NetworkCapabilities) {
                // Android has now checked that the internet really answers: retry what failed at once instead of waiting out the delay.
                val valid = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val becameValid = valid && !networkValidated
                networkValidated = valid
                if (becameValid) {
                    runnerRef?.networkBack()
                    Graph.events.addConnection(System.currentTimeMillis(), "connection: phone network working (internet checked)")
                }
                maybeWake(wakeDecider.onMeteredMaybeChanged(Graph.isMetered(applicationContext)) || becameValid, "network changed")
            }
            override fun onLost(network: Network) {
                wakeDecider.onLost()
                networkValidated = false
                lastNetworkLostMs = System.currentTimeMillis()
                lastNetworkChangeMs = lastNetworkLostMs
                Graph.events.add(lastNetworkLostMs, "network lost")
                Graph.events.addConnection(lastNetworkLostMs, "connection: phone network lost")
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    @Volatile private var lastNetworkLostMs = 0L
    @Volatile private var networkValidated = false

    /** The running watcher, so the network callback can tell it the network is back. */
    @Volatile private var runnerRef: local.solwatch.app.watch.Runner? = null

    /** The last time the phone's network was lost or a new one came up (Wi-Fi to mobile data and back). */
    @Volatile private var lastNetworkChangeMs = 0L

    /** True when Android reports no internet connection now, or the connection dropped in the last two minutes. */
    private fun phoneOffline(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        // connected AND validated: Android has checked that the internet really answers through this network
        val connected = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return local.solwatch.app.watch.ConnectionState.phoneOffline(connected, System.currentTimeMillis(), lastNetworkLostMs)
    }

    private fun maybeWake(wake: Boolean, why: String) {
        if (!wake) return
        Graph.events.add(System.currentTimeMillis(), "$why: now on ${if (Graph.isMetered(applicationContext)) "mobile data" else "Wi-Fi"}, waking the watcher")
        synchronized(lock) {
            wakeNow = true
            lock.notifyAll()
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "Watching", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "The small always-on notice that Sol Watch is running"
                },
            )
        }
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(local.solwatch.app.R.drawable.ic_notify)
            .setContentTitle("Sol Watch is watching")
            .setContentText("Tap to open")
            .setOngoing(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(STATUS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(STATUS_ID, n)
        }
    }

    companion object {
        const val CHANNEL_STATUS = "solwatch_status"
        const val STATUS_ID = 1001

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java))
        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }
    }
}
