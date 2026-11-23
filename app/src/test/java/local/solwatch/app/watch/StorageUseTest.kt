package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageUseTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun sizes_read_in_plain_units() {
        assertEquals("900 B", StorageUse.size(900))
        assertEquals("2 KB", StorageUse.size(2048))
        assertEquals("1.5 MB", StorageUse.size(1_572_864))
    }

    @Test
    fun the_database_and_its_journal_are_counted_together() {
        val dir = tmp.newFolder("databases")
        File(dir, "solwatch.db").writeBytes(ByteArray(1000))
        File(dir, "solwatch.db-journal").writeBytes(ByteArray(500))
        File(dir, "other.db").writeBytes(ByteArray(9999))
        assertEquals(1500L, StorageUse.databaseBytes(dir, "solwatch.db"))
        assertEquals(0L, StorageUse.databaseBytes(null, "solwatch.db"))
    }

    @Test
    fun reports_are_counted_and_only_report_files_are_deleted() {
        val dir = tmp.newFolder("reports")
        File(dir, "report_1.txt").writeText("aaaa")
        File(dir, "report_2.txt").writeText("bb")
        File(dir, "keep_me.txt").writeText("not a report")
        assertEquals(3 to 18L, StorageUse.reports(dir))
        assertEquals(2, StorageUse.deleteReports(dir))
        assertTrue(File(dir, "keep_me.txt").exists())
        assertEquals(0 to 0L, StorageUse.reports(File(dir, "missing")))
    }
}
