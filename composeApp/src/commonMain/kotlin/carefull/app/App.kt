package carefull.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.core.time.AppClock
import carefull.core.time.SystemAppClock
import carefull.data.sql.SQL_SCHEMA_VERSION
import carefull.envelope.capture.EnvelopePlatform
import carefull.feature.medication.envelope.EnvelopeFlowViewModel
import carefull.feature.medication.envelope.EnvelopeSignals
import carefull.feature.medication.envelope.EnvelopeStep
import carefull.feature.medication.envelope.MedicationHost
import androidx.compose.runtime.collectAsState
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.MedicationFlowScreen
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.MedicationSignals
import carefull.feature.medication.alarm.NoopMedicationNotifier
import kotlinx.coroutines.CancellationException
import carefull.checkin.CheckinController
import carefull.checkin.CheckinPopup
import carefull.checkin.CheckinSettingsScreen
import carefull.checkin.CheckinSettings
import carefull.checkin.CheckinSignals
import carefull.checkin.CheckinStore
import carefull.checkin.planSource
import carefull.qa.integration.QaFeature
import carefull.qa.integration.QaPlatform
import carefull.qa.ui.ConditionsScreen
import carefull.qa.ui.QaHistoryScreen
import carefull.qa.ui.QaScreen
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import carefull.ui.BottomTab
import carefull.ui.BottomTabBar
import carefull.ui.CarefullTheme
import carefull.auth.AccountScreen
import carefull.auth.AuthGate
import carefull.auth.AuthViewModel
import carefull.auth.DeviceData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import carefull.data.SyncEventStore
import carefull.sync.CloudBackend
import carefull.sync.CloudLocalState
import carefull.sync.CloudSync
import carefull.sync.SyncingQaHistoryStore

/**
 * What the app needs for cloud sync (cloud-history): the relay data routes, the live session token, the pending
 * withdrawal flag (no sync while set) and what to do with a rejected (401) token.
 */
class CloudWiring(
    val backend: CloudBackend,
    val token: () -> String?,
    val blocked: () -> Boolean,
    val onRejected: (String) -> Unit,
    val onConsentOutdated: (String) -> Unit = {},
)

private sealed interface AppPhase {
    data object Opening : AppPhase

    /**
     * [ready] is null when the store could not be opened. [scope] belongs to this phase's view models only: after a
     * withdrawal it is cancelled and a fresh phase is composed over the (now empty) store, so nothing from the
     * previous user stays in memory.
     */
    class Running(
        val container: AppContainer,
        val qa: QaFeature?,
        val ready: StorageOpenResult.Ready?,
        val scope: CoroutineScope,
        val sync: CloudSync? = null,
        /** Check-in settings and the in-app question (device only); null when the store is unavailable. */
        val checkin: CheckinController? = null,
    ) : AppPhase
}

private enum class Tab { Medication, Qa, QaHistory, Conditions, Account, Checkin }

/**
 * The installed app. [openStorage] is the platform's encrypted-store opener; it is awaited once and its outcome is the
 * only graph: Ready -> the existing flow on the encrypted repository, Unavailable -> the same flow with every control
 * disabled. There is no memory or plaintext fallback anywhere in this composition. [releaseStorage] runs when this
 * composition is disposed so the platform owner can end its claim on the store.
 */
@Composable
fun App(
    openStorage: suspend () -> StorageOpenResult,
    log: (String) -> Unit = {},
    releaseStorage: () -> Unit = {},
    clock: AppClock = remember { SystemAppClock() },
    ids: IdGenerator = RandomIdGenerator,
    /** Voice Q&A pieces from the platform; null where Q&A is not wired (Android for now, tests). */
    qaPlatform: (() -> QaPlatform)? = null,
    /** Local notifications for dose alarms; Android passes nothing yet (no-op). */
    notifier: MedicationNotifier = NoopMedicationNotifier,
    /**
     * Kakao login (MVP §6.1). Given a Main-dispatcher scope and the device records (erased on withdrawal), builds the
     * view model; null where login is not wired (Android for now, tests, or a build without a relay): the app then
     * opens straight to the main screens. With login wired the whole app is behind it (project decision 2026-12-04:
     * no consent, no use); a stored session opens the main screens without network.
     */
    authViewModel: ((CoroutineScope, DeviceData) -> AuthViewModel)? = null,
    /** Cloud sync of records, conditions and conversation deletes; null where login is not wired (and in UI tests). */
    cloud: CloudWiring? = null,
    /**
     * The morning/evening check-in (docs/checkin-plan.md): its notifications, in-app question and settings. Off for a
     * fake-session UI-test launch, where a question covering the screens at most hours of the day would break the flows.
     */
    checkinEnabled: Boolean = true,
    /**
     * 약봉투 촬영·첨부·기기 내 OCR(T4). 약봉투 흐름([EnvelopeFlowViewModel])이 이것으로 `EnvelopePhotoSession`을 만든다.
     * null이면(테스트, 미배선 빌드) 촬영 대신 직접 입력만 보인다.
     */
    envelope: (() -> EnvelopePlatform)? = null,
) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<AppPhase>(AppPhase.Opening) }
    fun phaseScope() = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    // Built once, on first use (after the store opened); a phase rebuilt after withdrawal reuses it.
    val platformOnce = remember { lazy(LazyThreadSafetyMode.NONE) { qaPlatform?.invoke() } }
    val envelopeOnce = remember { lazy(LazyThreadSafetyMode.NONE) { envelope?.invoke() } }
    // The opened store (null: Unavailable); completed after the first phase is set. A withdrawal resumed at start
    // waits on it (PhasedDeviceData).
    val opened = remember { CompletableDeferred<StorageOpenResult.Ready?>() }
    // The check-in is offered only to a signed-in account (the login gate puts it on the current consent version).
    var signedInProvider: () -> Boolean = { false }
    fun signedIn() = signedInProvider()
    fun running(result: StorageOpenResult.Ready): AppPhase.Running {
        val s = phaseScope()
        val events = result.repository as? SyncEventStore
        val local = result.repository as? CloudLocalState
        var qa: QaFeature? = null
        val sync = if (cloud != null && events != null && local != null) {
            CloudSync(
                cloud.backend, cloud.token, cloud.blocked, cloud.onRejected, events, local, result.qaHistory, clock::now, s,
                // restored records: alarms are planned again and the conditions screen reloads
                onRestored = { MedicationSignals.appBecameActive(); qa?.conditions?.load() },
                log = log,
                onConsentOutdated = cloud.onConsentOutdated,
            )
        } else null
        val history = if (sync != null) SyncingQaHistoryStore(result.qaHistory) { sync.request() } else result.qaHistory
        val checkinStore = (result.repository as? CheckinStore)?.takeIf { checkinEnabled }
        qa = platformOnce.value?.let { QaFeature(it, history, clock, ids, s, checkinStore) }
        if (sync != null) {
            // at start, after each local change of the care records, and when the app returns to the foreground
            s.launch { result.repository.observeSnapshot().drop(1).collect { sync.request() } }
            s.launch { MedicationSignals.foreground.collect { sync.request() } }
            sync.request()
        }
        val plan = checkinStore?.planSource()
        val gatedPlan: (suspend () -> CheckinSettings)? = plan?.let { src -> suspend { if (signedIn()) src() else CheckinSettings.defaults(false) } }
        val container = AppContainer(
            GraphMode.EncryptedDevice, result.repository, clock, ids, s, notifier = notifier, log = log,
            // while nobody is signed in no check-in request is planned (a logout removed them; a dose answer must not bring them back)
            checkinSettings = gatedPlan,
        )
        val checkin = checkinStore?.let { store ->
            CheckinController(
                store, clock, s, consented = { signedIn() }, alarms = container.alarms,
                // the answer goes through the Q&A view model; false (busy, not wired) keeps the popup and the text
                answer = { due, prompt, reply -> qa?.qa?.submitCheckinReply(due.slot, due.localDate, prompt, reply) ?: false },
            )
        }
        // A check-in reply cancelled while it was sent goes back to the check-in as its draft, never into the question field.
        if (checkin != null) qa?.qa?.onCheckinCancelled = checkin::onReplyCancelled
        return AppPhase.Running(container, qa, result, s, sync, checkin)
    }
    // Kakao login must start on the main thread (IosKakaoLoginProvider), so the view model runs on Dispatchers.Main.
    val auth = authViewModel?.let { factory ->
        val authScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
        DisposableEffect(authScope) { onDispose { authScope.cancel() } }
        remember(authScope) {
            factory(
                authScope,
                PhasedDeviceData(
                    opened,
                    // Screens and alarm upkeep leave the composition; their scope is cancelled and joined before the
                    // erase, so no in-flight write lands after it (review R5-1).
                    stopScreens = {
                        val running = phase as? AppPhase.Running
                        phase = AppPhase.Opening
                        running?.scope
                    },
                    // The Q&A platform is reused by the next phase: drop the previous user's in-memory state (R6-2).
                    forgetMemory = { if (platformOnce.isInitialized()) platformOnce.value?.forgetUser() },
                    erase = { ready ->
                        DeviceDataEraser(ready.repository, ready.qaHistory, notifier, clock, ids, ready.repository as? CloudLocalState).erase()
                    },
                    // Fresh view models over what is left, so no screen shows the previous user's records.
                    rebuild = { ready -> phase = running(ready) },
                    // Login: the store belongs to the first account that signs in; another account must erase it first.
                    bind = { ready, ref ->
                        val local = ready.repository as? CloudLocalState
                        when (val owner = local?.owner()) {
                            null -> {
                                // never bind a half-erased store (PhasedDeviceData.claim finishes the erase first)
                                check(local?.erasePending() != true) { "erase unfinished" }
                                local?.bindOwner(ref)
                                true
                            }
                            else -> owner == ref
                        }
                    },
                    erasing = { ready -> (ready.repository as? CloudLocalState)?.erasePending() == true },
                ),
            )
        }
    }
    signedInProvider = { auth?.state?.value?.phase == carefull.auth.AuthPhase.SignedIn }
    // Logout (signed in -> not): the check-in question closes, a replayed notification tap is forgotten and its requests go.
    if (auth != null) {
        LaunchedEffect(auth) {
            var was = false
            auth.state.collect {
                val now = it.phase == carefull.auth.AuthPhase.SignedIn
                if (was && !now) (phase as? AppPhase.Running)?.checkin?.onSignedOut()
                was = now
            }
        }
    }
    DisposableEffect(Unit) { onDispose(releaseStorage) }
    LaunchedEffect(Unit) {
        val result = openStorage()
        phase = when (result) {
            is StorageOpenResult.Ready -> {
                log(graphMarker(GraphMode.EncryptedDevice, SQL_SCHEMA_VERSION, result.cipherVersion))
                running(result)
            }
            is StorageOpenResult.Unavailable -> {
                log("GRAPH_MARKER mode=EncryptedDevice unavailable=${result.failure}")
                val s = phaseScope()
                AppPhase.Running(AppContainer.unavailable(result.failure, clock, ids, s), qa = null, ready = null, scope = s)
            }
        }
        opened.complete(result as? StorageOpenResult.Ready)
    }
    CarefullTheme {
        // The iOS host ignores safe areas (full-screen Compose) and Android 15+ is edge-to-edge, so content must
        // stay clear of the status bar, Dynamic Island, home indicator and keyboard here.
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) {
                val main = @Composable {
                    when (val p = phase) {
                        AppPhase.Opening -> Text("저장소를 여는 중이에요…", fontSize = 22.sp, modifier = Modifier.padding(16.dp).testTag("storage_opening"))
                        is AppPhase.Running -> RunningScreen(p, auth, envelopeOnce, clock)
                    }
                }
                // No stored session: consent → Kakao login first; the main screens only once signed in.
                if (auth == null) main() else AuthGate(auth) { main() }
            }
        }
    }
}

/** Keeps doses and notification requests current: at start, whenever the app returns to the foreground. */
@Composable
private fun AlarmUpkeep(container: AppContainer, phaseScope: CoroutineScope) {
    val alarms = container.alarms ?: return
    // On the phase scope (not the composition's), so a withdrawal can cancel and join it before erasing.
    DisposableEffect(alarms) {
        val job = phaseScope.launch { upkeep(container, alarms) }
        onDispose { job.cancel() }
    }
}

private suspend fun upkeep(container: AppContainer, alarms: MedicationAlarmCoordinator) {
    suspend fun syncOnce() {
        try {
            container.medicationFlow.onPermissionKnown(alarms.sync())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // a storage failure here is reported by the next user action; requests stay as they were
        }
    }
    syncOnce()
    MedicationSignals.foreground.collect { syncOnce() }
}

/**
 * Medication flow and, when wired, the voice Q&A screens and the account screen (logout, 탈퇴). Q&A is reached only
 * by an explicit tap.
 */
@Composable
private fun RunningScreen(p: AppPhase.Running, auth: AuthViewModel?, envelopePlatform: Lazy<EnvelopePlatform?>, clock: AppClock) {
    AlarmUpkeep(p.container, p.scope)
    val envelope = remember(p) { EnvelopeFlowViewModel(envelopePlatform.value, p.container.medicationFlow, clock, p.scope) }
    EnvelopeLifecycle(envelope)
    // A new login (or a restored session) starts a sync: restore on an empty device, then sending.
    val sync = p.sync
    if (sync != null && auth != null) {
        LaunchedEffect(sync) { auth.state.collect { if (it.phase == carefull.auth.AuthPhase.SignedIn) sync.request() } }
    }
    val qa = p.qa
    if (qa == null && auth == null) {
        MedicationHost(p.container.medicationFlow, envelope)
        return
    }
    var tab by remember { mutableStateOf(Tab.Medication) }
    // The envelope flow (photo, confirm, setup, list) and the manual editor hide the tab bar like the old settings screen did.
    val envelopeState by envelope.state.collectAsState()
    val medicationSettings = envelopeState.step != EnvelopeStep.Closed
    // Arrived from a dose notification: the check-in question waits (it must not cover the doses) until the user leaves
    // the medication screen or answers a dose.
    var holdForDose by remember { mutableStateOf(false) }
    LaunchedEffect(tab, medicationSettings) { if (tab != Tab.Medication || medicationSettings) holdForDose = false }
    LaunchedEffect(holdForDose) {
        if (!holdForDose) return@LaunchedEffect
        val answered = p.container.medicationFlow.state.map { s -> s.snapshot.occurrences.count { o -> o.userResult != null } }
        val base = answered.first()
        answered.first { it != base }
        holdForDose = false
    }
    // A tapped dose notification always lands on today's doses.
    LaunchedEffect(Unit) {
        MedicationSignals.openMedication.collect {
            tab = Tab.Medication
            envelope.onOpenToday()
            holdForDose = true
            MedicationSignals.consumeOpenMedication()
        }
    }
    // The morning/evening check-in: its settings load at start; the question (popup) opens at start and at every return to
    // the foreground inside a window, and when its notification is tapped (docs/checkin-plan.md §2). It needs the Q&A.
    val checkin = p.checkin
    if (checkin != null) {
        LaunchedEffect(checkin) {
            checkin.load()
            if (qa != null) checkin.onForeground()
            MedicationSignals.foreground.collect { if (qa != null) checkin.onForeground() else checkin.load() }
        }
        LaunchedEffect(checkin) {
            CheckinSignals.openCheckin.collect { slot ->
                // The question is open: the popup. Otherwise (answered, skipped, window over): the conversation.
                if (qa != null && !checkin.openSlot(slot)) tab = Tab.Qa
                CheckinSignals.consumeOpenCheckin()
            }
        }
        // After an answer starts, the conversation is shown.
        LaunchedEffect(checkin) { checkin.sent.collect { tab = Tab.Qa } }
    }
    // Main screens are reached through the fixed bottom tabs (지침 8); sub-screens (settings, 지난 대화, 내 질환) hide
    // them and offer "돌아가기" at the top left instead.
    // While the keyboard is up the tab bar steps aside so the answer area keeps its room (small phones).
    val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showTabs = !imeUp && when (tab) {
        Tab.Medication -> !medicationSettings
        Tab.Qa, Tab.Account -> true
        Tab.QaHistory, Tab.Conditions, Tab.Checkin -> false
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.Medication -> MedicationHost(p.container.medicationFlow, envelope)
                Tab.Qa -> if (qa != null) QaScreen(
                    qa.qa, onOpenHistory = { tab = Tab.QaHistory }, onOpenConditions = { tab = Tab.Conditions },
                )
                Tab.QaHistory -> if (qa != null) QaHistoryScreen(qa.history, onBack = { tab = Tab.Qa })
                Tab.Conditions -> if (qa != null) ConditionsScreen(qa.conditions, onBack = { tab = Tab.Qa })
                Tab.Account -> if (auth != null) AccountScreen(auth, onBack = null, onOpenCheckin = if (checkin != null) ({ tab = Tab.Checkin }) else null)
                Tab.Checkin -> if (checkin != null) CheckinSettingsScreen(checkin, onBack = { tab = Tab.Account })
            }
        }
        if (showTabs) {
            BottomTabBar(
                buildList {
                    add(BottomTab("복약", "💊", "tab_medication", tab == Tab.Medication) { tab = Tab.Medication })
                    if (qa != null) add(BottomTab("건강 질문", "💬", "tab_qa", tab == Tab.Qa) { tab = Tab.Qa })
                    if (auth != null) add(BottomTab("내 정보", "👤", "tab_account", tab == Tab.Account) { tab = Tab.Account })
                },
            )
        }
    }
    if (checkin != null && qa != null && !(holdForDose && tab == Tab.Medication)) CheckinPopup(checkin)
    }
}

/** Tells the envelope flow when the app leaves the screen (it then lets go of the photo) and when it returns (camera access may have changed in Settings). */
@Composable
private fun EnvelopeLifecycle(envelope: EnvelopeFlowViewModel) {
    LaunchedEffect(envelope) { EnvelopeSignals.stopped.collect { envelope.onAppStopped() } }
    LaunchedEffect(envelope) { MedicationSignals.foreground.collect { envelope.onAppStarted() } }
    androidx.compose.runtime.DisposableEffect(envelope) { onDispose { envelope.close() } }
}
