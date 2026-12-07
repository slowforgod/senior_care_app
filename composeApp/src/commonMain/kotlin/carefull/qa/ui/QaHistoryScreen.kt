package carefull.qa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.feature.medication.MinTouchTarget
import carefull.ui.CarefullColors
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import carefull.ui.DangerButton
import carefull.ui.ScreenHeader
import carefull.ui.SecondaryButton
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

fun historyMessageText(m: HistoryMessage): String = when (m) {
    HistoryMessage.LoadFailed -> "기록을 불러오지 못했어요."
    HistoryMessage.DeleteFailed -> "지우지 못했어요. 다시 시도해 주세요."
    HistoryMessage.Deleted -> "지웠어요."
}

/**
 * Past conversations (kept 7 days) with per-turn and delete-all, and the "what the app remembers" profile
 * (topics and frequently cited sources) that the user can see and clear (spec §10.8). [chunkTitle] turns a chunk id
 * into a readable source name from the bundle (falls back to the id).
 */
@OptIn(ExperimentalTime::class)
@Composable
fun QaHistoryScreen(
    vm: QaHistoryViewModel,
    onBack: () -> Unit,
    chunkTitle: (String) -> String = { it },
    zone: TimeZone = TimeZone.of("Asia/Seoul"),
    modifier: Modifier = Modifier,
) {
    val s by vm.state.collectAsState()
    var confirmClearProfile by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }
    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("지난 대화", onBack = onBack, backTag = "history_back")
        Text("대화는 이 기기에만 암호화해 저장하고 7일이 지나면 지워져요.", fontSize = 18.sp, color = CarefullColors.Ink2)
        s.message?.let { Text(historyMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("history_message")) }

        if (!s.loading && s.turns.isEmpty()) Text("저장된 대화가 없어요.", fontSize = 20.sp)
        s.turns.forEach { t ->
            Column(Modifier.fillMaxWidth().testTag("history_turn_${t.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val at = t.turn.createdAt.toLocalDateTime(zone)
                Text("${at.month.ordinal + 1}월 ${at.day}일 ${at.hour}시 ${at.minute.toString().padStart(2, '0')}분", fontSize = 18.sp, color = CarefullColors.Ink2)
                Text("질문: ${t.turn.question}", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                t.lines.forEach { AnswerLineView(it) }
                DangerButton("이 대화 지우기", { vm.deleteTurn(t.id) }, Modifier.testTag("history_delete_${t.id}"))
                HorizontalDivider()
            }
        }
        if (s.turns.isNotEmpty()) {
            if (s.confirmingDeleteAll) {
                Text("대화 기록을 모두 지울까요? 되돌릴 수 없어요.", fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DangerButton("모두 지우기", vm::confirmDeleteAll, Modifier.weight(1f).testTag("history_delete_all_confirm"), filled = true)
                    SecondaryButton("취소", vm::cancelDeleteAll, Modifier.weight(1f))
                }
            } else {
                DangerButton("대화 기록 모두 지우기", vm::askDeleteAll, Modifier.fillMaxWidth().testTag("history_delete_all"))
            }
        }

        Text("앱이 기억하는 관심 주제", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("대화를 지워도 남아요. 질문이나 답의 내용은 저장하지 않아요.", fontSize = 18.sp, color = CarefullColors.Ink2)
        if (s.profile.topics.isEmpty() && s.profile.chunks.isEmpty()) Text("아직 없어요.", fontSize = 20.sp)
        s.profile.topics.forEach { topic ->
            ProfileRow("${topic.topic} · ${topic.count}번", "history_topic_${topic.topic}") { vm.deleteTopic(topic.topic) }
        }
        if (s.profile.chunks.isNotEmpty()) Text("자주 본 자료", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        s.profile.chunks.forEach { c ->
            ProfileRow("${chunkTitle(c.chunkId)} · ${c.count}번", "history_chunk_${c.chunkId}") { vm.deleteCitedChunk(c.chunkId) }
        }
        if (s.profile.topics.isNotEmpty() || s.profile.chunks.isNotEmpty()) {
            // Asks once more before erasing (지침 9).
            if (confirmClearProfile) {
                Text("관심 주제와 자주 본 자료가 모두 지워져요. 되돌릴 수 없어요.", fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DangerButton("모두 지우기", { confirmClearProfile = false; vm.clearProfile() }, Modifier.weight(1f).testTag("history_clear_profile_confirm"), filled = true)
                    SecondaryButton("취소", { confirmClearProfile = false }, Modifier.weight(1f))
                }
            } else {
                DangerButton("관심 주제 모두 지우기", { confirmClearProfile = true }, Modifier.fillMaxWidth().testTag("history_clear_profile"))
            }
        }
    }
}

@Composable
private fun ProfileRow(text: String, tag: String, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 20.sp, modifier = Modifier.weight(1f))
        DangerButton("지우기", onDelete)
    }
}
