package carefull.auth

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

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

    /**
     * The relay answered 401 to [rejectedToken] (expired or deleted on the server): clear it, but only if it is still
     * the stored session, so a newer login is never dropped by a late answer to an old request. True when it cleared.
     * Stores that can be written from several threads (KeychainSessionStore) do the compare and the delete atomically.
     */
    fun clearIfToken(rejectedToken: String): Boolean {
        if (load()?.token != rejectedToken) return false
        clear()
        return true
    }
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
 * Process-wide signal that the relay rejected (401) the stored session and it was cleared, so a signed-in screen
 * switches to signed out right away (AuthViewModel `rejections`; the app passes [shared] when it wires login). Publishing
 * never suspends; a dropped duplicate is harmless because AuthViewModel re-reads the store on each signal.
 */
class SessionRejections {
    private val flow = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<Unit> = flow.asSharedFlow()

    fun publish() {
        flow.tryEmit(Unit)
    }

    private val consentFlow = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The relay no longer accepts this session's consent version (409, review F12): the session token it was sent with. */
    val consentOutdated: SharedFlow<String> = consentFlow.asSharedFlow()

    fun publishConsentOutdated(sessionToken: String) {
        consentFlow.tryEmit(sessionToken)
    }

    companion object {
        val shared = SessionRejections()
    }
}
