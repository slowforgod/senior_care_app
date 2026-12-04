package carefull.auth

/** Our relay session (not the Kakao token, which is never kept). [expiresAtMs] is epoch milliseconds. */
data class StoredSession(val token: String, val expiresAtMs: Long, val nickname: String?) {
    override fun toString() = "StoredSession(token=***, expiresAtMs=$expiresAtMs)"
}

/**
 * Where the session lives on the device. iOS: the Keychain (KeychainSessionStore). Never the app database, logs or
 * UserDefaults (AC-A03). Calls are synchronous and cheap; failures return null / false.
 */
interface SessionStore {
    fun load(): StoredSession?
    fun save(session: StoredSession): Boolean
    fun clear()
}

class InMemorySessionStore(private var session: StoredSession? = null) : SessionStore {
    override fun load() = session
    override fun save(session: StoredSession): Boolean {
        this.session = session
        return true
    }
    override fun clear() {
        session = null
    }
}

/** The bearer token to send, or null when there is no unexpired session. */
fun SessionStore.liveToken(nowMs: Long): String? = load()?.takeIf { it.expiresAtMs > nowMs }?.token

/**
 * The relay answered 401 to [rejectedToken] (expired or deleted on the server): clear it, but only if it is still the
 * stored session, so a newer login is never dropped by a late answer to an old request.
 */
fun SessionStore.clearIfToken(rejectedToken: String) {
    if (load()?.token == rejectedToken) clear()
}
