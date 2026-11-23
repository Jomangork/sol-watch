package local.solwatch.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateLimiterTest {
    @Test
    fun everydayReadsStopAtTheReserveAndUrgentOnesUseIt() {
        val time = FakeTime()
        val limiter = RateLimiter(time, capacity = 30, perMinute = 60, reservePercent = 10) // reserve = 3
        repeat(27) { assertEquals("everyday read ${it + 1}", 0L, limiter.tryAcquire()) }
        assertTrue("28th everyday read must wait", limiter.tryAcquire() > 0)
        repeat(3) { assertEquals("urgent read ${it + 1}", 0L, limiter.tryAcquire(urgent = true)) }
        assertTrue("bucket is now empty", limiter.tryAcquire(urgent = true) > 0)
    }

    @Test
    fun refillsOneTokenPerSecondAtSixtyAMinute() {
        val time = FakeTime()
        val limiter = RateLimiter(time, capacity = 30, perMinute = 60, reservePercent = 0)
        repeat(30) { limiter.tryAcquire() }
        val wait = limiter.tryAcquire()
        assertTrue("wait is about a second, was $wait", wait in 1..1000)
        time.advance(1000)
        assertEquals(0L, limiter.tryAcquire())
        assertTrue(limiter.tryAcquire() > 0)
    }

    @Test
    fun refillIsCappedAtTheBurstSize() {
        val time = FakeTime()
        val limiter = RateLimiter(time, capacity = 30, perMinute = 60, reservePercent = 0)
        time.advance(60 * 60 * 1000) // an hour idle must not bank 3600 tokens
        repeat(30) { assertEquals(0L, limiter.tryAcquire()) }
        assertTrue(limiter.tryAcquire() > 0)
    }

    @Test
    fun theWaitMatchesTheMissingTokens() {
        val time = FakeTime()
        val limiter = RateLimiter(time, capacity = 2, perMinute = 30, reservePercent = 0) // one token per 2 s
        limiter.tryAcquire(); limiter.tryAcquire()
        val wait = limiter.tryAcquire()
        assertTrue("about 2000 ms, was $wait", wait in 1990..2000)
    }
}
