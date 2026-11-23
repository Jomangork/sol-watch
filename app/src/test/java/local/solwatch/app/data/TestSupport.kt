package local.solwatch.app.data

import java.io.IOException

/** A clock the test moves by hand. */
class FakeTime(var now: Long = 1_000_000L) : TimeSource {
    override fun nowMs(): Long = now
    fun advance(ms: Long) {
        now += ms
    }
}

/** Records every request and answers from [handler]. Nothing touches the network. */
class FakeTransport : Transport {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()
    var handler: (String, Map<String, String>) -> RawResponse = { _, _ -> ok("{}") }

    override fun get(url: String, headers: Map<String, String>): RawResponse {
        requests += url to headers
        return handler(url, headers)
    }
}

fun ok(body: String, etag: String? = null, wireBytes: Int = body.length): RawResponse =
    RawResponse(200, if (etag == null) emptyMap() else mapOf("etag" to etag), body, wireBytes)

fun status(code: Int, body: String = "", vararg headers: Pair<String, String>): RawResponse =
    RawResponse(code, mapOf(*headers), body, body.length)

fun failing(): FakeTransport = FakeTransport().apply { handler = { _, _ -> throw IOException("down") } }

/** An API with a fake clock and fake network, key "sol_SECRET_TEST_KEY". */
class Rig(
    val time: FakeTime = FakeTime(),
    val transport: FakeTransport = FakeTransport(),
    val limiter: RateLimiter = RateLimiter(time, capacity = 1000, perMinute = 60_000, reservePercent = 0),
    var key: String? = "sol_SECRET_TEST_KEY",
    rejected: RejectedKeyMemory = RejectedKeyMemory.inMemory(),
) {
    val api = SolApi(
        baseUrl = "https://solthegame.com/api/v1",
        keyProvider = { key },
        transport = transport,
        cache = MemoryEtagCache(),
        limiter = limiter,
        time = time,
        rejected = rejected,
    )
}
