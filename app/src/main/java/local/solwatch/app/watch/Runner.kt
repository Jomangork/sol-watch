package local.solwatch.app.watch

import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.PauseReason
import local.solwatch.app.data.OutageTracker
import local.solwatch.app.data.SolApi
import local.solwatch.app.data.TimeSource
import org.json.JSONException
import org.json.JSONObject

/**
 * Joins the fetch layer, the scheduler and the research watcher. One [step] = "do whatever is due now".
 * No threads and no sleeping: the caller (a background service later) calls [step], then sleeps until
 * [Step.nextWakeMs]. Call it from a background thread, because reads block on the network.
 *
 * Two clocks, kept apart on purpose: [time] is the one the fetch layer uses (it can be monotonic, and API pauses
 * are in its terms); [wallMs] is Unix time, which the game clock and the watcher use.
 *
 * Reads are spent carefully: `/company` (12 KiB, never 304) is read on its own interval, when `/research` really
 * changed, and while a "lab idle" check is waiting, not on every research poll.
 * Only the checks with a handler here run; the others in [Check] are not wired yet and are never read.
 */
class Runner(
    private val api: SolApi,
    private val time: TimeSource,
    private val wallMs: () -> Long,
    /** Where history and watcher state are kept; null = nothing is remembered (tests). */
    private val store: Store? = null,
    /** Comes back from the store when it has a saved state (so a restart repeats nothing); a damaged one is ignored. */
    val book: CalendarBook = CalendarBook(store),
    val reminders: ReminderBook = ReminderBook(store),
    val ownDates: OwnDates = OwnDates(store),
    val expertise: ExpertiseWatch = ExpertiseWatch(store),
    val breakInWatch: BreakInWatch = BreakInWatch(store),
    val research2Watch: Research2Watch = Research2Watch(store),
    val crewRisk: CrewRisk = CrewRisk(store),
    val supplyOutlook: SupplyOutlook = SupplyOutlook(store),
    val attention: AttentionBoard = AttentionBoard(store),
    val countdown: CountdownWatcher = store?.let { st ->
        runCatching { st.loadState(STATE_COUNTDOWN)?.let { CountdownWatcher.restore(it) } }.getOrNull()
    } ?: CountdownWatcher(),
    val watcher: ResearchWatcher = store?.let { st ->
        runCatching { st.loadState(STATE_RESEARCH)?.let { ResearchWatcher.restore(it) } }.getOrNull()
    } ?: ResearchWatcher(),
    val scheduler: Scheduler = Scheduler(),
    private val outage: OutageTracker = OutageTracker(),
    /** True when the phone itself has no connection (see [ConnectionState]); then failed reads are not blamed on the game server. */
    private val phoneOffline: () -> Boolean = { false },
    /** Called with a one-line note about the connection, for the Support report. */
    private val connectionNote: (Long, String) -> Unit = { _, _ -> },
    /** True when the phone's network changed (lost, or a new one came up) at or after the given time. */
    private val networkChangedSince: (Long) -> Boolean = { false },
) {
    private var downBlamedOnPhone = false

    /** A long game-server outage, told once (and its end). Kept across restarts. */
    /** d43: the long "back" alert went out for this outage, so the old short "server_recovered" is skipped. */
    private var longBackTold = false
    private val serverOutage: ServerOutage = store?.let { st ->
        runCatching { st.loadState(ServerOutage.STATE)?.let { ServerOutage.restore(it) } }.getOrNull()
    } ?: ServerOutage()

    /** When the current run of failed reads began, and when a read last worked (wall clock, Unix ms). */
    private var failingSinceMs: Long? = null
    private var lastGoodMs: Long? = null

    /** Set when reads went down while the phone looked fine: the verdict (phone or game server) waits [ConnectionState.HOLD_MS]. */
    private var pendingDownMs: Long? = null

    /** What the user is told is wrong with reading the game; null when all is well or the verdict is still on hold. */
    private var problem: ConnectionProblem? = null

    fun connectionProblem(): ConnectionProblem? = problem

    /**
     * Before the verdict, when the very first reads of this run failed (nothing read yet): the screens say at once that the game cannot
     * be reached. No alert goes out until the real verdict. After any good read this is null.
     */
    private fun provisionalProblem(): ConnectionProblem? {
        val since = failingSinceMs ?: return null
        if (lastGoodMs != null || problem != null) return null
        return ConnectionProblem(since, phone = phoneOffline(), lastGoodMs = null, provisional = true)
    }

    private fun blameThePhone() {
        // The phone has no connection: not the game's fault. A quiet line for the history only (Low priority = no notification).
        pendingDownMs = null
        downBlamedOnPhone = true
        problem = ConnectionProblem(failingSinceMs ?: wallMs(), phone = true, lastGoodMs = lastGoodMs)
        connectionNote(wallMs(), "connection: reads failing, the phone has no connection (not blamed on the game server)")
        alerts += outageAlert(
            "phone_offline", "Phone offline", "The phone has no connection, so the game could not be reached. Reads resume when it is back.", Priority.LOW,
        )
    }

    /** Called on every read while reads are failing: ends the hold with a verdict once the phone's loss shows or the time is up. */
    private fun settlePendingDown() {
        val since = pendingDownMs ?: return
        val now = wallMs()
        if (phoneOffline() || networkChangedSince(failingSinceMs ?: since)) {
            blameThePhone()
        } else if (now - since >= ConnectionState.HOLD_MS) {
            pendingDownMs = null
            downBlamedOnPhone = false
            problem = ConnectionProblem(failingSinceMs ?: since, phone = false, lastGoodMs = lastGoodMs)
            // d47: no alert here any more (the old 90-second "Server unreachable"); the 15-minute "down for a while" alert covers real outages.
            connectionNote(now, "connection: game server not answering, the phone has a connection")
        }
    }

    data class Step(
        val alerts: List<Alert>,
        val reads: Int,
        /** When to call [step] again, in the [time] clock's terms; null when everything is Off. */
        val nextWakeMs: Long?,
        /** Why reading stopped early (key problem, rate limit pause), or null. */
        val stoppedBecause: String?,
        /** Set when saving failed (disk full, damaged database). Alerts are still returned. */
        val storeError: String? = null,
        /** On the first step after the app starts: how long the app was off (from the saved time of its last step), else 0. */
        val gapMs: Long = 0,
    )

    private var clock: GameClock? = null
    private var clockAt = Long.MIN_VALUE
    private var names: TechNames? = null
    private var namesAt = Long.MIN_VALUE
    private var snapshot: ResearchSnapshot? = null
    private var queue: List<QueuedTech>? = null
    private var companyDates: CompanyDates? = null

    /** Predicted "storage full" and "stock runs out" moments from the last Industry read, for the Today timeline. */
    fun forecasts(): List<Forecast> = (storage.forecasts + stockRun.forecasts).sortedBy { it.atMs }

    private var meInfo: MeInfo? = null
    private var lastCraft: List<CraftMission>? = null

    /** The company figures for the home-screen widget, from the reads already made. No reads. */
    fun glance(): Glance {
        val tn = names ?: TechNames()
        fun nameOf(id: String) = if (id.startsWith("investigation")) "Failure investigation" else tn.name(id)
        return Glance.build(
            wallMs(), meInfo, snapshot?.job, snapshot?.job?.let { nameOf(it.techId) }, lastCraft, clock,
            job2 = snapshot?.job2, tech2Name = snapshot?.job2?.let { nameOf(it.techId) }, slot2 = research2Watch.slotSeen,
            breakIns = snapshot?.breakIns, nextTryDay = breakInWatch.nextTryDay, attention = attention.redLines().map { it.title },
            offline = problem ?: provisionalProblem(),
            queue = ResearchQueueEstimate.build(queue.orEmpty(), listOf(snapshot?.job, snapshot?.job2), tn, clock?.timeScale),
            scoreBase = ScoreDay.base(scoreState, wallMs()),
            model = researchModel(),
            flareEndMs = flareEndMs(),
        ) { id -> placeNames[id] ?: GlanceText.tidy(id) }
    }

    /** d22: research the game's way (bar by RP drawn, bank after the draws, finish times with slot hand-over). No reads. */
    private fun researchModel(): ResearchModel.Result? {
        val c = clock ?: return null
        val tn = names ?: return null
        val snap = snapshot ?: return null
        val techs = tn.techs()
        if (techs.isEmpty()) return null
        val me = meInfo
        return runCatching {
            // d24: a read taken during a flare holds the reduced income; once the flare is over the normal one (last seen outside a flare) returns
            val flare = flareNow()
            val normal = normalRpRate
            val after = if (flare?.endDay != null && me?.settledDay != null && flare.startDay != null && me.settledDay >= flare.startDay &&
                normal != null && me.rpRate != null && normal > me.rpRate) flare.endDay to normal else null
            ResearchModel.run(listOf(snap.job, snap.job2), techs, ResearchModel.researchTime(snap.known, tn.researchTimeEffects),
                me?.rp, me?.rpRate, me?.settledDay, c.gameDayAt(wallMs()), after)
        }.getOrNull()
    }

    /** d24: the solar flare under way now (craft in safe mode earn no RP, so the income is reduced), from the last `/defense` read; null = none. */
    private fun flareNow(): HazardIncident? {
        val c = clock ?: return null
        return HazardText.active(defenseIncidents, c, wallMs()).filter { it.hazardId == "flare" && it.endDay != null }.maxByOrNull { it.endDay ?: 0.0 }
    }
    private fun flareEndMs(): Long? = flareNow()?.endDay?.let { clock?.realMsFor(it) }
    /** d24: the income per game day as last read outside a flare (what returns when one ends); null until such a read. */
    private var normalRpRate: Double? = null

    /** d22: the jobs with the model's finish day in place of the game's long projection (for the calendar). */
    private fun modelJob(job: ResearchJob?, slot: ResearchModel.Slot?): ResearchJob? =
        if (job == null || slot?.doneDay == null) job else job.copy(completeDay = slot.doneDay)

    /** The calendar as the user sees it: passed entries stay until dismissed. For the calendar screen. */
    val calendar: List<CalendarEntry> get() = book.visible()

    private val alerts = ArrayList<Alert>()
    private var reads = 0
    private var stopped: String? = null
    private var stepNo = 0
    private var queueStep = -1

    /** Set from another thread when Android reports a working network again: the next step drops the failure delays and reads at once. */
    @Volatile private var networkBackFlag = false

    fun networkBack() {
        networkBackFlag = true
    }

    fun step(set: IntervalSet): Step {
        if (networkBackFlag) {
            networkBackFlag = false
            scheduler.clearFailureHolds()
        }
        stepNo++
        val gap = if (firstStep) {
            firstStep = false
            lastStepBeforeStart?.let { maxOf(0L, wallMs() - it) } ?: 0L
        } else 0L
        alerts.clear()
        reads = 0
        stopped = null
        val active = IntervalSet(set.seconds.filterKeys { it in HANDLED })

        for (check in scheduler.due(time.nowMs(), active)) {
            if (stopped != null) break
            when (check) {
                Check.RESEARCH -> doResearch()
                Check.COMPANY -> doCompany()
                Check.CALENDAR -> doCalendar()
                Check.CHAT -> doChat()
                Check.FLEETS_MAP -> doFleetMap()
                Check.FLEETS -> doFleets()
                Check.CRAFT -> doCraft()
                Check.ME -> doMe()
                Check.INDUSTRY -> doIndustry()
                Check.DEFENSE -> doDefense()
                Check.CONTRACTS -> doContracts()
                Check.FACTIONS -> doFactions()
                Check.ACCOUNT -> doAccount()
                Check.RULES -> doRules()
                Check.RECORDS -> doRecords()
                Check.NEWS -> doNews()
                else -> Unit
            }
        }
        if (stopped == null) doTick()
        if (Check.CALENDAR in active.seconds) updateCalendar()

        if (stopped == null) darkStatusAlerts()
        if (stopped == null) alerts += evaluateMyAlerts()
        while (true) alerts += (external.poll() ?: break)

        val wake = listOfNotNull(
            scheduler.nextWakeMs(active),
            watcher.nextDueMs()?.let { time.nowMs() + (it - wallMs()) },
            if (Check.CALENDAR in active.seconds) countdown.nextDueMs(calendar)?.let { time.nowMs() + (it - wallMs()) } else null,
            if (Check.CALENDAR in active.seconds) reminders.nextDueMs(calendar)?.let { time.nowMs() + (it - wallMs()) } else null,
        ).minOrNull()
        val storeError = persist()
        return Step(ArrayList(alerts), reads, wake, stopped, storeError, gap)
    }

    private var lastSavedState: String? = null
    private val savedJson = HashMap<String, String>()

    private fun saveIfChanged(st: Store, name: String, json: String) {
        if (savedJson[name] == json) return
        st.saveState(name, json)
        savedJson[name] = json
    }
    private var lastSavedCountdown: String? = null
    private var firstStep = true
    private var lastMetaWriteMs: Long? = null
    private val lastStepBeforeStart: Long? = runCatching {
        store?.loadState(STATE_META)?.let { JSONObject(it).getLong("lastStepMs") }
    }.getOrNull()

    /**
     * History first, then state. Both are safe to repeat: an alert key is stored once, and a state saved late only
     * means the same alert is found again and dropped by its key. Never throws.
     */
    private fun persist(): String? {
        val st = store ?: return null
        return try {
            val now = wallMs()
            st.inTransaction { // one transaction: one disk sync for the alerts and every watcher state of this turn
            alerts.forEach { st.saveAlert(it, now) }
            val json = watcher.snapshotJson()
            if (json != lastSavedState) {
                st.saveState(STATE_RESEARCH, json)
                lastSavedState = json
            }
            saveIfChanged(st, STATE_CHAT, chat.snapshotJson())
            saveIfChanged(st, STATE_CRAFT, craft.snapshotJson())
            saveIfChanged(st, STATE_COMBAT, combat.snapshotJson())
            saveIfChanged(st, STATE_OWN, ownFleets.snapshotJson())
            saveIfChanged(st, STATE_YARD, yard.snapshotJson())
            saveIfChanged(st, STATE_STORAGE, storage.snapshotJson())
            saveIfChanged(st, STATE_STOCK, stockRun.snapshotJson())
            saveIfChanged(st, STATE_SITES, siteRun.snapshotJson())
            saveIfChanged(st, STATE_DRIVERS, driverWatch.snapshotJson())
            saveIfChanged(st, STATE_CONSTRUCTION, construction.snapshotJson())
            saveIfChanged(st, STATE_COMPANY, companyWatch.snapshotJson())
            saveIfChanged(st, STATE_POWER, powerWatch.snapshotJson())
            saveIfChanged(st, STATE_HAZARDS, hazards.snapshotJson())
            saveIfChanged(st, STATE_CONTRACTS, contractsWatch.snapshotJson())
            saveIfChanged(st, STATE_BALLOT, ballotWatch.snapshotJson())
            saveIfChanged(st, STATE_STANDING, standingWatch.snapshotJson())
            saveIfChanged(st, STATE_HALCYON, halcyonWatch.snapshotJson())
            saveIfChanged(st, STATE_GUARD, guardWatch.snapshotJson())
            saveIfChanged(st, STATE_STANDING_LAUNCH, standingLaunchWatch.snapshotJson())
            saveIfChanged(st, STATE_SHIP_ORGANICS, shipOrganics.snapshotJson())
            saveIfChanged(st, STATE_CODEX, codex.snapshotJson())
            saveIfChanged(st, STATE_SEED, seedWatch.snapshotJson())
            saveIfChanged(st, YardCardWatcher.STATE, yardCardWatch.snapshotJson())
            saveIfChanged(st, STATE_GAMEVERSION, gameVersion.snapshotJson())
            saveIfChanged(st, STATE_NEWPLACES, newPlaces.snapshotJson())
            saveIfChanged(st, STATE_GIFT, giftWatch.snapshotJson())
            saveIfChanged(st, STATE_BADGES, badgeWatch.snapshotJson())
            saveIfChanged(st, STATE_NEWS, newsWatch.snapshotJson())
            saveIfChanged(st, DarkStatus.STATE, darkStatus.snapshotJson())
            saveIfChanged(st, STATE_FLIGHTS, fleetFlights.snapshotJson())
            saveIfChanged(st, STATE_ELEVATOR, elevatorCargo.snapshotJson())
            saveIfChanged(st, STATE_DEALS, dealsWatch.snapshotJson())
            saveIfChanged(st, STATE_AGREEMENTS, agreementWatch.snapshotJson())
            saveIfChanged(st, STATE_POLICIES, policyWatch.snapshotJson())
            saveIfChanged(st, ServerOutage.STATE, serverOutage.snapshotJson())
            saveIfChanged(st, STATE_MYALERTS, myEngine.snapshotJson())
            saveIfChanged(st, STATE_SECTIONS, JSONObject().also { o -> missingSections.forEach { (k, v) -> o.put(k, v) } }.toString())
            val cd = countdown.snapshotJson()
            if (cd != lastSavedCountdown) {
                st.saveState(STATE_COUNTDOWN, cd)
                lastSavedCountdown = cd
            }
            if (lastMetaWriteMs?.let { now - it < META_EVERY_MS } != true) {
                st.saveState(STATE_META, JSONObject().put("lastStepMs", now).toString())
                lastMetaWriteMs = now
            }
            }
            null
        } catch (e: Exception) {
            e.javaClass.simpleName
        }
    }

    // ---- checks ----

    private var sustainDaysNow: Map<String, Double>? = null
    private var craftDeliveries: List<Delivery> = emptyList()
    private var industryDeliveries: List<Delivery> = emptyList()
    private var craftDeliveriesSeen = false
    private var industryDeliveriesSeen = false
    private var standingCarriers: Map<String, List<Long>> = emptyMap()
    private var uegStandingNow: Double? = null
    /** d47: "WSA standing is maxed until 4:03 AM" by faction id, from the last `/factions` read; valid until [maxedUntilMs] (the next reset). */
    private var maxedNotes: Map<String, String> = emptyMap()
    private var maxedUntilMs: Long = 0L
    private var uegTierNow: String? = null

    /** The small status the Calendar screen shows (UEG standing, break-ins, Cameron techs still needed). */
    private fun saveGlance() {
        val snap = snapshot
        val miss = snap?.let { s -> BreakInNames.cameronMissing(s.known).map { (names ?: TechNames()).name(it) } } ?: emptyList()
        runCatching { store?.saveState(GlanceD7.STATE, GlanceD7.json(uegStandingNow, uegTierNow, snap?.breakIns, miss, wallMs(), breakInWatch.nextTryDay)) }
    }

    private fun doResearch() {
        if (!ensureClock(Check.RESEARCH)) return
        ensureNames(Check.RESEARCH)
        val result = read("/research", Check.RESEARCH) ?: return
        val snap = try {
            Parsers.research(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.RESEARCH)
        }
        val before = snapshot
        snapshot = snap
        if (before != null && (before.job?.techId != snap.job?.techId || before.job2?.techId != snap.job2?.techId)) {
            scheduler.setTimer(Check.ME, time.nowMs() + 5_000) // d24: a job ended or started, so the bank and the draws changed
        }
        runCatching { ScoreParts.fromResearch(bodyOf(result), programIds) }.getOrNull()?.takeIf { programIds.isNotEmpty() }?.let { notePart(it) }
        run { // 0.5.1d3: the lab has been idle for a while (amber on the card)
            val now = wallMs()
            val since = AttentionSources.labIdleSince(labIdleSince, snap.job == null, now)
            if (since != labIdleSince) { labIdleSince = since; runCatching { store?.saveState(STATE_LAB_IDLE, (since ?: 0L).toString()) } }
            attention.set("lab", AttentionSources.labIdle(since, now), now)
            // dev build only: the Dev page's switch puts one made-up amber line on the card so its look can be judged on the phone
            val dev = if (local.solwatch.app.BuildConfig.DEV) runCatching { store?.loadState(AttentionSources.DEV_TEST_STATE) == "1" }.getOrDefault(false) else false
            attention.set("devtest", if (dev) listOf(AttentionSources.devTestLine()) else emptyList(), now)
        }
        alerts += research2Watch.update(snap.job2, names ?: TechNames(), clock, wallMs(), snap.job)
        alerts += breakInWatch.update(snap.breakIns, clock, wallMs())
        saveGlance()
        if (result is ApiResult.Ok || queue == null) refreshQueue(Check.RESEARCH)
        feedWatcher()
        scheduler.done(Check.RESEARCH, time.nowMs())
    }

    /** `/me` (about 300 bytes): company name, money and income for the widget; also gives our company id. */
    private fun doMe() {
        if (!ensureClock(Check.ME)) return
        val result = read("/me", Check.ME) ?: return
        val info = GlanceParse.me(bodyOf(result)) ?: return badData(Check.ME)
        meInfo = info
        if (flareNow() == null) info.rpRate?.let { normalRpRate = it }
        myId = info.id
        myIdAt = time.nowMs()
        info.score?.let { sc ->
            val next = ScoreDay.next(scoreState, sc, wallMs())
            if (next != scoreState) {
                scoreState = next
                runCatching { store?.saveState(ScoreDay.STATE, next) }
            }
        }
        scheduler.done(Check.ME, time.nowMs())
    }

    private var scoreState: String? = runCatching { store?.loadState(ScoreDay.STATE) }.getOrNull()

    /** d43: today's operation-level and active-craft counts, for the score breakdown on Home. */
    private var scoreCounts: String? = runCatching { store?.loadState(ScoreBreakdown.STATE) }.getOrNull()
    /** d45: every part of the score, counted from reads the app already makes (see [ScoreParts]). */
    private var scoreParts: String? = runCatching { store?.loadState(ScoreParts.STATE) }.getOrNull()
    private var programIds: Set<String> = emptySet()
    private var bodyScores: Map<String, BodyScore> = emptyMap()
    private var bodyScoresAt = Long.MIN_VALUE
    private fun notePart(updates: Map<String, Number>?) {
        if (updates.isNullOrEmpty()) return
        val next = ScoreParts.merge(scoreParts, updates)
        if (next != scoreParts) {
            scoreParts = next
            runCatching { store?.saveState(ScoreParts.STATE, next) }
        }
    }

    /** The worlds' type and science (for surveys and firsts): read now and then, tried again soon after a failure. */
    private fun ensureBodyScores(owner: Check) {
        if (bodyScores.isNotEmpty() && !stale(bodyScoresAt, NAMES_REFRESH_MS)) return
        if (!stale(bodyScoresAt, RETRY_CONTEXT_MS) && bodyScores.isEmpty()) return
        bodyScoresAt = time.nowMs() - NAMES_REFRESH_MS + RETRY_CONTEXT_MS
        val r = read("/reference/bodies", owner, optional = true) ?: return
        runCatching { ScoreParts.bodies(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { bodyScores = it; bodyScoresAt = time.nowMs() }
    }

    private fun noteScoreCounts(op: Int? = null, craft: Int? = null) {
        val next = ScoreBreakdown.next(scoreCounts, wallMs(), op, craft)
        if (next != scoreCounts) {
            scoreCounts = next
            runCatching { store?.saveState(ScoreBreakdown.STATE, next) }
        }
    }

    private fun doCompany() {
        if (!ensureClock(Check.COMPANY)) return
        ensureNames(Check.COMPANY)
        if (queueStep != stepNo && !refreshQueue(Check.COMPANY)) return // already read this step: don't download it twice
        feedWatcher()
        scheduler.done(Check.COMPANY, time.nowMs())
        // d36: no extra read at a construction's ready time: finishes are collected by this ordinary read and go out as one group
        scheduler.clearTimer(Check.COMPANY)
    }

    /** `/defense` (about 4 KiB, 304 when unchanged): hazard forecasts, damage to us, debris in low Earth orbit. A timer reads it again when a forecast lands or a repair mark is due. */
    private fun doDefense() {
        if (!ensureClock(Check.DEFENSE) || !ensureMe(Check.DEFENSE)) return
        ensurePlaces(Check.DEFENSE)
        ensureOurPlaces(Check.DEFENSE)
        val result = read("/defense", Check.DEFENSE) ?: return
        val state = try {
            DefenseParse.parse(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.DEFENSE)
        }
        val ctx = HazardContext(
            myId, allyIds, ourPlaces ?: emptySet(), missionNamesNow, snapshot?.known ?: emptySet(), safeModeNow, placeNames,
            allyIds.associateWith { companyNames[it] ?: "An ally" },
        )
        defenseIncidents = state.incidents
        defenseHits = state.outpostHits(myId)
        alerts += hazards.update(state, ctx, clock, wallMs())
        attention.set("repairs", hazards.attentionLines(clock, wallMs()), wallMs())
        hazardsKnown = true
        scheduler.done(Check.DEFENSE, time.nowMs())
        scheduler.clearTimer(Check.DEFENSE)
        hazards.nextDueMs(clock, wallMs())?.let { scheduler.setTimer(Check.DEFENSE, time.nowMs() + (it - wallMs())) }
        // d24: a flare cuts the RP income while it lasts: read `/me` a minute after it starts and a minute after it ends, so the card shows the real figures
        clock?.let { c ->
            val now = wallMs()
            state.incidents.filter { it.hazardId == "flare" }.flatMap { listOfNotNull(it.startDay, it.endDay) }
                .map { c.realMsFor(it) + 60_000L }.filter { it > now }.minOrNull()
                ?.let { scheduler.setTimer(Check.ME, time.nowMs() + (it - now)) }
        }
    }

    /** `/contracts` (about 1.6 KiB on the wire, 304 when unchanged): the board digest, our results, alliance jobs. */
    private fun doContracts() {
        if (!ensureClock(Check.CONTRACTS) || !ensureMe(Check.CONTRACTS)) return
        val result = read("/contracts", Check.CONTRACTS) ?: return
        val state = try {
            ContractsParse.parse(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.CONTRACTS)
        }
        alerts += codex.tips(CodexParse.tips(state.offers), clock, wallMs())
        alerts += contractsWatch.update(state, myId, contractFilter, clock, wallMs(), if (wallMs() < maxedUntilMs) maxedNotes else emptyMap())
        scheduler.done(Check.CONTRACTS, time.nowMs())
    }

    /** `/factions` (about 5 KiB): deals offered to us, answers to our proposals, expiry reminders, ship broker listings. */
    private fun doFactions() {
        if (!ensureClock(Check.FACTIONS) || !ensureMe(Check.FACTIONS)) return
        ensurePlaces(Check.FACTIONS)
        val result = read("/factions", Check.FACTIONS) ?: return
        val state = try {
            FactionsParse.parse(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.FACTIONS)
        }
        runCatching { BallotParse.parse(bodyOf(result)) }.getOrNull()?.let { b ->
            ballotNow = b
            alerts += ballotWatch.update(b, clock, wallMs())
        }
        runCatching { StandingParse.parse(bodyOf(result)) }.getOrNull()?.let {
            alerts += standingWatch.update(it, clock, wallMs())
            if (it.uegStanding != null) uegStandingNow = it.uegStanding
            if (it.uegTier != null) uegTierNow = it.uegTier
            saveGlance()
        }
        runCatching { Dash.json(bodyOf(result), wallMs(), myId, clock)?.let { store?.saveState(Dash.STATE, it) } }
        // d47: which factions are maxed today, for the contract-board alerts
        runCatching {
            val c = clock
            if (c != null) {
                val resetMs = StandingPace.nextResetMs(c, wallMs())
                maxedNotes = StandingPace.maxedNotes(StandingPace.parse(bodyOf(result)), local.solwatch.app.ui.TimeText.stamp(resetMs, date = false))
                maxedUntilMs = resetMs
            }
        }
        runCatching { HalcyonParse.parse(bodyOf(result)) }.getOrNull()?.let { alerts += halcyonWatch.update(it, clock, wallMs()) }
        alerts += dealsWatch.update(state, placeNames, goods?.mapValues { it.value.name } ?: emptyMap(), clock, wallMs()) { good, place -> stockQtyNow["$place|$good"] }
        // d31: the UEG tax cut agreement (its end for Home, and the two alerts when it runs out)
        alerts += agreementWatch.update(runCatching { Agreements.parse(bodyOf(result)) }.getOrDefault(emptyList()), clock, wallMs())
        runCatching { store?.saveState(TaxDeal.STATE, TaxDeal.json(agreementWatch.taxEndMs)) }
        // d32: Earth's policies, how long each ran (Global events) and when one passes or lapses
        alerts += runCatching { policyWatch.update(bodyOf(result), clock, wallMs()) }.getOrDefault(emptyList())
        scheduler.done(Check.FACTIONS, time.nowMs())
        scheduler.clearTimer(Check.FACTIONS)
        listOfNotNull(dealsWatch.nextDueMs(state, clock), agreementWatch.nextDueMs(wallMs())).minOrNull()
            ?.let { scheduler.setTimer(Check.FACTIONS, time.nowMs() + (it - wallMs())) }
    }

    /** `/reference` (about 1.5 KiB, 304 when unchanged): a changed rules version means a new game version; places and goods are then read again. */
    private fun doRules() {
        val result = read("/reference", Check.RULES, optional = true) ?: return
        val version = try {
            RulesParse.version(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.RULES)
        }
        if (gameVersion.changedFrom(version)) { placesAt = 0L; goodsAt = 0L } // read the reference data again at once
        alerts += gameVersion.update(version, wallMs())
        scheduler.done(Check.RULES, time.nowMs())
    }

    /** `/records`: our new badges, and a rival being first in Sol on a badge. Silent at the first look. */
    private fun doRecords() {
        if (!ensureMe(Check.RECORDS)) return
        ensureCompanyNames(Check.RECORDS)
        val result = read("/records", Check.RECORDS, optional = true) ?: return
        ensureBodyScores(Check.RECORDS)
        myId?.let { id -> runCatching { ScoreParts.firsts(bodyOf(result), id, bodyScores) }.getOrNull()?.let { notePart(mapOf("firstBig" to it.first, "firstSmall" to it.second)) } }
        val rows = try {
            RecordsParse.badges(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.RECORDS)
        }
        alerts += badgeWatch.update(rows, myId, { id -> companyNames[id] ?: "Company #$id" }, wallMs())
        scheduler.done(Check.RECORDS, time.nowMs())
    }

    /** `/news`: lines that name us (sabotage, raids, crew lost, ...). Silent at the first look. */
    private fun doNews() {
        if (!ensureMe(Check.NEWS)) return
        ensureCompanyNames(Check.NEWS)
        val result = read("/news", Check.NEWS, optional = true) ?: return
        val rows = try {
            NewsParse.rows(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.NEWS)
        }
        alerts += newsWatch.update(rows, myId, myId?.let { companyNames[it] }, wallMs())
        darkAlerts(newsWatch.takeDark())
        scheduler.done(Check.NEWS, time.nowMs())
    }

    /** d16: a company went dark (or came back). An unallied one leaves derelicts: one read of `/craft/map` (only then) gives their salvage value. */
    private fun darkAlerts(rows: List<NewsRow>) {
        if (rows.isNotEmpty()) companyListAt = Long.MIN_VALUE // Intel should follow soon: read the company list again
        fun fresh(id: Long?, name: String, dark: Boolean) =
            (id ?: companyNames.entries.firstOrNull { it.value == name }?.key)?.let { darkStatus.news(it, dark, wallMs()) } ?: true
        for (r in rows.sortedBy { it.id }) DarkCompany.parseReturn(r)?.let { if (fresh(r.companyId, it, false)) alerts += DarkCompany.returnAlert(it, r.id, r.day, wallMs()) }
        val events = rows.mapNotNull { DarkCompany.parse(it) }.filter { fresh(it.companyId, it.name, true) }
        if (events.isEmpty()) return
        val craftBody = if (events.any { !it.allied && it.companyId != null }) read("/craft/map", Check.NEWS, optional = true)?.let { bodyOf(it) } else null
        for (e in events) {
            val s = if (!e.allied && e.companyId != null && craftBody != null) runCatching { DarkCompany.salvage(craftBody, e.companyId) }.getOrNull() else null
            alerts += DarkCompany.alert(e, s, rows.first { it.id == e.newsId }.day, wallMs())
        }
    }

    /** 0.5.1d21: companies whose status changed without a Solar News line. One read of `/craft/map` for the derelicts, only when one went dark. */
    private fun darkStatusAlerts() {
        val changes = darkStatus.due(wallMs())
        if (changes.isEmpty()) return
        val craftBody = if (changes.any { it.dark }) read("/craft/map", Check.NEWS, optional = true)?.let { bodyOf(it) } else null
        alerts += DarkCompany.statusAlerts(
            changes, { companyNames[it] ?: "Company #$it" }, { id -> craftBody?.let { DarkCompany.salvage(it, id) } },
            clock?.gameDayAt(wallMs()) ?: 0.0, wallMs(),
        )
    }

    /** `/account` (about 0.4 KiB): the daily login gift. A timer reads it again at the last-call mark. */
    private fun doAccount() {
        val result = read("/account", Check.ACCOUNT, optional = true) ?: return
        val streak = try {
            AccountParse.streak(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.ACCOUNT)
        }
        alerts += giftWatch.update(streak, wallMs())
        scheduler.done(Check.ACCOUNT, time.nowMs())
        scheduler.clearTimer(Check.ACCOUNT)
        giftWatch.nextDueMs(wallMs())?.let { scheduler.setTimer(Check.ACCOUNT, time.nowMs() + (it - wallMs())) }
    }

    private fun doCalendar() {
        if (!ensureClock(Check.CALENDAR, force = true)) return
        scheduler.done(Check.CALENDAR, time.nowMs())
    }

    /** Rebuilds the calendar from what has been read and sends any countdown warning that is due. No reads. */
    private fun updateCalendar() {
        val c = clock ?: return
        val now = wallMs()
        val rm = researchModel()
        val built = Calendar.build(c, now, companyDates, modelJob(snapshot?.job, rm?.slots?.getOrNull(0)), names ?: TechNames(), yard.items(), unitNames, placeNames, powerRulesDay, hazards.repairsDue(), ballotNow, research2 = modelJob(snapshot?.job2, rm?.slots?.getOrNull(1)), own = ownDates.all(), breakIns = snapshot?.breakIns, nextBreakInTry = breakInWatch.nextTryDay, standingReset = true)
        val refreshed = HashSet<CalendarSource>().apply {
            add(CalendarSource.RULES)
            add(CalendarSource.OWN)
            if (powerRulesDay != null) add(CalendarSource.POWER)
            if (hazardsKnown) add(CalendarSource.DEFENSE)
            if (ballotNow != null) add(CalendarSource.FACTIONS)
            if (companyDates != null) add(CalendarSource.COMPANY)
            if (snapshot != null) add(CalendarSource.RESEARCH)
            if (yardKnown) add(CalendarSource.FLEETS)
        }
        book.merge(built, now, refreshed)
        alerts += countdown.check(book.visible(), now)
        alerts += reminders.check(book.visible(), now)
        alerts += ownDates.check(now, c)
    }

    private fun doTick() {
        val due = watcher.nextDueMs() ?: return
        if (due > wallMs()) return
        val c = clock ?: return
        if (watcher.waitingOnIdle() && refreshQueue(Check.RESEARCH)) feedWatcher()
        alerts += watcher.tick(wallMs(), names ?: TechNames(), c)
    }

    private fun feedWatcher() {
        val c = clock ?: return
        val s = snapshot ?: return
        alerts += watcher.update(s, queue ?: emptyList(), names ?: TechNames(), c, wallMs())
    }

    // ---- chat and combat ----

    /** The chat switches (set by the screen). Both Off = no chat read at all. */
    /** What the user ignores (set by the screen each turn). */
    @Volatile var ignore: IgnoreSettings = IgnoreSettings()

    @Volatile var chatGlobal: Boolean = true
    @Volatile var chatAlliance: Boolean = true

    /** The company names whose logos are known (a name with no logo counts as known). Set by the service. */
    @Volatile var logoNames: () -> Set<String> = { emptySet() }
    /** Gets the logos read from `/companies` (name to saved logo, empty when none). Set by the service. */
    @Volatile var onLogos: (Map<String, String>) -> Unit = {}
    /** d39: company colours (name to "#rrggbb") come from the same `/companies` read as the logos; [colorsKnown] is true once some are saved. */
    @Volatile var onColors: (Map<String, String>) -> Unit = {}
    /** d54: names of the pirate bands, from the same `/companies` reads. */
    @Volatile var onPirates: (Set<String>) -> Unit = {}
    @Volatile var colorsKnown: () -> Boolean = { true }
    private var logosTriedAt = Long.MIN_VALUE

    /** Saves a block of raw battle evidence (see [BattleEvidence]); set by the service, which keeps them in a small file. */
    @Volatile var onEvidence: (String) -> Unit = {}
    private var lastFleetsBody: String? = null
    private var lastMapBody: String? = null

    /** When this pass added an alert that is evidence-worthy (our fight, or a fleet heading for a point in open space), saves the raw lists. */
    private fun captureEvidence(firstNew: Int) {
        val triggers = alerts.subList(firstNew, alerts.size).filter { BattleEvidence.isTrigger(it) }
        if (triggers.isEmpty()) return
        val why = triggers.joinToString("; ") { it.kind + ": " + it.title }.take(400)
        val stamp = java.text.SimpleDateFormat("d MMM yyyy HH:mm:ss", java.util.Locale.ENGLISH).format(java.util.Date(wallMs()))
        runCatching { onEvidence(BattleEvidence.build(stamp, why, lastFleetsBody, lastMapBody)) }
    }

    /** The shape of lists the app does not read yet (see [ShapeNote]), for the Support report. */
    @Volatile private var seenShapesMap: Map<String, String> = emptyMap()
    fun seenShapes(): List<String> = seenShapesMap.map { (k, v) -> "$k: $v" }

    /** Gets our alliance's name from `/alliance` (read every half hour for the allies). Set by the service. */
    @Volatile var onAllianceName: (String) -> Unit = {}
    val chat: ChatWatcher = restoreOr(STATE_CHAT, { ChatWatcher.restore(it) }) { ChatWatcher() }
    val combat: CombatWatcher = restoreOr(STATE_COMBAT, { CombatWatcher.restore(it) }) { CombatWatcher() }
    val ownFleets: OwnFleetsWatcher = restoreOr(STATE_OWN, { OwnFleetsWatcher.restore(it) }) { OwnFleetsWatcher() }
    val yard: YardWatcher = restoreOr(STATE_YARD, { YardWatcher.restore(it) }) { YardWatcher() }
    private var yardKnown = false
    private var craftRefitItems: List<YardItem> = emptyList()   // d23: refits of freighters and other craft (`/company` `workBills`)
    private var craftBuildItems: List<YardItem> = emptyList()   // d21: freighters and other craft being built (`/industry`)
    /** Crew spare at each of our places (`/company` `sustainment`), for the ships-being-built card. */
    private var yardCrewSpare: Map<String, Double>? = null
    private val yardCardWatch: YardCardWatcher = restoreOr(YardCardWatcher.STATE, { YardCardWatcher.restore(it) }) { YardCardWatcher() }
    private var yardCardJson: String? = null
    val storage: StorageWatcher = restoreOr(STATE_STORAGE, { StorageWatcher.restore(it) }) { StorageWatcher() }
    val stockRun: StockWatcher = restoreOr(STATE_STOCK, { StockWatcher.restore(it) }) { StockWatcher() }
    val siteRun: SiteWatcher = restoreOr(STATE_SITES, { SiteWatcher.restore(it) }) { SiteWatcher() }
    val driverWatch: DriverWatcher = restoreOr(STATE_DRIVERS, { DriverWatcher.restore(it) }) { DriverWatcher() }
    val construction: ConstructionWatcher = restoreOr(STATE_CONSTRUCTION, { ConstructionWatcher.restore(it) }) { ConstructionWatcher() }
    val companyWatch: CompanyWatcher = restoreOr(STATE_COMPANY, { CompanyWatcher.restore(it) }) { CompanyWatcher() }.also { it.supplyAlerts = false }
    val powerWatch: PowerWatcher = restoreOr(STATE_POWER, { PowerWatcher.restore(it) }) { PowerWatcher() }
    // d32 ladder: our fleet lands in 15 minutes (was 30)
    val fleetFlights: TripWatcher = restoreOr(STATE_FLIGHTS, { TripWatcher.restore(it, true, 15) }) { TripWatcher(true, 15) }
    val elevatorCargo: TripWatcher = restoreOr(STATE_ELEVATOR, { TripWatcher.restore(it, false) }) { TripWatcher(false) }
    val gameVersion: GameVersionWatcher = restoreOr(STATE_GAMEVERSION, { GameVersionWatcher.restore(it) }) { GameVersionWatcher() }
    val newPlaces: NewPlacesWatcher = restoreOr(STATE_NEWPLACES, { NewPlacesWatcher.restore(it) }) { NewPlacesWatcher() }
    val badgeWatch: BadgeWatcher = restoreOr(STATE_BADGES, { BadgeWatcher.restore(it) }) { BadgeWatcher() }
    val darkStatus: DarkStatus = restoreOr(DarkStatus.STATE, { DarkStatus.restore(it) }) { DarkStatus() }
    val newsWatch: NewsWatcher = restoreOr(STATE_NEWS, { NewsWatcher.restore(it) }) { NewsWatcher() }
    val ballotWatch: BallotWatcher = restoreOr(STATE_BALLOT, { BallotWatcher.restore(it) }) { BallotWatcher() }
    val standingWatch: StandingWatcher = restoreOr(STATE_STANDING, { StandingWatcher.restore(it) }) { StandingWatcher() }
    val halcyonWatch: HalcyonWatcher = restoreOr(STATE_HALCYON, { HalcyonWatcher.restore(it) }) { HalcyonWatcher() }
    val seedWatch: SeedShipWatcher = restoreOr(STATE_SEED, { SeedShipWatcher.restore(it) }) { SeedShipWatcher() }
    val guardWatch: GuardWatcher = restoreOr(STATE_GUARD, { GuardWatcher.restore(it) }) { GuardWatcher() }
    /** d7: power share per place from the last `/industry` read; a place at 90% or more is covered by its own power alert, not by a list of sites. */
    private var powerShareNow: Map<String, Double> = emptyMap()
    val shipOrganics: ShipOrganicsWatcher = restoreOr(STATE_SHIP_ORGANICS, { ShipOrganicsWatcher.restore(it) }) { ShipOrganicsWatcher() }
    val codex: CodexWatcher = restoreOr(STATE_CODEX, { CodexWatcher.restore(it) }) { CodexWatcher() }
    val standingLaunchWatch: StandingLaunchWatcher = restoreOr(STATE_STANDING_LAUNCH, { StandingLaunchWatcher.restore(it) }) { StandingLaunchWatcher() }
    val giftWatch: DailyGiftWatcher = restoreOr(STATE_GIFT, { DailyGiftWatcher.restore(it) }) { DailyGiftWatcher() }
    private var ballotNow: BallotState? = null
    val contractsWatch: ContractWatcher = restoreOr(STATE_CONTRACTS, { ContractWatcher.restore(it) }) { ContractWatcher() }
    val dealsWatch: DealWatcher = restoreOr(STATE_DEALS, { DealWatcher.restore(it) }) { DealWatcher() }
    val policyWatch: PolicyWatcher = restoreOr(STATE_POLICIES, { PolicyWatcher.restore(it) }) { PolicyWatcher() }
    val agreementWatch: AgreementWatcher = restoreOr(STATE_AGREEMENTS, { AgreementWatcher.restore(it) }) { AgreementWatcher() }
    /** What the user wants on the contract board digest (Settings, Notify, Contracts). */
    @Volatile var contractFilter: ContractFilter = ContractFilter()
    val hazards: HazardWatcher = restoreOr(STATE_HAZARDS, { HazardWatcher.restore(it) }) { HazardWatcher() }
    private var safeModeNow: Map<Long, Long?> = emptyMap()
    private var missionNamesNow: Map<Long, String> = emptyMap()
    private var labIdleSince: Long? = runCatching { store?.loadState(STATE_LAB_IDLE)?.toLongOrNull()?.takeIf { it > 0 } }.getOrNull()
    private var hazardsKnown = false
    /** Alerts made outside the watcher (a new app version), added by the service; taken into the next step so they are saved and shown. */
    val external = java.util.concurrent.ConcurrentLinkedQueue<Alert>()
    /** The user's own rules (set by the service each turn from Settings, My alerts). */
    @Volatile var myRules: List<MyRule> = emptyList()
    val myEngine: MyAlertsEngine = restoreOr(STATE_MYALERTS, { MyAlertsEngine.restore(it) }) { MyAlertsEngine() }
    private var stockHoursNow: Map<String, Double> = emptyMap()
    private var stockPlacesNow: Map<String, List<String>> = emptyMap()
    /** What we hold: "place|good" to quantity, from the last industry read (used to say whether a deal can be covered). */
    private var stockQtyNow: Map<String, Double> = emptyMap()
    private var supplyHoursNow: Map<String, Double> = emptyMap()
    /** The game day the power rules start, from the last `/industry` read (null until one was made). */
    private var powerRulesDay: Double? = null
    /** Crew per place as of the last `/company` read (null until one was made; the sites alerts then say "crew not checked"). */
    private var crew: Map<String, Pair<Double, Double>>? = null
    /** d36: hazard incidents from the last `/defense` read (the sites alert uses the active ones, e.g. a Mars dust storm). */
    private var defenseIncidents: List<HazardIncident> = emptyList()
    /** d43: our outposts waiting after a hazard hit (the sites alert names the hit). */
    private var defenseHits: List<OutpostHit> = emptyList()

    /**
     * Industry. For now: storage filling up, from `/industry` (about 60 KiB a read, never answers 304, so the interval
     * matters). Stock running out and stopped or slowed sites come later, from `/industry/flows`.
     */
    private fun doIndustry() {
        if (!ensureClock(Check.INDUSTRY)) return
        ensurePlaces(Check.INDUSTRY)
        ensureGoods(Check.INDUSTRY)
        val c = clock ?: return
        val known = goods
        if (known == null) { // without the goods' weights the keep-limit correction cannot be made: stay quiet, try again later
            scheduler.done(Check.INDUSTRY, time.nowMs())
            return
        }
        val result = read("/industry", Check.INDUSTRY) ?: return
        val rooms = try {
            IndustryModel.storage(bodyOf(result), known, c.gameDayAt(wallMs()))
        } catch (e: JSONException) {
            return badData(Check.INDUSTRY)
        }
        // d31: the live sales, UEG sales tax and upkeep rates, for Home's Money lines (same read)
        runCatching { MoneyRates.json(bodyOf(result), wallMs())?.let { store?.saveState(MoneyRates.STATE, it) } }
        alerts += storage.update(rooms, placeNames, clock, wallMs(), known.mapValues { it.value.name })
        industryDeliveries = SupplyDeliveries.fromIndustry(bodyOf(result))
        industryDeliveriesSeen = true
        runCatching { ScoreBreakdown.opLevels(bodyOf(result)) }.getOrNull()?.let { noteScoreCounts(op = it); notePart(mapOf("op" to it)) }
        runCatching { ScoreParts.modules(bodyOf(result)) }.getOrNull()?.let { notePart(mapOf("module" to it)) }
        standingCarriers = SupplyDeliveries.standingCarriers(bodyOf(result))
        runCatching { YardParse.craftBuilds(bodyOf(result)) }.getOrNull()?.let { cb ->
            if (cb != craftBuildItems) { craftBuildItems = cb; if (yardKnown) refreshYardCard() }
        }
        runCatching { IndustryParse.stock(bodyOf(result)) }.getOrNull()?.let { lines ->
            stockHoursNow = MyValuesParse.stockHours(lines, clock)
            stockPlacesNow = lines.groupBy({ it.goodId }, { it.placeId }).mapValues { it.value.distinct() }
            stockQtyNow = lines.associate { "${it.placeId}|${it.goodId}" to it.qty }
            // d35: mass drivers (launches nobody ordered, Keep 0 on upkeep, a launch about to drain a place)
            runCatching { DriverData.parse(bodyOf(result)) }.getOrNull()?.let { dd ->
                alerts += driverWatch.update(dd, stockQtyNow, crew, known.mapValues { it.value.name }, placeNames, clock, wallMs())
            }
        }
        runCatching { PowerState.parse(bodyOf(result)) }.getOrNull()?.let { ps ->
            ps.rulesDay?.let { powerRulesDay = it }
            powerShareNow = ps.places.associate { it.placeId to it.share }
            alerts += powerWatch.update(ps, placeNames, clock, wallMs())
            attention.set("life", ps.places.filter { it.lifeShare < 0.9999 }.map { pl ->
                val n = placeNames[pl.placeId] ?: GameText.tidy(pl.placeId)
                AttentionLine("life", "Life support short at $n", "Life support gets ${PowerWatcher.pctText(pl.lifeShare)}% of its power. The crew there is at risk.")
            }, wallMs())
        }
        runCatching { TripParse.elevatorTrips(bodyOf(result), known.mapValues { it.value.name }) { id -> placeNames[id] ?: GameText.tidy(id) } }.getOrNull()?.let { trips ->
            alerts += elevatorCargo.update(trips, clock, wallMs())
        }
        scheduler.done(Check.INDUSTRY, time.nowMs())
        scheduler.clearTimer(Check.INDUSTRY)
        elevatorCargo.nextDueMs(clock, wallMs())?.let { scheduler.setTimer(Check.INDUSTRY, time.nowMs() + (it - wallMs())) }

        // Stock running out: needs `/industry/flows` to tell real use (production, upkeep) from other falls. That read
        // (about 24 KiB, answers 304 when nothing changed) is optional: if it fails, only this check is skipped this turn.
        if (time.nowMs() < flowsBlockedUntil) return
        val flowsResult = read("/industry/flows", Check.INDUSTRY, optional = true)
        if (flowsResult == null) { // failed: ask again later, not every turn, and storage is not held up
            flowsBlockedUntil = time.nowMs() + SETUP_RETRY_MS
            return
        }
        val flows = runCatching { FlowsParse.stock(bodyOf(flowsResult)) }.getOrNull() ?: return
        val stock = runCatching { IndustryParse.stock(bodyOf(result)) }.getOrNull() ?: return
        alerts += stockRun.update(stock, flows, known, placeNames, clock, wallMs(), Inbound.parse(bodyOf(result)))

        // Production sites held up (stopped or slowed), with the evidence: crew, stock, keep limits.
        val sites = runCatching { SitesParse.sites(bodyOf(flowsResult)) }.getOrNull() ?: return
        val keeps = runCatching { IndustryParse.keepLimits(bodyOf(result)) }.getOrNull() ?: emptyMap()
        val qty = stock.associate { "${it.placeId}|${it.goodId}" to it.qty }
        alerts += siteRun.update(sites, keeps, qty, crew, known.mapValues { it.value.name }, placeNames, clock, wallMs(), defenseIncidents, defenseHits, powerShareNow).map { a ->
            // a stop at a place whose crews walked off the job (Solar News, Clear Sky): say so instead of leaving a puzzling crew reason
            val note = if (a.kind == "site_stopped" || a.kind == "site_stopped_again") newsWatch.walkOffNote(a.title, wallMs()) else null
            // d48: the same for a power cut by saboteurs; the game labels it "staffing", so drop the "possibly a hazard hit or a walkout" guess
            val sab = if ((a.kind == "site_stopped" || a.kind == "site_stopped_again") && note == null) newsWatch.sabotageNote(a.title, wallMs()) else null
            when {
                note != null -> a.copy(text = a.text + "\n" + note)
                sab != null -> a.copy(text = a.text.replace(": possibly a hazard hit or a walkout", "") + "\n" + sab)
                else -> a
            }
        }
        attention.set("repeatstop", siteRun.repeatLines(wallMs()), wallMs())
    }

    private var goods: Map<String, GoodInfo>? = null
    private var flowsBlockedUntil = Long.MIN_VALUE
    private var goodsAt = Long.MIN_VALUE

    /** `/reference/goods` (about 1.5 KiB, answers 304): each good's weight and kind, refreshed daily. */
    private fun ensureGoods(owner: Check) {
        if (goods != null && !stale(goodsAt, NAMES_REFRESH_MS)) return
        if (!stale(goodsAt, RETRY_CONTEXT_MS) && goods == null) return
        goodsAt = time.nowMs() - NAMES_REFRESH_MS + RETRY_CONTEXT_MS
        val r = read("/reference/goods", owner) ?: return
        runCatching { IndustryParse.goods(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            goods = it
            goodsAt = time.nowMs()
        }
    }

    private fun <T> restoreOr(name: String, restore: (String) -> T, fresh: () -> T): T =
        runCatching { store?.loadState(name)?.let(restore) }.getOrNull() ?: fresh()

    private var myId: Long? = null
    private var myIdAt = Long.MIN_VALUE
    private var allyIds: Set<Long> = emptySet()
    private var marked = false
    private var allyMarks: Map<Long, String> = emptyMap() // our alliance's Rival / Friendly / Ally marks (d25)
    private var branded = false // we are on the UEG's terrorist list (d25)
    private var allianceAt = Long.MIN_VALUE
    private var unitRoles: Map<String, String>? = null
    private var unitNames: Map<String, String> = emptyMap()
    private var militaryAt = Long.MIN_VALUE
    private var placeNames: Map<String, String> = emptyMap()
    private var placeBodies: Map<String, String>? = null
    private var placesAt = Long.MIN_VALUE
    private var ourPlaces: Set<String>? = null
    private var ourPlacesAt = Long.MIN_VALUE
    private var navyId: Long? = null
    private var navyLearned = false
    private var navyTriedAt = Long.MIN_VALUE
    private val companyNames = HashMap<Long, String>()

    private fun doChat() {
        val path = ChatSwitches.path(chatGlobal, chatAlliance)
        if (path == null) {
            scheduler.done(Check.CHAT, time.nowMs())
            return
        }
        if (!ensureClock(Check.CHAT) || !ensureMe(Check.CHAT)) return
        val result = read(path, Check.CHAT) ?: return
        val messages = try {
            ChatParse.parse(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.CHAT)
        }
        messages.forEach { companyNames.putIfAbsent(it.companyId, it.companyName) }
        val muted = ignore
        alerts += chat.update(messages, myId, chatGlobal, chatAlliance, clock) { muted.chatMuted(it.companyId, it.companyName) }
        // logos of the companies that talk: one read of /companies (about 30 KiB, 304 when unchanged) when someone new appears, at most every 6 hours
        val known = logoNames()
        // d55: a new sender is looked up within half an hour; a read that is only for the colours backs off to 6 hours (it used to repeat every 30 minutes while no colour came back)
        val newSender = messages.any { it.companyName !in known }
        if ((newSender || !colorsKnown()) && stale(logosTriedAt, if (newSender) 30 * 60_000L else 6 * 3_600_000L)) {
            logosTriedAt = time.nowMs()
            read("/companies", Check.CHAT, optional = true)?.let { r ->
                runCatching { GameLogo.allFrom(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onLogos)
                runCatching { GameLogo.colorsFrom(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onColors)
                runCatching { GameLogo.piratesFrom(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onPirates)
            }
        }
        scheduler.done(Check.CHAT, time.nowMs())
    }

    val craft: CraftWatcher = restoreOr(STATE_CRAFT, { CraftWatcher.restore(it) }) { CraftWatcher() }

    /**
     * Our craft. The read itself runs on the slow safety interval; arrivals come from a due-time timer: after every read the
     * scheduler is told to read again just after the next arrival (plus a few seconds), in every preset.
     */
    private fun doCraft() {
        if (!ensureClock(Check.CRAFT) || !ensureMe(Check.CRAFT)) return
        val result = read("/craft", Check.CRAFT) ?: return
        val data = try {
            CraftParse.parse(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.CRAFT)
        }
        runCatching { ShapeNote.of(bodyOf(result), listOf("stranded", "standingLaunches")) }.getOrNull()?.let { seenShapesMap = it }
        lastCraft = data.missions
        ScoreBreakdown.activeCraft(data.missions, myId)?.let { noteScoreCounts(craft = it); notePart(mapOf("craft" to it)) }
        ensureBodyScores(Check.CRAFT)
        runCatching { ScoreParts.survey(bodyOf(result), bodyScores) }.getOrNull()?.let { notePart(it) }
        safeModeNow = data.safeMode
        missionNamesNow = data.missions.associate { it.id to it.name }
        alerts += craft.update(data, myId, clock, wallMs())
        alerts += CommsLimit.alerts(data.missions, myId, clock, wallMs())
        // 0.5.1d3: escape capsules (red) and safe mode we set ourselves (amber) on the card
        val craftLines = CraftWatcher.attentionLines(data, data.missions.associate { it.id to it.name })
        attention.set("capsules", craftLines.filter { it.group == "capsules" }, wallMs())
        attention.set("safe", craftLines.filter { it.group == "safe" }, wallMs())
        // 0.5.1d2: standing launches that skipped twice or paused (same read, no extra cost)
        runCatching { StandingLaunchParse.parse(bodyOf(result)) }.getOrNull()?.let { items ->
            alerts += standingLaunchWatch.update(items, { id -> placeNames[id] ?: GameText.tidy(id) }, clock, wallMs())
            attention.set("standing", standingLaunchWatch.attentionLines(items) { id -> placeNames[id] ?: GameText.tidy(id) }, wallMs())
        }
        val organics = CrewOrganics.alerts(data.missions, myId, sustainDaysNow, placeNames, clock, wallMs())
        alerts += organics
        if (sustainDaysNow != null) attention.set("organics", organics.map { AttentionLine("organics", it.title, it.text) }, wallMs())
        craftDeliveries = SupplyDeliveries.fromCraft(data.missions, myId)
        craftDeliveriesSeen = true
        scheduler.done(Check.CRAFT, time.nowMs())
        scheduler.clearTimer(Check.CRAFT)
        craft.nextDueMs(wallMs(), clock)?.let { scheduler.setTimer(Check.CRAFT, time.nowMs() + (it - wallMs())) }
    }

    private fun doFleetMap() {
        if (!ensureClock(Check.FLEETS_MAP)) return
        val ctx = combatContext(Check.FLEETS_MAP) ?: return
        val result = read("/fleets/map", Check.FLEETS_MAP) ?: return
        val data = try {
            CombatParse.fleetMap(bodyOf(result))
        } catch (e: JSONException) {
            return badData(Check.FLEETS_MAP)
        }
        lastMapBody = bodyOf(result)
        // d43: the Intel tab's lists, from the same read (nothing extra fetched)
        runCatching {
            val built = Intel.build(bodyOf(result), myId, companyNames, companyKinds, unitNames, placeNames, clock, wallMs(), darkStatus.dark)
            val (withDone, memory) = Intel.remember(built, runCatching { store?.loadState(Intel.MEMORY_STATE) }.getOrNull(), wallMs(), darkStatus.dark)
            if (memory != intelMemory) { intelMemory = memory; runCatching { store?.saveState(Intel.MEMORY_STATE, memory) } }
            Intel.toJson(withDone)
        }.getOrNull()?.let { j ->
            val stable = j.substringAfter("\"building\"") // the read time alone is not a change
            if (stable != intelJson) { intelJson = stable; runCatching { store?.saveState(Intel.STATE, j) } }
        }
        val firstNew = alerts.size
        alerts += combat.update(data, ctx, clock, wallMs())
        attention.set("fleet", incomingFleetLines(data, ctx, clock, wallMs()), wallMs())
        captureEvidence(firstNew)
        scheduler.done(Check.FLEETS_MAP, time.nowMs())
    }

    /** The ships-being-built card: our builds by place with the crew line, saved for the Home tab, and the two alerts. */
    private fun refreshYardCard() {
        val places = YardCard.places(yard.items() + craftBuildItems + craftRefitItems, yardCrewSpare, unitNames, placeNames, clock)
        val json = YardCard.toJson(places)
        if (json != yardCardJson) { yardCardJson = json; runCatching { store?.saveState(YardCard.STATE, json) } }
        alerts += yardCardWatch.update(places, clock, wallMs(), yardCrewSpare != null)
    }

    private fun doFleets() {
        if (!ensureClock(Check.FLEETS)) return
        val ctx = combatContext(Check.FLEETS) // may be null (for example the unit roles could not be read); yards do not need it
        val result = read("/fleets", Check.FLEETS) ?: return
        val body = bodyOf(result)
        val parsed = try {
            CombatParse.ownFleets(body)
        } catch (e: JSONException) {
            return badData(Check.FLEETS)
        }
        lastFleetsBody = body
        myId?.let { id -> runCatching { ScoreParts.ships(body, id) }.getOrNull()?.let { notePart(mapOf("ship" to it)) } }
        val firstNew = alerts.size
        navyId = parsed.second
        navyLearned = true
        runCatching { CombatParse.navy(body) }.getOrNull()?.let { companyNames[it.first] = it.second }
        if (ctx != null) alerts += ownFleets.update(parsed.first, ctx, clock, wallMs())

        // refits and new ship builds at our yards (same read, no extra cost)
        runCatching { YardParse.parse(body) }.getOrNull()?.let { items ->
            yardKnown = true
            alerts += yard.update(items, unitNames, placeNames, clock, wallMs())
            refreshYardCard()
        }
        // our fleets in flight (same read, no extra cost)
        if (ensureMe(Check.FLEETS)) {
            runCatching { TripParse.fleetMoves(body, myId, unitNames) { id -> placeNames[id] ?: openSpace(id) ?: segName(id) ?: GameText.tidy(id) } }.getOrNull()?.let { trips ->
                alerts += fleetFlights.update(trips, clock, wallMs())
            }
        }
        // d26: our seed ship's flight (same read, no extra cost)
        if (myId != null) runCatching { SeedParse.moves(body, myId, { id -> placeNames[id] ?: GameText.tidy(id) }) }.getOrNull()?.let { moves ->
            alerts += seedWatch.update(moves, clock, wallMs())
        }
        // d7: organic supplies aboard our ships and the alliance Navy (same read, no extra cost)
        runCatching { ShipOrganicsParse.parse(body) }.getOrNull()?.let { ships ->
            val pn = { id: String -> placeNames[id] ?: openSpace(id) ?: segName(id) ?: GameText.tidy(id) }
            // 0.5.1d8: what the place holds in organics and any delivery on its way, so the alert says whether help is near
            val hereNote = { place: String ->
                val held = stockQtyNow["$place|crew_supplies"]
                val c = clock
                val soon = if (c == null) null else (craftDeliveries + industryDeliveries).filter { it.placeId == place && !it.arriveDay.isNaN() && it.arriveDay >= c.gameDayAt(wallMs()) }.minByOrNull { it.arriveDay }
                val a1 = if (held == null) "" else "This place holds ${GameText.tonnes(held)} of organics."
                val a2 = if (soon == null || c == null) "" else " A delivery of ${GameText.tonnes(soon.qty)} arrives in ${ResearchWatcher.durationText(((soon.arriveDay - c.gameDayAt(wallMs())) * 24.0 / c.timeScale))}."
                a1 + a2
            }
            alerts += shipOrganics.update(ships, pn, clock, wallMs(), hereNote)
            attention.set("shiporg", shipOrganics.attentionLines(ships, pn, clock, hereNote), wallMs())
        }
        // guard duties: a fleet chasing on its own (same read, no extra cost)
        runCatching { GuardParse.parse(body) }.getOrNull()?.let { items ->
            alerts += guardWatch.update(items, { id -> placeNames[id] ?: GameText.tidy(id) }, clock, wallMs())
        }
        captureEvidence(firstNew)
        scheduler.done(Check.FLEETS, time.nowMs())
        // a due-time read just after the next ready time, so the ordinary read can stay slow (the craft-arrival pattern)
        scheduler.clearTimer(Check.FLEETS)
        listOfNotNull(yard.nextDueMs(wallMs(), clock), fleetFlights.nextDueMs(clock, wallMs()), seedWatch.nextDueMs(clock, wallMs())).minOrNull()?.let { scheduler.setTimer(Check.FLEETS, time.nowMs() + (it - wallMs())) }
    }

    /** Gathers what the combat alerts need (each piece is read only when stale). Null if something essential is missing. */
    private fun combatContext(owner: Check): CombatContext? {
        if (!ensureMe(owner)) return null
        ensureAlliance(owner)
        ensureMarks(owner)
        ensureNavy(owner)
        ensureCompanyNames(owner)
        ensureMilitary(owner)
        ensurePlaces(owner)
        ensureOurPlaces(owner)
        val me = myId ?: return null
        val roles = unitRoles ?: return null
        val places = ourPlaces ?: return null
        val friends = HashSet<Long>().apply {
            add(me)
            addAll(allyIds)
            navyId?.let { add(it) }
        }
        return CombatContext(
            me, friends, places, roles.filterValues { it == "combat" || it == "capital" }.keys, unitNames, placeNames,
            placeBodies ?: emptyMap(), HashMap(companyNames), marked, ignore,
            marks = allyMarks, branded = branded, earthFightDay = companyDates?.earthFightDay,
        )
    }

    private fun stale(at: Long, maxAge: Long) = at == Long.MIN_VALUE || time.nowMs() - at >= maxAge

    private fun ensureMe(owner: Check): Boolean {
        if (myId != null && !stale(myIdAt, ONE_HOUR_MS)) return true
        val r = read("/me", owner) ?: return myId != null
        val id = runCatching { CombatParse.myId(bodyOf(r)) }.getOrNull()
        if (id != null) {
            myId = id
            myIdAt = time.nowMs()
        }
        return myId != null
    }

    /**
     * Our alliance's navy fights on our side, so its fleets must never raise an alarm. Its id comes from `/fleets`, which the
     * fleet-map check would otherwise only learn after its own first look. Read once; a failure is retried in 10 minutes.
     */
    private fun ensureNavy(owner: Check) {
        if (navyLearned || !stale(navyTriedAt, RETRY_CONTEXT_MS)) return
        navyTriedAt = time.nowMs()
        val r = read("/fleets", owner) ?: return
        runCatching { CombatParse.navy(bodyOf(r)) }.onSuccess {
            navyId = it?.first
            it?.let { n -> companyNames[n.first] = n.second }
            navyLearned = true
        }
    }

    /**
     * Every company's name from `/companies`, so a fleet alert says "Random Sums" and not "Company #15" when that company never
     * spoke in chat. Optional: a failed read just leaves the numbers. Read at most every hour (304 when unchanged),
     * so a company that went dark or came back shows within about an hour.
     */
    private fun ensureCompanyNames(owner: Check) {
        if (!stale(companyListAt, 3_600_000L)) return
        companyListAt = time.nowMs() - 3_600_000L + RETRY_CONTEXT_MS // on failure, try again soon
        val r = read("/companies", owner, optional = true) ?: return
        runCatching { CombatParse.companyNames(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { names ->
            names.forEach { (id, name) -> companyNames.putIfAbsent(id, name) }
            runCatching { CombatParse.companyKinds(bodyOf(r)) }.getOrNull()?.let { companyKinds.putAll(it) }
            runCatching { CombatParse.companyDark(bodyOf(r)) }.getOrNull()?.let { darkStatus.look(it, myId, wallMs()) }
            runCatching { GameLogo.piratesFrom(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onPirates)
            runCatching { GameLogo.navyOfFrom(bodyOf(r)) }.getOrNull()?.let { navyOf = it; applyNavyLogos() }
            companyListAt = time.nowMs()
        }
    }

    private var companyListAt = Long.MIN_VALUE
    private val companyKinds = HashMap<Long, String>()
    private var navyOf: Map<String, Long> = emptyMap()
    private var allianceLogos: Map<Long, String> = emptyMap()

    /** d46: a player navy wears its alliance's logo, matched by `navyOf`; runs when either read has come in. */
    private fun applyNavyLogos() {
        GameLogo.navyLogos(navyOf, allianceLogos).takeIf { it.isNotEmpty() }?.let(onLogos)
    }
    private var intelJson: String? = null
    private var intelMemory: String? = null

    private fun ensureAlliance(owner: Check) {
        if (!stale(allianceAt, HALF_HOUR_MS)) return
        allianceAt = time.nowMs() - HALF_HOUR_MS + RETRY_CONTEXT_MS // on failure, try again soon
        val r = read("/alliance", owner) ?: return
        runCatching { Seizure.alerts(bodyOf(r), { id -> placeNames[id] ?: GameText.tidy(id) }, clock, wallMs()) }.getOrNull()?.let { alerts += it }
        runCatching { GameLogo.navyLogosFrom(bodyOf(r)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onLogos)
        runCatching { GameLogo.allianceLogosById(bodyOf(r)) }.getOrNull()?.let { allianceLogos = it; applyNavyLogos() }
        runCatching { CombatParse.alliance(bodyOf(r)) }.getOrNull()?.let {
            allyIds = it.memberIds
            allyMarks = it.marks
            companyNames.putAll(it.names)
            if (it.name.isNotEmpty()) onAllianceName(it.name)
            allianceAt = time.nowMs()
        }
    }

    /**
     * Whether WE are marked hostile (a caught spy of ours): `/discoveries` `hostileTo`, the alliances we are marked hostile to. Then Earth and
     * Moon space is not safe for us. `/alliance` `hostileMarks` is the opposite (rival spies caught on us, marked hostile to our alliance)
     * and must not be used: it made routine UEG Navy patrols alert as threats (2026-11-30).
     */
    private fun ensureMarks(owner: Check) {
        if (!stale(marksAt, HALF_HOUR_MS)) return
        marksAt = time.nowMs() - HALF_HOUR_MS + RETRY_CONTEXT_MS // on failure, try again soon
        val r = read("/discoveries", owner, optional = true) ?: return
        runCatching { CombatParse.markedHostile(bodyOf(r)) }.getOrNull()?.let {
            marked = it
            marksAt = time.nowMs()
        }
        // 0.5.1d8: codex finds, from the same read (no extra traffic)
        runCatching { CodexParse.finds(bodyOf(r)) }.getOrNull()?.let { f ->
            alerts += codex.update(f, clock, wallMs())
            attention.set("codex", codex.attentionLines(f), wallMs())
        }
        // d25: branded terrorists are fair game for the UEG Navy and in Earth and Moon space; read with the marks, half-hourly
        val me = myId ?: return
        read("/ueg", owner, optional = true)?.let { u ->
            val body = bodyOf(u)
            runCatching { CombatParse.branded(body, me) }.getOrNull()?.let { branded = it }
            // d30: UEG projects under construction, for Home (same read, no extra traffic)
            runCatching { UegProjects.json(body, me)?.let { store?.saveState(UegProjects.STATE, it) } }
        }
    }

    private var marksAt = Long.MIN_VALUE

    private fun ensureMilitary(owner: Check) {
        if (unitRoles != null && !stale(militaryAt, NAMES_REFRESH_MS)) return
        if (!stale(militaryAt, RETRY_CONTEXT_MS) && unitRoles == null) return
        militaryAt = time.nowMs() - NAMES_REFRESH_MS + RETRY_CONTEXT_MS
        val r = read("/reference/military", owner) ?: return
        runCatching { CombatParse.military(bodyOf(r)) }.getOrNull()?.let {
            unitRoles = it.first
            unitNames = it.second
            militaryAt = time.nowMs()
        }
    }

    private fun ensurePlaces(owner: Check) {
        if (placeBodies != null && !stale(placesAt, NAMES_REFRESH_MS)) return
        if (!stale(placesAt, RETRY_CONTEXT_MS) && placeBodies == null) return
        placesAt = time.nowMs() - NAMES_REFRESH_MS + RETRY_CONTEXT_MS
        val r = read("/reference/places", owner) ?: return
        runCatching { CombatParse.places(bodyOf(r)) }.getOrNull()?.let {
            placeNames = it.first
            placeBodies = it.second
            alerts += newPlaces.update(it.first, wallMs())
            placesAt = time.nowMs()
        }
    }

    /** Our places come from `/company`; reuse the read made this step, or read it when the copy is over half an hour old. */
    private fun ensureOurPlaces(owner: Check) {
        if (queueStep == stepNo || (ourPlaces != null && !stale(ourPlacesAt, HALF_HOUR_MS))) return
        if (ourPlaces == null && !stale(ourPlacesAt, RETRY_CONTEXT_MS)) return
        ourPlacesAt = time.nowMs() - HALF_HOUR_MS + RETRY_CONTEXT_MS
        refreshQueue(owner)
    }

    // ---- shared reads ----

    private fun refreshQueue(owner: Check): Boolean {
        if (queueStep == stepNo) return true // already downloaded in this step: share it, never twice
        val result = read("/company", owner) ?: return false
        return try {
            val body = bodyOf(result)
            queue = Parsers.researchQueue(body)
            ourPlaces = runCatching { CombatParse.ourPlaces(body) }.getOrNull() ?: ourPlaces
            ourPlacesAt = time.nowMs()
            runCatching { ScoreParts.fromCompany(body) }.getOrNull()?.let { notePart(it) }
            companyDates = runCatching { CompanyDates.parse(body) }.getOrNull()
            runCatching { store?.saveState(Dash.EVENTS_STATE, Dash.eventsJson(companyDates?.earthFightDay, clock)) }
            crew = runCatching { CrewParse.byPlace(body) }.getOrNull() ?: crew
            runCatching { YardParse.craftRefits(body) }.getOrNull()?.let { craftRefitItems = it }   // d23: freighter refits (`workBills`)
            runCatching { YardCrewParse.spare(body) }.getOrNull()?.let { yardCrewSpare = it; if (yardKnown) refreshYardCard() }
            supplyHoursNow = runCatching { MyValuesParse.supplies(body, clock) }.getOrNull() ?: supplyHoursNow
            companyDates?.let { alerts += construction.update(it.workBills, clock, wallMs()) } // any fresh read of the company counts
            alerts += companyWatch.update(body, placeNames, clock, wallMs())
            alerts += expertise.update(body, clock, wallMs())
            val deliveries = craftDeliveries + industryDeliveries
            alerts += crewRisk.update(body, placeNames, clock, wallMs(), SupplyDeliveries.arrivalHours(deliveries, clock, wallMs()))
            attention.set("crew", crewRisk.attentionLines(), wallMs())
            if (craftDeliveriesSeen && industryDeliveriesSeen) { // only once both lists were read: no false "nothing headed there"
                alerts += supplyOutlook.update(body, deliveries, placeNames, clock, wallMs())
                attention.set("gap", SupplyOutlook.gapLines(body, deliveries, placeNames, clock, wallMs(), standingCarriers), wallMs())
            }
            sustainDaysNow = CrewOrganics.daysByPlace(body) ?: sustainDaysNow
            queueStep = stepNo
            true
        } catch (e: JSONException) {
            badData(owner)
            false
        }
    }

    private fun ensureClock(owner: Check, force: Boolean = false): Boolean {
        val now = time.nowMs()
        // a forced refresh (the calendar check) still reuses a clock read less than a minute ago
        val maxAge = if (force) 60_000L else CLOCK_REFRESH_MS
        if (clock != null && now - clockAt < maxAge) return true
        val result = read("/clock", owner) ?: return clock != null
        return try {
            clock = Parsers.clock(bodyOf(result))
            clockAt = now
            true
        } catch (e: JSONException) {
            badData(owner)
            clock != null
        }
    }

    private fun ensureNames(owner: Check) {
        val now = time.nowMs()
        if (names != null && now - namesAt < NAMES_REFRESH_MS) return
        // Names are a nicety: on any failure fall back to tidy ids and try again in 10 minutes.
        namesAt = now - NAMES_REFRESH_MS + RETRY_NAMES_MS
        val result = read("/reference/techs", owner) ?: return
        try {
            names = Parsers.techNames(bodyOf(result))
            programIds = runCatching { ScoreParts.programIds(bodyOf(result)) }.getOrDefault(emptySet())
            namesAt = now
        } catch (e: JSONException) {
            // keep the fallback
        }
    }

    /** One read through the shared fetch layer. Returns the result when it carries a body, null otherwise (and holds the check back). */
    /** [optional]: a failure of this read (not found, server error, no network) must not delay the owner's own check. */
    private fun read(path: String, owner: Check, optional: Boolean = false): ApiResult? {
        val result = api.get(path)
        if (result !is ApiResult.Paused) reads++
        when (result) {
            is ApiResult.Ok, is ApiResult.NotModified -> { failingSinceMs = null; lastGoodMs = wallMs() }
            is ApiResult.NetworkError, is ApiResult.ServerError -> if (failingSinceMs == null) failingSinceMs = wallMs()
            else -> Unit
        }
        val event = outage.record(result)
        val stampOf = { ms: Long -> runCatching { local.solwatch.app.ui.TimeText.stamp(ms) }.getOrDefault(ms.toString()) }
        when (result) {
            is ApiResult.Ok, is ApiResult.NotModified -> serverOutage.worked(wallMs(), stampOf)
            is ApiResult.NetworkError, is ApiResult.ServerError -> serverOutage.failed(wallMs(), phoneOffline(), stampOf)
            else -> null
        }?.let {
            if (it.kind == "server_back_long") longBackTold = true
            alerts += outageAlert(it.kind, it.title, it.text)
        }
        when (event) {
            OutageTracker.Event.WENT_DOWN ->
                if (phoneOffline()) blameThePhone()
                else {
                    // The phone still looks fine, but Android can report its loss a few seconds after the first failed reads (seen 4 Dec:
                    // Wi-Fi left, the server was blamed 14 s before the loss showed). Hold the verdict for a short while.
                    pendingDownMs = wallMs()
                    connectionNote(wallMs(), "connection: reads failing, the phone has a connection; waiting before blaming the game server")
                }
            OutageTracker.Event.RECOVERED -> when {
                pendingDownMs != null -> {
                    // Back before any verdict: nothing to tell the user.
                    pendingDownMs = null
                    connectionNote(wallMs(), "connection: reads failed briefly, then worked again (no alert)")
                }
                downBlamedOnPhone -> {
                    downBlamedOnPhone = false
                    longBackTold = false
                    problem = null
                    connectionNote(wallMs(), "connection: reads working again (after the phone was offline)")
                    alerts += outageAlert("phone_online", "Phone back online", "Reads to the game work again.", Priority.LOW)
                }
                else -> {
                    problem = null
                    connectionNote(wallMs(), "connection: game server answering again")
                    // d47: the short "Server reachable again" went with the 90-second "unreachable" alert; only the long pair (15 min and more) is sent.
                    longBackTold = false
                }
            }
            OutageTracker.Event.NONE -> Unit
        }
        if (event != OutageTracker.Event.RECOVERED) settlePendingDown()
        val now = time.nowMs()
        return when (result) {
            is ApiResult.Ok, is ApiResult.NotModified -> {
                lockoutAnnounced = false
                missingSections.remove(path) // the key can read it now: a later loss is announced again
                result
            }
            is ApiResult.Paused -> {
                stopped = when (result.reason) {
                    PauseReason.NO_KEY -> "no key saved: add one in Settings, Setup"
                    PauseReason.KEY_REJECTED -> "key rejected: make a new key in the game and save it in Settings, Setup"
                    PauseReason.KEY_LOCKOUT -> "key locked out (too many bad keys): check the key"
                    PauseReason.SERVER_RATE_LIMIT -> "rate limited by the server"
                    PauseReason.OWN_RATE_LIMIT -> "paused: own rate limit"
                }
                // "Until the key changes" (no key, rejected key) is looked at again each minute: no request is sent while the
                // key is the same one, and a new key is picked up without stopping and starting the watcher.
                scheduler.postpone(owner, if (result.untilMs == Long.MAX_VALUE) now + KEY_RECHECK_MS else result.untilMs)
                null
            }
            is ApiResult.RateLimited -> {
                stopped = "rate limited by the server"
                scheduler.postpone(owner, result.untilMs)
                null
            }
            is ApiResult.KeyLockout -> {
                stopped = "key locked out (too many bad keys): check the key"
                scheduler.postpone(owner, result.untilMs)
                if (!lockoutAnnounced) {
                    lockoutAnnounced = true
                    val wall = wallMs()
                    alerts += Alert(
                        "key_lockout", Priority.URGENT, "The game paused your key",
                        "The game says too many bad keys were tried and has paused this key for a few minutes. Tests on 2026-11-20 showed the pause only ever hits wrong or revoked keys (a good key kept working during it), so this key is almost certainly refused. The app waits as told and tries once more. Check it with Check my key in Settings, Setup, or make a new key in the game.",
                        clock?.gameDayAt(wall) ?: Double.NaN, wall, "key_lockout:$wall", "fetch", "Server",
                    )
                }
                null
            }
            is ApiResult.KeyRejected -> {
                stopped = "key rejected: make a new key in the game and save it in Settings, Setup"
                scheduler.postpone(owner, now + KEY_RECHECK_MS)
                val wall = wallMs()
                alerts += Alert(
                    "key_rejected", Priority.URGENT, "The game rejected your key",
                    "Watching is paused. The key may be revoked, changed or unused for 90 days. Make a new key in the game (Settings, Account, API keys) and save it in Sol Watch under Settings, Setup.",
                    clock?.gameDayAt(wall) ?: Double.NaN, wall, "key_rejected:$wall", "fetch", "Server",
                )
                null
            }
            is ApiResult.SectionMissing -> {
                noteMissingSection(path, result.message)
                if (!optional) scheduler.postpone(owner, now + SETUP_RETRY_MS) // won't fix itself fast: don't hammer
                null
            }
            is ApiResult.BadRequest, is ApiResult.NotFound -> {
                if (!optional) scheduler.postpone(owner, now + SETUP_RETRY_MS) // won't fix itself fast: don't hammer
                null
            }
            is ApiResult.NetworkError, is ApiResult.ServerError -> {
                if (!optional) scheduler.postponeAfterFailure(owner, now + FAILURE_RETRY_MS)
                null
            }
        }
    }

    private fun bodyOf(r: ApiResult): String = when (r) {
        is ApiResult.Ok -> r.body
        is ApiResult.NotModified -> r.body
        else -> ""
    }

    private fun badData(owner: Check) {
        scheduler.postpone(owner, time.nowMs() + SETUP_RETRY_MS)
    }

    // ---- My alerts ----

    private fun myValues(): MyValues {
        val g = if (clock != null) glance() else null
        val job = snapshot?.job
        val c = clock
        val minutes = if (job != null && c != null) (job.completeDay - c.gameDayAt(wallMs())) / c.timeScale * 24.0 * 60.0 else null
        return MyValues(
            money = g?.moneyMillions, income = g?.incomePerDayMillions,
            stockHours = stockHoursNow, supplyHours = supplyHoursNow,
            researchMinutes = minutes?.coerceAtLeast(0.0), researchName = job?.let { (names ?: TechNames()).name(it.techId) },
        )
    }

    private fun myNames() = MyNames(placeNames, goods?.mapValues { it.value.name } ?: emptyMap())

    private fun evaluateMyAlerts(): List<Alert> {
        val c = clock ?: return emptyList()
        val rules = myRules
        if (rules.isEmpty()) return myEngine.update(rules, MyValues(), myNames(), 0.0, wallMs()) // keeps the state tidy
        return myEngine.update(rules, myValues(), myNames(), c.gameDayAt(wallMs()), wallMs())
    }

    /** The live line under each rule on the My alerts page ("Now $92.80B"), by rule id. */
    fun myAlertStatus(): Map<String, String> {
        val v = myValues()
        val n = myNames()
        return myRules.associate { it.id to myEngine.status(it, v, n) }
    }

    /** What the pickers on the My alerts page offer. */
    fun myChoices() = MyChoices(
        places = placeNames, goods = goods?.mapValues { it.value.name } ?: emptyMap(),
        stockPlaces = stockPlacesNow, crewPlaces = supplyHoursNow.keys.toList(),
    )

    /** Paths the game refused with a 403 ("This key can't read X"), announced once each until they read fine again. */
    private var lockoutAnnounced = false
    private val missingSections: LinkedHashMap<String, String> = restoreOr(STATE_SECTIONS, { json ->
        LinkedHashMap<String, String>().also { m ->
            val o = JSONObject(json)
            for (k in o.keys()) m[k] = o.getString(k)
        }
    }) { LinkedHashMap() }

    private fun noteMissingSection(path: String, message: String) {
        if (missingSections.containsKey(path)) return
        val section = Regex("can[\u2019']?t read ([^.]+)[.]", RegexOption.IGNORE_CASE).find(message)?.groupValues?.get(1)?.trim() ?: path
        missingSections[path] = section
        val wall = wallMs()
        alerts += Alert(
            "key_section_missing", Priority.NORMAL, "Your key cannot read $section",
            "The game refused $path: \"$message\" Alerts that need it will not come until the key's sections are changed in the game (Settings, Account, API keys). Use Check my key in Settings, Setup to see all missing sections.",
            clock?.gameDayAt(wall) ?: Double.NaN, wall, "section:$path:$wall", "fetch", "Server",
        )
    }

    private fun outageAlert(kind: String, title: String, text: String, priority: Priority = Priority.NORMAL): Alert {
        val wall = wallMs()
        return Alert(kind, priority, title, text, clock?.gameDayAt(wall) ?: Double.NaN, wall, "$kind:$wall", "fetch", "Server")
    }

    companion object {
        private const val KEY_RECHECK_MS = 60_000L
        const val STATE_RESEARCH = "research"
        const val STATE_META = "meta"
        const val STATE_COUNTDOWN = "countdown"
        const val STATE_CHAT = "chat"
        const val STATE_CRAFT = "craft"
        const val STATE_COMBAT = "combat"
        const val STATE_OWN = "ownfleets"
        const val STATE_YARD = "yard"
        const val STATE_STORAGE = "storage"
        const val STATE_STOCK = "stockrun"
        const val STATE_SITES = "sites"
        const val STATE_DRIVERS = "drivers"
        const val STATE_CONSTRUCTION = "construction"
        const val STATE_COMPANY = "company_watch"
        const val STATE_SECTIONS = "missing_sections"
        const val STATE_POWER = "power_watch"
        const val STATE_HAZARDS = "hazard_watch"
        const val STATE_CONTRACTS = "contract_watch"
        const val STATE_BALLOT = "ballot_watch"
        const val STATE_STANDING = "standing_watch"
        const val STATE_HALCYON = "halcyon_watch"
        const val STATE_GUARD = "guard_watch"
        const val STATE_SHIP_ORGANICS = "ship_organics_watch"
        const val STATE_CODEX = "codex_watch"
        const val STATE_STANDING_LAUNCH = "standing_launch_watch"
        const val STATE_LAB_IDLE = "lab_idle_since"
        const val STATE_SEED = "seed_watch"
        const val STATE_GAMEVERSION = "game_version"
        const val STATE_NEWPLACES = "new_places"
        const val STATE_GIFT = "gift_watch"
        const val STATE_BADGES = "badge_watch"
        const val STATE_NEWS = "news_watch"
        const val STATE_FLIGHTS = "fleet_flights"
        const val STATE_ELEVATOR = "elevator_cargo"
        const val STATE_DEALS = "deal_watch"
        const val STATE_AGREEMENTS = "agreement_watch"
        const val STATE_POLICIES = "policy_watch"
        const val STATE_MYALERTS = "my_alerts_state"
        const val META_EVERY_MS = 30_000L
        val HANDLED = setOf(Check.ME, Check.RESEARCH, Check.COMPANY, Check.CALENDAR, Check.CHAT, Check.FLEETS_MAP, Check.FLEETS, Check.CRAFT, Check.INDUSTRY, Check.DEFENSE, Check.CONTRACTS, Check.FACTIONS, Check.ACCOUNT, Check.RULES, Check.RECORDS, Check.NEWS)
        const val ONE_HOUR_MS = 3_600_000L
        const val HALF_HOUR_MS = 1_800_000L
        const val RETRY_CONTEXT_MS = 600_000L
        const val CLOCK_REFRESH_MS = 3_600_000L
        const val NAMES_REFRESH_MS = 86_400_000L
        const val RETRY_NAMES_MS = 600_000L
        const val FAILURE_RETRY_MS = 30_000L
        const val SETUP_RETRY_MS = 600_000L
    }
}
