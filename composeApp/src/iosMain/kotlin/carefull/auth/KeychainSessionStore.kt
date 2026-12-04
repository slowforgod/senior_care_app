package carefull.auth

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.KeychainRead
import carefull.platform.keychainAdd
import carefull.platform.keychainDelete
import carefull.platform.keychainRead
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly

/**
 * The relay session in the Keychain (AC-A03): one generic-password item, `WhenUnlockedThisDeviceOnly`, not
 * synchronizable, so it is not in iCloud Keychain or device backups restored elsewhere. The value is a small JSON
 * `{token, expires_at, nickname}`. An item with other attributes or an unreadable value is deleted and treated as no
 * session (the user logs in again). Nothing here is logged.
 */
@OptIn(ExperimentalForeignApi::class)
class KeychainSessionStore(
    private val service: String = SERVICE,
    private val account: String = ACCOUNT,
) : SessionStore {
    override fun load(): StoredSession? {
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

    override fun save(session: StoredSession): Boolean {
        keychainDelete(service, account)
        val bytes = encode(session).encodeToByteArray()
        val status = keychainAdd(service, account, bytes, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, synchronizable = false)
        bytes.fill(0)
        return status == errSecSuccess
    }

    override fun clear() {
        keychainDelete(service, account)
    }

    companion object {
        const val SERVICE = "carefull.auth.session"
        const val ACCOUNT = "relay.session.v1"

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
