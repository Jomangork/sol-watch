package local.solwatch.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.service.Logos
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real pictures through the real image saving, in a slot of their own ("test") so the user's logos are not touched:
 * a tiny 16 px pixel-art picture is enlarged without blur, a normal one is kept, a large one is shrunk, and a much larger one is refused.
 */
@RunWith(AndroidJUnit4::class)
class LogosDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val slot = "test"

    @After
    fun cleanUp() {
        File(context.filesDir, "logo_$slot.png").delete()
        File(context.cacheDir, "pick_test.png").delete()
    }

    private fun picture(w: Int, h: Int, checker: Boolean): Uri {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) b.setPixel(x, y, if (!checker || (x + y) % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        val f = File(context.cacheDir, "pick_test.png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(f)
    }

    private fun saved(): Bitmap = BitmapFactory.decodeFile(File(context.filesDir, "logo_$slot.png").path)

    @Test
    fun aTiny16PixelPictureIsEnlargedWithoutBlur() {
        assertEquals(Logos.PickResult.SAVED, Logos.setImage(context, slot, picture(16, 16, checker = true)))
        val b = saved()
        assertEquals(128, b.width)
        assertEquals(128, b.height)
        // every pixel is still pure black or pure white: nothing was smoothed into grey
        for (y in 0 until 128 step 3) for (x in 0 until 128 step 3) {
            val p = b.getPixel(x, y)
            assertTrue("pixel $x,$y was $p", p == 0xFF000000.toInt() || p == 0xFFFFFFFF.toInt())
        }
        // and the 8 x 8 blocks are whole: the first block is one colour, the next block over is the other
        assertEquals(b.getPixel(0, 0), b.getPixel(7, 7))
        assertEquals(b.getPixel(8, 0), b.getPixel(15, 7))
        assertFalse(b.getPixel(0, 0) == b.getPixel(8, 0))
    }

    @Test
    fun aNormalPictureIsKeptAsItIs() {
        assertEquals(Logos.PickResult.SAVED, Logos.setImage(context, slot, picture(200, 150, checker = false)))
        assertEquals(200, saved().width)
        assertEquals(150, saved().height)
    }

    @Test
    fun aLargerPictureIsShrunkToFit() {
        assertEquals(Logos.PickResult.SAVED, Logos.setImage(context, slot, picture(400, 300, checker = false)))
        assertEquals(256, saved().width)
        assertEquals(192, saved().height)
    }

    @Test
    fun aMuchLargerPictureIsRefusedAndSavesNothing() {
        assertEquals(Logos.PickResult.TOO_BIG, Logos.setImage(context, slot, picture(1080, 1080, checker = false)))
        assertFalse(File(context.filesDir, "logo_$slot.png").exists())
    }

    @Test
    fun somethingThatIsNotAPictureIsReportedUnreadable() {
        val f = File(context.cacheDir, "pick_test.png")
        f.writeText("not a picture")
        assertEquals(Logos.PickResult.UNREADABLE, Logos.setImage(context, slot, Uri.fromFile(f)))
    }
}
