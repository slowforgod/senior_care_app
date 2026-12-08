package carefull.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.feature.medication.MEDICATION_SAFETY_NOTICE
import carefull.feature.medication.MinTouchTarget
import carefull.qa.integration.QaFeature
import carefull.ui.CarefullColors
import carefull.ui.MoreBelowHint
import carefull.ui.DangerButton
import carefull.ui.PrimaryButton
import carefull.ui.ScreenHeader
import carefull.ui.SecondaryButton

/**
 * Sign-in flow: consent → Kakao login. Shows [signedIn] once there is a session. App.kt puts it in front of the main
 * screens when the platform wires login (iOS with a relay); the relay keeps accepting the install token while
 * ALLOW_INSTALL_TOKEN = "1".
 */
@Composable
fun AuthGate(vm: AuthViewModel, modifier: Modifier = Modifier, signedIn: @Composable () -> Unit) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.restore() }
    when (s.phase) {
        AuthPhase.Checking -> Text("확인하는 중이에요…", fontSize = 20.sp, modifier = modifier.padding(16.dp).testTag("auth_checking"))
        AuthPhase.NeedsConsent -> ConsentScreen(vm, modifier)
        AuthPhase.NeedsLogin -> LoginScreen(vm, modifier)
        AuthPhase.SignedIn -> signedIn()
        AuthPhase.OtherAccountData -> OtherAccountScreen(vm, modifier)
    }
}

/**
 * Login succeeded but the phone holds another account's records (cloud-history review F2): erase them and continue, or
 * log out. Nothing of the other account carries over.
 */
@Composable
fun OtherAccountScreen(vm: AuthViewModel, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    Column(
        modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("이 휴대폰에는 다른 계정의 기록이 있어요", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(OTHER_ACCOUNT_TEXT, fontSize = 19.sp, modifier = Modifier.testTag("other_account_text"))
        Button(
            onClick = { vm.eraseOtherAccountData() },
            enabled = !s.busy,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("other_account_erase"),
        ) { Text(if (s.busy) "지우는 중…" else "기록 지우고 계속하기", fontSize = 20.sp) }
        OutlinedButton(
            onClick = { vm.leaveOtherAccountData() },
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("other_account_logout"),
        ) { Text("로그아웃", fontSize = 20.sp) }
        s.message?.let { Text(authMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("auth_message")) }
    }
}

/** What erasing another account's records means (cloud-history review F2, recommended behaviour). */
const val OTHER_ACCOUNT_TEXT =
    "다른 카카오 계정으로 쓰던 복약 일정·기록, 질문 기록, 내 질환이 이 휴대폰에 남아 있어요. " +
        "이 계정으로 계속하려면 이 휴대폰의 기록을 모두 지워야 해요. 지운 기록은 이 계정으로 옮겨지지 않고 되돌릴 수 없어요.\n" +
        "이전 계정에서 아직 서버로 보내지 못한 변경(질문 기록 삭제 포함)도 함께 사라져요. " +
        "서버의 질문 기록은 7일이 지나면 저절로 지워져요."

/** Three required items, each with its own checkbox and explanation; "다음" only when all are checked (AC-A01). */
@Composable
fun ConsentScreen(vm: AuthViewModel, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    val scroll = rememberScrollState()
    Column(modifier.fillMaxSize().padding(16.dp)) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader("시작하기 전에 동의가 필요해요")
        Text(
            "아래 세 가지는 서비스에 꼭 필요해서 모두 동의해야 쓸 수 있어요. 탈퇴하면 언제든 기록을 모두 지울 수 있어요.",
            fontSize = 22.sp,
            color = CarefullColors.Ink,
        )
        ConsentItem.entries.forEach { item ->
            val checked = item in s.agreed
            Column(
                Modifier.fillMaxWidth()
                    .toggleable(value = checked, role = Role.Checkbox) { vm.toggle(item) }
                    .testTag("consent_${item.wire}"),
            ) {
                Row(Modifier.heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Text(item.title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
                }
                Text(item.explanation, fontSize = 22.sp, modifier = Modifier.padding(start = 48.dp))
            }
        }
        s.message?.let { Text(authMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("auth_message")) }
        // Why "다음" cannot be pressed yet, in words (지침 3).
        if (!s.allAgreed) Text("세 가지에 모두 동의하면 '다음'을 누를 수 있어요.", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("consent_hint"))
        PrimaryButton("다음", { vm.continueToLogin() }, Modifier.fillMaxWidth().testTag("consent_continue"), enabled = s.allAgreed)
    }
    MoreBelowHint(scroll)
    }
    }
}

private val KakaoYellow = Color(0xFFFEE500)
private val KakaoLabel = Color(0xD9000000)

/** Kakao button (AC-A02); messages stay on this screen. */
@Composable
fun LoginScreen(vm: AuthViewModel, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Back to the consent screen: the same top-left "돌아가기" as every sub-screen (지침 8).
        ScreenHeader("카카오로 로그인", onBack = { vm.backToConsent() }, backTag = "login_back", backEnabled = !s.busy)
        Text(
            "카카오 계정으로 로그인해요. 카카오에서는 회원번호와 닉네임만 받아요.",
            fontSize = 22.sp,
            color = CarefullColors.Ink,
        )
        Button(
            onClick = { vm.login() },
            enabled = !s.busy,
            colors = ButtonDefaults.buttonColors(containerColor = KakaoYellow, contentColor = KakaoLabel),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("kakao_login"),
        ) { Text(if (s.busy) "로그인하는 중…" else "카카오 로그인", fontSize = 22.sp) }
        s.message?.let { Text(authMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("auth_message")) }
    }
}

/**
 * "내 정보" tab: nickname, logout and withdrawal with a confirmation step (AC-A05, AC-A06). It is a main tab now
 * (지침 8), so App passes no [onBack]; given one, the top-left "돌아가기" (account_back) appears.
 */
@Composable
fun AccountScreen(vm: AuthViewModel, onBack: (() -> Unit)?, modifier: Modifier = Modifier, onOpenCheckin: (() -> Unit)? = null) {
    val s by vm.state.collectAsState()
    Column(
        modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader("내 정보", onBack = onBack, backTag = "account_back", titleTag = "account_title")
        Text("${s.nickname ?: "이름 없음"} 님으로 로그인했어요.", fontSize = 22.sp, modifier = Modifier.testTag("account_nickname"))
        if (onOpenCheckin != null) SecondaryButton("몸 상태 물어보기", onOpenCheckin, Modifier.fillMaxWidth().testTag("account_checkin"))
        SecondaryButton("로그아웃", { vm.logout() }, Modifier.fillMaxWidth().testTag("account_logout"), enabled = !s.busy)
        if (!s.confirmingWithdraw) {
            DangerButton("탈퇴하기", { vm.askWithdraw() }, Modifier.fillMaxWidth().testTag("account_withdraw"), enabled = !s.busy)
        } else {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    WITHDRAW_CONFIRM_TEXT,
                    fontSize = 20.sp,
                    color = CarefullColors.OnDangerContainer,
                    modifier = Modifier.testTag("account_withdraw_text"),
                )
                DangerButton("모두 지우고 탈퇴", { vm.confirmWithdraw() }, Modifier.fillMaxWidth().testTag("account_withdraw_confirm"), filled = true)
                SecondaryButton("취소", { vm.cancelWithdraw() }, Modifier.fillMaxWidth().testTag("account_withdraw_cancel"))
            }
        }
        s.message?.let { Text(authMessageText(it), fontSize = 20.sp, modifier = Modifier.testTag("auth_message")) }
        AppUsageNotice()
    }
}

/**
 * "앱 사용시 유의사항" (MVP §6.7; 현 2026-12-07): the medication safety notice and the Q&A notice, always expanded, in the
 * wording of their single constants. They are no longer pinned on the medication and Q&A screens.
 */
@Composable
private fun AppUsageNotice() {
    Column(Modifier.fillMaxWidth().testTag("app_usage_notice"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("앱 사용시 유의사항", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }.testTag("app_usage_notice_title"))
        Column(
            Modifier.fillMaxWidth().background(CarefullColors.Quiet).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(MEDICATION_SAFETY_NOTICE, fontSize = 20.sp, modifier = Modifier.testTag("app_usage_notice_medication"))
            QaFeature.DISCLAIMER.forEachIndexed { i, line ->
                Text(line, fontSize = 20.sp, modifier = Modifier.testTag("app_usage_notice_qa_$i"))
            }
        }
    }
}

/**
 * What withdrawal deletes (MVP §6.9.1, §7.1; review F10): since cloud history the server keeps the account and consents,
 * Q&A turns (7 days), medication schedules and dose records, and the registered conditions; `DELETE /v1/me` deletes
 * them all, and D1 backups clear within 30 days (same words as consent item 2, [ConsentItem.HEALTH_DATA]).
 */
const val WITHDRAW_CONFIRM_TEXT =
    "탈퇴하면 아래 기록이 모두 지워지고 되돌릴 수 없어요.\n" +
        "• 서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록, 등록한 질병\n" +
        "• 이 기기: 등록한 질병, 복약 일정·기록, 질문과 답변 기록, 복약 알림\n" +
        "서버 백업에서는 30일 안에 완전히 지워져요. 카카오 연결도 끊어요."
