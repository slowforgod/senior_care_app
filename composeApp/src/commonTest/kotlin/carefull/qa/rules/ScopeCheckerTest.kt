package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopeCheckerTest {
    private val topics = mapOf(
        "hypertension" to listOf("고혈압", "혈압"),
        "diabetes" to listOf("당뇨", "혈당"),
        "stroke" to listOf("뇌졸중", "중풍"),
    )
    private val checker = ScopeChecker(topics, setOf("hypertension"))

    private fun check(text: String) = checker.check(NormalizedQuestion(text))

    @Test
    fun noMentionPasses() {
        assertEquals(ScopeDecision(true, emptySet()), check("소금은 하루에 얼마나 먹어?"))
    }

    @Test
    fun enabledTopicPasses() {
        assertTrue(check("혈압약은 언제 먹어?").inScope)
        assertEquals(setOf("hypertension", "stroke"), check("혈압이 뇌졸중과 관련이 있어?").mentionedTopics)
        assertTrue(check("혈압이 뇌졸중과 관련이 있어?").inScope)
    }

    @Test
    fun onlyOtherTopicsIsOutOfScope() {
        val decision = check("당뇨는 어떤 증상이 있어?")
        assertFalse(decision.inScope)
        assertEquals(setOf("diabetes"), decision.mentionedTopics)
        assertFalse(check("중풍 오면 어떤 증상이 나타나?").inScope)
    }

    @Test
    fun unknownEnabledTopicIsRejected() {
        assertFailsWith<IllegalArgumentException> { ScopeChecker(topics, setOf("flu")) }
    }
}
