package local.solwatch.app.data

import local.solwatch.app.watch.KeyCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeyFileTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Not real encryption: scrambles with a number so the text on disk differs and a wrong cipher fails. */
    private class Scramble(val n: Int = 7) : KeyCipher {
        override fun encrypt(plain: ByteArray) = byteArrayOf(99) + ByteArray(plain.size) { (plain[it] + n).toByte() }
        override fun decrypt(data: ByteArray): ByteArray {
            require(data.isNotEmpty() && data[0] == 99.toByte()) { "bad" }
            return ByteArray(data.size - 1) { (data[it + 1] - n).toByte() }
        }
    }

    private class Broken : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = throw IllegalStateException("no keystore")
        override fun decrypt(data: ByteArray): ByteArray = throw IllegalStateException("no keystore")
    }

    private val dir get() = tmp.root
    private fun files() = dir.list().orEmpty().sorted()

    @Test
    fun aSavedKeyComesBackAndIsNotOnDiskInTheClear() {
        val k = KeyFile(dir, Scramble())
        assertNull(k.save("abc123SECRET"))
        assertEquals("abc123SECRET", k.read())
        assertTrue(k.isEncrypted())
        assertEquals(listOf("sol_key.enc"), files())
        assertFalse(File(dir, "sol_key.enc").readText().contains("abc123SECRET"))
        assertEquals("abc123SECRET", KeyFile(dir, Scramble()).read()) // a new instance reads it too
    }

    @Test
    fun anOldPlainFileIsEncryptedOnFirstReadAndThenRemoved() {
        File(dir, "sol_key.txt").writeText("oldplainkey\n")
        val k = KeyFile(dir, Scramble())
        assertEquals("oldplainkey", k.read())
        assertEquals(listOf("sol_key.enc"), files())
        assertEquals("oldplainkey", KeyFile(dir, Scramble()).read())
    }

    @Test
    fun withoutAWorkingKeystoreTheKeyStaysInThePlainPrivateFile() {
        val k = KeyFile(dir, Broken())
        assertNull(k.save("plainkey"))
        assertEquals("plainkey", k.read())
        assertFalse(k.isEncrypted())
        assertEquals(listOf("sol_key.txt"), files())
        File(dir, "sol_key.txt").writeText("plainkey2")
        assertEquals("plainkey2", KeyFile(dir, null).read()) // no cipher at all: plain still works, nothing is lost
        assertEquals(listOf("sol_key.txt"), files())
    }

    @Test
    fun anEncryptedFileThatCannotBeReadGivesNoKeyAndIsLeftAlone() {
        KeyFile(dir, Scramble()).save("abc")
        val other = KeyFile(dir, Broken())
        assertNull(other.read())
        assertFalse(other.exists())
        assertEquals(listOf("sol_key.enc"), files())
        File(dir, "sol_key.enc").writeText("zz") // damaged text
        assertNull(KeyFile(dir, Scramble()).read())
    }

    @Test
    fun savingANewKeyReplacesTheOldOneAndClearRemovesEverything() {
        val k = KeyFile(dir, Scramble())
        k.save("first")
        assertEquals("first", k.read())
        k.save("second")
        assertEquals("second", k.read())
        File(dir, "sol_key.txt").writeText("stale")
        k.clear()
        assertTrue(files().isEmpty())
        assertNull(k.read())
        assertFalse(k.exists())
    }

    @Test
    fun theSameChecksAsBeforeStillApply() {
        val k = KeyFile(dir, Scramble())
        assertEquals("Paste the key first.", k.save("   "))
        assertTrue(k.save("two words")!!.startsWith("A key has no spaces"))
        assertTrue(k.save("x".repeat(301))!!.startsWith("That is too long"))
        assertTrue(files().isEmpty())
        assertNull(k.save("  padded  ")) // trimmed
        assertEquals("padded", k.read())
    }

    // ---- the key check ----

    @Test
    fun aKeyWithEverythingIsReportedFine() {
        val body = """{"sections":["company","research","industry","craft","fleets","account","contracts","factions","alliance","chat","alliance-chat"]}"""
        val r = KeyCheck.check(KeyCheck.sectionsOf(body))
        assertTrue(r.missing.isEmpty())
        assertEquals("The key works and can read everything the app uses.", KeyCheck.describe(r))
    }

    @Test
    fun missingSectionsAreNamedWithWhatIsLost() {
        val r = KeyCheck.check(KeyCheck.sectionsOf("""{"sections":["Company","Research","Industry","Launches and craft","Fleets","Account","Contracts","Factions and deals","Public chat"]}"""))
        assertEquals(listOf("Alliance", "Alliance chat"), r.missing.map { it.label })
        val text = KeyCheck.describe(r)
        assertTrue(text, text.contains("Optional, missing: Alliance"))
        assertTrue(text, text.contains("alliance chat"))
        assertFalse(text, text.contains("Needed, missing"))
        val needed = KeyCheck.describe(KeyCheck.check(listOf("company", "chat")))
        assertTrue(needed, needed.contains("Needed, missing: Research"))
    }

    @Test
    fun theRealIndexShapeIsUnderstood() {
        // as seen live: sections are objects with an id, a title and their endpoints
        val body = """{"sections":[
            {"id":"company","title":"Company","endpoints":[{"path":"/api/v1/me","text":"Our company"}]},
            {"id":"research","title":"Research","endpoints":[]},
            {"id":"chat","title":"Public chat","endpoints":[]}]}"""
        val s = KeyCheck.sectionsOf(body)!!
        assertEquals(listOf("company|Company", "research|Research", "chat|Public chat"), s)
        val r = KeyCheck.check(s)
        assertTrue(r.understood)
        assertEquals(listOf("Industry", "Launches and craft", "Fleets", "Account", "Contracts", "Factions and deals", "Alliance", "Alliance chat"), r.missing.map { it.label })
        assertFalse(KeyCheck.describe(r).contains("{"))
        // a title alone can match too ("Launches and craft")
        assertFalse(KeyCheck.check(listOf("x1|Launches and craft")).missing.any { it.label == "Launches and craft" })
    }

    @Test
    fun anIndexWeDoNotUnderstandNeverClaimsAnythingIsMissing() {
        assertEquals(null, KeyCheck.sectionsOf("""{"name":"Sol API"}"""))
        assertTrue(KeyCheck.describe(KeyCheck.check(null)).contains("did not say which sections"))
        val odd = KeyCheck.check(listOf("s1", "s2"))
        assertTrue(odd.missing.isEmpty())
        assertTrue(KeyCheck.describe(odd).contains("could not match"))
        assertEquals(null, KeyCheck.sectionsOf("not json"))
    }

    /** Fails the first [failures] times it is asked to decrypt, then works (a Keystore that is not ready just after boot). */
    private class FlakyOnce(private val inner: KeyCipher, var failures: Int = 1) : KeyCipher {
        override fun encrypt(plain: ByteArray) = inner.encrypt(plain)
        override fun decrypt(data: ByteArray): ByteArray {
            if (failures > 0) { failures--; throw IllegalStateException("keystore not ready") }
            return inner.decrypt(data)
        }
    }

    @Test
    fun aKeystoreThatFailsOnceDoesNotMakeTheSameFileUnreadable() {
        KeyFile(dir, Scramble()).save("abc")
        val k = KeyFile(dir, FlakyOnce(Scramble()))
        assertNull(k.read())
        assertEquals("abc", k.read()) // the failure was not remembered
        assertEquals("abc", k.read())
    }
}
