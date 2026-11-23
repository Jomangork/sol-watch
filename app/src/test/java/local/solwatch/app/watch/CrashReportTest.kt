package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportTest {
    @Test
    fun the_note_has_the_facts_and_the_trace() {
        val text = CrashReport.text(1_800_000_000_000L, "0.1.3", "Android 17 (API 37)", "Google Pixel 9 Pro", "main", IllegalStateException("boom"))
        assertTrue(text.startsWith("Sol Watch crash note\nTime: 2027-01-"))
        assertTrue(text.contains("App: 0.1.3"))
        assertTrue(text.contains("Android: Android 17 (API 37)"))
        assertTrue(text.contains("Phone: Google Pixel 9 Pro"))
        assertTrue(text.contains("Thread: main"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))
        assertTrue(text.contains("CrashReportTest"))
    }

    @Test
    fun the_file_name_sorts_by_time() {
        val a = CrashReport.fileName(1_800_000_000_000L)
        val b = CrashReport.fileName(1_800_000_100_000L)
        assertTrue(a < b)
        assertTrue(a.startsWith("crash_") && a.endsWith(".txt"))
        assertFalse(a.contains(" "))
        assertEquals(5, CrashReport.KEEP_FILES)
    }
}
