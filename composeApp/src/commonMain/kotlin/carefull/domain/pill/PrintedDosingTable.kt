package carefull.domain.pill

/** 표에서 읽은 후보. 표가 신뢰되지 않으면 범위 밖 후보([Candidate.inRange]=false)가 더해져 두 필드 모두 NotRead가 된다. */
internal class TableCandidates(val doses: List<Candidate<Int>>, val days: List<Candidate<Int>>)

/**
 * 인쇄된 투약표(조제약&복약안내 서식): 머리글 `1회 투약량 / 일투여횟수 / 총투약일수`, 행마다 숫자 셋(투약량 횟수 일수).
 * 손으로 쓴 `1일 N회`·`N일분`을 OCR이 못 읽을 때 같은 값을 인쇄된 표에서 얻는 두 번째 출처다.
 *
 * [OcrLine]은 텍스트뿐이라 좌표 대신 텍스트 휴리스틱을 쓴다. 이미 정규화된(compact) 논리 줄만 받는다.
 * 안전 규칙:
 *  - 머리글에 투약량·횟수·일수 단어가 이 순서로 모두 있어야 표로 본다(머리글 줄은 최대 3줄, 줄당 40자 이하).
 *  - 행은 줄 끝의 정수(1–3자리) 정확히 셋이거나 숫자만 있는 줄(들)의 합이 셋일 때만. 앞이 `-`인 숫자(날짜·번호)와
 *    `5,200` 같은 금액은 숫자 토큰 하나라 행이 아니다. 라벨형 값(`:7`)이 있는 줄은 머리글이 아니다.
 *  - 정수 셋 꼬리는 줄 처음이나 `)` 바로 뒤에서 시작해야 행이다(처방전·괄호 없는 서식은 읽지 않음).
 *  - 머리글 줄에는 공백·용량 앵커가 없어야 하고, 첫 머리글 앞에 앵커 줄·숫자 셋 줄이 있으면 불신. 한 줄에 행 둘(꼬리 앞 공백, 앵커 둘 이상)도 불신.
 *    `)` 뒤 꼬리가 숫자와 OCR 혼동 문자(`l I | ! . , '`)뿐이면 깨진 행(`1l7`)으로 불신.
 *  - 줄 꼬리의 숫자 덩어리가 구조적으로 행처럼 보이는데 정수 셋 행이 아니면(`1ㅣ7`, `1/3/7`, `1-7`, `[O.1g/1정]1ㅣ7`) 불신. 머리글 앞 줄은 같은 검사와 숫자 셋 어디서든 검사. 합쳐진 행(`)…숫자…(`)도 불신.
 *  - 표 안의 행 아닌 줄은 모든 숫자 덩어리가 4자리 이상·한글/₩ 바로 뒤·단위 앞·쪽 표기·목록 번호 중 하나로 설명돼야 한다(`strayNumber`, 화이트리스트).
 *    머리글 앞 줄에는 아래 블랙리스트 검사(`brokenCells`·`leadCells`)를 쓴다.
 *  - 첫 한글 음절 앞 구간(`)` 뒤)에 1–3자리 숫자 덩어리가 둘 이상이거나, 하나여도 한글이 없으면(`ㅣㅣ7`, `ㅣ3ㄱ`, `1ㅣ7식후30분`) 불신.
 *  - 표를 믿지 않는 경우(횟수·일수 모두 NotRead, 값은 후보로 넣지 않음 — FivePlusPerDay도 켜지 않음): 표 안에 공백이 있는데
 *    정수 셋 행도 숫자만 있는 줄도 아닌 줄(`0.5 3 7`, `3 7`, `1 2 7 14`, `…1 3 7 식후`), 용량 앵커 `(0.1g/1정)` 줄이 행을 만들지 못함(뒤에 앵커가 또 나와도), 행 11개 이상,
 *    표가 일반 줄 5개 이상으로 끝난 뒤 다음 머리글 전에 행·앵커가 또 나옴, 여러 줄로 묶은 행이 있는데 행이 둘 이상,
 *    횟수가 1..6·일수가 1..365 밖.
 *  - 투약량 숫자·약품명은 읽지 않는다.
 */
internal object PrintedDosingTable {
    private const val MAX_HEADER_LINES = 3
    private const val MAX_HEADER_LINE_LEN = 40
    private const val MAX_ROWS = 10
    private const val MAX_GAP = 4

    private val AMOUNT = listOf("투약량", "투여량")
    private val COUNT = listOf("횟수", "회수")
    private const val DAYS = "일수"

    private const val NUM = "[0-9]{1,3}"
    private val numericOnly = Regex("^$NUM(?: $NUM)*$")

    /** 줄 끝에서 숫자 토큰 덩어리(숫자·`.`·`,`·`/`·`½`·공백). 앞이 `-`이면 날짜·번호라 숫자 꼬리가 아니다. */
    private val numberTail = Regex("[0-9½][0-9½ .,/]*$")

    /** 용량 앵커: `(0.1g/1정)` — 표 서식에서 행마다 있는 `함량/수량` 괄호. */
    private val doseAnchor = Regex("\\([0-9][0-9.]*[a-zA-Z가-힣]*/[0-9]")


    private val threeNumbers = Regex("^$NUM $NUM $NUM$")

    /** 라벨형 값(`투약일수:7`)이 있는 줄은 표 머리글이 아니다. */
    private val labelledValue = Regex(":[0-9]")

    // 구조 규칙(4차 리뷰 Z1·Z2): 마지막 한글 음절 또는 `)`·`}` 뒤 꼬리에서 천 단위 쉼표를 합친 뒤 1–3자리 숫자 덩어리가 둘 이상이고
    // 4자리 이상 덩어리가 없으면 깨진 행(칸 사이에 어떤 글자가 끼어도). 쪽 표기 `1/2`는 제외.
    private val syllable = Regex("[가-힣)}]")
    private val thousands = Regex("(?<=[0-9]),(?=[0-9]{3}(?![0-9]))")
    private val pageMark = Regex("^[0-9]{1,2}/[0-9]{1,2}$")
    private fun brokenCells(line: String): Boolean {
        val k = syllable.findAll(line).lastOrNull()?.range?.first ?: -1
        val suf = thousands.replace(line.substring(k + 1), "")
        if (pageMark.matches(suf)) return false
        val runs = Regex("[0-9]+").findAll(suf).map { it.value.length }.toList()
        return runs.size >= 2 && runs.all { it <= 3 }
    }
    // 5차 리뷰 Q1·Q2: `)` 뒤(없으면 줄 전체) 구간의 첫 한글 음절 앞부분을 본다. 1–3자리 숫자 덩어리가 둘 이상이면 깨진 행
    // (뒤에 `식후30분`·약품명이 붙은 `1ㅣ7식후`도 잡는다). 덩어리가 하나여도 구간에 한글 음절이 없으면 숫자+혼동 글자 행(`ㅣㅣ7`, `ㅣ3ㄱ`).
    // 쪽 표기 `1/2`·`- 1 -`과 4자리 이상 덩어리(금액·번호)는 제외한다.
    private val hangul = Regex("[가-힣]")
    private val dashPage = Regex("^-?[0-9]{1,3}-?$")
    private fun leadCells(line: String): Boolean {
        val seg = line.substringAfterLast(')')
        val h = hangul.find(seg)?.range?.first
        val lead = thousands.replace(seg.substring(0, h ?: seg.length), "")
        if (pageMark.matches(lead) || dashPage.matches(lead)) return false
        val runs = Regex("[0-9]+").findAll(lead).map { it.value.length }.toList()
        if (runs.isEmpty() || runs.any { it > 3 }) return false
        return runs.size >= 2 || h == null
    }

    // 6차 리뷰 화이트리스트 반전: 표 영역의 행 아닌 줄에서 숫자 덩어리(`[0-9]+(?:[.,:/-][0-9]+)*`, 천 단위 쉼표는 먼저 합침)는
    // (a) 4자리 이상 숫자를 가짐(금액·연도·전화·사업자번호), (b) 왼쪽(공백·`:` 건너뜀)이 한글 음절 또는 `₩`(라벨·이름에 붙은 숫자),
    // (c) 오른쪽이 알려진 단위로 시작, (d) 줄 전체가 쪽 표기, (e) 줄 처음 목록 번호 `1.`+한글 중 하나로 설명돼야 한다.
    // 설명되지 않는 숫자가 하나라도 있으면 표를 믿지 않는다 — 모르는 모양은 불신 쪽으로 실패한다(깨진 행이 gap으로 빠지지 않음).
    private val numChain = Regex("[0-9]+(?:[.,:/-][0-9]+)*")
    private val digitRun = Regex("[0-9]+")
    private val units = listOf(
        "mg", "g", "ml", "mcg", "µg", "μg", "IU", "kg", "%", "℃", "°", "T",
        "일", "회", "정", "알", "분", "시", "번", "개", "포", "캡", "세", "주", "월", "년", "차", "병", "통", "장", "매", "봉",
        "원", "방울", "밀리", "마이크로", "그램", "단위", "팩", "스푼", "층", "호", "동",
    )
    private val listMark = Regex("^[0-9]{1,2}\\.(?=[가-힣])")
    private fun strayNumber(raw: String): Boolean {
        val line = thousands.replace(raw, "")
        if (pageMark.matches(line) || dashPage.matches(line)) return false
        for (m in numChain.findAll(line)) {
            val lc0 = if (m.range.first == 0) null else line[m.range.first - 1]
            // 8차 리뷰 A: 구분자 없는 4자리 이상 덩어리가 `)`·혼동 글자 바로 뒤에 붙으면(칸 공백이 사라진 `)1130`) 금액·번호로 보지 않는다.
            val bareGlued = m.value.all { it in '0'..'9' } && lc0 != null && (lc0 in ")}" || lc0 in '\u3131'..'\u318E' || lc0 in "Il|!ij¡½")
            if (!bareGlued && digitRun.findAll(m.value).any { it.value.length >= 4 }) continue
            var l = m.range.first - 1
            while (l >= 0 && (line[l] == ' ' || line[l] == ':')) l--
            if (l >= 0 && (line[l] in '가'..'힣' || line[l] == '₩')) continue
            val rest = line.substring(m.range.last + 1)
            // 7차 리뷰 U: 단위 설명은 덩어리 바로 왼쪽이 줄 처음·공백·`(`·`/`·`-`·`.`·`,`일 때만 인정한다
            // (`ㅣㅣ7매식후`, `)117매`, `½ㅣ7분쇄`처럼 깨진 숫자 뒤에 붙은 단어의 첫 음절이 단위로 오인되지 않게).
            val lc = if (m.range.first == 0) null else line[m.range.first - 1]
            if ((lc == null || lc in " (/-.,") && units.any { rest.startsWith(it) }) continue
            if (m.range.first == 0 && listMark.containsMatchIn(line)) continue
            return true
        }
        return false
    }

    // 7차 리뷰 R: 숫자 바로 왼쪽이 혼동 자모·`I l | ! ½`인 덩어리(깨진 행)는 머리글 위에서도 불신한다.
    private val jamoDigit = Regex("[\\u3131-\\u318EIl|!½ij¡][0-9]")
    private val preRow = Regex("(^|[^0-9 ])[0-9]{1,3} [0-9]{1,3} [0-9]{1,3}(?![0-9])")
    private val mergedPrefix = Regex("\\)[^()]*[0-9][^()]*\\(")

    fun read(lines: List<String>): TableCandidates? {
        val doses = mutableListOf<Candidate<Int>>()
        val days = mutableListOf<Candidate<Int>>()
        var firstHeader = -1
        var i = 0
        while (i < lines.size) {
            val end = headerEnd(lines, i)
            if (end == null) {
                i++
                continue
            }
            if (firstHeader < 0) firstHeader = i
            i = scanRows(lines, end + 1, doses, days)
        }
        if (firstHeader < 0) return null
        // 첫 머리글 앞에 행 모양 줄(용량 앵커, 숫자 셋)이 있으면 행이 머리글 위로 올라간 것 — 표를 믿지 않는다.
        if (lines.subList(0, firstHeader).any { doseAnchor.containsMatchIn(it) || threeNumbers.matches(it) || preRow.containsMatchIn(it) || brokenCells(it) || leadCells(it) || jamoDigit.containsMatchIn(it) }) {
            doses += Candidate(0, "투약표", inRange = false)
            days += Candidate(0, "투약표", inRange = false)
        }
        return TableCandidates(doses, days)
    }

    private fun headerEnd(lines: List<String>, start: Int): Int? {
        if (!hasHeaderWord(lines[start])) return null
        val sb = StringBuilder()
        for (k in 0 until MAX_HEADER_LINES) {
            val idx = start + k
            if (idx >= lines.size || lines[idx].length > MAX_HEADER_LINE_LEN) return null
            // 머리글 줄에는 숫자–숫자 공백이나 용량 앵커가 없다(머리글이 행을 삼킨 줄은 머리글이 아니다).
            if (' ' in lines[idx] || doseAnchor.containsMatchIn(lines[idx])) return null
            sb.append(lines[idx])
            if (labelledValue.containsMatchIn(sb)) return null
            if (inOrder(sb.toString())) return idx
        }
        return null
    }

    private fun hasHeaderWord(s: String) = (AMOUNT + COUNT + DAYS + listOf("투약", "투여")).any { it in s }

    private fun inOrder(s: String): Boolean {
        val a = AMOUNT.mapNotNull { s.indexOf(it).takeIf { i -> i >= 0 } }.minOrNull() ?: return false
        val c = COUNT.mapNotNull { s.indexOf(it, a + 1).takeIf { i -> i >= 0 } }.minOrNull() ?: return false
        return s.indexOf(DAYS, c + 1) >= 0
    }

    /** 줄 끝 숫자 토큰들. 날짜·번호(`-` 앞)나 숫자 꼬리가 없으면 빈 목록. */
    private fun tailTokens(line: String): List<String> {
        val m = numberTail.find(line) ?: return emptyList()
        if (m.range.first > 0 && line[m.range.first - 1] == '-') return emptyList()
        return m.value.trim().split(' ').filter { it.isNotEmpty() }
    }

    private fun isIntToken(t: String) = t.length in 1..3 && t.all { it in '0'..'9' }

    /**
     * 다음 머리글(또는 끝)까지 읽는다. 표 안에서 행처럼 보이는데 정확한 정수 셋 행이 아닌 줄, 앵커 줄이 행을 못 만든 경우,
     * 행이 [MAX_ROWS]를 넘거나 표가 끝난 뒤 행이 또 나오거나, 여러 줄로 묶은 행이 있는데 행이 둘 이상이면 표를 믿지 않는다.
     * 믿지 않는 표는 값을 후보로 넣지 않고 범위 밖 표시 후보만 넣는다(횟수·일수 모두 NotRead, FivePlusPerDay도 켜지 않음).
     * 반환: 다음에 읽을 줄 번호.
     */
    private fun scanRows(lines: List<String>, from: Int, doses: MutableList<Candidate<Int>>, days: MutableList<Candidate<Int>>): Int {
        val rows = mutableListOf<List<Int>>()
        val pending = mutableListOf<Int>()
        var trusted = true
        var assembled = false
        var anchorOpen = false
        var ended = false
        var gap = 0
        var j = from
        while (j < lines.size) {
            val line = lines[j]
            if (headerEnd(lines, j) != null) break
            val tokens = tailTokens(line)
            val triple = tokens.size == 3 && tokens.all(::isIntToken) && pending.isEmpty()
            val anchor = doseAnchor.containsMatchIn(line)
            val rowLike = triple || anchor || numericOnly.matches(line)
            if (ended && rowLike) trusted = false
            if (anchor && anchorOpen) trusted = false // 앞 앵커 줄이 행을 못 만들었는데 또 앵커가 나옴(깨진 행 뒤 정상 행)
            when {
                triple -> {
                    // 정수 셋 꼬리는 줄 처음이나 `)` 바로 뒤에서 시작할 때만 행이다(`테스트정 5 1 2`의 함량 숫자 오독 방지).
                    val start = numberTail.find(line)!!.range.first
                    if (start > 0 && line[start - 1] != ')') trusted = false
                    // 꼬리 앞에 공백(다른 숫자 행)이 있거나 앵커가 둘 이상이면 두 행이 한 줄로 합쳐진 것이다.
                    if (' ' in line.substring(0, start) || doseAnchor.findAll(line).count() > 1) trusted = false
                    if (mergedPrefix.containsMatchIn(line.substring(0, start))) trusted = false
                    // 7차 리뷰 MG: 합쳐진 앞 행(`)` 없는 깨진 행)의 숫자도 설명되지 않으면 불신한다.
                    if (strayNumber(line.substring(0, start))) trusted = false
                    rows += tokens.map { it.toInt() }
                    anchorOpen = false
                    gap = 0
                }
                numericOnly.matches(line) -> {
                    pending += line.split(' ').map { it.toInt() }
                    if (pending.size == 3) {
                        rows += pending.toList()
                        assembled = true
                        pending.clear()
                        anchorOpen = false
                        gap = 0
                    } else if (pending.size > 3) {
                        trusted = false
                        pending.clear()
                    }
                }
                else -> {
                    if (pending.isNotEmpty()) {
                        trusted = false
                        pending.clear()
                    }
                    // compact 줄은 숫자–숫자 사이에만 공백이 남는다. 공백이 있는데 정수 셋 행도 숫자만 있는 줄도 아니면 깨진 행이다
                    // (0.5 3 7, 3 7, 1 2 7 14, `테스트정 1 3 7 식후`, 처방전 용법 열 …).
                    if (' ' in line) trusted = false
                    if (strayNumber(line)) trusted = false
                    if (anchor) {
                        if (anchorOpen) trusted = false
                        anchorOpen = true
                        gap = 0
                    } else {
                        gap++
                        if (gap > MAX_GAP) ended = true
                    }
                }
            }
            if (rows.size > MAX_ROWS) trusted = false
            j++
        }
        if (pending.isNotEmpty() || anchorOpen) trusted = false
        if (assembled && rows.size >= 2) trusted = false
        if (trusted && !rows.all { it[1] in 1..6 && it[2] in 1..365 }) trusted = false
        if (trusted) {
            for (r in rows) {
                doses += Candidate(r[1], "투약표 횟수${r[1]}")
                days += Candidate(r[2], "투약표 일수${r[2]}")
            }
        } else {
            doses += Candidate(0, "투약표", inRange = false)
            days += Candidate(0, "투약표", inRange = false)
        }
        return maxOf(j, from)
    }
}
