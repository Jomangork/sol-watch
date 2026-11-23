package local.solwatch.app.data

import local.solwatch.app.watch.MemoryStore
import local.solwatch.app.watch.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentEtagCacheTest {
    @Test
    fun anEntrySurvivesARestartBecauseANewCacheReadsItFromTheStore() {
        val store = MemoryStore()
        PersistentEtagCache(store).put("/research", EtagCache.Entry("W/\"abc\"", """{"techs":[]}"""))
        val after = PersistentEtagCache(store).get("/research")
        assertEquals(EtagCache.Entry("W/\"abc\"", """{"techs":[]}"""), after)
        assertNull(PersistentEtagCache(store).get("/never-read"))
    }

    @Test
    fun aHugeBodyIsKeptOnlyInMemoryAndAFailingStoreNeverBreaksAnything() {
        val store = MemoryStore()
        val c = PersistentEtagCache(store, maxBodyChars = 10)
        c.put("/big", EtagCache.Entry("e", "x".repeat(50)))
        assertEquals("still served this run", "e", c.get("/big")!!.etag)
        assertNull("but not saved", PersistentEtagCache(store).get("/big"))

        val broken = object : Store by MemoryStore() {
            override fun saveState(name: String, json: String) = throw IllegalStateException("disk full")
            override fun loadState(name: String): String? = throw IllegalStateException("disk broken")
        }
        val b = PersistentEtagCache(broken)
        b.put("/x", EtagCache.Entry("e", "body"))
        assertEquals("memory still works", "body", b.get("/x")!!.body)
        assertNull(PersistentEtagCache(broken).get("/x"))
    }

    @Test
    fun aDamagedSavedEntryIsJustAMiss() {
        val store = MemoryStore().also { it.saveState("etag:/research", "{ not json") }
        assertNull(PersistentEtagCache(store).get("/research"))
    }

    @Test
    fun afterARestartTheFirstReadIsAnswered304WithTheSavedBodyInsteadOfADownload() {
        val store = MemoryStore()
        val first = Rig()
        // a fresh API on the persistent cache; the fake game answers 200 with an ETag, then 304 when it is sent back
        fun api(rig: Rig) = SolApi("https://solthegame.com/api/v1", { "k" }, rig.transport, PersistentEtagCache(store), rig.limiter, rig.time)
        first.transport.handler = { _, _ -> ok("""{"a":1}""", etag = "W/\"v1\"") }
        assertTrue(api(first).get("/research") is ApiResult.Ok)

        val restarted = Rig()
        restarted.transport.handler = { _, headers -> if (headers["If-None-Match"] == "\"v1\"") status(304) else ok("""{"a":2}""", etag = "W/\"v2\"") }
        val r = api(restarted).get("/research")
        assertEquals(ApiResult.NotModified("""{"a":1}"""), r)
        assertEquals("the saved ETag was sent, without the weak prefix", "\"v1\"", restarted.transport.requests.single().second["If-None-Match"])
    }
}
