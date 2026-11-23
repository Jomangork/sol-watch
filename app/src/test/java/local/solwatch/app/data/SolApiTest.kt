package local.solwatch.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SolApiTest {
    private fun header(rig: Rig, index: Int, name: String) = rig.transport.requests[index].second[name]

    @Test
    fun sendsTheKeyOnlyInTheAuthorizationHeaderAndAsksForGzip() {
        val rig = Rig()
        rig.api.get("/research")
        val (url, headers) = rig.transport.requests.single()
        assertEquals("https://solthegame.com/api/v1/research", url)
        assertEquals("Bearer sol_SECRET_TEST_KEY", headers["Authorization"])
        assertEquals("gzip", headers["Accept-Encoding"])
        assertFalse("key must not be in the URL", url.contains("SECRET"))
    }

    @Test
    fun etagIsSentBackWithTheWeakPrefixStrippedAndA304GivesTheCachedBody() {
        val rig = Rig()
        rig.transport.handler = { _, h ->
            if (h["If-None-Match"] == "\"abc\"") status(304) else ok("""{"v":1}""", etag = "W/\"abc\"", wireBytes = 40)
        }
        val first = rig.api.get("/research")
        assertEquals(ApiResult.Ok("""{"v":1}""", 40), first)
        assertNull("first read has nothing to send back", header(rig, 0, "If-None-Match"))

        val second = rig.api.get("/research")
        assertEquals("\"abc\"", header(rig, 1, "If-None-Match")) // W/ removed
        assertEquals(ApiResult.NotModified("""{"v":1}"""), second)
    }

    @Test
    fun readsThatChangeEveryTimeNeverSendOrKeepAnEtag() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> ok("{}", etag = "W/\"x\"") }
        for (path in listOf("/clock", "/me", "/company", "/industry")) {
            rig.api.get(path)
            rig.api.get(path)
        }
        assertTrue(rig.transport.requests.none { it.second.containsKey("If-None-Match") })
    }

    @Test
    fun a304WithNothingCachedIsAnErrorNotACrash() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> status(304) }
        assertEquals(ApiResult.ServerError(304), rig.api.get("/research"))
    }

    @Test
    fun differentQueriesAreCachedSeparatelyAndParametersAreSortedAndEncoded() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> ok("{}", etag = "\"e\"") }
        rig.api.get("/market/history", mapOf("limit" to "50", "good" to "water ice"))
        assertEquals("https://solthegame.com/api/v1/market/history?good=water+ice&limit=50", rig.transport.requests[0].first)
        rig.api.get("/market/history", mapOf("good" to "steel"))
        assertNull("another query must not reuse the first one's etag", header(rig, 1, "If-None-Match"))
    }

    @Test
    fun badKeysLockoutStopsAllReadsUntilItEndsAndNeverLoops() {
        val rig = Rig()
        rig.transport.handler = { _, _ ->
            status(429, """{"error":"Too many bad keys. Try again in 5 min."}""", "retry-after" to "49")
        }
        val first = rig.api.get("/clock")
        assertEquals(ApiResult.KeyLockout(rig.time.now + 49_000), first)
        assertEquals(1, rig.transport.requests.size)

        // 20 more attempts while locked out: nothing is sent.
        repeat(20) {
            val r = rig.api.get("/research")
            assertTrue(r is ApiResult.Paused && r.reason == PauseReason.KEY_LOCKOUT)
        }
        assertEquals(1, rig.transport.requests.size)

        rig.time.advance(49_001)
        rig.transport.handler = { _, _ -> ok("{}") }
        assertTrue(rig.api.get("/research") is ApiResult.Ok)
    }

    @Test
    fun aPlain429UsesRetryAfterAndPausesEveryRead() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> status(429, """{"error":"Slow down"}""", "retry-after" to "30") }
        assertEquals(ApiResult.RateLimited(rig.time.now + 30_000), rig.api.get("/research"))
        val paused = rig.api.get("/chat")
        assertTrue(paused is ApiResult.Paused && paused.reason == PauseReason.SERVER_RATE_LIMIT)
        assertEquals(1, rig.transport.requests.size)
    }

    @Test
    fun a429WithoutRetryAfterStillPausesAndALockoutDefaultsToFiveMinutes() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> status(429, """{"error":"Too many bad keys."}""") }
        assertEquals(ApiResult.KeyLockout(rig.time.now + 300_000), rig.api.get("/clock"))
    }

    @Test
    fun a401StopsAllReadsUntilTheKeyIsChanged() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> status(401, """{"error":"Bad key"}""") }
        assertEquals(ApiResult.KeyRejected, rig.api.get("/me"))
        val again = rig.api.get("/me")
        assertTrue(again is ApiResult.Paused && again.reason == PauseReason.KEY_REJECTED)
        assertEquals(1, rig.transport.requests.size)

        rig.key = "sol_ANOTHER_KEY"
        rig.transport.handler = { _, _ -> ok("{}") }
        assertTrue(rig.api.get("/me") is ApiResult.Ok)
    }

    @Test
    fun noKeyMeansNoRequest() {
        val rig = Rig(key = null)
        val r = rig.api.get("/me")
        assertTrue(r is ApiResult.Paused && r.reason == PauseReason.NO_KEY)
        assertTrue(rig.transport.requests.isEmpty())
    }

    @Test
    fun a403NamesTheMissingSection() {
        val rig = Rig()
        rig.transport.handler = { _, _ ->
            status(403, """{"error":"This key can’t read Alliance chat. Its sections are changed in Settings."}""")
        }
        val r = rig.api.get("/chat/alliance")
        assertTrue(r is ApiResult.SectionMissing && r.message.contains("Alliance chat"))
    }

    @Test
    fun otherStatusCodesAreReportedNotThrown() {
        val rig = Rig()
        rig.transport.handler = { _, _ -> status(400, """{"error":"give a good"}""") }
        assertEquals(ApiResult.BadRequest("give a good"), rig.api.get("/market/history"))
        rig.transport.handler = { _, _ -> status(404) }
        assertEquals(ApiResult.NotFound, rig.api.get("/nope"))
        rig.transport.handler = { _, _ -> status(503) }
        assertEquals(ApiResult.ServerError(503), rig.api.get("/me"))
    }

    @Test
    fun networkFailuresBecomeAResultWithNoDetailsThatCouldHoldTheKey() {
        val rig = Rig(transport = failing())
        val r = rig.api.get("/me")
        assertTrue(r is ApiResult.NetworkError)
    }

    @Test
    fun ownLimiterStopsReadsBeforeTheyAreSent() {
        val time = FakeTime()
        val rig = Rig(time = time, limiter = RateLimiter(time, capacity = 2, perMinute = 60, reservePercent = 0))
        assertTrue(rig.api.get("/a") is ApiResult.Ok)
        assertTrue(rig.api.get("/b") is ApiResult.Ok)
        val third = rig.api.get("/c")
        assertTrue(third is ApiResult.Paused && third.reason == PauseReason.OWN_RATE_LIMIT)
        assertEquals(2, rig.transport.requests.size)
    }

    @Test
    fun theKeyNeverAppearsInAnyResult() {
        val rig = Rig()
        val results = mutableListOf<ApiResult>()
        val handlers = listOf<(String, Map<String, String>) -> RawResponse>(
            { _, _ -> ok("{}", etag = "\"e\"") },
            { _, _ -> status(304) },
            { _, _ -> status(403, """{"error":"nope"}""") },
            { _, _ -> status(500) },
        )
        for (h in handlers) {
            rig.transport.handler = h
            results += rig.api.get("/research")
        }
        rig.transport.handler = { _, _ -> throw java.io.IOException("boom") }
        results += rig.api.get("/chat")
        assertTrue(results.none { it.toString().contains("SECRET") })
    }

    @Test
    fun statsCountReadsNotModifiedAndWireBytes() {
        val rig = Rig()
        var n = 0
        rig.transport.handler = { _, _ -> if (n++ == 0) ok("{}", etag = "\"e\"", wireBytes = 100) else status(304) }
        rig.api.get("/research")
        rig.api.get("/research")
        assertEquals(PathStats(reads = 2, notModified = 1, wireBytes = 100), rig.api.statsSnapshot()["/research"])
    }

    @Test
    fun theKeyIsOnlyEverSentToHttpsOrLocalhost() {
        fun build(base: String) = runCatching {
            SolApi(base, { "k" }, FakeTransport(), MemoryEtagCache(), RateLimiter(FakeTime()), FakeTime())
        }
        assertTrue(build("https://solthegame.com/api/v1").isSuccess)
        assertTrue(build("http://localhost:8080/api/v1").isSuccess)
        assertTrue(build("http://127.0.0.1:1/api/v1").isSuccess)
        assertTrue(build("http://solthegame.com/api/v1").isFailure)
        assertTrue(build("http://evil.example/api/v1").isFailure)
        assertTrue(build("ftp://solthegame.com").isFailure)
        assertTrue(build("not a url").isFailure)
    }

    @Test
    fun errorTextHandlesMissingAndEscapedText() {
        assertEquals("No error text", SolApi.errorText("<html>bad gateway</html>"))
        assertEquals("say \"hi\"", SolApi.errorText("""{"error":"say \"hi\""}"""))
        assertEquals(30, SolApi.retryAfterSeconds(" 30 "))
        assertNull(SolApi.retryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(3600, SolApi.retryAfterSeconds("999999"))
    }
}
