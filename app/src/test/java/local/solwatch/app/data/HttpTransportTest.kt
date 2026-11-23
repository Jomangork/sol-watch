package local.solwatch.app.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

/** The real HTTP code against a throwaway server on this PC (127.0.0.1). Nothing leaves the machine. */
class HttpTransportTest {
    private lateinit var server: HttpServer
    private val hitsOnTarget = AtomicInteger()
    @Volatile private var lastAuth: String? = null
    @Volatile private var lastIfNoneMatch: String? = null
    private val base get() = "http://127.0.0.1:${server.address.port}"

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private fun reply(ex: HttpExchange, code: Int, body: ByteArray = ByteArray(0), vararg headers: Pair<String, String>) {
        for ((k, v) in headers) ex.responseHeaders.add(k, v)
        ex.sendResponseHeaders(code, if (body.isEmpty() && code == 304) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
        ex.close()
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/gz") { ex ->
            lastAuth = ex.requestHeaders.getFirst("Authorization")
            hitsOnTarget.incrementAndGet()
            reply(ex, 200, gzip("""{"data":"${"a".repeat(5000)}"}"""), "Content-Encoding" to "gzip", "ETag" to "W/\"v1\"")
        }
        server.createContext("/redirect") { ex ->
            reply(ex, 302, ByteArray(0), "Location" to "$base/gz")
        }
        server.createContext("/etag") { ex ->
            lastIfNoneMatch = ex.requestHeaders.getFirst("If-None-Match")
            if (lastIfNoneMatch == "\"v1\"") reply(ex, 304)
            else reply(ex, 200, """{"v":1}""".toByteArray(), "ETag" to "W/\"v1\"")
        }
        server.createContext("/limited") { ex ->
            reply(ex, 429, """{"error":"Too many bad keys. Try again in 1 min."}""".toByteArray(), "Retry-After" to "49")
        }
        server.start()
    }

    @After
    fun stop() {
        runCatching { server.stop(0) } // one test stops it early on purpose
    }

    @Test
    fun unzipsTheBodyAndReportsTheSmallerWireSize() {
        val r = HttpTransport().get("$base/gz", mapOf("Authorization" to "Bearer k", "Accept-Encoding" to "gzip"))
        assertEquals(200, r.status)
        assertTrue("decoded body is the full JSON", r.body.length > 5000 && r.body.startsWith("""{"data":"aaa"""))
        assertTrue("wire bytes (${r.wireBytes}) are far smaller than decoded (${r.body.length})", r.wireBytes < r.body.length / 10)
        assertEquals("W/\"v1\"", r.headers["etag"]) // names are lower-cased
        assertEquals("Bearer k", lastAuth)
    }

    @Test
    fun neverFollowsARedirectSoTheKeyCannotBeSentElsewhere() {
        val r = HttpTransport().get("$base/redirect", mapOf("Authorization" to "Bearer k"))
        assertEquals(302, r.status)
        assertEquals("no second request to the redirect target", 0, hitsOnTarget.get())
        assertNull(lastAuth)
    }

    @Test
    fun errorBodiesAndRetryAfterComeThrough() {
        val r = HttpTransport().get("$base/limited", emptyMap())
        assertEquals(429, r.status)
        assertEquals("49", r.headers["retry-after"])
        assertEquals("Too many bad keys. Try again in 1 min.", SolApi.errorText(r.body))
    }

    @Test
    fun aConnectionThatCannotBeMadeThrowsIOException() {
        val closed = server.address.port
        server.stop(0)
        val result = runCatching { HttpTransport(connectTimeoutMs = 500).get("http://127.0.0.1:$closed/x", emptyMap()) }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun endToEndEtagFlowGivesNotModifiedOnTheSecondRead() {
        val time = FakeTime()
        val api = SolApi(base, { "sol_SECRET_TEST_KEY" }, HttpTransport(), MemoryEtagCache(), RateLimiter(time), time)
        val first = api.get("/etag")
        assertEquals(ApiResult.Ok("""{"v":1}""", 7), first)
        val second = api.get("/etag")
        assertEquals("\"v1\"", lastIfNoneMatch) // the weak W/ prefix was stripped
        assertEquals(ApiResult.NotModified("""{"v":1}"""), second)
    }

    @Test
    fun endToEndLockoutPausesInsteadOfLooping() {
        val time = FakeTime()
        val api = SolApi(base, { "k" }, HttpTransport(), MemoryEtagCache(), RateLimiter(time), time)
        assertTrue(api.get("/limited") is ApiResult.KeyLockout)
        repeat(5) { assertTrue(api.get("/limited") is ApiResult.Paused) }
    }
}
