package carefull.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [OtherAccountData]: Kakao login succeeded, but this phone holds another account's records (review F2). The session
 * is kept in memory only; the user erases the device records (then signs in) or logs out.
 */
enum class AuthPhase { Checking, NeedsConsent, NeedsLogin, SignedIn, OtherAccountData }

enum class AuthMessage {
    LoginCancelled,
    LoginFailed,
    LoginNotAvailable,
    ConsentRequired,
    UpdateRequired,
    RateLimited,
    Network,
    ServerError,
    SessionExpired,
    LoggedOut,
    Withdrawn,
    WithdrawnKakaoNotUnlinked,
    WithdrawFailed,
    /** The server account is gone but part of the device records could not be erased. */
    WithdrawnDeviceDataLeft,
    /** The device store is not open, so withdrawal was not started (nothing deleted anywhere). */
    WithdrawDeviceUnavailable,
    /** At start: a withdrawal left unfinished last time was finished (server deletion confirmed, device erased). */
    WithdrawalResumed,
    /** At start: the device records of an unfinished withdrawal were erased, but the server deletion is unconfirmed. */
    WithdrawalResumedServerUnconfirmed,
    /** At start or login: the device records of an unfinished withdrawal still could not all be erased. */
    WithdrawalResumeDeviceDataLeft,
    /** At start: the consent text changed since this account agreed; the user reads and agrees again. */
    ConsentUpdated,
    /** The other account's records could not all be erased; nothing was signed in. */
    OtherAccountEraseFailed,
    /** At start: an erase left unfinished last time still could not erase everything; nothing was signed in. */
    EraseResumeDeviceDataLeft,
    /** An erase left unfinished (e.g. another account's records) was finished at start or login (review F13). */
    EraseFinished,
}

data class AuthUiState(
    val phase: AuthPhase = AuthPhase.Checking,
    val agreed: Set<ConsentItem> = emptySet(),
    val nickname: String? = null,
    val busy: Boolean = false,
    val confirmingWithdraw: Boolean = false,
    val message: AuthMessage? = null,
) {
    val allAgreed: Boolean get() = agreed.containsAll(ConsentItem.entries)
}

/**
 * Consent → Kakao login → signed in; logout and withdrawal (MVP §6.1, scope AC-A01…A07). The Kakao access token is
 * passed straight to the relay and never stored; only the relay session goes to [store].
 *
 * [rejections] (the app passes SessionRejections.shared.events): a relay 401 elsewhere (chat, speech) cleared the
 * stored session, so a signed-in screen switches to signed out with "다시 로그인해 주세요" unless a newer login replaced
 * it. The collector runs in [scope] for the view model's lifetime.
 *
 * A stored, unexpired session opens the main screens without network (restore does not wait for the relay); only the
 * first login needs network. [deviceData] is erased on withdrawal, after the server deleted the account.
 *
 * Before a session is stored (login) or kept (restore, when the relay answers), [DeviceData.claim] checks that the
 * device's records belong to this account (review F2). If they belong to another account, nothing opens on them: the
 * user erases them first ([eraseOtherAccountData]: nothing carries over, and the previous account's unsent work is
 * dropped with them) or logs out ([leaveOtherAccountData]). The session waits in memory meanwhile, so an app restart
 * never opens the main screens on another account's records.
 *
 * [pending] makes the withdrawal durable (reviews R5-3, R6-1): set right before `DELETE /v1/me`, marked server-confirmed
 * when that call succeeds, and cleared once the device is erased (or the server call failed / answered 401). Still set at [restore] → the withdrawal is finished first (see
 * [resumeWithdrawal]). While it is set and no session is stored, [login] erases the device first, so a new session is
 * never stored next to the flag (the next start would otherwise delete the new account).
 */
class AuthViewModel(
    private val backend: AuthBackend,
    private val store: SessionStore,
    private val kakao: KakaoLoginProvider,
    private val nowMs: () -> Long,
    private val scope: CoroutineScope,
    private val deviceData: DeviceData,
    private val pending: PendingWithdrawal,
    rejections: Flow<Unit>? = null,
    consentOutdated: Flow<String>? = null,
) {
    private val mutable = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = mutable.asStateFlow()

    /** A signed-in session waiting while the phone holds another account's records ([AuthPhase.OtherAccountData]). */
    private class Waiting(val session: StoredSession, val accountRef: String)

    private var waiting: Waiting? = null

    init {
        if (rejections != null) scope.launch { rejections.collect { sessionRejected() } }
        if (consentOutdated != null) scope.launch { consentOutdated.collect { consentChanged(it) } }
    }

    /**
     * The relay answered 409 consent_version_outdated while the app is running (review F12: /v1/ask, sync): same as at
     * [restore], the session ends and the consent screen comes back, so the new text is read before anything is sent
     * again. Ignored when that session is no longer the stored one (a newer login replaced it).
     */
    private suspend fun consentChanged(sessionToken: String) {
        if (mutable.value.phase != AuthPhase.SignedIn || mutable.value.busy) return
        if (store.load()?.token != sessionToken) return
        runCatching { backend.logout(sessionToken) }.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        if (store.load()?.token != sessionToken) return
        store.clear()
        mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.ConsentUpdated)
    }

    private fun sessionRejected() {
        if (mutable.value.phase != AuthPhase.SignedIn) return
        if (store.load() != null) return // a newer login replaced the rejected session
        mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired)
    }

    /**
     * On start: restore an unexpired session and confirm it with the relay; a 401 clears it (AC-A03, AC-A07). An
     * unfinished withdrawal ([pending]) is finished first and the app opens on consent.
     */
    fun restore(): Job = scope.launch {
        if (pending.isPending()) {
            resumeWithdrawal()
            return@launch
        }
        // an erase the app did not finish last time (review F9; e.g. killed while erasing another account's records):
        // finished before any session opens. Until it is, nothing of the store is sent (CloudSync).
        var erasedAtStart = false
        if (eraseUnfinished()) {
            if (!eraseDevice()) {
                store.clear()
                mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.EraseResumeDeviceDataLeft)
                return@launch
            }
            erasedAtStart = true // review F13: said once on the next screen
        }
        val finishedErase = if (erasedAtStart) AuthMessage.EraseFinished else null
        val session = store.load()
        if (session == null) {
            mutable.update { it.copy(phase = AuthPhase.NeedsConsent, message = finishedErase) }
            return@launch
        }
        if (session.expiresAtMs <= nowMs()) {
            store.clear()
            mutable.update { it.copy(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired) }
            return@launch
        }
        mutable.update { it.copy(phase = AuthPhase.SignedIn, nickname = session.nickname, message = finishedErase) }
        try {
            val me = backend.me(session.token)
            if (!consentIsCurrent(me)) {
                // The consent text changed since this account agreed: ask again instead of locking the user out. The
                // session ends (best effort on the server too); consent → Kakao login records the new version.
                runCatching { backend.logout(session.token) }.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                store.clear()
                mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.ConsentUpdated)
                return@launch
            }
            if (me.accountRef != null && deviceData.claim(me.accountRef) == DeviceClaim.OtherAccount) {
                // a session stored before this check existed: it must not stay on another account's records
                store.clear()
                waiting = Waiting(session, me.accountRef)
                mutable.value = AuthUiState(phase = AuthPhase.OtherAccountData, nickname = me.nickname)
                return@launch
            }
            mutable.update { it.copy(nickname = me.nickname) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            if (e.reason == AuthFailure.UNAUTHORIZED) {
                store.clear()
                mutable.update { AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired) }
            }
            // offline or server trouble: stay signed in on the stored session
        } catch (_: Exception) {
            // the store could not be read for the account check: stay signed in (CloudSync still sends nothing to an
            // account the store is not bound to)
        }
    }

    /**
     * [pending] was set at start. Only a successful `DELETE /v1/me` confirms the server deletion (review R6-1): either
     * recorded before the app stopped ([PendingWithdrawal.isServerConfirmed]) or by the one retry made here when a
     * session is still stored. No session, a 401 (it may only mean the session expired) or a failure leave it
     * unconfirmed. Either way the device records are erased and the session cleared; the flag stays only when the
     * erase failed, so the next start tries again, keeping what is known about the server. The notice never claims a
     * server deletion that was not confirmed; when unconfirmed it tells the user to log in and withdraw again.
     */
    private suspend fun resumeWithdrawal() {
        var serverConfirmed = pending.isServerConfirmed()
        val token = store.load()?.token
        if (!serverConfirmed && token != null) {
            serverConfirmed = try {
                backend.withdraw(token)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (serverConfirmed) pending.markServerConfirmed()
        }
        val erased = eraseDevice()
        store.clear()
        if (erased) pending.clear()
        mutable.value = AuthUiState(
            phase = AuthPhase.NeedsConsent,
            message = when {
                !erased -> AuthMessage.WithdrawalResumeDeviceDataLeft
                serverConfirmed -> AuthMessage.WithdrawalResumed
                else -> AuthMessage.WithdrawalResumedServerUnconfirmed
            },
        )
    }

    private suspend fun eraseUnfinished(): Boolean = try {
        deviceData.eraseUnfinished()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // unreadable: the login check (claim) fails closed and CloudSync sends nothing from a store it cannot read
        false
    }

    private suspend fun eraseDevice(): Boolean = try {
        deviceData.eraseAll()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    fun toggle(item: ConsentItem) {
        if (mutable.value.phase != AuthPhase.NeedsConsent) return
        mutable.update { s -> s.copy(agreed = if (item in s.agreed) s.agreed - item else s.agreed + item, message = null) }
    }

    /** "다음": only with all three required items (AC-A01). */
    fun continueToLogin() {
        val s = mutable.value
        if (s.phase != AuthPhase.NeedsConsent) return
        if (!s.allAgreed) {
            mutable.update { it.copy(message = AuthMessage.ConsentRequired) }
            return
        }
        mutable.update { it.copy(phase = AuthPhase.NeedsLogin, message = null) }
    }

    fun backToConsent() {
        if (mutable.value.phase == AuthPhase.NeedsLogin && !mutable.value.busy) {
            mutable.update { it.copy(phase = AuthPhase.NeedsConsent, message = null) }
        }
    }

    /** Kakao button (AC-A02). */
    fun login(): Job? {
        val s = mutable.value
        if (s.phase != AuthPhase.NeedsLogin || s.busy || !s.allAgreed) return null
        mutable.update { it.copy(busy = true, message = null) }
        return scope.launch {
            // a withdrawal whose device erase failed earlier: erase before a new session is stored (see class doc)
            if (pending.isPending()) {
                if (!eraseDevice()) {
                    mutable.update { it.copy(busy = false, message = AuthMessage.WithdrawalResumeDeviceDataLeft) }
                    return@launch
                }
                pending.clear()
            }
            val message: AuthMessage? = try {
                when (val r = kakao.login()) {
                    KakaoLoginResult.Cancelled -> AuthMessage.LoginCancelled
                    KakaoLoginResult.Failed -> AuthMessage.LoginFailed
                    KakaoLoginResult.NotAvailable -> AuthMessage.LoginNotAvailable
                    is KakaoLoginResult.Success -> {
                        val response = backend.login(r.accessToken, CONSENT_VERSION, ConsentItem.entries)
                        // claim finishes an unfinished erase first (review F9); asked before so the user is told (F13)
                        val finishingErase = eraseUnfinished()
                        val claim = try {
                            deviceData.claim(response.accountRef)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            endServerSession(response.session.token)
                            throw e
                        }
                        when {
                            claim == DeviceClaim.OtherAccount -> {
                                waiting = Waiting(response.session, response.accountRef)
                                mutable.value = AuthUiState(phase = AuthPhase.OtherAccountData, nickname = response.session.nickname)
                                null
                            }
                            !store.save(response.session) -> AuthMessage.LoginFailed
                            else -> {
                                mutable.update { it.copy(phase = AuthPhase.SignedIn, nickname = response.session.nickname) }
                                if (finishingErase) AuthMessage.EraseFinished else null
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                failureMessage(e.reason)
            } catch (e: Exception) {
                AuthMessage.LoginFailed
            }
            mutable.update { it.copy(busy = false, message = message) }
        }
    }

    /**
     * [AuthPhase.OtherAccountData] → "기록 지우고 계속하기": erases every record on the phone (the previous account's unsent
     * changes and queued Q&A deletes go with them), binds the empty store to this account and signs in; its server
     * records are then restored by the sync. If the erase fails nothing is signed in and the user can try again.
     */
    fun eraseOtherAccountData(): Job? {
        val s = mutable.value
        val w = waiting
        if (s.phase != AuthPhase.OtherAccountData || s.busy || w == null) return null
        val session = w.session
        mutable.update { it.copy(busy = true, message = null) }
        return scope.launch {
            val ok = eraseDevice() && try {
                // the erase cleared the binding; the empty store now belongs to this account
                deviceData.claim(w.accountRef) == DeviceClaim.Ours
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                mutable.update { it.copy(busy = false, message = AuthMessage.OtherAccountEraseFailed) }
                return@launch
            }
            waiting = null
            if (!store.save(session)) {
                endServerSession(session.token)
                mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.LoginFailed)
                return@launch
            }
            mutable.value = AuthUiState(phase = AuthPhase.SignedIn, nickname = session.nickname)
        }
    }

    /** [AuthPhase.OtherAccountData] → "로그아웃": nothing on the phone changes; the waiting session is ended. */
    fun leaveOtherAccountData(): Job? {
        val s = mutable.value
        if (s.phase != AuthPhase.OtherAccountData || s.busy) return null
        val session = waiting?.session
        waiting = null
        mutable.update { it.copy(busy = true) }
        return scope.launch {
            if (session != null) endServerSession(session.token)
            mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.LoggedOut)
        }
    }

    private suspend fun endServerSession(token: String) {
        try {
            backend.logout(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // the server session expires on its own
        }
    }

    /** Logout clears the local session even when the relay call fails (AC-A05). */
    fun logout(): Job? {
        val s = mutable.value
        if (s.phase != AuthPhase.SignedIn || s.busy) return null
        mutable.update { it.copy(busy = true) }
        return scope.launch {
            val token = store.load()?.token
            if (token != null) {
                try {
                    backend.logout(token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // the server session expires on its own; the device forgets it now
                }
            }
            store.clear()
            mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.LoggedOut)
        }
    }

    fun askWithdraw() {
        if (mutable.value.phase == AuthPhase.SignedIn && !mutable.value.busy) mutable.update { it.copy(confirmingWithdraw = true) }
    }

    fun cancelWithdraw() = mutable.update { it.copy(confirmingWithdraw = false) }

    /**
     * Withdrawal after confirmation (AC-A06, MVP §6.9.1/§7.1): `DELETE /v1/me` deletes the account and consents on the
     * server and cuts the Kakao connection; only then are the device records and dose notifications erased and the
     * Keychain session cleared. A failed server call deletes nothing on the device. Not started when the device store
     * is not open, so the server account is never deleted while the device records cannot be. [pending] is set before
     * the server call and cleared after the erase or a server failure; an erase failure keeps it (retried at start).
     */
    fun confirmWithdraw(): Job? {
        val s = mutable.value
        if (s.phase != AuthPhase.SignedIn || s.busy || !s.confirmingWithdraw) return null
        if (!deviceData.available()) {
            mutable.update { it.copy(confirmingWithdraw = false, message = AuthMessage.WithdrawDeviceUnavailable) }
            return null
        }
        mutable.update { it.copy(busy = true, confirmingWithdraw = false, message = null) }
        return scope.launch {
            val token = store.load()?.token
            if (token == null) {
                store.clear()
                mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired)
                return@launch
            }
            pending.mark()
            try {
                val unlinked = backend.withdraw(token)
                pending.markServerConfirmed()
                val erased = eraseDevice()
                store.clear()
                if (erased) pending.clear()
                mutable.value = AuthUiState(
                    phase = AuthPhase.NeedsConsent,
                    message = when {
                        !erased -> AuthMessage.WithdrawnDeviceDataLeft
                        unlinked -> AuthMessage.Withdrawn
                        else -> AuthMessage.WithdrawnKakaoNotUnlinked
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                pending.clear()
                if (e.reason == AuthFailure.UNAUTHORIZED) {
                    // the server no longer knows this session: nothing left to delete with it
                    store.clear()
                    mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired)
                } else {
                    mutable.update { it.copy(busy = false, message = AuthMessage.WithdrawFailed) }
                }
            }
        }
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    /** Every required item agreed at the current [CONSENT_VERSION]. */
    private fun consentIsCurrent(me: Me): Boolean =
        ConsentItem.entries.all { item -> me.consents.any { it.item == item.wire && it.version == CONSENT_VERSION } }

    private fun failureMessage(reason: AuthFailure) = when (reason) {
        AuthFailure.CONSENT_REQUIRED -> AuthMessage.ConsentRequired
        AuthFailure.CONSENT_OUTDATED -> AuthMessage.UpdateRequired
        AuthFailure.RATE_LIMITED -> AuthMessage.RateLimited
        AuthFailure.NETWORK -> AuthMessage.Network
        AuthFailure.UNAUTHORIZED -> AuthMessage.LoginFailed
        AuthFailure.SERVER, AuthFailure.PROTOCOL, AuthFailure.NOT_FOUND, AuthFailure.REJECTED -> AuthMessage.ServerError
    }
}

fun authMessageText(m: AuthMessage): String = when (m) {
    AuthMessage.LoginCancelled -> "카카오 로그인을 취소했어요."
    AuthMessage.LoginFailed -> "카카오 로그인에 실패했어요. 다시 해 주세요."
    AuthMessage.LoginNotAvailable -> "이 버전에서는 아직 카카오 로그인을 쓸 수 없어요."
    AuthMessage.ConsentRequired -> "세 가지 필수 항목에 모두 동의해야 시작할 수 있어요."
    AuthMessage.UpdateRequired -> "동의 내용이 바뀌었어요. 앱을 업데이트해 주세요."
    AuthMessage.RateLimited -> "잠시 뒤에 다시 해 주세요."
    AuthMessage.Network -> "인터넷 연결을 확인해 주세요."
    AuthMessage.ServerError -> "서버에 문제가 있어요. 잠시 뒤에 다시 해 주세요."
    AuthMessage.SessionExpired -> "다시 로그인해 주세요."
    AuthMessage.LoggedOut -> "로그아웃했어요."
    AuthMessage.Withdrawn -> "탈퇴했어요. 서버와 이 기기의 기록을 모두 지우고 카카오 연결을 끊었어요."
    AuthMessage.WithdrawnKakaoNotUnlinked ->
        "탈퇴했어요. 서버와 이 기기의 기록은 모두 지웠지만 카카오 연결 끊기는 확인하지 못했어요."
    AuthMessage.WithdrawFailed -> "탈퇴하지 못했어요. 아무것도 지우지 않았어요. 인터넷 연결을 확인하고 다시 해 주세요."
    AuthMessage.WithdrawnDeviceDataLeft ->
        "탈퇴했어요. 서버의 기록은 지웠지만 이 기기의 기록 일부를 지우지 못했어요. 앱을 다시 열면 다시 지워요. 앱을 삭제해도 모두 지워져요."
    AuthMessage.WithdrawDeviceUnavailable -> "기기 저장소를 열 수 없어 탈퇴하지 못했어요. 앱을 다시 열고 해 주세요."
    AuthMessage.WithdrawalResumed -> "마치지 못한 탈퇴를 마쳤어요. 서버와 이 기기의 기록을 모두 지웠어요."
    AuthMessage.WithdrawalResumedServerUnconfirmed ->
        "마치지 못한 탈퇴를 이어서 이 기기의 기록을 지웠어요. 서버 기록 삭제는 확인하지 못했어요. 다시 로그인해서 탈퇴하면 서버 기록도 지워져요."
    AuthMessage.WithdrawalResumeDeviceDataLeft ->
        "마치지 못한 탈퇴가 있어요. 이 기기의 기록 일부를 아직 지우지 못했어요. 앱을 다시 열면 다시 지워요. 앱을 삭제해도 모두 지워져요."
    AuthMessage.ConsentUpdated -> "동의 내용이 바뀌었어요. 다시 읽어 보시고 동의한 뒤 로그인해 주세요."
    AuthMessage.OtherAccountEraseFailed -> "기록을 모두 지우지 못했어요. 다시 해 주세요."
    AuthMessage.EraseFinished -> "이전 계정 기록을 마저 지웠어요."
    AuthMessage.EraseResumeDeviceDataLeft ->
        "지우다 멈춘 기록이 있어요. 이 휴대폰의 기록 일부를 아직 지우지 못했어요. 앱을 다시 열면 다시 지워요. 앱을 삭제해도 모두 지워져요."
}
