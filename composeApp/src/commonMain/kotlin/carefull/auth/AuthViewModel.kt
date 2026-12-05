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

enum class AuthPhase { Checking, NeedsConsent, NeedsLogin, SignedIn }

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
 */
class AuthViewModel(
    private val backend: AuthBackend,
    private val store: SessionStore,
    private val kakao: KakaoLoginProvider,
    private val nowMs: () -> Long,
    private val scope: CoroutineScope,
    rejections: Flow<Unit>? = null,
) {
    private val mutable = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = mutable.asStateFlow()

    init {
        if (rejections != null) scope.launch { rejections.collect { sessionRejected() } }
    }

    private fun sessionRejected() {
        if (mutable.value.phase != AuthPhase.SignedIn) return
        if (store.load() != null) return // a newer login replaced the rejected session
        mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired)
    }

    /** On start: restore an unexpired session and confirm it with the relay; a 401 clears it (AC-A03, AC-A07). */
    fun restore(): Job = scope.launch {
        val session = store.load()
        if (session == null) {
            mutable.update { it.copy(phase = AuthPhase.NeedsConsent) }
            return@launch
        }
        if (session.expiresAtMs <= nowMs()) {
            store.clear()
            mutable.update { it.copy(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired) }
            return@launch
        }
        mutable.update { it.copy(phase = AuthPhase.SignedIn, nickname = session.nickname) }
        try {
            val me = backend.me(session.token)
            mutable.update { it.copy(nickname = me.nickname) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            if (e.reason == AuthFailure.UNAUTHORIZED) {
                store.clear()
                mutable.update { AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired) }
            }
            // offline or server trouble: stay signed in on the stored session
        }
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
            val message: AuthMessage? = try {
                when (val r = kakao.login()) {
                    KakaoLoginResult.Cancelled -> AuthMessage.LoginCancelled
                    KakaoLoginResult.Failed -> AuthMessage.LoginFailed
                    KakaoLoginResult.NotAvailable -> AuthMessage.LoginNotAvailable
                    is KakaoLoginResult.Success -> {
                        val response = backend.login(r.accessToken, CONSENT_VERSION, ConsentItem.entries)
                        if (!store.save(response.session)) {
                            AuthMessage.LoginFailed
                        } else {
                            mutable.update { it.copy(phase = AuthPhase.SignedIn, nickname = response.session.nickname) }
                            null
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

    /** Withdrawal after confirmation (AC-A06). */
    fun confirmWithdraw(): Job? {
        val s = mutable.value
        if (s.phase != AuthPhase.SignedIn || s.busy || !s.confirmingWithdraw) return null
        mutable.update { it.copy(busy = true, confirmingWithdraw = false, message = null) }
        return scope.launch {
            val token = store.load()?.token
            if (token == null) {
                store.clear()
                mutable.value = AuthUiState(phase = AuthPhase.NeedsConsent, message = AuthMessage.SessionExpired)
                return@launch
            }
            try {
                val unlinked = backend.withdraw(token)
                store.clear()
                mutable.value = AuthUiState(
                    phase = AuthPhase.NeedsConsent,
                    message = if (unlinked) AuthMessage.Withdrawn else AuthMessage.WithdrawnKakaoNotUnlinked,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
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

    private fun failureMessage(reason: AuthFailure) = when (reason) {
        AuthFailure.CONSENT_REQUIRED -> AuthMessage.ConsentRequired
        AuthFailure.CONSENT_OUTDATED -> AuthMessage.UpdateRequired
        AuthFailure.RATE_LIMITED -> AuthMessage.RateLimited
        AuthFailure.NETWORK -> AuthMessage.Network
        AuthFailure.UNAUTHORIZED -> AuthMessage.LoginFailed
        AuthFailure.SERVER, AuthFailure.PROTOCOL -> AuthMessage.ServerError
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
    AuthMessage.Withdrawn -> "탈퇴했어요. 서버의 기록을 모두 지우고 카카오 연결을 끊었어요."
    AuthMessage.WithdrawnKakaoNotUnlinked -> "탈퇴했어요. 서버의 기록은 모두 지웠지만 카카오 연결 끊기는 확인하지 못했어요."
    AuthMessage.WithdrawFailed -> "탈퇴하지 못했어요. 인터넷 연결을 확인하고 다시 해 주세요."
}
