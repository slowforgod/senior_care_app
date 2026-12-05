package carefull.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthViewModelTest {
    private class FakeBackend : AuthBackend {
        val calls = mutableListOf<String>()
        var loginResult: () -> LoginResponse = { LoginResponse(StoredSession("sess-1", 10_000, "순자")) }
        var meResult: () -> Me = { Me("순자", emptyList()) }
        var logoutResult: () -> Unit = {}
        var withdrawResult: () -> Boolean = { true }
        var loginItems: Collection<ConsentItem> = emptyList()

        override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>): LoginResponse {
            calls += "login:$kakaoAccessToken:$consentVersion"
            loginItems = items
            return loginResult()
        }
        override suspend fun me(sessionToken: String): Me { calls += "me:$sessionToken"; return meResult() }
        override suspend fun logout(sessionToken: String) { calls += "logout:$sessionToken"; logoutResult() }
        override suspend fun withdraw(sessionToken: String): Boolean { calls += "withdraw:$sessionToken"; return withdrawResult() }
    }

    /** Records into the backend's call list so the order (server first, then device) is visible. */
    private class FakeDeviceData(private val calls: MutableList<String>) : DeviceData {
        var available = true
        var eraseResult: () -> Unit = {}
        override fun available() = available
        override suspend fun eraseAll() { calls += "erase"; eraseResult() }
    }

    private class Harness(scope: TestScope, stored: StoredSession? = null, kakaoResult: KakaoLoginResult = KakaoLoginResult.Success("kakao-tok")) {
        val backend = FakeBackend()
        val store = InMemorySessionStore(stored)
        var kakao: KakaoLoginResult = kakaoResult
        var now = 1_000L
        val device = FakeDeviceData(backend.calls)
        val vm = AuthViewModel(backend, store, { kakao }, { now }, scope, device)
        val state get() = vm.state.value
    }

    private fun TestScope.signUp(h: Harness) {
        h.vm.restore(); advanceUntilIdle()
        ConsentItem.entries.forEach(h.vm::toggle)
        h.vm.continueToLogin()
        h.vm.login(); advanceUntilIdle()
    }

    @Test
    fun consentNeedsAllThreeItemsBeforeLogin() = runTest {
        val h = Harness(this)
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        h.vm.toggle(ConsentItem.ACCOUNT)
        h.vm.toggle(ConsentItem.HEALTH_DATA)
        assertFalse(h.state.allAgreed)
        h.vm.continueToLogin()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.ConsentRequired, h.state.message)
        h.vm.toggle(ConsentItem.EXTERNAL_AI)
        h.vm.continueToLogin()
        assertEquals(AuthPhase.NeedsLogin, h.state.phase)
        h.vm.toggle(ConsentItem.ACCOUNT) // no unchecking once past the consent screen
        assertTrue(h.state.allAgreed)
        assertTrue(h.backend.calls.isEmpty())
    }

    @Test
    fun loginStoresOnlyTheRelaySessionAndSendsAllConsents() = runTest {
        val h = Harness(this)
        signUp(h)
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals("순자", h.state.nickname)
        assertEquals(StoredSession("sess-1", 10_000, "순자"), h.store.load())
        assertEquals(listOf("login:kakao-tok:$CONSENT_VERSION"), h.backend.calls)
        assertEquals(ConsentItem.entries.toSet(), h.backend.loginItems.toSet())
    }

    @Test
    fun loginFailuresStayOnLoginScreenWithAMessage() = runTest {
        val cases = listOf<Pair<(Harness) -> Unit, AuthMessage>>(
            { h: Harness -> h.kakao = KakaoLoginResult.Cancelled } to AuthMessage.LoginCancelled,
            { h: Harness -> h.kakao = KakaoLoginResult.Failed } to AuthMessage.LoginFailed,
            { h: Harness -> h.kakao = KakaoLoginResult.NotAvailable } to AuthMessage.LoginNotAvailable,
            { h: Harness -> h.backend.loginResult = { throw AuthException(AuthFailure.NETWORK) } } to AuthMessage.Network,
            { h: Harness -> h.backend.loginResult = { throw AuthException(AuthFailure.RATE_LIMITED) } } to AuthMessage.RateLimited,
            { h: Harness -> h.backend.loginResult = { throw AuthException(AuthFailure.CONSENT_REQUIRED) } } to AuthMessage.ConsentRequired,
            { h: Harness -> h.backend.loginResult = { throw AuthException(AuthFailure.CONSENT_OUTDATED) } } to AuthMessage.UpdateRequired,
            { h: Harness -> h.backend.loginResult = { throw AuthException(AuthFailure.UNAUTHORIZED) } } to AuthMessage.LoginFailed,
        )
        for ((setup, expected) in cases) {
            val h = Harness(this)
            setup(h)
            signUp(h)
            assertEquals(AuthPhase.NeedsLogin, h.state.phase, expected.name)
            assertEquals(expected, h.state.message)
            assertFalse(h.state.busy)
            assertNull(h.store.load())
        }
    }

    @Test
    fun restoreKeepsLiveSessionClearsExpiredAndUnauthorized() = runTest {
        var h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(listOf("me:sess-1"), h.backend.calls)

        h = Harness(this, StoredSession("sess-1", 10_000, "순자")).also { it.now = 10_000 }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.SessionExpired, h.state.message)
        assertNull(h.store.load())
        assertTrue(h.backend.calls.isEmpty())

        h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.backend.meResult = { throw AuthException(AuthFailure.UNAUTHORIZED) }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertNull(h.store.load())

        h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.backend.meResult = { throw AuthException(AuthFailure.NETWORK) }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase, "offline keeps the stored session")
        assertEquals("순자", h.store.load()?.nickname)
    }

    @Test
    fun logoutClearsLocalSessionEvenWhenTheCallFails() = runTest {
        val h = Harness(this)
        signUp(h)
        h.backend.logoutResult = { throw AuthException(AuthFailure.NETWORK) }
        h.vm.logout(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.LoggedOut, h.state.message)
        assertTrue(h.state.agreed.isEmpty())
        assertNull(h.store.load())
        assertTrue("logout:sess-1" in h.backend.calls)
    }

    @Test
    fun withdrawalNeedsConfirmationAndClearsOnlyOnSuccessOr401() = runTest {
        var h = Harness(this)
        signUp(h)
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertTrue(h.backend.calls.none { it.startsWith("withdraw") }, "no withdrawal without the confirmation step")

        h.backend.withdrawResult = { throw AuthException(AuthFailure.NETWORK) }
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(AuthMessage.WithdrawFailed, h.state.message)
        assertEquals("sess-1", h.store.load()?.token)
        assertTrue("erase" !in h.backend.calls, "a failed server call deletes nothing on the device")

        h.backend.withdrawResult = { false }
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.WithdrawnKakaoNotUnlinked, h.state.message)
        assertNull(h.store.load())

        h = Harness(this)
        signUp(h)
        h.vm.askWithdraw()
        h.vm.cancelWithdraw()
        assertFalse(h.state.confirmingWithdraw)
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertEquals(AuthMessage.Withdrawn, h.state.message)

        h = Harness(this)
        signUp(h)
        h.backend.withdrawResult = { throw AuthException(AuthFailure.UNAUTHORIZED) }
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertNull(h.store.load())
        assertTrue("erase" !in h.backend.calls, "401: the account was not confirmed deleted, so the device keeps its records")
    }

    @Test
    fun withdrawalErasesDeviceDataOnlyAfterTheServerDeletedTheAccount() = runTest {
        val h = Harness(this)
        signUp(h)
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertEquals(listOf("login:kakao-tok:$CONSENT_VERSION", "withdraw:sess-1", "erase"), h.backend.calls)
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.Withdrawn, h.state.message)
        assertNull(h.store.load())
        assertTrue(h.state.agreed.isEmpty())
    }

    @Test
    fun withdrawalWhenTheDeviceCouldNotBeErasedSaysSo() = runTest {
        val h = Harness(this)
        signUp(h)
        h.device.eraseResult = { throw IllegalStateException("disk") }
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertTrue("withdraw:sess-1" in h.backend.calls)
        assertEquals(AuthPhase.NeedsConsent, h.state.phase, "the server account is gone, so the session goes too")
        assertEquals(AuthMessage.WithdrawnDeviceDataLeft, h.state.message)
        assertNull(h.store.load())
    }

    @Test
    fun withdrawalIsNotStartedWhileTheDeviceStoreIsClosed() = runTest {
        val h = Harness(this)
        signUp(h)
        h.device.available = false
        h.vm.askWithdraw()
        assertNull(h.vm.confirmWithdraw())
        advanceUntilIdle()
        assertTrue(h.backend.calls.none { it.startsWith("withdraw") } && "erase" !in h.backend.calls)
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(AuthMessage.WithdrawDeviceUnavailable, h.state.message)
        assertEquals("sess-1", h.store.load()?.token)
    }

    @Test
    fun confirmationNamesWhatIsDeletedWhere() {
        listOf("서버: 계정·동의 기록", "질병 정보", "복약 일정·기록", "질문과 답변 기록", "복약 알림", "카카오 연결").forEach {
            assertTrue(it in WITHDRAW_CONFIRM_TEXT, it)
        }
        assertFalse("서버에 있는 질병 정보" in WITHDRAW_CONFIRM_TEXT)
    }

    @Test
    fun aStoredSessionOpensTheAppWithoutNetworkAndALater401SignsOut() = runTest {
        val rejections = SessionRejections()
        val store = InMemorySessionStore(StoredSession("sess-1", 10_000, "순자"))
        val relayNeverAnswers = CompletableDeferred<Me>()
        val backend = object : AuthBackend {
            override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>) = error("no network")
            override suspend fun me(sessionToken: String): Me = relayNeverAnswers.await() // offline: the request hangs
            override suspend fun logout(sessionToken: String) = error("no network")
            override suspend fun withdraw(sessionToken: String) = error("no network")
        }
        val vm = AuthViewModel(backend, store, { KakaoLoginResult.Failed }, { 1_000L }, backgroundScope, FakeDeviceData(mutableListOf()), rejections.events)
        vm.restore(); runCurrent()
        assertEquals(AuthPhase.SignedIn, vm.state.value.phase, "main screens open before the relay answers")
        assertEquals("순자", vm.state.value.nickname)

        // later the relay answers 401 to some request (chat/speech), which clears the stored session
        assertTrue(store.clearIfToken("sess-1"))
        rejections.publish(); runCurrent()
        assertEquals(AuthPhase.NeedsConsent, vm.state.value.phase)
        assertEquals(AuthMessage.SessionExpired, vm.state.value.message)
    }

    @Test
    fun aSessionRejectedElsewhereSignsOutUnlessANewerLoginReplacedIt() = runTest {
        val rejections = SessionRejections()
        val store = InMemorySessionStore(StoredSession("sess-1", 10_000, "순자"))
        val backend = FakeBackend()
        // backgroundScope: the rejection collector lives as long as the view model (runCurrent runs background work)
        val vm = AuthViewModel(backend, store, { KakaoLoginResult.Cancelled }, { 1_000L }, backgroundScope, FakeDeviceData(backend.calls), rejections.events)
        vm.restore(); runCurrent()
        assertEquals(AuthPhase.SignedIn, vm.state.value.phase)

        // a 401 elsewhere for an old token while a newer login is stored: stay signed in
        rejections.publish(); runCurrent()
        assertEquals(AuthPhase.SignedIn, vm.state.value.phase)

        // chat/speech 401 cleared the stored session
        assertTrue(store.clearIfToken("sess-1"))
        rejections.publish(); runCurrent()
        assertEquals(AuthPhase.NeedsConsent, vm.state.value.phase)
        assertEquals(AuthMessage.SessionExpired, vm.state.value.message)
        assertNull(vm.state.value.nickname)
    }
}
