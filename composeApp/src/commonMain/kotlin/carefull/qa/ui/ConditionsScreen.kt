package carefull.qa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.feature.medication.MinTouchTarget

/** Picks the user's registered conditions (v1: hypertension). Big rows, whole row toggles. */
@Composable
fun ConditionsScreen(vm: ConditionsViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("내 질환", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("conditions_back")) { Text("돌아가기", fontSize = 18.sp) }
        }
        Text(
            "앓고 계신 질환을 고르면 질문에 답할 때 그 질환 자료를 먼저 찾아봐요. 고른 내용은 이 기기에만 암호화해 저장하고 밖으로 보내지 않아요.",
            fontSize = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        s.options.forEach { option ->
            val checked = option.code in s.selected
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .toggleable(value = checked, enabled = !s.loading, role = Role.Checkbox) { vm.toggle(option.code) }
                    .testTag("condition_${option.code}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null, enabled = !s.loading)
                Text(option.label, fontSize = 24.sp, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Text("지금은 고혈압 정보만 안내해요.", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.message?.let { Text(conditionsMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("conditions_message")) }
    }
}
