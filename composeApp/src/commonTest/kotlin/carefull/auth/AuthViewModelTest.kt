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

private const val REF_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val REF_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

class AuthViewModelTest {
    private class FakeBackend : AuthBackend {
        val calls = mutableListOf<String>()
        var loginResult: () -> LoginResponse = { LoginResponse(StoredSession("sess-1", 10_000, "순자"), REF_A) }
        var meResult: () -> Me = { Me("순자", ConsentItem.entries.map { ConsentRecord(it.wire, CONSENT_VERSION, 1) }) }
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
        /** The account the store is bound to (DeviceData.claim binds an unbound one; an erase unbinds it). */
        var owner: String? = null
        var claimFails = false
        /** The erase marker (review F9): set when an erase starts, cleared only when it finished. */
        var erasing = false
        override fun available() = available
        override suspend fun eraseAll() {
            calls += "erase"
            erasing = true
            owner = null
            eraseResult()
            erasing = false
        }
        override suspend fun claim(accountRef: String): DeviceClaim {
            if (claimFails) throw IllegalStateException("disk")
            if (erasing) eraseAll() // as PhasedDeviceData: an unfinished erase is finished first, whoever signs in
            val o = owner ?: accountRef.also { owner = it }
            return if (o == accountRef) DeviceClaim.Ours else DeviceClaim.OtherAccount
        }
        override suspend fun eraseUnfinished() = erasing
    }

    /** Records mark/clear into the same call list, so their place relative to the server call and the erase shows. */
    private class RecordingPending(private val calls: MutableList<String>, var state: Int = InMemoryPendingWithdrawal.NONE) : PendingWithdrawal {
        override fun isPending() = state != InMemoryPendingWithdrawal.NONE
        override fun isServerConfirmed() = state == InMemoryPendingWithdrawal.SERVER_CONFIRMED
        override fun mark() { state = InMemoryPendingWithdrawal.PENDING; calls += "mark" }
        override fun markServerConfirmed() { state = InMemoryPendingWithdrawal.SERVER_CONFIRMED; calls += "confirmed" }
        override fun clear() { if (isPending()) calls += "clear"; state = InMemoryPendingWithdrawal.NONE }
    }

    private class Harness(
        scope: TestScope,
        stored: StoredSession? = null,
        kakaoResult: KakaoLoginResult = KakaoLoginResult.Success("kakao-tok"),
        pendingAtStart: Int = InMemoryPendingWithdrawal.NONE,
    ) {
        val backend = FakeBackend()
        val store = InMemorySessionStore(stored)
        var kakao: KakaoLoginResult = kakaoResult
        var now = 1_000L
        val device = FakeDeviceData(backend.calls)
        val pending = RecordingPending(backend.calls, pendingAtStart)
        val vm = AuthViewModel(backend, store, { kakao }, { now }, scope, device, pending)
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
    fun aSessionAgreedToAnOlderConsentTextIsAskedToAgreeAgain() = runTest {
        val old = ConsentItem.entries.map { ConsentRecord(it.wire, "2026-12-04-draft", 1) }
        val cases = listOf(
            old,
            // one item at the current version is not enough: every item must be
            old.drop(1) + ConsentRecord(ConsentItem.entries.first().wire, CONSENT_VERSION, 2),
        )
        for (consents in cases) {
            val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
            h.backend.meResult = { Me("순자", consents) }
            h.vm.restore(); advanceUntilIdle()
            assertEquals(AuthPhase.NeedsConsent, h.state.phase)
            assertEquals(AuthMessage.ConsentUpdated, h.state.message)
            assertNull(h.store.load(), "the old session is dropped on the device")
            assertEquals(listOf("me:sess-1", "logout:sess-1"), h.backend.calls)
            assertFalse(h.state.allAgreed, "the user reads and ticks the items again")
            assertEquals("동의 내용이 바뀌었어요. 다시 읽어 보시고 동의한 뒤 로그인해 주세요.", authMessageText(AuthMessage.ConsentUpdated))
        }
        // a server-side logout failure does not keep the user signed in
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.backend.meResult = { Me("순자", old) }
        h.backend.logoutResult = { throw AuthException(AuthFailure.NETWORK) }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertNull(h.store.load())
        // agreeing again logs in with the current version
        ConsentItem.entries.forEach(h.vm::toggle)
        h.vm.continueToLogin()
        h.vm.login(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals("login:kakao-tok:$CONSENT_VERSION", h.backend.calls.last())
    }

    @Test
    fun theConsentTextStatesTheBackupDeletion() {
        assertEquals("2026-12-08-draft", CONSENT_VERSION)
        assertTrue(ConsentItem.HEALTH_DATA.explanation.endsWith("삭제한 기록은 백업에서 30일 안에 완전히 지워져요."))
        assertTrue(ConsentItem.HEALTH_DATA.explanation.contains("아침·저녁 몸 상태 대답은 한두 문장 요약으로 줄여 90일 동안 저장하고"))
        assertTrue(ConsentItem.EXTERNAL_AI.explanation.contains("몸 상태 대답도 이름·전화번호를 지운 뒤 OpenAI로 보내"))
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
        assertEquals(listOf("login:kakao-tok:$CONSENT_VERSION", "mark", "withdraw:sess-1", "confirmed", "erase", "clear"), h.backend.calls)
        assertFalse(h.pending.isPending())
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
        // review F10: every server item that DELETE /v1/me removes, the 30-day backup sentence of the consent, the device
        val (server, device) = WITHDRAW_CONFIRM_TEXT.lines().let { l -> l.single { it.startsWith("• 서버:") } to l.single { it.startsWith("• 이 기기:") } }
        listOf("계정·동의 기록", "질문과 답변 기록(7일)", "복약 일정·기록").forEach { assertTrue(it in server, it) }
        listOf("복약 일정·기록", "질문과 답변 기록", "복약 알림").forEach { assertTrue(it in device, it) }
        // "내 질환" removed (현 2026-12-14): conditions are no longer kept anywhere, so neither line names them
        assertTrue("질병" !in WITHDRAW_CONFIRM_TEXT && "질환" !in WITHDRAW_CONFIRM_TEXT && "질환" !in OTHER_ACCOUNT_TEXT)
        assertTrue("백업에서는 30일 안에 완전히 지워져요" in WITHDRAW_CONFIRM_TEXT)
        assertTrue("백업에서 30일 안에 완전히 지워져요" in ConsentItem.HEALTH_DATA.explanation, "consent says the same")
        assertTrue("카카오 연결" in WITHDRAW_CONFIRM_TEXT)
        assertTrue("되돌릴 수 없어요" in WITHDRAW_CONFIRM_TEXT)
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
        val vm = AuthViewModel(backend, store, { KakaoLoginResult.Failed }, { 1_000L }, backgroundScope, FakeDeviceData(mutableListOf()), InMemoryPendingWithdrawal(), rejections.events)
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
        val vm = AuthViewModel(backend, store, { KakaoLoginResult.Cancelled }, { 1_000L }, backgroundScope, FakeDeviceData(backend.calls), InMemoryPendingWithdrawal(), rejections.events)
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

    @Test
    fun theWithdrawalFlagIsClearedOnServerFailureOr401AndKeptWhenTheEraseFails() = runTest {
        for (failure in listOf(AuthFailure.NETWORK, AuthFailure.SERVER, AuthFailure.UNAUTHORIZED)) {
            val h = Harness(this)
            signUp(h)
            h.backend.withdrawResult = { throw AuthException(failure) }
            h.vm.askWithdraw()
            h.vm.confirmWithdraw(); advanceUntilIdle()
            assertEquals(listOf("mark", "withdraw:sess-1", "clear"), h.backend.calls.drop(1), failure.name)
            assertFalse(h.pending.isPending(), failure.name)
        }

        val h = Harness(this)
        signUp(h)
        h.device.eraseResult = { throw IllegalStateException("disk") }
        h.vm.askWithdraw()
        h.vm.confirmWithdraw(); advanceUntilIdle()
        assertTrue(h.pending.isPending(), "the erase is retried at the next start")
        assertTrue(h.pending.isServerConfirmed(), "the server deletion was confirmed before the erase")
        assertNull(h.store.load())
    }

    @Test
    fun anAppStoppedDuringDeleteFinishesTheWithdrawalAtTheNextStart() = runTest {
        val h = Harness(this)
        signUp(h)
        val relayNeverAnswers = CompletableDeferred<Boolean>()
        h.backend.withdrawResult = { error("unused") }
        val hanging = object : AuthBackend by h.backend {
            override suspend fun withdraw(sessionToken: String): Boolean = relayNeverAnswers.await()
        }
        val pending = InMemoryPendingWithdrawal()
        val first = AuthViewModel(hanging, h.store, { KakaoLoginResult.Failed }, { 1_000L }, this, h.device, pending)
        first.restore(); advanceUntilIdle()
        first.askWithdraw()
        val job = first.confirmWithdraw()!!
        runCurrent()
        job.cancel() // the app is killed while DELETE /v1/me is in flight
        advanceUntilIdle()
        assertTrue(pending.isPending())
        assertEquals("sess-1", h.store.load()?.token)

        val callsBefore = h.backend.calls.size
        val next = AuthViewModel(h.backend, h.store, { KakaoLoginResult.Failed }, { 1_000L }, this, h.device, pending)
        h.backend.withdrawResult = { true }
        next.restore(); advanceUntilIdle()
        assertEquals(listOf("withdraw:sess-1", "erase"), h.backend.calls.drop(callsBefore), "DELETE retried once, then the device erased; no /v1/me")
        assertFalse(pending.isServerConfirmed())
        assertEquals(AuthPhase.NeedsConsent, next.state.value.phase)
        assertEquals(AuthMessage.WithdrawalResumed, next.state.value.message)
        assertNull(h.store.load())
        assertFalse(pending.isPending())
    }

    @Test
    fun onlyASuccessfulDeleteConfirmsTheServerDeletionOfAResumedWithdrawal() = runTest {
        val cases = listOf(
            AuthFailure.UNAUTHORIZED to AuthMessage.WithdrawalResumedServerUnconfirmed, // 401 may only mean "session expired"
            AuthFailure.NETWORK to AuthMessage.WithdrawalResumedServerUnconfirmed,
            AuthFailure.SERVER to AuthMessage.WithdrawalResumedServerUnconfirmed,
        )
        for ((failure, expected) in cases) {
            val h = Harness(this, StoredSession("sess-1", 10_000, "순자"), pendingAtStart = InMemoryPendingWithdrawal.PENDING)
            h.backend.withdrawResult = { throw AuthException(failure) }
            h.vm.restore(); advanceUntilIdle()
            assertEquals(listOf("withdraw:sess-1", "erase", "clear"), h.backend.calls, failure.name)
            assertEquals(AuthPhase.NeedsConsent, h.state.phase)
            assertEquals(expected, h.state.message, failure.name)
            assertNull(h.store.load())
            assertFalse(h.pending.isPending())
        }
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"), pendingAtStart = InMemoryPendingWithdrawal.PENDING)
        h.vm.restore(); advanceUntilIdle()
        assertEquals(listOf("withdraw:sess-1", "confirmed", "erase", "clear"), h.backend.calls)
        assertEquals(AuthMessage.WithdrawalResumed, h.state.message)
        assertFalse("확인하지 못했" in authMessageText(AuthMessage.WithdrawalResumed))
        assertTrue("확인하지 못했" in authMessageText(AuthMessage.WithdrawalResumedServerUnconfirmed))
    }

    @Test
    fun aFlagWithoutASessionIsUnconfirmedUnlessTheDeleteHadSucceeded() = runTest {
        var h = Harness(this, stored = null, pendingAtStart = InMemoryPendingWithdrawal.PENDING)
        h.vm.restore(); advanceUntilIdle()
        assertEquals(listOf("erase", "clear"), h.backend.calls, "nothing to retry with")
        assertEquals(AuthMessage.WithdrawalResumedServerUnconfirmed, h.state.message)

        h = Harness(this, stored = null, pendingAtStart = InMemoryPendingWithdrawal.SERVER_CONFIRMED)
        h.vm.restore(); advanceUntilIdle()
        assertEquals(listOf("erase", "clear"), h.backend.calls)
        assertEquals(AuthMessage.WithdrawalResumed, h.state.message)
    }

    @Test
    fun anAppStoppedAfterASuccessfulDeleteDoesNotRetryAndSaysTheServerIsDone() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"), pendingAtStart = InMemoryPendingWithdrawal.SERVER_CONFIRMED)
        h.backend.withdrawResult = { throw AuthException(AuthFailure.UNAUTHORIZED) }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(listOf("erase", "clear"), h.backend.calls)
        assertEquals(AuthMessage.WithdrawalResumed, h.state.message)
        assertNull(h.store.load())
    }

    @Test
    fun aFailedRetryAndAFailedEraseNeverTurnIntoAServerDeletionClaimAtTheStartAfter() = runTest {
        // review R6-1 (a): start 1 — DELETE retry offline, erase fails; start 2 — no session left, erase works
        val calls = mutableListOf<String>()
        val pending = RecordingPending(calls, InMemoryPendingWithdrawal.PENDING)
        val store = InMemorySessionStore(StoredSession("sess-1", 10_000, "순자"))
        val backend = FakeBackend().apply { withdrawResult = { throw AuthException(AuthFailure.NETWORK) } }
        val device = FakeDeviceData(backend.calls).apply { eraseResult = { throw IllegalStateException("disk") } }

        val first = AuthViewModel(backend, store, { KakaoLoginResult.Failed }, { 1_000L }, this, device, pending)
        first.restore(); advanceUntilIdle()
        assertEquals(AuthMessage.WithdrawalResumeDeviceDataLeft, first.state.value.message)
        assertTrue(pending.isPending() && !pending.isServerConfirmed())
        assertNull(store.load())

        device.eraseResult = {}
        val second = AuthViewModel(backend, store, { KakaoLoginResult.Failed }, { 1_000L }, this, device, pending)
        second.restore(); advanceUntilIdle()
        assertEquals(AuthMessage.WithdrawalResumedServerUnconfirmed, second.state.value.message)
        assertFalse(pending.isPending())
        assertEquals(listOf("withdraw:sess-1", "erase", "erase"), backend.calls)
    }

    @Test
    fun aResumedEraseThatFailsKeepsTheFlagAndLoginErasesBeforeANewSessionIsStored() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"), pendingAtStart = InMemoryPendingWithdrawal.PENDING)
        h.device.eraseResult = { throw IllegalStateException("disk") }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.WithdrawalResumeDeviceDataLeft, h.state.message)
        assertTrue(h.pending.isPending())
        assertNull(h.store.load(), "the account is gone, so the session goes")

        // login while the flag is set: the erase is tried first and still fails → no Kakao login, no session
        ConsentItem.entries.forEach(h.vm::toggle)
        h.vm.continueToLogin()
        h.vm.login(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsLogin, h.state.phase)
        assertEquals(AuthMessage.WithdrawalResumeDeviceDataLeft, h.state.message)
        assertTrue(h.backend.calls.none { it.startsWith("login") })
        assertNull(h.store.load())

        // the erase works now: flag cleared, then the normal login
        h.device.eraseResult = {}
        h.vm.login(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertFalse(h.pending.isPending())
        assertEquals(listOf("erase", "clear", "login:kakao-tok:$CONSENT_VERSION"), h.backend.calls.takeLast(3))
    }

    // ---- another account's records on the phone (cloud-history review F2) -------------------------------------

    @Test
    fun loginOnAnUnboundPhoneBindsItToTheAccount() = runTest {
        val h = Harness(this)
        signUp(h)
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(REF_A, h.device.owner)
    }

    @Test
    fun aSecondAccountMustEraseTheFirstOnesRecordsBeforeAnythingOpens() = runTest {
        val h = Harness(this)
        h.device.owner = REF_B
        signUp(h)
        assertEquals(AuthPhase.OtherAccountData, h.state.phase)
        assertNull(h.store.load(), "no session is stored while the phone holds another account's records")
        assertFalse("erase" in h.backend.calls, "nothing is erased without the user's confirmation")

        // the erase fails: nothing signs in, the user can try again
        h.device.eraseResult = { throw IllegalStateException("disk") }
        h.vm.eraseOtherAccountData(); advanceUntilIdle()
        assertEquals(AuthPhase.OtherAccountData, h.state.phase)
        assertEquals(AuthMessage.OtherAccountEraseFailed, h.state.message)
        assertNull(h.store.load())

        h.device.eraseResult = {}
        h.vm.eraseOtherAccountData(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals("sess-1", h.store.load()?.token)
        assertEquals(REF_A, h.device.owner, "the empty store now belongs to this account")
        assertEquals("순자", h.state.nickname)
    }

    @Test
    fun logoutFromTheOtherAccountScreenKeepsThePhoneAsItIsAndEndsTheSession() = runTest {
        val h = Harness(this)
        h.device.owner = REF_B
        signUp(h)
        h.vm.leaveOtherAccountData(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.LoggedOut, h.state.message)
        assertTrue("logout:sess-1" in h.backend.calls)
        assertFalse("erase" in h.backend.calls)
        assertEquals(REF_B, h.device.owner)
        assertNull(h.store.load())
        assertNull(h.vm.eraseOtherAccountData(), "the waiting session is gone")
    }

    @Test
    fun aStoredSessionOfAnotherAccountIsTakenOffTheStoreWhenTheRelayAnswers() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.device.owner = REF_B
        h.backend.meResult = { Me("순자", ConsentItem.entries.map { ConsentRecord(it.wire, CONSENT_VERSION, 1) }, REF_A) }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.OtherAccountData, h.state.phase)
        assertNull(h.store.load())
        h.vm.eraseOtherAccountData(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals("sess-1", h.store.load()?.token)
    }

    @Test
    fun aStoreThatCannotBeReadForTheCheckFailsTheLoginAndEndsTheSession() = runTest {
        val h = Harness(this)
        h.device.claimFails = true
        signUp(h)
        assertEquals(AuthPhase.NeedsLogin, h.state.phase)
        assertEquals(AuthMessage.LoginFailed, h.state.message)
        assertNull(h.store.load())
        assertTrue("logout:sess-1" in h.backend.calls)
    }

    // ---- unfinished erase (review F9) ---------------------------------------------------------------------------

    @Test
    fun anEraseKilledHalfWayIsFinishedAtTheNextStartBeforeAnythingElse() = runTest {
        val h = Harness(this)
        h.device.erasing = true // B pressed "기록 지우고 계속하기", the app was killed mid-erase; B's session was in memory only
        h.vm.restore(); advanceUntilIdle()
        assertEquals(listOf("erase"), h.backend.calls)
        assertFalse(h.device.erasing)
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.EraseFinished, h.state.message, "review F13: the user is told once")
        assertEquals("이전 계정 기록을 마저 지웠어요.", authMessageText(AuthMessage.EraseFinished))
    }

    @Test
    fun anEraseFinishedAtStartIsAlsoSaidOnTheSignedInScreen() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.device.erasing = true
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(AuthMessage.EraseFinished, h.state.message)
    }

    @Test
    fun aStartWithNothingUnfinishedSaysNothing() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertNull(h.state.message)
    }

    @Test
    fun anEraseThatStillFailsAtStartSignsNobodyInAndTellsTheUser() = runTest {
        val h = Harness(this, StoredSession("sess-1", 10_000, "순자"))
        h.device.erasing = true
        h.device.eraseResult = { throw IllegalStateException("disk") }
        h.vm.restore(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsConsent, h.state.phase)
        assertEquals(AuthMessage.EraseResumeDeviceDataLeft, h.state.message)
        assertNull(h.store.load())
        assertTrue(h.device.erasing, "the marker stays, so nothing is sent and the next start erases again")
        assertFalse(h.backend.calls.any { it.startsWith("me:") }, "no session check on a half-erased store")
    }

    @Test
    fun whenTheOldAccountLogsInAfterAnInterruptedEraseTheEraseIsFinishedFirst() = runTest {
        val h = Harness(this)
        h.vm.restore(); advanceUntilIdle()
        // the start-up resume did not run (e.g. the store opened late); the marker is still there at login
        h.device.erasing = true
        ConsentItem.entries.forEach(h.vm::toggle)
        h.vm.continueToLogin()
        h.vm.login(); advanceUntilIdle()
        assertEquals(AuthPhase.SignedIn, h.state.phase)
        assertEquals(listOf("login:kakao-tok:$CONSENT_VERSION", "erase"), h.backend.calls)
        assertFalse(h.device.erasing)
        assertEquals(REF_A, h.device.owner, "bound only after the erase finished")
        assertEquals(AuthMessage.EraseFinished, h.state.message, "review F13")
    }

    @Test
    fun aConsentOutdated409WhileRunningEndsTheSessionAndAsksConsentAgain() = runTest {
        val signals = SessionRejections()
        val store = InMemorySessionStore(StoredSession("sess-1", 10_000, "순자"))
        val backend = FakeBackend()
        val vm = AuthViewModel(backend, store, { KakaoLoginResult.Cancelled }, { 1_000L }, backgroundScope, FakeDeviceData(backend.calls), InMemoryPendingWithdrawal(), signals.events, signals.consentOutdated)
        vm.restore(); runCurrent()
        assertEquals(AuthPhase.SignedIn, vm.state.value.phase)

        // an answer to an old session's request: stay signed in
        signals.publishConsentOutdated("older-session"); runCurrent()
        assertEquals(AuthPhase.SignedIn, vm.state.value.phase)

        // review F12: /v1/ask (or sync) answered 409 for the running session
        signals.publishConsentOutdated("sess-1"); runCurrent()
        assertEquals(AuthPhase.NeedsConsent, vm.state.value.phase)
        assertEquals(AuthMessage.ConsentUpdated, vm.state.value.message)
        assertNull(store.load())
        assertTrue("logout:sess-1" in backend.calls)
        assertTrue(vm.state.value.agreed.isEmpty(), "the new text is read and ticked again")
    }

    @Test
    fun aLoginWhoseUnfinishedEraseFailsAgainIsRefusedAndTheSessionEnded() = runTest {
        val h = Harness(this)
        h.vm.restore(); advanceUntilIdle()
        h.device.erasing = true
        h.device.eraseResult = { throw IllegalStateException("disk") }
        ConsentItem.entries.forEach(h.vm::toggle)
        h.vm.continueToLogin()
        h.vm.login(); advanceUntilIdle()
        assertEquals(AuthPhase.NeedsLogin, h.state.phase)
        assertEquals(AuthMessage.LoginFailed, h.state.message)
        assertNull(h.store.load())
        assertTrue(h.backend.calls.any { it.startsWith("logout:") }, "the server session is ended")
        assertTrue(h.device.erasing)
    }
}
