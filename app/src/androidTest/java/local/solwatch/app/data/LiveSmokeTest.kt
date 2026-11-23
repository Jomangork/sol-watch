package local.solwatch.app.data

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A short LIVE check of the fetch layer on a real Android runtime (emulator or phone): 3 reads.
 * It needs a key in the app's private folder (files/sol_key.txt), which the person running it puts there
 * for the test and removes afterwards. Without that file the test is skipped. The key is never logged.
 */
@RunWith(AndroidJUnit4::class)
class LiveSmokeTest {
    @Test
    fun threeLiveReadsGzipEtagAnd304() {
        val keyFile = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "sol_key.txt")
        assumeTrue("No key file, test skipped", keyFile.exists())
        val key = keyFile.readText().trim()
        assumeTrue("Key file is empty", key.isNotEmpty())

        val api = SolApi(
            baseUrl = "https://solthegame.com/api/v1",
            keyProvider = { key },
            transport = HttpTransport(),
            cache = MemoryEtagCache(),
            limiter = RateLimiter(MonotonicTime),
            time = MonotonicTime,
            userAgent = "SolWatch-remake-livetest",
        )

        val clock = api.get("/clock")
        assertTrue("clock was $clock", clock is ApiResult.Ok)
        assertTrue("clock has gameDay", (clock as ApiResult.Ok).body.contains("\"gameDay\""))

        val first = api.get("/research")
        assertTrue("research first read was ${first::class.simpleName}", first is ApiResult.Ok)
        first as ApiResult.Ok
        assertTrue("research has the current job field", first.body.contains("\"research\""))

        val second = api.get("/research")
        assertEquals("second research read should be 304", ApiResult.NotModified(first.body), second)

        val stats = api.statsSnapshot()
        Log.i(
            "SolLive",
            "OK clock=${stats["/clock"]?.wireBytes}B research full=${first.wireBytes}B decoded=${first.body.length}B " +
                "reads=${stats["/research"]?.reads} notModified=${stats["/research"]?.notModified}",
        )
    }
}
