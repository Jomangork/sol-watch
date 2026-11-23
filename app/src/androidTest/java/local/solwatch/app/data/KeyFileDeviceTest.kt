package local.solwatch.app.data

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The real Android Keystore, in a throw-away folder with a test-only Keystore alias: the app's own key file is not touched. */
class KeyFileDeviceTest {
    private lateinit var dir: File
    private val alias = "solwatch_key_test_alias"

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(ctx.cacheDir, "keyfile_test_${System.nanoTime()}").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        runCatching {
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }

    private fun file() = KeyFile(dir, AndroidKeystoreCipher(alias))

    @Test
    fun theRealKeystoreEncryptsAndDecrypts() {
        val c = AndroidKeystoreCipher(alias)
        val secret = "test-key-0123456789-abcdef".toByteArray()
        val enc = c.encrypt(secret)
        assertTrue(enc.size > secret.size)
        assertFalse(String(enc, Charsets.ISO_8859_1).contains("0123456789-abcdef"))
        assertEquals(String(secret), String(c.decrypt(enc)))
        assertFalse("a fresh random IV each time", enc.contentEquals(c.encrypt(secret)))
    }

    @Test
    fun aKeyIsSavedEncryptedAndReadBackByAnotherInstance() {
        assertNull(file().save("TESTKEY-abcdef-123456"))
        assertEquals(listOf("sol_key.enc"), dir.list().orEmpty().sorted())
        assertFalse(File(dir, "sol_key.enc").readText().contains("TESTKEY"))
        val again = file()
        assertEquals("TESTKEY-abcdef-123456", again.read())
        assertTrue(again.isEncrypted())
    }

    @Test
    fun aPlainFileIsMigratedWithTheRealKeystore() {
        File(dir, "sol_key.txt").writeText("PLAIN-TESTKEY-999\n")
        val k = file()
        assertEquals("PLAIN-TESTKEY-999", k.read())
        assertEquals(listOf("sol_key.enc"), dir.list().orEmpty().sorted())
        assertEquals("PLAIN-TESTKEY-999", file().read())
    }

    @Test
    fun aTamperedFileGivesNoKeyInsteadOfACrash() {
        file().save("TESTKEY-xyz")
        val enc = File(dir, "sol_key.enc")
        val t = enc.readText()
        enc.writeText(t.dropLast(2) + if (t.takeLast(2) == "00") "11" else "00")
        assertNull(file().read())
        assertNotNull(enc)
    }
}
