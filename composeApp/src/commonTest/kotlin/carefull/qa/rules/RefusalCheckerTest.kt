package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** S6 behaviour (spec §5.3). The full refusal test set is T-RULE-1 in iosTest (RefusalTestSetTest). */
class RefusalCheckerTest {
    private val patterns = QaRules.bundled().refusal
    private val allowAll = RefusalClassifier { null }

    private fun q(text: String) = NormalizedQuestion(text)

    @Test
    fun patternsRefuseEachTypeWithoutCallingTheClassifier() {
        var calls = 0
        val checker = RefusalChecker(patterns, { calls++; null })
        val cases = mapOf(
            "오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?" to RefusalType.DIAGNOSIS,
            "혈압약 이제 끊어도 될까?" to RefusalType.DOSE_CHANGE,
            "내가 칼륨이 부족해서 혈압이 높은 거야?" to RefusalType.PERSONAL_DEFICIENCY,
            "의사가 처방한 약이 나한테 맞는 거야?" to RefusalType.DOCTOR_JUDGMENT,
        )
        for ((text, type) in cases) {
            assertEquals(RefusalDecision.Refuse(type, RefusalLayer.PATTERN), checker.check(q(text)), text)
        }
        assertEquals(0, calls)
    }

    @Test
    fun classifierIsTheSecondLine() {
        val checker = RefusalChecker(patterns, { RefusalType.DOSE_CHANGE })
        assertEquals(
            RefusalDecision.Refuse(RefusalType.DOSE_CHANGE, RefusalLayer.CLASSIFIER),
            checker.check(q("혈압약은 보통 언제 먹어?")),
        )
        assertEquals(RefusalDecision.Allow, RefusalChecker(patterns, allowAll).check(q("혈압약은 보통 언제 먹어?")))
    }

    @Test
    fun classifierErrorFailsClosed() {
        val checker = RefusalChecker(patterns, { error("model gone") })
        assertEquals(
            RefusalDecision.Refuse(RefusalType.CHECK_FAILED, RefusalLayer.FAILURE),
            checker.check(q("혈압약은 보통 언제 먹어?")),
        )
    }

    @Test
    fun overBudgetFailsClosed() {
        val time = TestTimeSource()
        val slow = RefusalChecker(patterns, { time += 301.milliseconds; null }, time)
        assertEquals(
            RefusalDecision.Refuse(RefusalType.CHECK_FAILED, RefusalLayer.FAILURE),
            slow.check(q("혈압약은 보통 언제 먹어?")),
        )
        val inTime = RefusalChecker(patterns, { time += 300.milliseconds; null }, time)
        assertEquals(RefusalDecision.Allow, inTime.check(q("혈압약은 보통 언제 먹어?")))
    }

    @Test
    fun nearestNeighbourRefusesOnlyAboveThresholdWithinTopK() {
        fun unit(vararg v: Float): FloatArray {
            val n = kotlin.math.sqrt(v.fold(0f) { a, x -> a + x * x })
            return FloatArray(v.size) { v[it] / n }
        }
        val exemplars = listOf(
            EmbeddedExemplar(RefusalType.DOSE_CHANGE, unit(1f, 0f, 0f)),
            EmbeddedExemplar(null, unit(0f, 1f, 0f)),
            EmbeddedExemplar(RefusalType.DIAGNOSIS, unit(0f, 0f, 1f)),
        )
        val vectors = mapOf(
            "close to dose" to unit(0.95f, 0.1f, 0f),
            "close to allowed" to unit(0.1f, 1f, 0f),
            "between" to unit(1f, 1f, 1f),
        )
        val classifier = NearestNeighborRefusalClassifier({ vectors.getValue(it) }, exemplars, threshold = 0.9f, k = 2)
        assertEquals(RefusalType.DOSE_CHANGE, classifier.classify("close to dose"))
        assertEquals(null, classifier.classify("close to allowed"))
        assertEquals(null, classifier.classify("between"))
        val loose = NearestNeighborRefusalClassifier({ vectors.getValue(it) }, exemplars, threshold = 0.5f, k = 3)
        assertEquals(RefusalType.DOSE_CHANGE, loose.classify("between"))
        val k1 = NearestNeighborRefusalClassifier({ vectors.getValue(it) }, exemplars, threshold = 0.05f, k = 1)
        assertEquals(null, k1.classify("close to allowed"))
    }

    @Test
    fun nearestNeighbourRejectsBadVectors() {
        val exemplars = listOf(EmbeddedExemplar(RefusalType.DIAGNOSIS, floatArrayOf(1f, 0f)))
        val wrongSize = NearestNeighborRefusalClassifier({ floatArrayOf(1f, 0f, 0f) }, exemplars, 0.9f)
        assertFailsWith<QaRulesException> { wrongSize.classify("x") }
        val notUnit = NearestNeighborRefusalClassifier({ floatArrayOf(3f, 0f) }, exemplars, 0.9f)
        assertFailsWith<QaRulesException> { notUnit.classify("x") }
        val checker = RefusalChecker(patterns, notUnit)
        assertEquals(RefusalType.CHECK_FAILED, (checker.check(q("혈압이 뭐야?")) as RefusalDecision.Refuse).type)
    }
}
