package local.solwatch.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.service.ReportCollector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The Report for Claude built on a real Android runtime (its date formatting differs from the PC's, which hid a bug once). */
@RunWith(AndroidJUnit4::class)
class ReportDeviceTest {
    @Test
    fun theReportReadsWellOnAnAndroidRuntimeAndHasNoKey() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val report = ReportCollector.build(ctx)
        assertTrue(report.startsWith("SOL WATCH REPORT"))
        assertTrue("English month names: $report", Regex("""\d{1,2} (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) 20\d\d \d\d:\d\d:\d\d""").containsMatchIn(report))
        assertFalse("no month numbers like M11", Regex("""\sM\d""").containsMatchIn(report))
        val key = KeyFileForTest.readOrNull(ctx)
        if (key != null) assertFalse("the key must never be in the report", report.contains(key))
    }
}

private object KeyFileForTest {
    fun readOrNull(ctx: android.content.Context): String? = KeyFile(ctx).read()
}
