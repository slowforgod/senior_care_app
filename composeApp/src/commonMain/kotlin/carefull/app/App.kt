package carefull.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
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
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.MedicationSignals
import carefull.feature.medication.alarm.NoopMedicationNotifier
import kotlinx.coroutines.CancellationException
import carefull.qa.integration.QaFeature
import carefull.qa.integration.QaPlatform
import carefull.qa.ui.ConditionsScreen
import carefull.qa.ui.QaHistoryScreen
import carefull.qa.ui.QaScreen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import carefull.auth.AccountScreen
import carefull.auth.AuthGate
import carefull.auth.AuthViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

private sealed interface AppPhase {
    data object Opening : AppPhase
    class Running(val container: AppContainer, val qa: QaFeature?) : AppPhase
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
     * Kakao login (MVP §6.1). Given a Main-dispatcher scope, builds the view model; null where login is not wired
     * (Android for now, tests, or a build without a relay): the app then opens straight to the main screens.
     */
    authViewModel: ((CoroutineScope) -> AuthViewModel)? = null,
) {
    val scope = rememberCoroutineScope()
    // Kakao login must start on the main thread (IosKakaoLoginProvider), so the view model runs on Dispatchers.Main.
    val auth = authViewModel?.let { factory ->
        val authScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
        DisposableEffect(authScope) { onDispose { authScope.cancel() } }
        remember(authScope) { factory(authScope) }
    }
    DisposableEffect(Unit) { onDispose(releaseStorage) }
    var phase by remember { mutableStateOf<AppPhase>(AppPhase.Opening) }
    LaunchedEffect(Unit) {
        phase = when (val result = openStorage()) {
            is StorageOpenResult.Ready -> {
                log(graphMarker(GraphMode.EncryptedDevice, SQL_SCHEMA_VERSION, result.cipherVersion))
                val qa = qaPlatform?.let { QaFeature(it(), result.qaHistory, clock, ids, scope) }
                AppPhase.Running(AppContainer(GraphMode.EncryptedDevice, result.repository, clock, ids, scope, notifier = notifier, log = log), qa)
            }
            is StorageOpenResult.Unavailable -> {
                log("GRAPH_MARKER mode=EncryptedDevice unavailable=${result.failure}")
                AppPhase.Running(AppContainer.unavailable(result.failure, clock, ids, scope), qa = null)
            }
        }
    }
    MaterialTheme {
        // The iOS host ignores safe areas (full-screen Compose) and Android 15+ is edge-to-edge, so content must
        // stay clear of the status bar, Dynamic Island, home indicator and keyboard here.
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) {
                val main = @Composable {
                    when (val p = phase) {
                        AppPhase.Opening -> Text("저장소를 여는 중입니다…", fontSize = 20.sp, modifier = Modifier.padding(16.dp).testTag("storage_opening"))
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
private fun AlarmUpkeep(container: AppContainer) {
    val alarms = container.alarms ?: return
    LaunchedEffect(alarms) {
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
}

/**
 * Medication flow and, when wired, the voice Q&A screens and the account screen (logout, 탈퇴). Q&A is reached only
 * by an explicit tap.
 */
@Composable
private fun RunningScreen(p: AppPhase.Running, auth: AuthViewModel?) {
    AlarmUpkeep(p.container)
    val qa = p.qa
    if (qa == null && auth == null) {
        MedicationFlowScreen(p.container.medicationFlow)
        return
    }
    var tab by remember { mutableStateOf(Tab.Medication) }
    // A tapped dose notification always lands on the medication screen.
    LaunchedEffect(Unit) {
        MedicationSignals.openMedication.collect {
            tab = Tab.Medication
            MedicationSignals.consumeOpenMedication()
        }
    }
    Column {
        if (tab == Tab.Medication || tab == Tab.Qa) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabButton("복약", tab == Tab.Medication, "tab_medication") { tab = Tab.Medication }
                if (qa != null) TabButton("건강 질문", tab == Tab.Qa, "tab_qa") { tab = Tab.Qa }
                if (auth != null) TabButton("내 계정", false, "tab_account") { tab = Tab.Account }
            }
        }
        when (tab) {
            Tab.Medication -> MedicationFlowScreen(p.container.medicationFlow)
            Tab.Qa -> if (qa != null) QaScreen(
                qa.qa, QaFeature.DISCLAIMER, onOpenHistory = { tab = Tab.QaHistory }, onOpenConditions = { tab = Tab.Conditions },
            )
            Tab.QaHistory -> if (qa != null) QaHistoryScreen(qa.history, onBack = { tab = Tab.Qa })
            Tab.Conditions -> if (qa != null) ConditionsScreen(qa.conditions, onBack = { tab = Tab.Qa })
            Tab.Account -> if (auth != null) AccountScreen(auth, onBack = { tab = Tab.Medication })
        }
    }
}

@Composable
private fun TabButton(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
    if (selected) Button(onClick = onClick, modifier = modifier) { Text(label, fontSize = 18.sp) }
    else OutlinedButton(onClick = onClick, modifier = modifier) { Text(label, fontSize = 18.sp) }
}
