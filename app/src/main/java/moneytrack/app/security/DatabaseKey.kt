package moneytrack.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Supplies the SQLCipher passphrase. Every call returns a fresh copy the caller may wipe. */
fun interface DatabaseKey {
    fun passphrase(): ByteArray
}

/**
 * A random 32-byte database key, made on first launch. It is stored on disk only after being
 * encrypted with an AES key that lives inside Android Keystore and can never be exported, so the
 * file alone cannot open the database.
 */
class KeystoreDatabaseKey(
    context: Context,
    private val alias: String = "moneytrack.db.wrap",
    fileName: String = "db.key",
) : DatabaseKey {
    private val file = AtomicFile(File(context.noBackupFilesDir, fileName))

    @Synchronized
    override fun passphrase(): ByteArray {
        val stored = runCatching { file.readFully() }.getOrNull()
        if (stored != null) return unwrap(stored)

        val key = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val out = file.startWrite()
        try {
            out.write(wrap(key))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
        return key
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, wrappingKey()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun unwrap(stored: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, stored, 0, IV_BYTES))
        return cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
    }

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
    }
}
