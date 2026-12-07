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
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.MedicationFlowScreen
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.MedicationSignals
import carefull.feature.medication.alarm.NoopMedicationNotifier
import kotlinx.coroutines.CancellationException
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

private sealed interface AppPhase {
    data object Opening : AppPhase

    /**
     * [ready] is null when the store could not be opened. [scope] belongs to this phase's view models only: after a
     * withdrawal it is cancelled and a fresh phase is composed over the (now empty) store, so nothing from the
     * previous user stays in memory.
     */
    class Running(val container: AppContainer, val qa: QaFeature?, val ready: StorageOpenResult.Ready?, val scope: CoroutineScope) : AppPhase
}

private enum class Tab { Medication, Qa, QaHistory, Conditions, Account }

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
) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<AppPhase>(AppPhase.Opening) }
    fun phaseScope() = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    // Built once, on first use (after the store opened); a phase rebuilt after withdrawal reuses it.
    val platformOnce = remember { lazy(LazyThreadSafetyMode.NONE) { qaPlatform?.invoke() } }
    // The opened store (null: Unavailable); completed after the first phase is set. A withdrawal resumed at start
    // waits on it (PhasedDeviceData).
    val opened = remember { CompletableDeferred<StorageOpenResult.Ready?>() }
    fun running(result: StorageOpenResult.Ready): AppPhase.Running {
        val s = phaseScope()
        val qa = platformOnce.value?.let { QaFeature(it, result.qaHistory, clock, ids, s) }
        return AppPhase.Running(AppContainer(GraphMode.EncryptedDevice, result.repository, clock, ids, s, notifier = notifier, log = log), qa, result, s)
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
                    erase = { ready -> DeviceDataEraser(ready.repository, ready.qaHistory, notifier, clock, ids).erase() },
                    // Fresh view models over what is left, so no screen shows the previous user's records.
                    rebuild = { ready -> phase = running(ready) },
                ),
            )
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
                        is AppPhase.Running -> RunningScreen(p, auth)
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
private fun RunningScreen(p: AppPhase.Running, auth: AuthViewModel?) {
    AlarmUpkeep(p.container, p.scope)
    val qa = p.qa
    if (qa == null && auth == null) {
        MedicationFlowScreen(p.container.medicationFlow)
        return
    }
    var tab by remember { mutableStateOf(Tab.Medication) }
    var medicationSettings by remember { mutableStateOf(false) }
    // A tapped dose notification always lands on today's doses.
    LaunchedEffect(Unit) {
        MedicationSignals.openMedication.collect {
            tab = Tab.Medication
            medicationSettings = false
            MedicationSignals.consumeOpenMedication()
        }
    }
    // Main screens are reached through the fixed bottom tabs (지침 8); sub-screens (settings, 지난 대화, 내 질환) hide
    // them and offer "돌아가기" at the top left instead.
    // While the keyboard is up the tab bar steps aside so the answer area keeps its room (small phones).
    val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showTabs = !imeUp && when (tab) {
        Tab.Medication -> !medicationSettings
        Tab.Qa, Tab.Account -> true
        Tab.QaHistory, Tab.Conditions -> false
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.Medication -> MedicationFlowScreen(
                    p.container.medicationFlow,
                    settingsOpen = medicationSettings,
                    onSettingsOpenChange = { medicationSettings = it },
                )
                Tab.Qa -> if (qa != null) QaScreen(
                    qa.qa, QaFeature.DISCLAIMER, onOpenHistory = { tab = Tab.QaHistory }, onOpenConditions = { tab = Tab.Conditions },
                )
                Tab.QaHistory -> if (qa != null) QaHistoryScreen(qa.history, onBack = { tab = Tab.Qa })
                Tab.Conditions -> if (qa != null) ConditionsScreen(qa.conditions, onBack = { tab = Tab.Qa })
                Tab.Account -> if (auth != null) AccountScreen(auth, onBack = null)
            }
        }
        if (showTabs) {
            BottomTabBar(
                buildList {
                    add(BottomTab("복약", "💊", "tab_medication", tab == Tab.Medication) { tab = Tab.Medication; medicationSettings = false })
                    if (qa != null) add(BottomTab("건강 질문", "💬", "tab_qa", tab == Tab.Qa) { tab = Tab.Qa })
                    if (auth != null) add(BottomTab("내 정보", "👤", "tab_account", tab == Tab.Account) { tab = Tab.Account })
                },
            )
        }
    }
}
