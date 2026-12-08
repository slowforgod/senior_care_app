package carefull.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The relay session on Android (AC-A03; the iOS Keychain counterpart): the small JSON `{token, expires_at, nickname}`
 * is sealed with a non-extractable Android Keystore AES-GCM key and kept in the app's private preferences, which are
 * excluded from backup and device transfer. A value that cannot be opened (key lost, damaged) is deleted and treated as
 * no session; the user logs in again. Nothing here is logged. Every call holds one process-wide lock, so
 * [clearIfToken]'s compare and delete are atomic against a login saving a new session on another thread.
 */
class AndroidSessionStore(
    context: Context,
    namespace: String? = null,
) : SessionStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val suffix = if (namespace.isNullOrBlank()) "" else ".$namespace"
    private val prefKey = "session$suffix"
    private val alias = ALIAS + suffix
    private val aad = "$alias|v1".encodeToByteArray()

    override fun load(): StoredSession? = synchronized(lock) { loadLocked() }

    override fun save(session: StoredSession): Boolean = synchronized(lock) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key(create = true)); updateAAD(aad) }
            val plain = encode(session).encodeToByteArray()
            val sealed = cipher.iv + cipher.doFinal(plain)
            plain.fill(0)
            prefs.edit().putString(prefKey, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
        } catch (e: Exception) {
            false
        }
    }

    override fun clear() {
        synchronized(lock) { prefs.edit().remove(prefKey).commit() }
    }

    override fun clearIfToken(rejectedToken: String): Boolean = synchronized(lock) {
        if (loadLocked()?.token != rejectedToken) {
            false
        } else {
            prefs.edit().remove(prefKey).commit()
            true
        }
    }

    private fun loadLocked(): StoredSession? {
        val stored = prefs.getString(prefKey, null) ?: return null
        val session = try {
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val key = key(create = false)
            if (blob.size <= NONCE_BYTES || key == null) {
                null
            } else {
                val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob.copyOfRange(0, NONCE_BYTES)))
                    updateAAD(aad)
                }
                val plain = cipher.doFinal(blob, NONCE_BYTES, blob.size - NONCE_BYTES)
                try { decode(plain.decodeToString()) } finally { plain.fill(0) }
            }
        } catch (e: java.security.GeneralSecurityException) {
            // wrong key or damaged value (AEADBadTagException, ...): the session is unusable
            null
        } catch (e: IllegalArgumentException) {
            null // not valid Base64
        } catch (e: Exception) {
            return null // a transient Keystore/IO error must not log the user out; the value stays for the next try
        }
        if (session == null) prefs.edit().remove(prefKey).commit()
        return session
    }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS = "carefull_auth_session"
        private const val ALIAS = "carefull.auth.session.v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private val lock = Any()

        internal fun encode(s: StoredSession): String = StrictJson.write(
            JsonValue.JObject(
                linkedMapOf(
                    "token" to JsonValue.JString(s.token),
                    "expires_at" to JsonValue.JNumber(s.expiresAtMs.toString()),
                    "nickname" to (s.nickname?.let { JsonValue.JString(it) } ?: JsonValue.JNull),
                ),
            ),
        )

        internal fun decode(text: String): StoredSession? = runCatching {
            val m = (StrictJson.parse(text) as JsonValue.JObject).members
            val token = (m["token"] as JsonValue.JString).value
            val expires = (m["expires_at"] as JsonValue.JNumber).lexeme.toLong()
            if (token.isBlank()) null else StoredSession(token, expires, (m["nickname"] as? JsonValue.JString)?.value)
        }.getOrNull()
    }
}
