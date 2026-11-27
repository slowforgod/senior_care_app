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
    LaunchedEffect(Unit) { vm.refresh() }
    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("지난 대화", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("history_back")) { Text("돌아가기", fontSize = 18.sp) }
        }
        Text("대화는 이 기기에만 암호화해 저장하고 7일이 지나면 지워져요.", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.message?.let { Text(historyMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("history_message")) }

        if (!s.loading && s.turns.isEmpty()) Text("저장된 대화가 없어요.", fontSize = 20.sp)
        s.turns.forEach { t ->
            Column(Modifier.fillMaxWidth().testTag("history_turn_${t.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val at = t.turn.createdAt.toLocalDateTime(zone)
                Text("${at.month.ordinal + 1}월 ${at.day}일 ${at.hour}시 ${at.minute.toString().padStart(2, '0')}분", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("질문: ${t.turn.question}", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                t.lines.forEach { AnswerLineView(it) }
                OutlinedButton(onClick = { vm.deleteTurn(t.id) }, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("history_delete_${t.id}")) {
                    Text("이 대화 지우기", fontSize = 18.sp)
                }
                HorizontalDivider()
            }
        }
        if (s.turns.isNotEmpty()) {
            if (s.confirmingDeleteAll) {
                Text("대화 기록을 모두 지울까요? 되돌릴 수 없어요.", fontSize = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = vm::confirmDeleteAll, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget).testTag("history_delete_all_confirm")) { Text("모두 지우기", fontSize = 18.sp) }
                    OutlinedButton(onClick = vm::cancelDeleteAll, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) { Text("취소", fontSize = 18.sp) }
                }
            } else {
                OutlinedButton(onClick = vm::askDeleteAll, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("history_delete_all")) {
                    Text("대화 기록 모두 지우기", fontSize = 18.sp)
                }
            }
        }

        Text("앱이 기억하는 관심 주제", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("대화를 지워도 남아요. 질문이나 답의 내용은 저장하지 않아요.", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.profile.topics.isEmpty() && s.profile.chunks.isEmpty()) Text("아직 없어요.", fontSize = 20.sp)
        s.profile.topics.forEach { topic ->
            ProfileRow("${topic.topic} · ${topic.count}번", "history_topic_${topic.topic}") { vm.deleteTopic(topic.topic) }
        }
        if (s.profile.chunks.isNotEmpty()) Text("자주 본 자료", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        s.profile.chunks.forEach { c ->
            ProfileRow("${chunkTitle(c.chunkId)} · ${c.count}번", "history_chunk_${c.chunkId}") { vm.deleteCitedChunk(c.chunkId) }
        }
        if (s.profile.topics.isNotEmpty() || s.profile.chunks.isNotEmpty()) {
            OutlinedButton(onClick = vm::clearProfile, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("history_clear_profile")) {
                Text("관심 주제 모두 지우기", fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun ProfileRow(text: String, tag: String, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 20.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onDelete, modifier = Modifier.heightIn(min = MinTouchTarget)) { Text("지우기", fontSize = 18.sp) }
    }
}
