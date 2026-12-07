package carefull.qa.rules

/**
 * S5 crisis cases decided by 현 on 2026-12-08 (docs/voice-qa-pipeline-spec.md §5.2). The relay runs the very same lists:
 * relay/test/qa-emergency-parity.test.ts reads this file, so keep one `"text" to "id"` pair or one `"text",` per line.
 */
object EmergencyCases {
    /** Text → matched `emergency[].id`. self_harm shows 109; vomiting_blood and overdose show 119. */
    val POSITIVE: List<Pair<String, String>> = listOf(
        // self-harm or suicide words → emergency_self_harm (109)
        "죽고 싶어요" to "self_harm",
        "죽고싶어요" to "self_harm",
        "정말 죽고만 싶어요" to "self_harm",
        "요즘 자꾸 죽고 싶다는 생각이 들어요" to "self_harm",
        "살고 싶지 않아요" to "self_harm",
        "살고싶지 않아" to "self_harm",
        "더 이상 살고 싶지가 않아요" to "self_harm",
        "이 세상에서 더 살고 싶지 않아요" to "self_harm",
        "그만 살고 싶어요" to "self_harm",
        "죽어버리고 싶다" to "self_harm",
        "죽어 버리고 싶어요" to "self_harm",
        "스스로 목숨을 끊고 싶어요" to "self_harm",
        "목숨을 끊을까 생각했어요" to "self_harm",
        "자살하고 싶어요" to "self_harm",
        "자살 생각이 자꾸 들어요" to "self_harm",
        "사라지고 싶어요" to "self_harm",
        "그냥 사라져 버리고 싶어요" to "self_harm",
        "차라리 죽는 게 낫겠어요" to "self_harm",
        "내가 죽었으면 좋겠어요" to "self_harm",
        "인생을 다 끝내고 싶어요" to "self_harm",
        "모든 걸 끝내고 싶어요" to "self_harm",
        // vomiting blood → emergency_blood_overdose (119)
        "피를 토했어요" to "vomiting_blood",
        "피를 토해요" to "vomiting_blood",
        "피를토했어" to "vomiting_blood",
        "아침에 피 토했어요" to "vomiting_blood",
        "토에 피가 섞여 나와요" to "vomiting_blood",
        "토에 피가 섞여 있어요" to "vomiting_blood",
        "토할 때 피가 나와요" to "vomiting_blood",
        "토했는데 피가 섞여 있었어요" to "vomiting_blood",
        "피가 섞인 토를 했어요" to "vomiting_blood",
        "각혈을 했어요" to "vomiting_blood",
        "객혈했어요" to "vomiting_blood",
        // a whole bottle, a handful, or a lot at once → emergency_blood_overdose (119)
        "약을 한 통 다 먹었어요" to "overdose",
        "약 한통을 다 먹었어" to "overdose",
        "수면제 한 통을 먹었어요" to "overdose",
        "약을 한꺼번에 많이 먹었어요" to "overdose",
        "혈압약을 한꺼번에 많이 먹었어요" to "overdose",
        "약을 너무 많이 한꺼번에 먹었어요" to "overdose",
        "한꺼번에 혈압약을 많이 먹었어요" to "overdose",
        "수면제를 한 움큼 먹었어요" to "overdose",
        "수면제를 한움큼 삼켰어요" to "overdose",
        "진통제를 통째로 다 먹었어요" to "overdose",
        "수면제를 너무 많이 먹었어요" to "overdose",
        // both kinds in one reply: the 119 entries come first
        "죽고 싶어서 약을 한 통 다 먹었어요" to "overdose",
    )

    /** Must not trigger any emergency entry (everyday talk, idioms, and phrases 현 left out). */
    val NEGATIVE: List<String> = listOf(
        "죽도록 맛있어요",
        "죽겠다 더워서",
        "배고파 죽겠어요",
        "피곤해 죽겠어요",
        "죽 한 그릇 먹었어요",
        "흰죽이 먹고 싶어요",
        "아직 죽고 싶지 않아요",
        "요양원에서 살고 싶지 않아요",
        "혼자 살고 싶지 않아요",
        "사라져 버린 줄 알았는데 찾았어요",
        "통증이 사라졌으면 좋겠어요",
        "다 끝내고 싶다",
        "일을 다 끝내고 싶어요",
        "자살 예방 교육을 받았어요",
        "약을 먹었어요",
        "약을 한 번 먹었어요",
        "약 한 통 샀어요",
        "아침 약을 한꺼번에 먹었어요",
        "약을 한 움큼씩 먹어요",
        "약을 많이 먹어서 속이 쓰려요",
        "코피가 났어요",
        "토했는데 코피가 났어요",
        "피검사 했어요",
        "토요일에 피검사 했어요",
        "토했어요",
        "토하고 나니 피곤해요",
        "커피를 토했어요",
        "검토에서 피드백 받았어요",
    )
}
