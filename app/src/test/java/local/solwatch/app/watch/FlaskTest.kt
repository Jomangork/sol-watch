package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class FlaskTest {
    @Test
    fun levelShowsTheFlareAndBubblesShowARunningJob() {
        assertEquals(FlaskState.RUNNING, Flask.pick(flare = false, anyJob = true))
        assertEquals(FlaskState.IDLE, Flask.pick(flare = false, anyJob = false))
        assertEquals(FlaskState.FLARE_RUNNING, Flask.pick(flare = true, anyJob = true))
        assertEquals(FlaskState.FLARE_IDLE, Flask.pick(flare = true, anyJob = false))
    }
}
