package carefull.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import carefull.core.time.SystemAppClock
import carefull.feature.medication.MedicationFlowScreen

@Composable
fun App() {
    val scope = rememberCoroutineScope()
    val container = remember { AppContainer(GraphMode.InMemoryDemo, SystemAppClock(), RandomIdGenerator, scope) }
    MaterialTheme {
        // The iOS host ignores safe areas (full-screen Compose) and Android 15+ is edge-to-edge, so content must
        // stay clear of the status bar, Dynamic Island, home indicator and keyboard here.
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) { MedicationFlowScreen(container.medicationFlow) }
        }
    }
}
