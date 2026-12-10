package carefull.domain.pill

/**
 * 약봉투 텍스트 파서(설계 T3 §3). 순수 함수: 시간·난수·전역 상태·I/O·로그 없음. 같은 입력 → 같은 출력.
 *
 * 사실만 추출한다. 못 읽으면 NotRead, 서로 다른 값은 Conflict(다수결·첫 값 채택 없음), 범위 밖 값이 하나라도 있으면
 * 그 필드는 NotRead. D5·D6 기본값은 넣지 않는다(SlotSuggester·PillAlarmMapping이 따로 적용).
 */
object PillEnvelopeParser {
    private const val MAX_DRUG_NAMES = 10

    fun parse(lines: List<OcrLine>): PillEnvelopeParse {
        val logical = logicalLines(lines)

        val doses = mutableListOf<Candidate<Int>>()
        val days = mutableListOf<Candidate<Int>>()
        val timings = mutableListOf<TimingHit>()
        val unsupported = mutableListOf<String>()
        val syrup = mutableListOf<Candidate<Int>>()
        val storage = mutableListOf<Candidate<StorageKind>>()
        val manual = mutableSetOf<ManualReason>()
        val names = mutableListOf<String>()

        for (s in logical) {
            val lineDoses = PillPatterns.doses(s)
            val lineDays = PillPatterns.days(s)
            val lineTimings = PillPatterns.timings(s)
            val lineUnsupported = PillPatterns.unsupported(s)
            val lineSyrup = PillPatterns.syrup(s)
            val lineStorage = PillPatterns.storage(s)
            val lineManual = PillPatterns.manual(s)
            doses += lineDoses
            days += lineDays
            timings += lineTimings
            unsupported += lineUnsupported
            syrup += lineSyrup
            storage += lineStorage
            manual += lineManual
            val dosingLine = lineDoses.isNotEmpty() || lineDays.isNotEmpty() || lineTimings.isNotEmpty() ||
                lineUnsupported.isNotEmpty() || lineSyrup.isNotEmpty() || lineStorage.isNotEmpty() || lineManual.isNotEmpty()
            if (!dosingLine) PillPatterns.drugName(s)?.let { names += it }
        }

        // 인쇄된 투약표(머리글 투약량·횟수·일수). 후보로만 더한다 — 문구 후보와 다르면 aggregate가 Conflict로 만든다.
        PrintedDosingTable.read(logical)?.let {
            doses += it.doses
            days += it.days
        }

        if (doses.any { it.value >= 5 }) manual += ManualReason.FivePlusPerDay
        val doseReading = aggregate(doses, valid = { it in 1..6 }, attention = { it >= 5 })
        val daysReading = aggregate(days, valid = { it in 1..365 }, attention = { it >= 91 })

        return PillEnvelopeParse(
            drugNames = names.distinct().take(MAX_DRUG_NAMES).map(::DrugName),
            dosesPerDay = doseReading,
            days = daysReading,
            timings = aggregateTimings(timings),
            unsupportedTimings = unsupported.distinct(),
            syrupMlTenths = aggregate(syrup, valid = { it in 5..500 }, attention = { false }),
            storage = aggregate(storage, valid = { true }, attention = { false }),
            manualReasons = manual,
        )
    }

    /**
     * §3.3-2 인접 줄 결합: 줄 i가 숫자 또는 고정 접두로 끝나고 줄 i+1이 단위 음절로 시작할 때만 이어 붙인다(연쇄 가능).
     * 이어 붙인 줄만 검사하므로 같은 일치가 두 번 세지지 않는다. 빈 줄은 버린다.
     */
    internal fun logicalLines(lines: List<OcrLine>): List<String> {
        val spaced = lines.map { TextNormalizer.basic(it.text) }.filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        var current: String? = null
        for (next in spaced) {
            val cur = current
            current = if (cur != null && endsJoinable(finish(cur)) && startsWithUnit(TextNormalizer.compact(next))) {
                "$cur $next"
            } else {
                cur?.let { out += finish(it) }
                next
            }
        }
        current?.let { out += finish(it) }
        return out
    }

    private fun finish(spaced: String) = TextNormalizer.compact(TextNormalizer.correct(spaced))

    private val JOIN_PREFIXES = listOf("1일", "하루", "1회", "식후", "식전", "취침")
    private val UNIT_STARTS = listOf(
        "회", "번", "일분", "일치", "일간", "분", "시간", "ml", "즉시", "전", "후",
        // 단위 자리 OCR 오인식(TextNormalizer가 결합 뒤 교정)
        "외", "희", "호l", "일븐", "일푼", "잃분", "mI", "m1", "rnl",
    )

    private fun endsJoinable(s: String) =
        s.isNotEmpty() && (TextNormalizer.isDigit(s.last()) || JOIN_PREFIXES.any { s.endsWith(it) })

    private fun startsWithUnit(s: String) = UNIT_STARTS.any { s.startsWith(it) }

    /** [valid] 밖 후보가 하나라도 있으면 NotRead(P5). 그 밖은 서로 다른 값 0/1/2+ → NotRead/Read/Conflict(P3). */
    private fun <T> aggregate(cands: List<Candidate<T>>, valid: (T) -> Boolean, attention: (T) -> Boolean): Reading<T> {
        if (cands.isEmpty() || cands.any { !it.inRange || !valid(it.value) }) return Reading.NotRead
        val firstByValue = cands.distinctBy { it.value }
        return if (firstByValue.size == 1) {
            val c = firstByValue.single()
            Reading.Read(c.value, c.evidence, attention(c.value))
        } else {
            Reading.Conflict(firstByValue.map { it.value }, firstByValue.map { it.evidence })
        }
    }

    /**
     * kind마다 mark 하나, 처음 나온 순서. 서로 다른 kind는 합치지 않는다(P4). 같은 kind에서 분 값이 다르면 Conflict.
     * 분 값이 없는 언급(`식후`)은 분 값이 있는 언급(`식후 30분`)과 모순이 아니므로 무시한다.
     */
    private fun aggregateTimings(hits: List<TimingHit>): List<TimingMark> =
        hits.groupBy { it.kind }.map { (kind, group) ->
            val offsets = group.mapNotNull { it.offset }
            val offset: Reading<Int> = if (kind == TimingKind.AfterMealImmediately) {
                Reading.Read(0, group.first().evidence)
            } else {
                aggregate(offsets, valid = { it in 1..240 }, attention = { it >= 121 })
            }
            TimingMark(kind, offset, group.first().evidence)
        }
}

internal class Candidate<T>(val value: T, val evidence: String, val inRange: Boolean = true)

internal class TimingHit(val kind: TimingKind, val offset: Candidate<Int>?, val evidence: String)

/** §3.2 패턴. 모두 compact 형에 적용한다. 숫자 값 앞은 `(?<![0-9])(?<![0-9] )`로 경계(`1 2일분`의 2를 값으로 보지 않음). */
private object PillPatterns {
    private const val NUM_START = "(?<![0-9])(?<![0-9] )"
    private const val VALUE_END = "(?![0-9]|\\.[0-9]| [0-9])"
    private val KOREAN_NUMERALS = mapOf("한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6)

    private val doseOneDay = Regex("${NUM_START}1일([0-9]+)(?:-([0-9]+))?(?:회|번)(?!분)")
    private val doseHaru = Regex("하루([0-9]+)(?:-([0-9]+))?(?:회|번)(?!분)")
    private val doseHaruWord = Regex("하루(한|두|세|네|다섯|여섯)(?:번|회)")
    private val dosePerDay = Regex("$NUM_START([0-9]+)회/일")
    private val doseHeader = Regex("(?<![0-9])1일투여횟수:?([0-9]+)$VALUE_END")

    /** `N일간`은 일수지만 `N일간격`은 복용 간격이라 일수 후보가 아니다(리뷰 F6). */
    private val daysUnit = Regex("$NUM_START([0-9]+)(?:일분|일치|일간(?!격))")
    private val daysHeader = Regex("투(?:약|여)일수:?([0-9]+)$VALUE_END")

    private val timing = Regex(
        "식후즉시|식사직후|식직후|식사([0-9]+)분전|식사전|식전|식사후|식후|" +
            "취침([0-9]+)분전|잠자기([0-9]+)분전|자기([0-9]+)분전|취침전|취침시|잠자기전|자기전",
    )
    private val offsetAfter = Regex("([0-9]+)시간(?:([0-9]+)분)?|([0-9]+)분")
    private val unsupportedTiming = Regex("아침공복|식간|공복|기상직후")

    private val interval = Regex("(?<![0-9])[0-9]+시간(?:마다|간격)|매[0-9]+시간|[qQ][0-9]+[hH]")
    private val asNeeded = Regex("필요시|필요할때|통증시|아플때|열날때|열이날때")
    /** 매일이 아닌 일정. `N일간격`(1일 포함)·`N일마다`(2일 이상)도 여기(리뷰 F6). */
    private val notDaily = Regex("격일|이틀에한번|주[0-9]+회|일주일에한번|월[0-9]+회|(?<![0-9])[0-9]+일간격|(?<![0-9])(?:[2-9]|[1-9][0-9]+)일마다")

    private val syrupMl = Regex("${NUM_START}1회([가-힣:]{0,8}?)([0-9]+)(?:\\.([0-9]))?ml")
    private val refrigerated = Regex("냉장보관|냉장고에보관|냉장\\(2-8(?:℃|도)\\)")
    private val roomTemp = Regex("실온보관|상온보관|실온에보관")
    private val negations = listOf("하지", "금지", "마세요", "말것", "말고", "하면안")

    private val drugName = Regex(
        "^(?:[0-9]{1,2}[.)]|[①-⑩])?" +
            "([가-힣A-Za-z0-9]{2,30}?" +
            "(?:연질캡슐|필름코팅정|건조시럽|서방정|장용정|현탁액|캡슐|시럽|과립|패취|연고|정|액|산)" +
            "(?:[0-9]+(?:\\.[0-9]+)?(?:밀리그램|마이크로그램|mcg|mg|ml|g))?)" +
            "(?=$|[(,/])",
    )

    /** 값이 Int 범위를 넘으면 범위 밖으로 표시한다. */
    private fun num(s: String): Int? = s.toIntOrNull()

    private fun intCandidate(digits: String, evidence: String): Candidate<Int> {
        val v = num(digits)
        return if (v == null) Candidate(Int.MAX_VALUE, evidence, inRange = false) else Candidate(v, evidence)
    }

    fun doses(s: String): List<Candidate<Int>> {
        val hits = mutableListOf<Pair<Int, List<Candidate<Int>>>>()
        for (r in listOf(doseOneDay, doseHaru)) {
            for (m in r.findAll(s)) {
                val ev = m.value
                val c = mutableListOf(intCandidate(m.groupValues[1], ev))
                if (m.groupValues[2].isNotEmpty()) c += intCandidate(m.groupValues[2], ev)
                hits += m.range.first to c
            }
        }
        for (m in doseHaruWord.findAll(s)) hits += m.range.first to listOf(Candidate(KOREAN_NUMERALS.getValue(m.groupValues[1]), m.value))
        for (r in listOf(dosePerDay, doseHeader)) {
            for (m in r.findAll(s)) hits += m.range.first to listOf(intCandidate(m.groupValues[1], m.value))
        }
        return hits.sortedBy { it.first }.flatMap { it.second }
    }

    fun days(s: String): List<Candidate<Int>> =
        listOf(daysUnit, daysHeader).flatMap { r -> r.findAll(s).map { it.range.first to intCandidate(it.groupValues[1], it.value) } }
            .sortedBy { it.first }.map { it.second }

    fun timings(s: String): List<TimingHit> = timing.findAll(s).map { m ->
        val token = m.value
        val inline = (1..4).map { m.groupValues[it] }.firstOrNull { it.isNotEmpty() }
        val kind = when {
            token == "식후즉시" || token == "식사직후" || token == "식직후" -> TimingKind.AfterMealImmediately
            token.startsWith("식") && (token.endsWith("전")) -> TimingKind.BeforeMeal
            token.startsWith("식") -> TimingKind.AfterMeal
            else -> TimingKind.Bedtime
        }
        when {
            kind == TimingKind.AfterMealImmediately -> TimingHit(kind, null, token)
            inline != null -> TimingHit(kind, intCandidate(inline, token), token)
            else -> {
                val after = offsetAfter.find(s, m.range.last + 1)?.takeIf { it.range.first == m.range.last + 1 }
                if (after == null) {
                    TimingHit(kind, null, token)
                } else {
                    TimingHit(kind, offsetCandidate(after, token + after.value), token + after.value)
                }
            }
        }
    }.toList()

    private fun offsetCandidate(m: MatchResult, evidence: String): Candidate<Int> {
        val hours = m.groupValues[1]
        val minutes = if (hours.isNotEmpty()) m.groupValues[2] else m.groupValues[3]
        val h = if (hours.isEmpty()) 0L else hours.toLongOrNull()
        val mm = if (minutes.isEmpty()) 0L else minutes.toLongOrNull()
        if (h == null || mm == null || h > 1000 || mm > 100_000) return Candidate(Int.MAX_VALUE, evidence, inRange = false)
        return Candidate((h * 60 + mm).toInt(), evidence)
    }

    fun unsupported(s: String): List<String> = unsupportedTiming.findAll(s).map { it.value }.toList()

    fun manual(s: String): Set<ManualReason> = buildSet {
        if (interval.containsMatchIn(s)) add(ManualReason.IntervalHours)
        if (asNeeded.containsMatchIn(s)) add(ManualReason.AsNeeded)
        if (notDaily.containsMatchIn(s)) add(ManualReason.NotDaily)
    }

    /** 1회 ml × 10. 소수는 1자리만(`2.55ml`은 일치하지 않음). */
    fun syrup(s: String): List<Candidate<Int>> = syrupMl.findAll(s).map { m ->
        val whole = m.groupValues[2].toIntOrNull()
        val tenth = m.groupValues[3].ifEmpty { "0" }.toInt()
        if (whole == null || whole > 100_000) Candidate(Int.MAX_VALUE, m.value, inRange = false)
        else Candidate(whole * 10 + tenth, m.value)
    }.toList()

    fun storage(s: String): List<Candidate<StorageKind>> =
        (refrigerated.findAll(s).map { it to StorageKind.Refrigerated } + roomTemp.findAll(s).map { it to StorageKind.RoomTemperature })
            .filter { (m, _) -> negations.none { s.startsWith(it, m.range.last + 1) } }
            .sortedBy { it.first.range.first }
            .map { (m, k) -> Candidate(k, m.value) }
            .toList()

    fun drugName(s: String): String? = drugName.find(s)?.groupValues?.get(1)
}
