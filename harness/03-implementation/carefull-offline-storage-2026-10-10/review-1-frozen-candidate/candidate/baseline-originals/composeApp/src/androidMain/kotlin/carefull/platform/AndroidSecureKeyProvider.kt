package carefull.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class PersistenceFailure {
    KeyMissing, KeyAccessFailed, UnwrapFailed, CipherUnavailable, DatabaseReadFailed, UnsupportedSchema,
}

sealed interface KeyResult {
    /** Raw database secret. Held only as long as needed to open the database. */
    class Secret(val bytes: ByteArray) : KeyResult
    class Failed(val failure: PersistenceFailure) : KeyResult
}

/**
 * The DB secret (32 random bytes) is wrapped by a non-extractable Android Keystore AES-GCM key and stored as an
 * envelope in the app-private no-backup directory. The Keystore key never leaves the Keystore; the secret never
 * touches code, logs or plain files. Hardware/StrongBox backing is not claimed.
 */
class AndroidSecureKeyProvider(
    private val envelopeFile: File,
    private val alias: String = DEFAULT_ALIAS,
) {
    private val aad = "$alias|v$VERSION".encodeToByteArray()

    /**
     * [dbExists] guards the fail-closed rule: if a database already exists, a missing key/envelope is a failure,
     * never a reason to mint a new key (which would orphan or invite replacing the existing data).
     */
    fun loadOrCreate(dbExists: Boolean): KeyResult {
        val store = try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        } catch (e: Exception) {
            return KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        }
        val aliasPresent = try {
            store.containsAlias(alias)
        } catch (e: Exception) {
            return KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        }
        val envelopePresent = envelopeFile.exists()
        return when {
            envelopePresent && aliasPresent -> unwrap(store)
            envelopePresent -> KeyResult.Failed(PersistenceFailure.KeyMissing) // wrapping key gone: never overwrite
            dbExists -> KeyResult.Failed(PersistenceFailure.KeyMissing) // data exists but no key: never recreate
            else -> create(store, aliasPresent)
        }
    }

    private fun create(store: KeyStore, aliasPresent: Boolean): KeyResult = try {
        val wrapKey = if (aliasPresent) store.getKey(alias, null) as SecretKey else generateWrappingKey()
        val secret = ByteArray(SECRET_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrapKey); updateAAD(aad) }
        val ciphertext = cipher.doFinal(secret)
        val nonce = cipher.iv
        writeAtomically(byteArrayOf(VERSION.toByte()) + nonce + ciphertext)
        KeyResult.Secret(secret)
    } catch (e: Exception) {
        KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
    }

    private fun unwrap(store: KeyStore): KeyResult {
        val wrapKey = try {
            store.getKey(alias, null) as SecretKey
        } catch (e: Exception) {
            return KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        }
        return try {
            val blob = envelopeFile.readBytes()
            if (blob.size <= 1 + NONCE_BYTES || blob[0].toInt() != VERSION) return KeyResult.Failed(PersistenceFailure.UnwrapFailed)
            val nonce = blob.copyOfRange(1, 1 + NONCE_BYTES)
            val ciphertext = blob.copyOfRange(1 + NONCE_BYTES, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(aad)
            }
            KeyResult.Secret(cipher.doFinal(ciphertext))
        } catch (e: IOException) {
            KeyResult.Failed(PersistenceFailure.KeyAccessFailed)
        } catch (e: Exception) {
            KeyResult.Failed(PersistenceFailure.UnwrapFailed) // includes AEAD tag mismatch (tamper / wrong AAD)
        }
    }

    private fun generateWrappingKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply { init(spec) }.generateKey()
    }

    private fun writeAtomically(bytes: ByteArray) {
        val dir = envelopeFile.parentFile ?: throw IOException("no parent")
        if (!dir.exists() && !dir.mkdirs()) throw IOException("cannot create key dir")
        val tmp = File(dir, envelopeFile.name + ".tmp")
        tmp.writeBytes(bytes)
        try {
            Files.move(tmp.toPath(), envelopeFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), envelopeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Test/diagnostic hook: remove only the Keystore wrapping key (simulates alias loss). */
    fun deleteWrappingKeyForTest() {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(alias)
    }

    companion object {
        const val DEFAULT_ALIAS = "carefull_db_wrap_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION = 1
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val SECRET_BYTES = 32
    }
}
