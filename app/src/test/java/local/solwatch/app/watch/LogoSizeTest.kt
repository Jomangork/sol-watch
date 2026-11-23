package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class LogoSizeTest {
    @Test
    fun aTiny16PixelLogoIsEnlargedByAWholeNumber() {
        assertEquals(LogoSizePlan.Enlarge(8), LogoSize.plan(16, 16))
        assertEquals(LogoSizePlan.Enlarge(4), LogoSize.plan(32, 20))
        assertEquals(LogoSizePlan.Enlarge(1), LogoSize.plan(127, 127))
    }

    @Test
    fun aNormalSizedPictureIsKept() {
        assertEquals(LogoSizePlan.Keep, LogoSize.plan(128, 128))
        assertEquals(LogoSizePlan.Keep, LogoSize.plan(256, 200))
    }

    @Test
    fun aLargerPictureIsShrunkKeepingItsShape() {
        assertEquals(LogoSizePlan.Shrink(256, 128), LogoSize.plan(512, 256))
        assertEquals(LogoSizePlan.Shrink(200, 256), LogoSize.plan(400, 512))
    }

    @Test
    fun aMuchLargerPictureIsRefused() {
        assertEquals(LogoSizePlan.Reject, LogoSize.plan(513, 100))
        assertEquals(LogoSizePlan.Reject, LogoSize.plan(1080, 2400))
        assertEquals(LogoSizePlan.Reject, LogoSize.plan(4000, 3000))
        assertEquals(LogoSizePlan.Reject, LogoSize.plan(0, 10))
    }
}
