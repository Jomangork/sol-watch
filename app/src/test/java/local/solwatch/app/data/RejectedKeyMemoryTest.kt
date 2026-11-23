package local.solwatch.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RejectedKeyMemoryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aRefusedKeyIsNeverSentAgainEvenByANewApiObjectOrAfterARestart() {
        val file = File(tmp.root, "rejected_key.sha")
        val rig = Rig(key = "sol_REFUSED_KEY", rejected = FileRejected(file))
        rig.transport.handler = { _, _ -> status(401, """{"error":"Bad key"}""") }
        assertEquals(ApiResult.KeyRejected, rig.api.get("/me"))
        assertEquals(1, rig.transport.requests.size)

        // a brand new SolApi (a restart of the watcher, a press of "Check my key") with the same file
        val again = Rig(key = "sol_REFUSED_KEY", rejected = FileRejected(file))
        again.transport.handler = { _, _ -> status(401, """{"error":"Bad key"}""") }
        val r = again.api.get("/me")
        assertTrue(r is ApiResult.Paused && r.reason == PauseReason.KEY_REJECTED)
        assertEquals("nothing was sent", 0, again.transport.requests.size)

        // another key is sent as normal
        val other = Rig(key = "sol_A_DIFFERENT_KEY", rejected = FileRejected(file))
        other.transport.handler = { _, _ -> ok("""{"id":1}""") }
        assertTrue(other.api.get("/me") is ApiResult.Ok)
        assertEquals(1, other.transport.requests.size)
    }

    @Test
    fun theFileHoldsOnlyAFingerprintAndForgetAllowsTheKeyAgain() {
        val file = File(tmp.root, "rejected_key.sha")
        val mem = FileRejected(file)
        mem.remember("sol_SECRET_VALUE_123")
        val text = file.readText()
        assertFalse(text.contains("SECRET"))
        assertEquals(64, text.trim().length)
        assertTrue(mem.isRejected("sol_SECRET_VALUE_123"))
        assertFalse(mem.isRejected("sol_other"))
        mem.forget()
        assertFalse(mem.isRejected("sol_SECRET_VALUE_123"))
        assertFalse(file.exists())
    }

    @Test
    fun onlyTheLastFiveAreKept() {
        val mem = FileRejected(File(tmp.root, "r.sha"))
        (1..7).forEach { mem.remember("key$it") }
        assertFalse(mem.isRejected("key1"))
        assertFalse(mem.isRejected("key2"))
        assertTrue(mem.isRejected("key7"))
    }

    @Test
    fun aSecondLockoutInARowForTheSameKeyMakesItARefusedKeyAndNothingIsSentAgain() {
        val rig = Rig(key = "sol_LOCKED_KEY")
        rig.transport.handler = { _, _ -> status(429, """{"error":"Too many bad keys."}""", "retry-after" to "60") }
        assertTrue(rig.api.get("/clock") is ApiResult.KeyLockout)
        rig.time.advance(61_000)
        assertEquals("the second lockout", ApiResult.KeyRejected, rig.api.get("/clock"))
        assertEquals(2, rig.transport.requests.size)
        rig.time.advance(10 * 60_000)
        val r = rig.api.get("/clock")
        assertTrue(r is ApiResult.Paused && r.reason == PauseReason.KEY_REJECTED)
        assertEquals("no third try", 2, rig.transport.requests.size)
    }

    @Test
    fun aLockoutThatEndsWithAGoodReadIsForgotten() {
        val rig = Rig(key = "sol_GOOD_KEY")
        var locked = true
        rig.transport.handler = { _, _ -> if (locked) status(429, """{"error":"Too many bad keys."}""", "retry-after" to "60") else ok("""{"a":1}""") }
        assertTrue(rig.api.get("/clock") is ApiResult.KeyLockout)
        locked = false
        rig.time.advance(61_000)
        assertTrue(rig.api.get("/clock") is ApiResult.Ok)
        locked = true
        rig.time.advance(61_000)
        assertTrue("a new episode starts over", rig.api.get("/clock") is ApiResult.KeyLockout)
    }
}
