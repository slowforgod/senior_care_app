package carefull.auth

/**
 * The three required consents at sign-up (MVP §6.1, §7.1; research/연구윤리-및-동의-절차.md §4, 2026-12-04).
 * [wire] must match relay/src/auth.ts REQUIRED_CONSENTS. Wording is a draft until the institution approves the text;
 * changing it means a new [CONSENT_VERSION].
 */
enum class ConsentItem(val wire: String, val title: String, val explanation: String) {
    ACCOUNT(
        wire = "account",
        title = "계정 정보 (필수)",
        explanation = "카카오에서 회원번호와 닉네임만 받아요. 로그인하고 사용자를 구분하는 데만 써요. " +
            "탈퇴하면 바로 지우고 카카오 연결도 끊어요.",
    ),
    HEALTH_DATA(
        wire = "health_data_server_storage",
        title = "건강정보 처리·서버 저장 (필수)",
        explanation = "직접 알려 주신 질병, 복약 알람과 복용 기록, 질문과 답변 기록을 우리 서버에 저장해요. " +
            "질병 정보는 더 알맞은 건강 정보를 드리는 데만 써요. 아침·저녁 몸 상태 대답은 한두 문장 요약으로 줄여 " +
            "90일 동안 저장하고, 질문과 답변 기록은 7일 뒤 지워지고, 탈퇴하면 모두 지워요. " +
            "삭제한 기록은 백업에서 30일 안에 완전히 지워져요.",
    ),
    EXTERNAL_AI(
        wire = "external_ai_overseas_transfer",
        title = "외부 AI 처리·국외 이전 (필수)",
        explanation = "우리 서버는 미국 회사(Cloudflare)를 써서 국외에 있어요. 말씀하신 목소리는 OpenAI(미국)에서 글자로 " +
            "바꾼 뒤 저장하지 않아요. 이름·전화번호 같은 정보를 지운 질문을 OpenAI로 보내 답을 만들고, 답변 문장은 " +
            "ElevenLabs(미국)에서 목소리로 바꿔요. 아침·저녁 몸 상태 대답도 이름·전화번호를 지운 뒤 OpenAI로 보내 " +
            "일상 응답과 요약을 만들어요. 함께 보내는 건강 자료 때문에 질병이 드러날 수 있고, 개인정보가 " +
            "모두 지워진다고 보장할 수는 없어요.",
    ),
}

/**
 * Sent with every login and stored per item on the server. 2026-12-06: item 2 states the 30-day backup deletion
 * (cloud-history Q6); a stored session whose account agreed only to an older version is asked to agree again
 * ([AuthViewModel.restore]). 2026-12-08: items 2 and 3 cover the morning/evening check-in (mood summary kept 90 days,
 * replies sent de-identified to OpenAI; docs/checkin-plan.md §6). The relay's check-in route needs this version.
 */
const val CONSENT_VERSION = "2026-12-08-draft"
