package local.solwatch.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import local.solwatch.app.data.ApiResult
import local.solwatch.app.service.Graph
import org.json.JSONObject
import java.io.File

/**
 * The Map tab: the live map page in a WebView inside the app. It always starts live (0.6.0: no Saved/Live switch, no test data).
 *  - Reads the game's own replies through the app's one shared API client (same key, same rate limiter, ETag 304s),
 *    cuts them to what the page reads ([MapLive]) and hands them to `SolMap.update`, now, on "Refresh", and every 10 minutes while the tab is open.
 *    The key is never touched here: [Graph.api] adds it.
 *  - With no key, a rejected key, or no internet, and nothing kept from an earlier read, it shows a plain message instead of a map.
 *  - The map's own view (pins, layers, range) is saved in the app's private preferences and given back on the next start.
 * The dark colour behind the page (WebView and parent) avoids a white flash before the map paints.
 */
private const val MAP_BG = 0xFF060A1E.toInt()
private const val TAG = "SolMapTab"
private const val REFRESH_MS = MapSchedule.REFRESH_MS

/** d19: the map page and its state, kept for the life of the app process */
private object KeptMap {
    var web: WebView? = null
    val ready = mutableStateOf(false)
    val inited = booleanArrayOf(false)
    var lastLiveAt = 0L   // d20: wall-clock time of the last fresh live read (0 = none yet)
    val blocked = mutableStateOf<String?>(null)   // plain message shown instead of the map; kept so it is still there when the player comes back
    var stopped = false     // review fix 2: automatic retries gave up (or could not help); only the Refresh button reads again
    var retryable = true    // set by the last failed read: can waiting help?
    var keySeen = 0         // Graph.keyVersion the Map last acted on: a new key (or none) clears the stop and the wait
    val generation = mutableIntStateOf(0)   // review fix 3: a new number makes the screen build a fresh WebView
    var crashes = 0         // times Android stopped the page since the last good read
    var dead = false        // gave up rebuilding: the message stays until the refresh button
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapScreen(padding: PaddingValues, backTo: String? = null, onLeave: () -> Unit = {}) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("map_tab", Context.MODE_PRIVATE) }
    var status by remember { mutableStateOf("") }
    val blocked by KeptMap.blocked                             // plain message shown instead of the map when nothing can be read and nothing is kept
    var refresh by remember { mutableIntStateOf(0) }
    val seenRefresh = remember { intArrayOf(0) }               // which Refresh press has been acted on (a press reads at once; coming back to the screen waits out the 10 minutes)
    // 0.6.0 review: the map reads the game only while its screen is in front. Screen off, another app or Home = no reading until it is back.
    val ready = KeptMap.ready                                  // d19: the page lives as long as the app process, so coming back to the tab is instant
    val inited = KeptMap.inited                                // the page has been started with a feed: later refreshes only call update()
    var dataTick by remember { mutableIntStateOf(0) }          // counts finished feeds, so a pending "show on map" waits for data
    val target by Graph.mapTarget

    val gen = KeptMap.generation.intValue
    val web = remember(gen) {
        KeptMap.web?.also { (it.context as? android.content.MutableContextWrapper)?.baseContext = context } ?: WebView(android.content.MutableContextWrapper(context)).also { KeptMap.web = it }.apply {
            setBackgroundColor(MAP_BG)
            settings.javaScriptEnabled = true
            addJavascriptInterface(object {
                @JavascriptInterface fun onPick(id: String, kind: String) { Log.i(TAG, "onPick $id $kind") }
                // stage 13: the page says it is ready (optional; the wait loop below stays as a fallback for one release)
                @JavascriptInterface fun onReady() { ready.value = true }
                @JavascriptInterface fun onState(json: String) {
                    // the first state after init is marked initial: never save it over a newer one
                    val initial = runCatching { JSONObject(json).optBoolean("initial", false) }.getOrDefault(true)
                    if (!initial) prefs.edit().putString("state", json).apply()
                }
            }, "SolHost")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, url: String) { ready.value = true }
                // review fix 3: Android stopped the page's process (low memory or a crash). Returning true keeps the app alive; the map is rebuilt.
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    Log.w(TAG, "map page process gone (crashed=${detail.didCrash()})")
                    renderGone()
                    return true
                }
            }
            loadUrl("file:///android_asset/solmap/solmap.html")
        }
    }
    LaunchedEffect(web) { if (KeptMap.ready.value) runCatching { web.evaluateJavascript("try{SolMap.resume()}catch(e){}", null) } }
    DisposableEffect(owner, web) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) web.evaluateJavascript("try{SolMap.pause()}catch(e){}", null)
            if (e == Lifecycle.Event.ON_RESUME) {
                web.evaluateJavascript("try{SolMap.resume()}catch(e){}", null)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // d19: leaving the tab keeps the WebView (and its page) alive; only detach it and let go of the activity
    DisposableEffect(web) { onDispose { runCatching { web.evaluateJavascript("try{SolMap.pause()}catch(e){}", null); (web.parent as? android.view.ViewGroup)?.removeView(web); (web.context as? android.content.MutableContextWrapper)?.baseContext = context.applicationContext } } }

    // Back: the map closes its card or menu first (SolMap.back(), when the page has it); otherwise leave the tab.
    BackHandler(enabled = true) {
        web.evaluateJavascript("(typeof SolMap.back==='function')?SolMap.back():false") { r -> if (r?.trim() != "true") onLeave() }
    }

    val keyVersion = Graph.keyVersion.intValue
    LaunchedEffect(ready.value, refresh, web, keyVersion) {
        if (!ready.value) return@LaunchedEffect
        // 0.6.0 recheck: the read loop is tied straight to the app being in front. repeatOnLifecycle cancels it the moment the lifecycle
        // leaves STARTED (screen off, Home, another app), without waiting for a screen update, and starts it again on return.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            waitForPage(web)
            var firstRound = true
            var retries = 0
            if (inited[0]) dataTick++   // the kept page already shows data: a pending "show on map" can run at once
            // a saved or removed key counts like the refresh button: clear the stop and the wait, read on return
            val keyChanged = keyVersion != KeptMap.keySeen
            KeptMap.keySeen = keyVersion
            val forced = refresh != seenRefresh[0] || keyChanged
            seenRefresh[0] = refresh
            if (forced) KeptMap.stopped = false
            if (KeptMap.stopped && KeptMap.blocked.value != null) return@repeatOnLifecycle   // gave up earlier: the message stays until Refresh
            // a new or rebuilt page (after Android stopped it) fills at once from the data the app already holds (no game read), before any waiting
            if (!inited[0] && feedFromCache(context, web, prefs.getString("state", null), inited, { status = it }, { KeptMap.blocked.value = it }) { dataTick++ }) Log.i(TAG, "page filled from the data already held")
            val wait = MapSchedule.waitBeforeFirstRead(KeptMap.lastLiveAt, System.currentTimeMillis(), forced, inited[0])
            if (wait > 0L) { Log.i(TAG, "back on screen: data is fresh, next read in ${wait / 1000} s"); delay(wait) }
            while (true) {
                KeptMap.retryable = true
                status = loadLive(context, web, prefs.getString("state", null), true, inited, firstRound, { status = it }, { KeptMap.blocked.value = it }) { dataTick++ }
                firstRound = false
                if (KeptMap.blocked.value == null) { retries = 0; delay(REFRESH_MS); continue }
                // no map to show: a few automatic retries at most, and none when waiting cannot help (key problems, a key without a needed section)
                val again = MapSchedule.nextRetryWait(retries, KeptMap.retryable)
                if (again == null) {
                    KeptMap.stopped = true; Log.i(TAG, "giving up until Refresh")
                    if (KeptMap.retryable) KeptMap.blocked.value = KeptMap.blocked.value?.let { MapSchedule.giveUpText(it) }
                    break
                }
                retries++
                delay(again)
            }
        }
    }

    // d13: a Home card asked to show a place: fly there once the page has data (goTo returns true/false), then clear the request
    val fed = dataTick > 0   // d19: key on "has data", not on every feed, so a later refresh does not cancel and redo the jump
    LaunchedEffect(target, fed) {
        val id = target ?: return@LaunchedEffect
        if (!fed) return@LaunchedEffect
        Log.i(TAG, "goTo $id starts (feed $dataTick)")
        val got = kotlinx.coroutines.CompletableDeferred<String>()
        val opts = ",{now:true}"
        web.evaluateJavascript("(typeof SolMap.goTo==='function')?SolMap.goTo(${lit(id)}$opts):false") { r -> got.complete(r ?: "") }
        val ok = got.await().trim() == "true"
        // stage 16: read back whether the card is open (read-only fields in the page's state)
        delay(600)
        val st = kotlinx.coroutines.CompletableDeferred<String>()
        web.evaluateJavascript("(function(){try{var u=JSON.parse(SolMap.getState()).ui||{};var i=document.getElementById('info'),r=i?i.getBoundingClientRect():null,cs=i?getComputedStyle(i):null;return JSON.stringify({cardOpen:u.cardOpen,cardId:u.cardId,cardH:u.cardH,disp:cs&&cs.display,vis:cs&&cs.visibility,op:cs&&cs.opacity,z:cs&&cs.zIndex,top:r&&Math.round(r.top),bot:r&&Math.round(r.bottom),h:r&&Math.round(r.height),w:r&&Math.round(r.width),win:[innerWidth,innerHeight],title:i&&(i.querySelector('.itt')||{}).textContent})}catch(e){return 'n/a '+e}})()") { r -> st.complete(r ?: "") }
        Log.i(TAG, "goTo $id -> $ok; card ${st.await().take(400)}")
        Graph.mapTarget.value = null
        if (!ok) status = "Could not place $id on the map"
    }

    Column(Modifier.fillMaxSize().background(Color(MAP_BG)).padding(padding).consumeWindowInsets(padding).imePadding()) { // d32: the keyboard no longer covers the time fields
        // one slim row: Back (when opened from More), refresh, and the short status; the page has its own header
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            val pad = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            val small = MaterialTheme.typography.labelLarge
            // on the More page there is no tab to show the way out (a tab needs no Back button)
            if (backTo != null) TextButton(onClick = onLeave, contentPadding = pad, modifier = Modifier.height(32.dp)) { Text("Back", style = small) }
            TextButton(onClick = { if (KeptMap.dead) { KeptMap.dead = false; KeptMap.crashes = 0; rebuildWeb() }; refresh++ }, contentPadding = pad, modifier = Modifier.height(32.dp)) { Text("\u21BB", style = small, color = Color.White) }
            if (status.isNotEmpty()) Text(status, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.labelSmall, color = Color.LightGray, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(gen) { AndroidView(factory = { web }, modifier = Modifier.fillMaxSize()) }
            blocked?.let { msg ->
                Box(Modifier.fillMaxSize().background(Color(MAP_BG)).pointerInput(Unit) { detectTapGestures { } }.padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text(msg, color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}

/**
 * Android stopped the page's process. Drop the dead WebView and make the screen build a new one (it reloads the map and reads again).
 * After a few stops in a row without a good read between, it stops rebuilding and shows a plain message until the refresh button is pressed.
 */
private fun renderGone() {
    KeptMap.crashes++
    KeptMap.ready.value = false
    KeptMap.inited[0] = false
    if (MapSchedule.rebuildAfterCrash(KeptMap.crashes)) rebuildWeb()
    else { KeptMap.dead = true; KeptMap.blocked.value = "The map stopped working. Press the refresh button to try again." }
}

private fun rebuildWeb() {
    val old = KeptMap.web
    KeptMap.web = null
    KeptMap.ready.value = false
    KeptMap.inited[0] = false
    runCatching { (old?.parent as? android.view.ViewGroup)?.removeView(old); old?.destroy() }
    KeptMap.blocked.value = null
    KeptMap.generation.intValue++
}

/** The page can report "finished" before the map code is ready or the view has a size (seen on the first start): wait for both, up to 5 s. */
private suspend fun waitForPage(web: WebView) {
    repeat(25) {
        val got = kotlinx.coroutines.CompletableDeferred<String>()
        web.evaluateJavascript("(typeof SolMap!=='undefined'&&typeof SolMap.init==='function')") { r -> got.complete(r ?: "") }
        if (got.await().trim() == "true" && web.width > 0 && web.height > 0) return
        delay(200)
    }
}

private fun lit(s: String) = JSONObject.quote(s)

private fun initJs(ourId: Long, clockJson: String, startDay: Double?, state: String?): String =
    "SolMap.init({companyId:$ourId,mode:\"ours\",clock:$clockJson" + (if (startDay != null) ",startDay:$startDay" else "") + (if (state != null) ",state:${lit(state)}" else "") + "})"

private fun js(web: WebView, code: String, tag: String? = null) {
    web.evaluateJavascript(code) { r -> if (tag != null) Log.i(TAG, "$tag -> ${r?.take(300)}") }
}

private fun history(context: Context, web: WebView) {
    val hist = File(context.getExternalFilesDir(null), "history-seed.json")
    if (hist.exists()) js(web, "SolMap.loadHistory(${lit(hist.readText())})")
}

/** d18: the last live feed, kept in memory and in the app's private cache folder: the Map tab fills at once from it and refreshes behind it. */
private class Cached(val ourId: Long, val clockJson: String, val liveJson: String, val at: Long)
private var memFeed: Cached? = null
private const val CACHE_MAX_AGE_MS = 24L * 3_600_000L
private fun cacheFile(c: Context) = File(c.cacheDir, "map_last_live.json")
private fun loadCached(c: Context): Cached? {
    memFeed?.let { return it }
    return runCatching { JSONObject(cacheFile(c).readText()).let { o -> Cached(o.getLong("ourId"), o.getString("clock"), o.getString("live"), o.getLong("at")) } }.getOrNull()?.also { memFeed = it }
}
private fun saveCached(c: Context, f: Cached) {
    memFeed = f
    runCatching { cacheFile(c).writeText(JSONObject().put("ourId", f.ourId).put("clock", f.clockJson).put("live", f.liveJson).put("at", f.at).toString()) }
}

/** What to tell the player when a read could not be made. Plain words; never contains the key. */
private fun problemText(r: ApiResult): String = when (r) {
    is ApiResult.Paused -> when (r.reason) {
        local.solwatch.app.data.PauseReason.NO_KEY -> "No API key yet. Add your key in Settings and the live map will fill in."
        local.solwatch.app.data.PauseReason.KEY_REJECTED, local.solwatch.app.data.PauseReason.KEY_LOCKOUT -> "The game did not accept the API key. Check it in Settings."
        else -> "Waiting a moment before reading the game again."
    }
    is ApiResult.KeyRejected, is ApiResult.KeyLockout -> "The game did not accept the API key. Check it in Settings."
    is ApiResult.SectionMissing -> "Your API key does not include a part of the game the map needs."
    is ApiResult.NetworkError -> "No internet connection. The map will fill in when you are back online."
    is ApiResult.RateLimited -> "The game says slow down. Trying again soon."
    else -> "The map could not read the game right now. Trying again soon."
}

/** Feeds a page that has no data yet from the last feed the app holds (memory or cache file, under 24 h old). No game read. True when it did. */
private fun feedFromCache(context: Context, web: WebView, state: String?, inited: BooleanArray, setStatus: (String) -> Unit, setBlock: (String?) -> Unit, onFed: () -> Unit): Boolean {
    val t0 = System.currentTimeMillis()
    val c = loadCached(context)?.takeIf { t0 - it.at < CACHE_MAX_AGE_MS } ?: return false
    js(web, initJs(c.ourId, c.clockJson, null, state))
    js(web, "SolMap.update(${lit(c.liveJson)}, ${c.at})")
    history(context, web)
    if (state == null) js(web, "SolMap.setMode(\"rivals\")")
    inited[0] = true
    setBlock(null)
    Log.i(TAG, "fed from cache (${(t0 - c.at) / 1000} s old) after ${System.currentTimeMillis() - t0} ms")
    setStatus("Earlier data from ${android.text.format.DateFormat.format("HH:mm", c.at)}, reading fresh data\u2026")
    onFed()
    return true
}

/**
 * Reads the game's replies (off the main thread), builds the feed, starts the map. Returns the line shown under the buttons.
 * d18: on the first round it first feeds the page from the cached last feed (so the map and a Home "show on map" request work at once),
 * then reads fresh data and only calls `update` (no second `init`, so the camera is not reset). [onFed] says "the page has data now".
 */
private suspend fun loadLive(context: Context, web: WebView, state: String?, trim: Boolean, inited: BooleanArray, useCache: Boolean, setStatus: (String) -> Unit, setBlock: (String?) -> Unit, onFed: () -> Unit): String {
    val t0 = System.currentTimeMillis()
    if (useCache && !inited[0]) feedFromCache(context, web, state, inited, setStatus, setBlock, onFed)
    val replies = HashMap<String, String>()
    val missing = ArrayList<String>()
    val problem = withContext(Dispatchers.IO) {
        val api = Graph.api(context)
        var stop: String? = null
        for (p in MapLive.REQUIRED + MapLive.OPTIONAL) {
            ensureActive()   // the player left the map: do not go on with the remaining reads of this round
            val body = when (val r = api.get(p)) {
                is ApiResult.Ok -> r.body
                is ApiResult.NotModified -> r.body
                else -> if (p in MapLive.REQUIRED) { stop = problemText(r); KeptMap.retryable = MapSchedule.retryable(r); null } else { missing += p; null }
            }
            if (body != null) replies[p] = body
            if (stop != null) break
        }
        stop
    }
    if (problem != null) {
        if (inited[0]) { setBlock(null); return "$problem Showing earlier data." }
        setBlock(problem)
        return ""
    }
    val readMs = System.currentTimeMillis() - t0
    val built = withContext(Dispatchers.Default) { MapLive.build(replies, trim) }
    if (built == null) {
        val msg = "The game's reply could not be read (clock or company missing). Try again in a moment."
        if (inited[0]) { setBlock(null); return "$msg Showing earlier data." }
        setBlock(msg)
        return ""
    }
    val now = System.currentTimeMillis()
    if (!inited[0]) {
        js(web, initJs(built.ourId, built.clockJson, null, state))
        history(context, web)
        if (state == null) js(web, "SolMap.setMode(\"rivals\")")
    }
    setBlock(null)
    js(web, "SolMap.update(${lit(built.liveJson)}, $now)")  // stage 14: the fetch time, for the "Live, updated hh:mm" chip
    inited[0] = true
    saveCached(context, Cached(built.ourId, built.clockJson, built.liveJson, now))
    KeptMap.lastLiveAt = now
    onFed()
    val kb = built.liveJson.length / 1024
    Log.i(TAG, "live update sent: $kb KB (trim=$trim), reads ${readMs} ms, missing=$missing")
    delay(1500)
    var prep = ""
    val got = kotlinx.coroutines.CompletableDeferred<String>()
    web.evaluateJavascript("JSON.stringify(SolMap.getStats())") { r -> got.complete(r ?: "") }
    val stats = got.await()
    if (MapSchedule.pageAnswered(stats)) KeptMap.crashes = 0   // the page drew the new data and answered: only now the crash count starts over
    Log.i(TAG, "getStats after live update: ${stats.take(400)}")
    Regex("prepMs\\\\?\":([0-9.]+)").find(stats)?.let { prep = " \u00B7 prep ${it.groupValues[1]} ms" }
    val clock = android.text.format.DateFormat.format("HH:mm", now)
    return "Live \u00B7 $clock \u00B7 $kb KB ${if (trim) "trimmed" else "full"} \u00B7 read ${readMs} ms$prep" + if (missing.isEmpty()) "" else " \u00B7 not read: ${missing.joinToString()}"
}
