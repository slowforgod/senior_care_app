package carefull.envelope.capture

/**
 * T4 §2.1 줄 순서. 엔진 출력 순서를 믿지 않는다: 빈 상자를 버리고, 세로 중심이 행의 평균 중심에서 중앙 줄 높이의
 * [SAME_ROW_FRACTION]배 이내인 상자를 한 행으로 묶는다. 행은 위→아래, 행 안은 왼→오른쪽, 같은 행 텍스트는 공백 하나로
 * 잇는다. `1일 3회`·`3일분`처럼 한 행이 여러 상자로 나뉘어도 파서가 한 줄로 받는다.
 */
fun orderReadingRows(rows: List<RecognizedRow>): List<String> {
    val kept = rows.mapNotNull { r -> r.text.trim().takeIf { it.isNotEmpty() }?.let { r.copy(text = it) } }
    if (kept.isEmpty()) return emptyList()
    val heights = kept.map { it.box.height }.sorted()
    val tolerance = heights[heights.size / 2] * SAME_ROW_FRACTION

    val lines = mutableListOf<MutableList<RecognizedRow>>()
    var center = 0f
    for (r in kept.sortedBy { it.box.centerY }) {
        val current = lines.lastOrNull()
        if (current != null && kotlin.math.abs(r.box.centerY - center) <= tolerance) {
            current += r
            center = current.map { it.box.centerY }.average().toFloat()
        } else {
            lines += mutableListOf(r)
            center = r.box.centerY
        }
    }
    return lines.map { line -> line.sortedBy { it.box.left }.joinToString(" ") { it.text } }
}

private const val SAME_ROW_FRACTION = 0.5f
