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

private sealed interface AppPhase {
    data object Opening : AppPhase
    class Running(val container: AppContainer) : AppPhase
}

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
) {
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose(releaseStorage) }
    var phase by remember { mutableStateOf<AppPhase>(AppPhase.Opening) }
    LaunchedEffect(Unit) {
        phase = when (val result = openStorage()) {
            is StorageOpenResult.Ready -> {
                log(graphMarker(GraphMode.EncryptedDevice, SQL_SCHEMA_VERSION, result.cipherVersion))
                AppPhase.Running(AppContainer(GraphMode.EncryptedDevice, result.repository, clock, ids, scope))
            }
            is StorageOpenResult.Unavailable -> {
                log("GRAPH_MARKER mode=EncryptedDevice unavailable=${result.failure}")
                AppPhase.Running(AppContainer.unavailable(result.failure, clock, ids, scope))
            }
        }
    }
    MaterialTheme {
        // The iOS host ignores safe areas (full-screen Compose) and Android 15+ is edge-to-edge, so content must
        // stay clear of the status bar, Dynamic Island, home indicator and keyboard here.
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) {
                when (val p = phase) {
                    AppPhase.Opening -> Text("저장소를 여는 중입니다…", fontSize = 20.sp, modifier = Modifier.padding(16.dp).testTag("storage_opening"))
                    is AppPhase.Running -> MedicationFlowScreen(p.container.medicationFlow)
                }
            }
        }
    }
}
