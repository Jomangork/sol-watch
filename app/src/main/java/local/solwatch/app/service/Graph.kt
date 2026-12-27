package local.solwatch.app.service

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.mutableStateOf
import local.solwatch.app.watch.Backup
import local.solwatch.app.watch.ReminderBook
import local.solwatch.app.watch.Glance
import local.solwatch.app.watch.LookSettings
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.MyChoices
import local.solwatch.app.watch.UpdateState
import local.solwatch.app.watch.MyRule
import local.solwatch.app.watch.WidgetSettings
import local.solwatch.app.watch.CalendarBook
import local.solwatch.app.data.PathStats
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.EventLog
import local.solwatch.app.watch.HistoryPolicy
import local.solwatch.app.watch.IgnoreSettings
import local.solwatch.app.watch.LoopStatus
import local.solwatch.app.watch.NetworkSettings
import local.solwatch.app.watch.QuietHours
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.Forecast
import local.solwatch.app.watch.NotifyPolicy
import local.solwatch.app.watch.ToneChoice
import local.solwatch.app.watch.PowerLog
import local.solwatch.app.watch.ScreenWindowLog
import local.solwatch.app.watch.Preset
import local.solwatch.app.watch.SqliteStore
import org.json.JSONObject

/** The few things the service and the screens share: one database, the settings, and the latest status. */
object Graph {
    val running = mutableStateOf(false)
    val status = mutableStateOf<LoopStatus?>(null)

    /** What the watcher did lately, and when it started, for the Report for Claude. */
    val events = EventLog()
    @Volatile var startedAtMs: Long? = null

    /** Per-path read counts of the running (or last) watcher, for the report. */
    @Volatile var statsProvider: (() -> Map<String, PathStats>)? = null

    /** The shape of data the app does not read yet, for the report (field names only). */
    @Volatile var seenProvider: (() -> List<String>)? = null

    /** Saved battle evidence for the report (see BattleEvidence); set by the watching service. */
    @Volatile var evidenceFile: local.solwatch.app.watch.EvidenceFile? = null

    /** The calendar as the screen shows it; refreshed whenever the book changes. */
    val calendar = mutableStateOf<List<CalendarEntry>>(emptyList())
    val forecasts = mutableStateOf<List<Forecast>>(emptyList())

    /** The levels the user chose; the service reads it before every notification. */
    @Volatile var notifyPolicy: NotifyPolicy = NotifyPolicy()
        private set
    val policyState = mutableStateOf(NotifyPolicy())

    /** Wi-Fi and mobile interval sets; the service picks one every turn. */
    @Volatile var network: NetworkSettings = NetworkSettings()
        private set
    val networkState = mutableStateOf(NetworkSettings())

    /** The two chat switches (both start On). Each can be turned Off on its own; both Off skips the chat read. */
    @Volatile var chatGlobal: Boolean = true
        private set
    @Volatile var chatAlliance: Boolean = true
        private set
    val chatState = mutableStateOf(true to true)

    /** What the user ignores; the service passes it to the runner every turn. */
    @Volatile var ignore: IgnoreSettings = IgnoreSettings()
        private set
    val ignoreState = mutableStateOf(IgnoreSettings())

    /** The user switched watching on (and has not switched it off): the watcher restarts itself after a reboot or an update. */
    @Volatile var watchingWanted: Boolean = false
        private set

    /** A tap on a widget block or a Home card asks the app to open a place (see `watch/TabRoute.kt`), maybe with a topic. */
    val deepLink = mutableStateOf<local.solwatch.app.watch.Route?>(null)
    /** d13 (dev build): a place id the Map tab should fly to and open (set by a Home card, cleared by the Map tab). */
    val mapTarget = mutableStateOf<String?>(null)
    /** Counts key saves and removals; the Map tab compares it to drop its "gave up" stop and its 10-minute wait. */
    val keyVersion = androidx.compose.runtime.mutableIntStateOf(0)
    /** d36: the keys of the alert(s) whose full text is open (set by a notification, a Timeline or Home row or the widget; MainActivity shows the dialog and sets it back to null). */
    val alertView = mutableStateOf<List<String>?>(null)
    /** Set by a route that opens the Timeline: its view and chip, with the search cleared. The Timeline screen takes it and sets it back to null. */
    val timelineOpen = mutableStateOf<local.solwatch.app.watch.TimelineOpen?>(null)

    /** The widget's Mute button: until this time (Unix ms) Loud and Gentle alerts come as Silent. 0 = not muted. */
    @Volatile var muteUntilMs: Long = 0L

    /** Set by the running watcher: runs its due checks now instead of waiting (the widget's Refresh button). Null while it is stopped. */
    @Volatile var wakeWatcher: (() -> Unit)? = null

    /** The no-sound window; the service passes it to the notifier every turn. */
    @Volatile var quiet: QuietHours = QuietHours()
        private set
    val quietState = mutableStateOf(QuietHours())
    @Volatile var toneChoice: ToneChoice = ToneChoice()
    val toneState = mutableStateOf(ToneChoice())

    /** Theme, accent colour and clock style picked on the Look page. */
    @Volatile var look: LookSettings = LookSettings()
        private set
    val lookState = mutableStateOf(LookSettings())

    /** Company name, money, research and craft in flight, for the widget (set by the watcher after each turn). */
    val glance = mutableStateOf(Glance())

    /** When the logos were last loaded from the game (Unix ms, 0 = never) and last tried; the last message for the screen. */
    @Volatile var logoOkMs: Long = 0L
        private set
    @Volatile var logoTryMs: Long = 0L
        private set
    val logoMessage = mutableStateOf<String?>(null)
    val logoBusy = mutableStateOf(false)
    val logoOkState = mutableStateOf(0L)

    fun markLogoTry(context: Context, nowMs: Long) {
        val s = store(context)
        logoTryMs = nowMs
        saveSettings(s)
    }

    fun markLogoOk(context: Context, nowMs: Long) {
        val s = store(context)
        logoOkMs = nowMs
        logoOkState.value = nowMs
        saveSettings(s)
    }

    /** The app's own update check (Settings, Data, App updates): the switch (a setting) and what was last found (kept apart, not in the backup). */
    @Volatile var updatesOn: Boolean = true
        private set
    val updatesOnState = mutableStateOf(true)
    @Volatile var updateInfo: UpdateState = UpdateState()
        private set
    val updateInfoState = mutableStateOf(UpdateState())
    val updateBusy = mutableStateOf(false)
    val updateMessage = mutableStateOf("")
    /** Alerts made outside the watcher (a new app version): the watcher picks them up on its next turn so they are saved and shown like any other. */
    val externalAlerts = java.util.concurrent.ConcurrentLinkedQueue<Alert>()

    fun setUpdatesOn(context: Context, on: Boolean) {
        val st = store(context)
        updatesOn = on
        updatesOnState.value = on
        saveSettings(st)
    }

    fun setUpdateInfo(context: Context, info: UpdateState) {
        val st = store(context)
        updateInfo = info
        updateInfoState.value = info
        st.saveState("update_info", info.toJson())
    }

    /** The user's own rules (Settings, Notify, My alerts), plus what each rule reads right now and what the pickers offer. */
    @Volatile var myRules: List<MyRule> = emptyList()
        private set
    /** What the contract board digest lets through (Settings, Notify, Contracts). */
    @Volatile var contractFilter: local.solwatch.app.watch.ContractFilter = local.solwatch.app.watch.ContractFilter()
        private set
    val contractFilterState = mutableStateOf(local.solwatch.app.watch.ContractFilter())
    /** The optional once-a-day status line (Settings, Notify, Daily status). */
    @Volatile var dailyStatus: local.solwatch.app.watch.DailyStatusSettings = local.solwatch.app.watch.DailyStatusSettings()
        private set
    val dailyStatusState = mutableStateOf(local.solwatch.app.watch.DailyStatusSettings())
    val myRulesState = mutableStateOf<List<MyRule>>(emptyList())
    val myAlertStatus = mutableStateOf<Map<String, String>>(emptyMap())
    val myChoices = mutableStateOf(MyChoices())

    /** What the home-screen widget shows (Settings, Widget). */
    @Volatile var widget: WidgetSettings = WidgetSettings()
        private set
    val widgetState = mutableStateOf(WidgetSettings())

    /** The logo share codes pasted on the Look page ("company", "alliance"). A slot has a code or a chosen image, never both. */
    @Volatile var logoCodes: Map<String, String> = emptyMap()
        private set
    /** Logos of other companies by name (empty text = looked, none), for chat lines. Kept in the store, not in the settings backup. */
    val otherLogos = mutableStateOf<Map<String, String>>(emptyMap())
    /** d39: other companies' colours by name ("#rrggbb"), read with the logos, for the who badge. */
    val otherColors = mutableStateOf<Map<String, String>>(emptyMap())
    /** d54: names of the pirate bands (`kind` "pirate"), for the band badge. */
    val pirates = mutableStateOf<Set<String>>(emptySet())
    /** Our alliance's name as the game last gave it (read with the logos); null until the first logo update. */
    val allianceName = mutableStateOf<String?>(null)

    fun setAllianceName(context: Context, name: String) {
        allianceName.value = name
        runCatching { store(context).saveState("alliance_name", name) }
    }

    /** Counts up whenever a logo changes, so screens that show one redraw. */
    val logoVersion = mutableStateOf(0)

    /** How many days of alert history are kept (7 to 90). */
    @Volatile var historyDays: Int = HistoryPolicy.DEFAULT_DAYS
        private set
    val historyDaysState = mutableStateOf(HistoryPolicy.DEFAULT_DAYS)

    /** What the app itself causes, hour by hour, and the screen-off battery windows (the Power log). */
    @Volatile var powerLog: PowerLog = PowerLog()
        private set
    @Volatile var screenWindows: ScreenWindowLog = ScreenWindowLog()
        private set
    /** The figure Android's own battery page shows for the app, typed in by the user (Android gives apps no way to read it). */
    @Volatile var batteryNote: String = ""
        private set
    val batteryNoteState = mutableStateOf("")

    private var store: SqliteStore? = null
    private var sharedApi: local.solwatch.app.data.SolApi? = null
    private val settingsLock = Any()

    /**
     * The one [local.solwatch.app.data.SolApi] of the app: one rate limiter, one pause state (a 429 pauses every caller) and one
     * saved ETag cache, shared by the watcher, the Plans screen, the logo button and "Check my key".
     */
    @Synchronized
    fun api(context: Context): local.solwatch.app.data.SolApi = sharedApi ?: run {
        val app = context.applicationContext
        val keys = local.solwatch.app.data.KeyFile(app)
        local.solwatch.app.data.SolApi(
            baseUrl = "https://solthegame.com/api/v1",
            keyProvider = { keys.read() },
            transport = local.solwatch.app.data.HttpTransport(),
            cache = local.solwatch.app.data.PersistentEtagCache(store(app)),
            limiter = local.solwatch.app.data.RateLimiter(local.solwatch.app.data.MonotonicTime),
            time = local.solwatch.app.data.MonotonicTime,
            userAgent = "SolWatch-remake",
            rejected = local.solwatch.app.data.RejectedKeyMemory.persistent(app),
        )
    }.also { sharedApi = it }

    /** Call when a key is saved or removed: the new key starts without the old key's pause, lockout or refusal. */
    fun keyChanged(context: Context) {
        local.solwatch.app.data.RejectedKeyMemory.persistent(context.applicationContext).forget()
        api(context).resetPauses()
        keyVersion.intValue++
    }
    private var book: CalendarBook? = null

    @Synchronized
    fun store(context: Context): SqliteStore = store ?: SqliteStore(context).also {
        store = it
        val settings = runCatching { JSONObject(it.loadState(SETTINGS) ?: "{}") }.getOrDefault(JSONObject())
        loadFrom(it, settings, runCatching { it.loadState(NOTIFY) }.getOrNull())
    }

    /** Puts saved settings (from the database or from a backup) into memory and the screen states. */
    private fun loadFrom(it: SqliteStore, settings: JSONObject, policyJson: String?) {
        val legacy = runCatching { Preset.valueOf(settings.getString("preset")) }.getOrNull() // the single preset of earlier versions
        network = NetworkSettings.fromJson(settings.optJSONObject("network")?.toString(), legacy)
        networkState.value = network
        ignore = IgnoreSettings.fromJson(settings.optJSONObject("ignore")?.toString())
        ignoreState.value = ignore
        quiet = QuietHours.fromJson(settings.optJSONObject("quiet")?.toString())
        muteUntilMs = settings.optLong("muteUntilMs", 0L)
        quietState.value = quiet
        toneChoice = ToneChoice.fromJson(settings.optJSONObject("tones2")?.toString())
        toneState.value = toneChoice
        logoCodes = settings.optJSONObject("logos")?.let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) }.filterValues { v -> v.isNotBlank() } } ?: emptyMap()
        logoOkMs = settings.optLong("logoOkMs", 0L)
        logoOkState.value = logoOkMs
        logoTryMs = settings.optLong("logoTryMs", 0L)
        myRules = MyRule.listFromJson(settings.optJSONArray("myAlerts"))
        contractFilter = local.solwatch.app.watch.ContractFilter.fromJson(settings.optJSONObject("contractFilter"))
        dailyStatus = local.solwatch.app.watch.DailyStatusSettings.fromJson(settings.optJSONObject("dailyStatus"))
        dailyStatusState.value = dailyStatus
        contractFilterState.value = contractFilter
        updatesOn = settings.optBoolean("updatesOn", true)
        updatesOnState.value = updatesOn
        updateInfo = UpdateState.fromJson(runCatching { it.loadState("update_info") }.getOrNull())
        otherLogos.value = runCatching { it.loadState("other_logos")?.let { j -> JSONObject(j).let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) } } } }.getOrNull() ?: emptyMap()
        otherColors.value = runCatching { it.loadState("other_colors")?.let { j -> JSONObject(j).let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) } } } }.getOrNull() ?: emptyMap()
        pirates.value = runCatching { it.loadState("pirates")?.let { j -> org.json.JSONArray(j).let { a -> (0 until a.length()).map { i -> a.optString(i) }.toSet() } } }.getOrNull() ?: emptySet()
        allianceName.value = runCatching { it.loadState("alliance_name") }.getOrNull()?.takeIf { n -> n.isNotBlank() }
        updateInfoState.value = updateInfo
        myRulesState.value = myRules
        widget = WidgetSettings.fromJson(settings.optJSONObject("widget")?.toString())
        widgetState.value = widget
        look = LookSettings.fromJson(settings.optJSONObject("look")?.toString())
        lookState.value = look
        historyDays = HistoryPolicy.clampDays(settings.optInt("historyDays", HistoryPolicy.DEFAULT_DAYS))
        historyDaysState.value = historyDays
        batteryNote = settings.optString("batteryNote", "").take(120)
        batteryNoteState.value = batteryNote
        powerLog = PowerLog.restore(runCatching { it.loadState("power") }.getOrNull())
        screenWindows = ScreenWindowLog.restore(runCatching { it.loadState("screen_windows") }.getOrNull())
        watchingWanted = settings.optBoolean("watching", watchingWanted)
        chatGlobal = settings.optBoolean("chatGlobal", true)
        chatAlliance = settings.optBoolean("chatAlliance", true)
        chatState.value = chatGlobal to chatAlliance
        notifyPolicy = NotifyPolicy.fromJson(policyJson)
        policyState.value = notifyPolicy
    }

    /** The order of the screens on the bar and the More page (`watch/NavOrder.kt`); changing it redraws the bar at once. */
    val navOrder = mutableStateOf(local.solwatch.app.watch.NavOrder.DEFAULT)

    fun loadNavOrder(context: Context) {
        navOrder.value = local.solwatch.app.watch.NavOrder.parse(runCatching { store(context).loadState(local.solwatch.app.watch.NavOrder.STATE) }.getOrNull())
    }

    fun setNavOrder(context: Context, order: List<String>) {
        navOrder.value = order
        runCatching { store(context).saveState(local.solwatch.app.watch.NavOrder.STATE, local.solwatch.app.watch.NavOrder.save(order)) }
    }

    /** The backup text: settings, notification levels and any chosen logo pictures and saved emblems. No key, no history. */
    fun backupText(context: Context): String {
        val s = store(context)
        val images = listOf(Logos.COMPANY, Logos.ALLIANCE).mapNotNull { slot ->
            Logos.imageBytes(context, slot)?.let { slot to android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
        }.toMap()
        return Backup.make(s.loadState(SETTINGS) ?: "{}", s.loadState(NOTIFY), images, System.currentTimeMillis(), s.loadState(local.solwatch.app.watch.NavOrder.STATE), EmblemDesk.forBackup(context), EmblemDesk.foldersForBackup(context))
    }

    /** Replaces the settings with a backup's and adds its emblems (none on the phone is changed). Returns a plain message for the screen. */
    fun restoreBackup(context: Context, text: String): String {
        val (parsed, problem) = Backup.parse(text)
        if (parsed == null) return problem?.message ?: "That file is not a Sol Watch backup."
        val s = store(context)
        loadFrom(s, parsed.settings, parsed.policy)
        Logos.clearImages(context)
        parsed.images.forEach { (slot, b64) ->
            runCatching { Logos.writeImageBytes(context, slot, android.util.Base64.decode(b64, android.util.Base64.DEFAULT)) }
        }
        saveSettings(s)
        s.saveState(NOTIFY, notifyPolicy.toJson())
        parsed.navOrder?.let { setNavOrder(context, local.solwatch.app.watch.NavOrder.parse(it)) }
        parsed.emblemFolders?.let { EmblemDesk.foldersFromBackup(context, it) }
        val emblems = parsed.emblems?.let { EmblemDesk.addFromBackup(context, it) }.orEmpty()
        logoVersion.value += 1
        SolWidget.refresh(context, force = true)
        return "Restored. Your settings, notification levels and logos are back" +
            (if (parsed.savedMs > 0) " (backup made ${local.solwatch.app.ui.TimeText.stamp(parsed.savedMs)})." else ".") + emblems
    }

    private var ownDatesBook: local.solwatch.app.watch.OwnDates? = null

    /** The one list of the user's own dates, shared by the service (fires them) and the Calendar screen (adds and removes them). */
    @Synchronized
    fun ownDates(context: Context): local.solwatch.app.watch.OwnDates = ownDatesBook ?: local.solwatch.app.watch.OwnDates(store(context)).also { ownDatesBook = it }

    private var reminderBook: ReminderBook? = null

    /** The one set of calendar reminders, shared by the service (fires them) and the screen (sets them). */
    @Synchronized
    fun reminders(context: Context): ReminderBook = reminderBook ?: ReminderBook(store(context)).also { reminderBook = it }

    /** The one calendar book, shared by the service (merges) and the screen (dismisses). */
    @Synchronized
    fun book(context: Context): CalendarBook = book ?: CalendarBook(store(context)) { book?.let { calendar.value = it.visible() } }.also {
        book = it
        calendar.value = it.visible()
    }

    fun setLevel(context: Context, kind: String, level: NotifyLevel?) {
        val s = store(context)
        notifyPolicy = notifyPolicy.with(kind, level)
        policyState.value = notifyPolicy
        s.saveState(NOTIFY, notifyPolicy.toJson())
    }

    fun setCategory(context: Context, category: String, level: NotifyLevel?) {
        val s = store(context)
        notifyPolicy = notifyPolicy.withCategory(category, level)
        policyState.value = notifyPolicy
        s.saveState(NOTIFY, notifyPolicy.toJson())
    }

    /** Clears every choice (categories and single alerts): everything goes back to the built-in levels. */
    fun resetLevels(context: Context) {
        val s = store(context)
        notifyPolicy = NotifyPolicy()
        policyState.value = notifyPolicy
        s.saveState(NOTIFY, notifyPolicy.toJson())
    }

    fun setNetwork(context: Context, n: NetworkSettings) {
        val s = store(context)
        network = n
        networkState.value = n
        saveSettings(s)
    }

    fun setIgnore(context: Context, i: IgnoreSettings) {
        val s = store(context)
        ignore = i
        ignoreState.value = i
        saveSettings(s)
    }

    /** Saves a logo code for a slot ("company" or "alliance"); null removes it. */
    fun setLogoCode(context: Context, which: String, code: String?) {
        val s = store(context)
        logoCodes = if (code.isNullOrBlank()) logoCodes - which else logoCodes + (which to code.trim())
        logoVersion.value += 1
        saveSettings(s)
        SolWidget.refresh(context, force = true)
    }

    fun setLook(context: Context, l: LookSettings) {
        val s = store(context)
        look = l
        lookState.value = l
        saveSettings(s)
        SolWidget.refresh(context, force = true)
    }

    fun setContractFilter(context: Context, f: local.solwatch.app.watch.ContractFilter) {
        val st = store(context)
        contractFilter = f
        contractFilterState.value = f
        saveSettings(st)
    }

    fun setDailyStatus(context: Context, d: local.solwatch.app.watch.DailyStatusSettings) {
        val st = store(context)
        dailyStatus = d
        dailyStatusState.value = d
        saveSettings(st)
    }

    /** Adds the logos read from the game (new names are added, known ones refreshed) and saves them. */
    fun setOtherLogos(context: Context, fresh: Map<String, String>) {
        // a company with no logo of its own (a player navy) keeps the alliance logo saved for it: an empty entry never replaces a real one
        val merged = otherLogos.value + fresh.filter { (k, v) -> v.isNotEmpty() || otherLogos.value[k].isNullOrEmpty() }
        otherLogos.value = merged
        runCatching { store(context).saveState("other_logos", JSONObject(merged).toString()) }
    }

    /** d54: saves the pirate band names read from the game (a band the game no longer lists is dropped). */
    fun setPirates(context: Context, names: Set<String>) {
        pirates.value = names
        runCatching { store(context).saveState("pirates", org.json.JSONArray(names.toList()).toString()) }
    }

    /** d39: adds the company colours read from the game (known ones refreshed) and saves them. */
    fun setOtherColors(context: Context, fresh: Map<String, String>) {
        val merged = otherColors.value + fresh
        otherColors.value = merged
        runCatching { store(context).saveState("other_colors", JSONObject(merged).toString()) }
    }

    fun setMyRules(context: Context, rules: List<MyRule>) {
        val st = store(context)
        myRules = rules
        myRulesState.value = rules
        saveSettings(st)
    }

    fun setMute(context: Context, untilMs: Long) {
        val s = store(context)
        muteUntilMs = untilMs
        saveSettings(s)
    }

    fun setWidget(context: Context, w: WidgetSettings) {
        val s = store(context)
        widget = w
        widgetState.value = w
        saveSettings(s)
        SolWidget.refresh(context, force = true)
    }

    fun setTone(context: Context, level: NotifyLevel, index: Int) {
        val s = store(context)
        toneChoice = toneChoice.with(level, index)
        toneState.value = toneChoice
        saveSettings(s)
    }

    fun setChatTone(context: Context, index: Int) {
        val s = store(context)
        toneChoice = toneChoice.withChat(index)
        toneState.value = toneChoice
        saveSettings(s)
    }

    fun setQuiet(context: Context, q: QuietHours) {
        val s = store(context)
        quiet = q
        quietState.value = q
        saveSettings(s)
    }

    fun setHistoryDays(context: Context, days: Int) {
        val s = store(context)
        historyDays = HistoryPolicy.clampDays(days)
        historyDaysState.value = historyDays
        saveSettings(s)
        runCatching { s.pruneOlderThan(HistoryPolicy.cutoffMs(System.currentTimeMillis(), historyDays)) }
    }

    fun setBatteryNote(context: Context, text: String) {
        val s = store(context)
        batteryNote = text.take(120)
        batteryNoteState.value = batteryNote
        saveSettings(s)
    }

    /** Saves the power log and the screen windows (the service does this every 10 minutes and when it stops). */
    fun savePower(context: Context) {
        val s = store(context)
        runCatching {
            s.saveState("power", powerLog.snapshotJson())
            s.saveState("screen_windows", screenWindows.snapshotJson())
        }
    }

    /** A short name for the settings in use, to group screen-off windows by (for example "Wi-Fi Balanced / mobile Saver"). */
    fun profileName(): String {
        val n = network
        fun name(c: local.solwatch.app.watch.SetChoice) = c.preset?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Custom"
        return "Wi-Fi ${name(n.wifi)} / mobile ${if (n.separateMobile) name(n.mobile) else "same"}"
    }

    fun setWatching(context: Context, wanted: Boolean) {
        val s = store(context)
        watchingWanted = wanted
        saveSettings(s)
    }

    fun setChat(context: Context, global: Boolean, alliance: Boolean) {
        val s = store(context)
        chatGlobal = global
        chatAlliance = alliance
        chatState.value = global to alliance
        saveSettings(s)
    }

    /** True on mobile data and other metered networks (Android's own answer); false on ordinary Wi-Fi or when unknown. */
    fun isMetered(context: Context): Boolean =
        runCatching { context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)

    private fun saveSettings(s: SqliteStore) = synchronized(settingsLock) { s.saveState(
        SETTINGS,
        JSONObject().put("network", JSONObject(network.toJson())).put("quiet", JSONObject(quiet.toJson())).put("tones2", JSONObject(toneChoice.toJson())).put("look", JSONObject(look.toJson())).put("logos", JSONObject(logoCodes)).put("widget", JSONObject(widget.toJson())).put("muteUntilMs", muteUntilMs).put("logoOkMs", logoOkMs).put("logoTryMs", logoTryMs).put("batteryNote", batteryNote).put("historyDays", historyDays).put("myAlerts", MyRule.listToJson(myRules)).put("contractFilter", contractFilter.toJson()).put("dailyStatus", dailyStatus.toJson()).put("updatesOn", updatesOn).put("watching", watchingWanted).put("ignore", JSONObject(ignore.toJson())).put("chatGlobal", chatGlobal).put("chatAlliance", chatAlliance).toString(),
    ) }

    private const val SETTINGS = "settings"
    private const val NOTIFY = "notify"
}
