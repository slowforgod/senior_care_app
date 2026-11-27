package carefull.qa.rules

import carefull.core.json.JsonValue
import kotlin.test.Test
import kotlin.test.assertEquals

/** T-RULE-4 (golden part) and the S7 keyword rule against the Python reference (`mentioned` in rag-golden.json). */
class GoldenQuestionsTest {
    private val items = (RepoFiles.json("build/app-assets/rag-golden.json")["items"] as JsonValue.JArray).items.map { it.obj() }

    @Test
    fun normalizationLeavesGoldenQuestionsUnchanged() {
        assertEquals(138, items.size)
        val normalizer = Normalizer(QaRules.bundled().normalize)
        val changed = items.map { it.getValue("question").str() }.filter { normalizer.normalize(it)?.text != it }
        assertEquals(emptyList(), changed)
    }

    @Test
    fun mentionedTopicsMatchPythonReference() {
        val topics = ScopeChecker.parseTopics(RepoFiles.text("build/app-assets/rag/kdca-topics.json"))
        val checker = ScopeChecker(topics, setOf("hypertension"))
        for (item in items) {
            val expected = (item.getValue("mentioned") as JsonValue.JArray).items.map { it.str() }.toSet()
            assertEquals(expected, checker.mentioned(item.getValue("question").str()), item.getValue("id").str())
        }
    }
}
