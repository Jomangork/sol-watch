package local.solwatch.app.watch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The generated icon files are in place and the status-bar and themed icons really are white-only. */
class LogoFilesTest {
    private fun res(path: String) = File("src/main/res/$path")

    @Test
    fun theLauncherAndNotificationFilesExist() {
        for (f in listOf("drawable/ic_launcher_foreground.xml", "drawable/ic_launcher_background.xml", "drawable/ic_launcher_monochrome.xml", "drawable/ic_notify.xml", "mipmap-anydpi-v26/ic_launcher.xml", "mipmap-anydpi-v26/ic_launcher_round.xml")) {
            assertTrue("missing $f", res(f).isFile && res(f).length() > 100)
        }
    }

    @Test
    fun theStatusBarAndThemedIconsUseOnlyWhite() {
        for (f in listOf("drawable/ic_notify.xml", "drawable/ic_launcher_monochrome.xml")) {
            val colours = Regex("fillColor=\"(#[0-9A-Fa-f]+)\"").findAll(res(f).readText()).map { it.groupValues[1].uppercase() }.toSet()
            assertEquals("$f colours", setOf("#FFFFFFFF"), colours)
        }
    }

    @Test
    fun theAdaptiveIconHasAColourLayerAndAThemedLayerAndTheStatusIconIs24Dp() {
        val adaptive = res("mipmap-anydpi-v26/ic_launcher.xml").readText()
        assertTrue(adaptive.contains("ic_launcher_foreground") && adaptive.contains("<monochrome android:drawable=\"@drawable/ic_launcher_monochrome\""))
        assertFalse("themed layer is not the colour layer", adaptive.contains("<monochrome android:drawable=\"@drawable/ic_launcher_foreground\""))
        assertTrue(res("drawable/ic_notify.xml").readText().contains("android:width=\"24dp\""))
    }
}
