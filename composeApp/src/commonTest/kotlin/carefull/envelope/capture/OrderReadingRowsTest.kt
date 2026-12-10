package carefull.envelope.capture

import kotlin.test.Test
import kotlin.test.assertEquals

/** T4 §2.1 줄 순서: 엔진 출력 순서를 믿지 않고 위→아래, 행 안은 왼→오른쪽, 같은 행은 공백 하나로 잇는다. */
class OrderReadingRowsTest {
    private fun row(text: String, left: Float, top: Float, right: Float, bottom: Float) =
        RecognizedRow(text, OcrBox(left, top, right, bottom))

    @Test
    fun emptyInputGivesNoRows() {
        assertEquals(emptyList(), orderReadingRows(emptyList()))
    }

    @Test
    fun rowsAreSortedTopToBottomWhateverTheEngineOrder() {
        val rows = listOf(
            row("식후 30분", 0.1f, 0.50f, 0.4f, 0.54f),
            row("케어풀센티넬QX7", 0.1f, 0.10f, 0.6f, 0.14f),
            row("1일 3회 3일분", 0.1f, 0.30f, 0.5f, 0.34f),
        )
        assertEquals(listOf("케어풀센티넬QX7", "1일 3회 3일분", "식후 30분"), orderReadingRows(rows))
    }

    @Test
    fun boxesOnOneVisualLineAreJoinedLeftToRight() {
        // "1일 3회"와 "3일분"이 따로 잡히고 엔진이 오른쪽 상자를 먼저 준 경우
        val rows = listOf(
            row("3일분", 0.55f, 0.300f, 0.75f, 0.340f),
            row("1일 3회", 0.10f, 0.305f, 0.40f, 0.345f),
            row("냉장보관", 0.10f, 0.60f, 0.40f, 0.64f),
        )
        assertEquals(listOf("1일 3회 3일분", "냉장보관"), orderReadingRows(rows))
    }

    @Test
    fun slightSkewWithinHalfALineHeightStaysOnOneRow() {
        // 줄 높이 0.04, 세로 중심 차이 0.015 (< 0.5 × 0.04)
        val rows = listOf(
            row("식후", 0.10f, 0.400f, 0.25f, 0.440f),
            row("30분", 0.30f, 0.415f, 0.45f, 0.455f),
        )
        assertEquals(listOf("식후 30분"), orderReadingRows(rows))
    }

    @Test
    fun linesMoreThanHalfALineHeightApartAreSeparateRows() {
        // 세로 중심 차이 0.03 (> 0.5 × 0.04)
        val rows = listOf(
            row("1회 5ml", 0.30f, 0.43f, 0.45f, 0.47f),
            row("식후 30분", 0.10f, 0.40f, 0.25f, 0.44f),
        )
        assertEquals(listOf("식후 30분", "1회 5ml"), orderReadingRows(rows))
    }

    @Test
    fun blankFragmentsAreDroppedAndTextIsTrimmed() {
        val rows = listOf(
            row("   ", 0.1f, 0.1f, 0.2f, 0.14f),
            row("  1일 3회 ", 0.1f, 0.2f, 0.4f, 0.24f),
            row("", 0.5f, 0.2f, 0.6f, 0.24f),
        )
        assertEquals(listOf("1일 3회"), orderReadingRows(rows))
    }

    @Test
    fun envelopeOcrTextExposesRowsUntilCleared() {
        val text = EnvelopeOcrText(listOf(row("1일 3회", 0.1f, 0.2f, 0.4f, 0.24f)))
        assertEquals(listOf("1일 3회"), text.readingRows())
        assertEquals(false, text.isCleared)
        text.clear()
        text.clear() // 멱등
        assertEquals(true, text.isCleared)
        assertEquals(emptyList(), text.readingRows())
    }
}
