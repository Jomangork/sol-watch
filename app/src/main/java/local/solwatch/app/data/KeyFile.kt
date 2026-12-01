package local.solwatch.app.data

import android.content.Context
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Turns the key text into bytes that are safe to leave on disk, and back. */
interface KeyCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(data: ByteArray): ByteArray
}

/**
 * AES-GCM with a key that lives inside the Android Keystore (hardware-backed where the phone has it) and never leaves
 * it: the app can ask the Keystore to encrypt and decrypt, but nobody, the app included, can read the Keystore key itself.
 * Stored form: 12-byte random IV followed by the ciphertext and tag.
 */
class AndroidKeystoreCipher(private val alias: String = "solwatch_key_v1") : KeyCipher {
    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_BYTES) { "too short" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, data, 0, IV_BYTES))
        return c.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    private companion object {
        const val IV_BYTES = 12
    }
}

private fun keystoreOrNull(): KeyCipher? = try { AndroidKeystoreCipher() } catch (e: Throwable) { null }

/**
 * Holds the game API key in the app's private "no backup" folder (other apps cannot read it, Android leaves it out of
 * cloud backups), now ENCRYPTED with a Keystore key ([KeyCipher]): a copy of the file or a backup of the phone is useless
 * without the phone's own Keystore. It is never logged, never shown again after saving, and goes only into the
 * Authorization header (see SolApi).
 *
 * Files: `sol_key.enc` (the encrypted key, as hex) and the old plain `sol_key.txt`. A plain file found on read (an older
 * version, or a key pushed by a test script) is encrypted, checked by decrypting it again, and only then removed.
 * If the phone's Keystore cannot be used, the key is kept in the plain private file as before ([isEncrypted] says which).
 * If the encrypted file cannot be decrypted (for example the Keystore was reset), [read] gives null and the file is left
 * alone: the person enters the key again.
 */
class KeyFile(private val dir: File, private val cipher: KeyCipher?) {
    constructor(context: Context) : this(context.noBackupFilesDir, keystoreOrNull())

    private val encFile get() = File(dir, "sol_key.enc")
    private val plainFile get() = File(dir, "sol_key.txt")

    @Volatile private var cachedStamp = -1L
    @Volatile private var cachedKey: String? = null

    fun read(): String? {
        val enc = encFile
        if (enc.exists()) {
            val stamp = enc.lastModified() * 31 + enc.length()
            if (stamp == cachedStamp) return cachedKey
            val key = runCatching {
                val bytes = fromHex(enc.readText().trim())
                String(cipher!!.decrypt(bytes), Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
            }.getOrNull()
            // only a key that decrypted is remembered: a failure (for example the Keystore not ready yet just after boot) is tried again next time
            if (key != null) { cachedStamp = stamp; cachedKey = key }
            return key
        }
        val plain = runCatching { plainFile.readText().trim().takeIf { it.isNotEmpty() } }.getOrNull() ?: return null
        migrate(plain)
        return plain
    }

    fun exists(): Boolean = read() != null

    /** True when the key on disk is encrypted. False when there is no key or it is in the plain private file. */
    fun isEncrypted(): Boolean = encFile.exists()

    /** Returns null when saved, or a plain-language reason when the text can't be a key. */
    fun save(raw: String): String? {
        val key = raw.trim()
        if (key.isEmpty()) return "Paste the key first."
        if (key.any { it.isWhitespace() }) return "A key has no spaces or line breaks. Paste just the key."
        if (key.length > 300) return "That is too long to be a key."
        dir.mkdirs()
        cachedStamp = -1L
        if (!writeEncrypted(key)) {
            encFile.delete()
            plainFile.writeText(key)
        } else {
            plainFile.delete()
        }
        return null
    }

    fun clear() {
        encFile.delete()
        plainFile.delete()
        cachedStamp = -1L; cachedKey = null
    }

    private fun writeEncrypted(key: String): Boolean = runCatching {
        val c = cipher ?: return false
        val hex = toHex(c.encrypt(key.toByteArray(Charsets.UTF_8)))
        val tmp = File(dir, "sol_key.enc.tmp")
        tmp.writeText(hex)
        if (String(c.decrypt(fromHex(tmp.readText().trim())), Charsets.UTF_8) != key) { tmp.delete(); return false }
        if (!tmp.renameTo(encFile)) { encFile.writeText(hex); tmp.delete() }
        true
    }.getOrDefault(false)

    private fun migrate(plain: String) {
        if (writeEncrypted(plain)) plainFile.delete()
    }

    private companion object {
        fun toHex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
        fun fromHex(s: String): ByteArray {
            require(s.length % 2 == 0) { "odd length" }
            return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
    }
}
