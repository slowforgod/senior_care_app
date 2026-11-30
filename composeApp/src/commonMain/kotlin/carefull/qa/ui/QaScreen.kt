package carefull.qa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.feature.medication.MinTouchTarget

/** Text sizes: large by default (MVP §8). */
private val BodySize = 22.sp
private val LabelSize = 16.sp
private val NoticeSize = 17.sp
private val CompactNoticeSize = 15.sp

fun qaMessageText(m: QaMessage): String = when (m) {
    QaMessage.Offline -> "질의응답은 인터넷이 필요해요. 이전 기록은 볼 수 있어요."
    QaMessage.MicDenied -> "마이크를 쓸 수 없어요. 글자로 물어봐 주세요."
    QaMessage.SayAgain -> "잘 듣지 못했어요. 다시 말씀해 주세요. 글자로 물어봐도 돼요."
    QaMessage.HistorySaveFailed -> "기록 저장 실패: 이 답은 기록에 남지 않았어요."
}

fun qaPhaseText(p: QaPhase): String? = when (p) {
    QaPhase.Recording -> "듣고 있어요. 다 말씀하시면 마이크를 한 번 더 누르세요."
    QaPhase.Transcribing -> "말씀을 글자로 바꾸고 있어요…"
    QaPhase.Confirming -> "이렇게 들었어요. 맞으면 \"이대로 묻기\"를 누르세요. 고칠 수도 있어요."
    QaPhase.Checking, QaPhase.Retrieving -> "질문을 확인하고 있어요…"
    QaPhase.Waiting -> "답을 준비하고 있어요…"
    else -> null
}

/**
 * The Q&A screen (spec §9, §11). Big text, high contrast, every control ≥ 44 pt. No source text cards and no
 * "전체 보기": each sentence carries only its small source label. [disclaimer] is the fixed two-sentence notice that is
 * always visible (MVP §6.7); its wording is data supplied by the caller.
 */
@Composable
fun QaScreen(
    vm: QaViewModel,
    disclaimer: List<String>,
    onOpenHistory: () -> Unit,
    onOpenConditions: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val s by vm.state.collectAsState()
    var typing by remember { mutableStateOf(false) }
    // Fold the text field away once a question is sent, so the answer area keeps the screen (small phones).
    LaunchedEffect(s.question) { if (s.question != null) typing = false }
    val scroll = rememberScrollState()
    // Keep the newest sentence in view while an answer streams in.
    LaunchedEffect(s.lines.size, s.phase, s.message) { scroll.animateScrollTo(scroll.maxValue) }
    val entering = typing || s.textOnly || s.phase == QaPhase.Confirming
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Small phone, or the keyboard is up (the app pads for the IME): keep the answer area usable.
        val compact = maxHeight < CompactHeight
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("건강 질문", fontSize = if (compact) 22.sp else 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                HeaderButton("내 질환", "qa_conditions", onOpenConditions)
                HeaderButton("지난 대화", "qa_history", onOpenHistory)
            }
            // The fixed notice stays on screen; while typing on a short screen it moves to the top of the answer area.
            val disclaimerInScroll = compact && entering
            if (!disclaimerInScroll) Disclaimer(disclaimer, compact)

            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag("qa_answer_area"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (disclaimerInScroll) Disclaimer(disclaimer, compact = true)
                s.question?.takeIf { s.phase != QaPhase.Confirming }?.let { q ->
                    Text("질문: $q", fontSize = BodySize, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("qa_question"))
                }
                s.lines.forEachIndexed { i, line -> AnswerLineView(line, Modifier.testTag("qa_line_$i")) }
                qaPhaseText(s.phase)?.let { Text(it, fontSize = BodySize, modifier = Modifier.testTag("qa_phase")) }
                s.message?.let { Text(qaMessageText(it), fontSize = BodySize, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("qa_message")) }
                if (!entering) ReadingToggle(s.readingEnabled, vm::onReadingEnabledChanged)
            }

            if (s.showEmergencyCall) EmergencyCallButton()

            when (s.phase) {
                QaPhase.Confirming -> ConfirmControls(s, vm)
                QaPhase.Recording -> MicButton("말하기 끝", recording = true, compact = compact, onClick = vm::onMicTapped)
                QaPhase.Transcribing, QaPhase.Checking, QaPhase.Retrieving, QaPhase.Waiting -> CancelButton(vm)
                QaPhase.Answering -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (s.canRead) BigOutlined("그만 읽기", Modifier.weight(1f).testTag("qa_stop_reading"), vm::onStopReading)
                    BigOutlined("취소", Modifier.weight(1f).testTag("qa_cancel"), vm::onCancel)
                }
                else -> IdleControls(s, vm, typing, compact) { typing = it }
            }
        }
    }
}

/** Below this height (small phone, or keyboard shown) the screen uses the compact layout. */
private val CompactHeight = 640.dp

@Composable
private fun HeaderButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = Modifier.heightIn(min = MinTouchTarget).testTag(tag),
    ) { Text(label, fontSize = LabelSize) }
}

@Composable
private fun Disclaimer(lines: List<String>, compact: Boolean) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(if (compact) 8.dp else 12.dp).testTag("qa_disclaimer"),
    ) {
        lines.forEach { Text(it, fontSize = if (compact) CompactNoticeSize else NoticeSize, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun AnswerLineView(line: ShownLine, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(
            line.text,
            fontSize = BodySize,
            fontWeight = if (line.kind == ShownLine.Kind.Notice) FontWeight.SemiBold else FontWeight.Normal,
        )
        line.label?.let {
            Text(it, fontSize = LabelSize, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { contentDescription = "출처: $it" })
        }
    }
}

@Composable
private fun ConfirmControls(s: QaUiState, vm: QaViewModel) {
    OutlinedTextField(
        value = s.draft,
        onValueChange = vm::onDraftChanged,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = BodySize),
        modifier = Modifier.fillMaxWidth().testTag("qa_draft"),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { vm.onSubmit() }),
    )
    BigButton("이대로 묻기", Modifier.fillMaxWidth().testTag("qa_submit"), enabled = s.draft.isNotBlank(), onClick = vm::onSubmit)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!s.textOnly) BigOutlined("다시 말하기", Modifier.weight(1f).testTag("qa_retry_voice"), vm::onMicTapped)
        BigOutlined("취소", Modifier.weight(1f).testTag("qa_cancel"), vm::onCancel)
    }
}

@Composable
private fun IdleControls(s: QaUiState, vm: QaViewModel, typing: Boolean, compact: Boolean, setTyping: (Boolean) -> Unit) {
    if (s.finished && s.canRead && !s.busy && !typing) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigOutlined("읽어 주기", Modifier.weight(1f).testTag("qa_read"), vm::onReadAloud)
            BigOutlined("그만 읽기", Modifier.weight(1f).testTag("qa_stop_reading"), vm::onStopReading)
        }
    }
    if (typing || s.textOnly) {
        OutlinedTextField(
            value = s.draft,
            onValueChange = vm::onDraftChanged,
            placeholder = { Text("궁금한 점을 적어 주세요", fontSize = BodySize) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = BodySize),
            maxLines = 3,
            modifier = Modifier.fillMaxWidth().testTag("qa_text_input"),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { vm.onSubmit() }),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton("묻기", Modifier.weight(1f).testTag("qa_send"), enabled = s.draft.isNotBlank(), onClick = vm::onSubmit)
            // Back to the microphone: the big mic button is hidden while typing so the answer area keeps its room.
            if (!s.textOnly) BigOutlined("말로 묻기", Modifier.weight(1f).testTag("qa_type_close")) { setTyping(false) }
        }
        return
    }
    MicButton(if (s.finished) "다음 질문 말하기" else "말로 묻기", recording = false, compact = compact, onClick = vm::onMicTapped)
    OutlinedButton(onClick = { setTyping(true) }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("qa_type")) {
        Text("글자로 묻기", fontSize = LabelSize)
    }
}

@Composable
private fun MicButton(label: String, recording: Boolean, compact: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Button(
            onClick = onClick,
            shape = CircleShape,
            colors = if (recording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
            modifier = Modifier.size(if (compact) 84.dp else 112.dp).testTag("qa_mic").semantics { contentDescription = label },
        ) {
            Text(if (recording) "■" else "🎤", fontSize = if (compact) 32.sp else 40.sp)
        }
        Spacer(Modifier.size(if (compact) 2.dp else 6.dp))
        Text(label, fontSize = BodySize, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmergencyCallButton() {
    val uri = LocalUriHandler.current
    Button(
        onClick = { runCatching { uri.openUri("tel:119") } },
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB00020), contentColor = Color.White),
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).testTag("qa_call_119"),
    ) {
        Text("119에 전화하기", fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CancelButton(vm: QaViewModel) = BigOutlined("취소", Modifier.fillMaxWidth().testTag("qa_cancel"), vm::onCancel)

@Composable
private fun ReadingToggle(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Text("답을 소리로 읽어 주기", fontSize = LabelSize, modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = onChange, modifier = Modifier.testTag("qa_reading_toggle"))
    }
}

@Composable
private fun BigButton(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = MinTouchTarget)) { Text(label, fontSize = BodySize) }
}

@Composable
private fun BigOutlined(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = MinTouchTarget)) { Text(label, fontSize = BodySize) }
}
