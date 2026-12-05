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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import carefull.feature.medication.MinTouchTarget
import carefull.ui.Call119Button
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.PrimaryButton
import carefull.ui.SafetyNotice
import carefull.ui.SecondaryButton

/** Text sizes: large by default (MVP §8). */
private val BodySize = 22.sp
/** Smallest text (지침 6): labels, notices and secondary buttons are never below 18sp. */
private val LabelSize = 20.sp
private val NoticeSize = 18.sp
private val CompactNoticeSize = 18.sp

fun qaMessageText(m: QaMessage): String = when (m) {
    QaMessage.Offline -> "질의응답은 인터넷이 필요해요. 이전 기록은 볼 수 있어요."
    QaMessage.MicDenied -> "마이크를 쓸 수 없어요. 글자로 물어봐 주세요."
    QaMessage.SayAgain -> "잘 듣지 못했어요. 다시 말씀해 주세요. 글자로 물어봐도 돼요."
    QaMessage.VoiceUnavailable -> "음성 인식이 안 돼요. 글자로 입력해 주세요."
    QaMessage.HistorySaveFailed -> "기록 저장 실패: 이 답은 기록에 남지 않았어요."
}

fun qaPhaseText(p: QaPhase): String? = when (p) {
    QaPhase.Recording -> "다 말씀하시면 아래 '말하기 끝'을 누르세요."
    QaPhase.Transcribing -> "말씀을 글자로 바꾸고 있어요…"
    QaPhase.Checking, QaPhase.Retrieving -> "질문을 확인하고 있어요…"
    QaPhase.Waiting -> "답을 준비하고 있어요…"
    else -> null
}

/**
 * The Q&A screen (spec §9, §11; docs/ux/시니어-UX-UI-지침.md). Big text (≥ 18sp), high contrast, every control ≥ 56dp. No source text cards and no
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
    val focusManager = LocalFocusManager.current
    // Put the keyboard away too, so the answer gets the screen back (small phones).
    LaunchedEffect(s.question) { if (s.question != null) { typing = false; focusManager.clearFocus(force = true) } }
    // Speech recognition could not be reached: open the text field right away (MVP §6.9.1).
    LaunchedEffect(s.message) { if (s.message == QaMessage.VoiceUnavailable) typing = true }
    val scroll = rememberScrollState()
    // Keep the newest sentence in view while an answer streams in.
    LaunchedEffect(s.lines.size, s.phase, s.message) { scroll.animateScrollTo(scroll.maxValue) }
    val entering = typing || s.textOnly
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Small phone, or the keyboard is up (the app pads for the IME): keep the answer area usable.
        // ...or the largest text sizes, where the same pieces take far more room.
        val compact = maxHeight < CompactHeight || LocalDensity.current.fontScale >= 1.35f
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            Text("건강 질문", fontSize = CarefullSizes.Title, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            // The two sub-screens, same width side by side (지침 1). Folded away while typing on a short screen so the
            // answer keeps its room; they come back when the keyboard goes.
            if (!(compact && typing)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
                HeaderButton("내 질환", "qa_conditions", Modifier.weight(1f), onOpenConditions)
                HeaderButton("지난 대화", "qa_history", Modifier.weight(1f), onOpenHistory)
            }
            // The fixed notice stays on screen; while typing on a short screen it moves to the top of the answer area.
            // On a short screen (or the largest text) the notice opens the answer area instead of taking fixed room;
            // the 119 button stays pinned except while typing.
            val disclaimerInScroll = compact
            if (!disclaimerInScroll) Disclaimer(disclaimer, compact)

            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag("qa_answer_area"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (disclaimerInScroll) {
                    Disclaimer(disclaimer, compact = true)
                    if (entering && !s.showEmergencyCall) Call119Button("qa_call_119")
                }
                s.question?.let { q ->
                    Text("질문: $q", fontSize = BodySize, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("qa_question"))
                }
                s.lines.forEachIndexed { i, line -> AnswerLineView(line, Modifier.testTag("qa_line_$i")) }
                qaPhaseText(s.phase)?.let { Text(it, fontSize = BodySize, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("qa_phase")) }
                s.message?.let { Text(qaMessageText(it), fontSize = BodySize, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("qa_message")) }
                if (!entering) ReadingToggle(s.readingEnabled, vm::onReadingEnabledChanged)
            }

            // Always reachable (지침 10); larger when an emergency expression was detected. On a short screen while
            // typing it sits at the top of the answer area with the notice, so the answer keeps room.
            if (!(compact && entering && !s.showEmergencyCall)) Call119Button("qa_call_119", emphasized = s.showEmergencyCall)

            when (s.phase) {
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
private fun HeaderButton(label: String, tag: String, modifier: Modifier, onClick: () -> Unit) =
    SecondaryButton(label, onClick, modifier.testTag(tag))

/** Plain text, no box: it cannot be pressed (지침 1). */
@Composable
private fun Disclaimer(lines: List<String>, @Suppress("UNUSED_PARAMETER") compact: Boolean) =
    SafetyNotice(lines, tag = "qa_disclaimer")

@Composable
fun AnswerLineView(line: ShownLine, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(
            line.text,
            fontSize = BodySize,
            fontWeight = if (line.kind == ShownLine.Kind.Notice) FontWeight.SemiBold else FontWeight.Normal,
        )
        // Plain text, 18sp (지침 1, 6): "출처: 질병관리청 · 고혈압", or the no-source label for general knowledge.
        line.label?.let {
            val shown = if (line.kind == ShownLine.Kind.Sourced) "출처: $it" else it
            Text(shown, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("answer_label"))
        }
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
            if (!s.textOnly) BigOutlined("눌러서 말하기", Modifier.weight(1f).testTag("qa_type_close")) { setTyping(false) }
        }
        return
    }
    MicButton(if (s.finished) "다음 질문 말하기" else "눌러서 말하기", recording = false, compact = compact, onClick = vm::onMicTapped)
    SecondaryButton("글자로 묻기", { setTyping(true) }, Modifier.fillMaxWidth().testTag("qa_type"), fontSize = LabelSize)
}

@Composable
private fun MicButton(label: String, recording: Boolean, compact: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Recording is told by colour, shape and words together (지침 3).
        if (recording) {
            Text("듣고 있어요…", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Danger, modifier = Modifier.testTag("qa_listening"))
            Spacer(Modifier.size(if (compact) 2.dp else 6.dp))
        }
        Button(
            onClick = onClick,
            shape = CircleShape,
            colors = if (recording) ButtonDefaults.buttonColors(containerColor = CarefullColors.Danger, contentColor = CarefullColors.Paper) else ButtonDefaults.buttonColors(),
            modifier = Modifier.size(if (compact) 84.dp else 112.dp).testTag("qa_mic").semantics { contentDescription = label },
        ) {
            Text(if (recording) "■" else "🎤", fontSize = if (compact) 32.sp else 40.sp)
        }
        Spacer(Modifier.size(if (compact) 2.dp else 6.dp))
        Text(label, fontSize = BodySize, fontWeight = FontWeight.Bold, color = if (recording) CarefullColors.Danger else CarefullColors.Ink)
    }
}

@Composable
private fun CancelButton(vm: QaViewModel) = BigOutlined("취소", Modifier.fillMaxWidth().testTag("qa_cancel"), vm::onCancel)

@Composable
private fun ReadingToggle(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Text("답을 소리로 읽어 주기", fontSize = LabelSize, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = onChange, modifier = Modifier.testTag("qa_reading_toggle"))
    }
}

@Composable
private fun BigButton(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    PrimaryButton(label, onClick, modifier, enabled = enabled)
}

@Composable
private fun BigOutlined(label: String, modifier: Modifier, onClick: () -> Unit) {
    SecondaryButton(label, onClick, modifier, fontSize = BodySize)
}
