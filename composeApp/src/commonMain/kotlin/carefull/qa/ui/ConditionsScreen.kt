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
import carefull.ui.CarefullColors
import carefull.ui.ScreenHeader

/** Picks the user's registered conditions (v1: hypertension). Big rows, whole row toggles. */
@Composable
fun ConditionsScreen(vm: ConditionsViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("내 질환", onBack = onBack, backTag = "conditions_back")
        Text(
            "앓고 계신 질환을 골라 두세요. 고르지 않은 질환도 건강 질문에서 자유롭게 물어볼 수 있어요. 고른 내용은 건강 질문에 쓰이지 않고 기록으로만 남아요. 이 기기에 암호화해 저장하고, 로그인해 두셨다면 서버 백업에도 암호화해 보관해요.",
            fontSize = 18.sp,
            color = CarefullColors.Ink2,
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
        s.message?.let { Text(conditionsMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("conditions_message")) }
    }
}
