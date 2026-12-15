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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.DangerButton
import carefull.ui.PrimaryButton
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

/** "대화 기록 모두 지우기" (현 2026-12-14). */
const val DELETE_ALL_CONFIRM_TEXT = "건강 질문 대화 기록을 모두 지울까요? 지운 기록은 되돌릴 수 없어요."

fun deleteAllResultText(r: DeleteAllResult): String = when (r) {
    DeleteAllResult.Deleted -> "대화 기록을 모두 지웠어요."
    DeleteAllResult.Failed -> "지우지 못했어요. 다시 눌러 주세요."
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
 * "전체 보기": each sentence carries only its small source label. The fixed notices live in 내 정보 > 앱 사용시 유의사항
 * (현 2026-12-07), not here.
 */
@Composable
fun QaScreen(
    vm: QaViewModel,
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
    val listState = rememberLazyListState()
    // Open the screen on the newest message, and keep the newest sentence in view while an answer streams in.
    LaunchedEffect(s.thread.size, s.question, s.lines.size, s.phase, s.message) {
        // Counted from the state, not from the last layout pass, which can lag behind it.
        val last = s.thread.size + (if (s.prompt != null && s.question != null) 1 else 0) + (if (s.question != null) 1 else 0) + (if (s.lines.isNotEmpty()) 1 else 0) +
            (if (qaPhaseText(s.phase) != null) 1 else 0) + (if (s.message != null) 1 else 0) - 1
        if (last >= 0) {
            listState.scrollToItem(last)
            listState.scrollBy(1_000_000f) // the end of a tall last item
        }
    }
    LaunchedEffect(Unit) { vm.refresh() }
    val entering = typing || s.textOnly
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Small phone, or the keyboard is up (the app pads for the IME): keep the answer area usable.
        // ...or the largest text sizes, where the same pieces take far more room.
        val compact = maxHeight < CompactHeight || LocalDensity.current.fontScale >= 1.35f
        // Typing on a short screen: the gaps shrink to leave the answer its room.
        val tight = compact && entering
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (tight) 4.dp else if (compact) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (tight) 4.dp else if (compact) 8.dp else 12.dp),
        ) {
            Text("건강 질문", fontSize = CarefullSizes.Title, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            // Folded away while typing on a short screen so the answer keeps its room; it comes back with the keyboard gone.
            if (!(compact && typing)) DeleteAllControls(s, vm)
            ChatList(s, Modifier.weight(1f).fillMaxWidth(), listState)

            when (s.phase) {
                QaPhase.Recording -> MicButton("말하기 끝", recording = true, compact = compact, onClick = vm::onMicTapped)
                QaPhase.Transcribing, QaPhase.Checking, QaPhase.Retrieving, QaPhase.Waiting -> CancelButton(vm)
                QaPhase.Answering -> CancelButton(vm)
                // Finished but still reading aloud: 취소 stops only the reading (현 2026-12-07).
                else -> if (s.speaking) BigOutlined("취소", Modifier.fillMaxWidth().testTag("qa_cancel"), vm::onStopReading)
                else IdleControls(s, vm, typing, compact) { typing = it }
            }
        }
    }
}

/** Spacing between chat bubbles. */
private val BubbleGap = 12.dp
private val BubbleShape = RoundedCornerShape(16.dp)

/**
 * The conversation: earlier messages scrolled above, the newest at the bottom (the screen opens on it). The turn being
 * asked/answered right now is the last part of the same list and keeps its testTags.
 */
@OptIn(ExperimentalTime::class)
@Composable
private fun ChatList(s: QaUiState, modifier: Modifier, listState: LazyListState) {
    val zone = remember { TimeZone.of("Asia/Seoul") }
    LazyColumn(modifier.testTag("qa_answer_area"), state = listState, verticalArrangement = Arrangement.spacedBy(BubbleGap)) {
        items(s.thread.size, key = { s.thread[it].id }) { i ->
            val m = s.thread[i]
            val day = m.at?.toLocalDateTime(zone)?.date
            val prev = if (i > 0) s.thread[i - 1].at?.toLocalDateTime(zone)?.date else null
            if (day != null && day != prev) {
                Text("${day.month.ordinal + 1}월 ${day.day}일", fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("chat_day_$i"))
            }
            ChatBubble(m, zone, Modifier.testTag("chat_msg_${m.id}"))
        }
        s.prompt?.takeIf { s.question != null }?.let { p ->
            item(key = "current-prompt") { SystemPromptBubble(p, null, Modifier.testTag("qa_checkin_prompt")) }
        }
        s.question?.let { q ->
            item(key = "current-question") { UserBubble(q, null, Modifier.testTag("qa_question")) }
        }
        if (s.lines.isNotEmpty()) item(key = "current-answer") {
            AssistantBubble(null) {
                s.lines.forEachIndexed { i, line -> AnswerLineView(line, Modifier.testTag("qa_line_$i"), BubbleText, BubbleLabel) }
            }
        }
        qaPhaseText(s.phase)?.let { item(key = "current-phase") { Text(it, fontSize = BodySize, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("qa_phase")) } }
        s.message?.let { item(key = "current-message") { Text(qaMessageText(it), fontSize = BodySize, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("qa_message")) } }
    }
}

@OptIn(ExperimentalTime::class)
private fun clock(m: ChatMessage, zone: TimeZone): String? = m.at?.toLocalDateTime(zone)?.let { "${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" }

@OptIn(ExperimentalTime::class)
@Composable
private fun ChatBubble(m: ChatMessage, zone: TimeZone, modifier: Modifier = Modifier) = when (m) {
    is ChatMessage.UserQuestion -> UserBubble(m.text, clock(m, zone), modifier)
    is ChatMessage.AssistantAnswer -> AssistantBubble(clock(m, zone), modifier) { m.lines.forEach { AnswerLineView(it, textColor = BubbleText, labelColor = BubbleLabel) } }
    is ChatMessage.SystemPrompt -> SystemPromptBubble(m.text, clock(m, zone), modifier)
}

/** The app's own question (the morning/evening check-in) as a chatbot bubble. */
@Composable
private fun SystemPromptBubble(text: String, time: String?, modifier: Modifier = Modifier) =
    AssistantBubble(time, modifier) { Text(text, fontSize = BodySize, fontWeight = FontWeight.SemiBold, color = BubbleText) }

/** Chat bubbles (현 2026-12-07): the user's are purple and on the right, the app's dark gray and on the left. */
private val UserBubbleColor = Color(0xFF5B2A9E) // white on it: 9.5:1
private val AssistantBubbleColor = Color(0xFF3A3A40) // white on it: 11:1
private val BubbleText = Color(0xFFFFFFFF)
private val BubbleLabel = Color(0xFFE9E9EE)
private val UserShape = RoundedCornerShape(20.dp, 4.dp, 20.dp, 20.dp)
private val AssistantShape = RoundedCornerShape(4.dp, 20.dp, 20.dp, 20.dp)

@Composable
private fun TimeLabel(time: String?) {
    if (time != null) Text(time, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2)
}

@Composable
private fun UserBubble(text: String, time: String?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
        TimeLabel(time)
        Spacer(Modifier.size(6.dp))
        Text(
            text, fontSize = BodySize, color = BubbleText,
            modifier = Modifier.weight(1f, fill = false).background(UserBubbleColor, UserShape).padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun AssistantBubble(time: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.Bottom) {
        Column(
            Modifier.weight(1f, fill = false).background(AssistantBubbleColor, AssistantShape).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
        Spacer(Modifier.size(6.dp))
        TimeLabel(time)
    }
}

/**
 * "대화 기록 모두 지우기" (현 2026-12-14): shown when there is a conversation (or a result to show), asks once more
 * before erasing (지침 9), and is disabled while a question is being recorded, asked, answered or read aloud.
 */
@Composable
private fun DeleteAllControls(s: QaUiState, vm: QaViewModel) {
    val hasConversation = s.thread.isNotEmpty() || (s.question != null && s.finished)
    if (s.confirmingDeleteAll) {
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(DELETE_ALL_CONFIRM_TEXT, fontSize = BodySize, color = CarefullColors.OnDangerContainer, modifier = Modifier.testTag("qa_delete_all_text"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
                DangerButton("지우기", vm::confirmDeleteAll, Modifier.weight(1f).testTag("qa_delete_all_confirm"), enabled = s.canDeleteAll, filled = true)
                SecondaryButton("취소", vm::cancelDeleteAll, Modifier.weight(1f).testTag("qa_delete_all_cancel"))
            }
        }
    } else if (hasConversation) {
        DangerButton("대화 기록 모두 지우기", vm::askDeleteAll, Modifier.fillMaxWidth().testTag("qa_delete_all"), enabled = s.canDeleteAll)
    }
    s.deleteAllResult?.let { r ->
        Text(
            deleteAllResultText(r),
            fontSize = BodySize, fontWeight = FontWeight.Bold,
            color = if (r == DeleteAllResult.Deleted) CarefullColors.Success else CarefullColors.Danger,
            modifier = Modifier.testTag("qa_delete_all_message"),
        )
    }
}

/** Below this height (small phone, or keyboard shown) the screen uses the compact layout. */
private val CompactHeight = 640.dp

@Composable
fun AnswerLineView(line: ShownLine, modifier: Modifier = Modifier, textColor: Color = Color.Unspecified, labelColor: Color = CarefullColors.Ink2) {
    Column(modifier.fillMaxWidth()) {
        Text(
            line.text,
            fontSize = BodySize,
            color = textColor,
            fontWeight = if (line.kind == ShownLine.Kind.Notice) FontWeight.SemiBold else FontWeight.Normal,
        )
        // Plain text, 18sp (지침 1, 6): "출처: 질병관리청 · 고혈압", or the no-source label for general knowledge.
        line.label?.let {
            val shown = if (line.kind == ShownLine.Kind.Sourced) "출처: $it" else it
            Text(shown, fontSize = CarefullSizes.Small, color = labelColor, modifier = Modifier.testTag("answer_label"))
        }
    }
}

@Composable
private fun IdleControls(s: QaUiState, vm: QaViewModel, typing: Boolean, compact: Boolean, setTyping: (Boolean) -> Unit) {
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
private fun BigButton(label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    PrimaryButton(label, onClick, modifier, enabled = enabled)
}

@Composable
private fun BigOutlined(label: String, modifier: Modifier, onClick: () -> Unit) {
    SecondaryButton(label, onClick, modifier, fontSize = BodySize)
}
