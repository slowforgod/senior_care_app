package carefull.auth

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.KeychainRead
import carefull.platform.keychainAdd
import carefull.platform.keychainDelete
import carefull.platform.keychainRead
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSRecursiveLock
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly

/**
 * The relay session in the Keychain (AC-A03): one generic-password item, `WhenUnlockedThisDeviceOnly`, not
 * synchronizable, so it is not in iCloud Keychain or device backups restored elsewhere. The value is a small JSON
 * `{token, expires_at, nickname}`. An item with other attributes or an unreadable value is deleted and treated as no
 * session (the user logs in again). Nothing here is logged.
 *
 * Every call holds one process-wide lock (instances are created per use), so [clearIfToken]'s compare and delete are
 * atomic against a login saving a new session on another thread (a 401 callback runs on a network thread).
 */
@OptIn(ExperimentalForeignApi::class)
class KeychainSessionStore(
    private val service: String = SERVICE,
    private val account: String = ACCOUNT,
) : SessionStore {
    override fun load(): StoredSession? = locked { loadUnlocked() }

    override fun save(session: StoredSession): Boolean = locked {
        keychainDelete(service, account)
        val bytes = encode(session).encodeToByteArray()
        val status = keychainAdd(service, account, bytes, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, synchronizable = false)
        bytes.fill(0)
        status == errSecSuccess
    }

    override fun clear() {
        locked { keychainDelete(service, account) }
    }

    override fun clearIfToken(rejectedToken: String): Boolean = locked {
        if (loadUnlocked()?.token != rejectedToken) {
            false
        } else {
            keychainDelete(service, account)
            true
        }
    }

    private fun loadUnlocked(): StoredSession? {
        val found = keychainRead(service, account) as? KeychainRead.Found ?: return null
        val bytes = found.secret
        val attrs = found.attributes
        val session = if (bytes != null && attrs.accessibleWhenUnlockedThisDeviceOnly && attrs.synchronizable == false) {
            decode(bytes.decodeToString())
        } else {
            null
        }
        bytes?.fill(0)
        if (session == null) keychainDelete(service, account)
        return session
    }

    companion object {
        const val SERVICE = "carefull.auth.session"
        const val ACCOUNT = "relay.session.v1"

        /**
         * The app's store; a debug [namespace] (UI tests, `-CAREFULL_NAMESPACE`, Swift `#if DEBUG` only) gets its own
         * item, as the database key does, so tests never read or clear a real session. Release passes null.
         */
        fun forNamespace(namespace: String?): KeychainSessionStore =
            if (namespace.isNullOrBlank()) KeychainSessionStore() else KeychainSessionStore(service = "$SERVICE.$namespace")

        private val lock = NSRecursiveLock()

        private inline fun <T> locked(block: () -> T): T {
            lock.lock()
            try {
                return block()
            } finally {
                lock.unlock()
            }
        }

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
