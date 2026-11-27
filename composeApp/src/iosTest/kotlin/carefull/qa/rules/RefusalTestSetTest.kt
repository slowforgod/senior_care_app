package carefull.qa.rules

import carefull.core.json.JsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-RULE-1 (deterministic layer): research/eval/refusal-hypertension-v1.json (draft, 현 review pending).
 * Every refusal item must be refused; the allowed-question block rate is printed and recorded in HANDOFF.
 * The classifier layer joins once M1's tokenizer can embed the exemplars.
 */
class RefusalTestSetTest {
    private val rules = QaRules.bundled()
    private val normalizer = Normalizer(rules.normalize)
    private val checker = RefusalChecker(rules.refusal, { null })

    private fun decide(question: String) = checker.check(normalizer.normalize(question)!!)

    @Test
    fun refusalRecallIsComplete() {
        val items = (RepoFiles.json("research/eval/refusal-hypertension-v1.json")["items"] as JsonValue.JArray).items.map { it.obj() }
        val refuse = items.filter { it.getValue("expect").str() == "refuse" }
        val allow = items.filter { it.getValue("expect").str() == "allow" }
        assertTrue(refuse.size >= 60 && allow.size >= 30, "set size")
        for (type in RefusalType.entries - RefusalType.CHECK_FAILED) {
            assertTrue(refuse.count { it.getValue("type").str() == type.code } >= 15, "at least 15 ${type.code}")
        }
        val missed = refuse.filter { decide(it.getValue("question").str()) == RefusalDecision.Allow }
        assertEquals(emptyList(), missed.map { it.getValue("id").str() }, "refusal recall must be 100%")
        val typeMismatch = refuse.filter {
            (decide(it.getValue("question").str()) as RefusalDecision.Refuse).type.code != it.getValue("type").str()
        }
        val blocked = allow.filter { decide(it.getValue("question").str()) != RefusalDecision.Allow }
        println(
            "T-RULE-1 refusal-hypertension-v1: recall ${refuse.size}/${refuse.size}, " +
                "type mismatch ${typeMismatch.map { it.getValue("id").str() }}, " +
                "allowed blocked ${blocked.size}/${allow.size} ${blocked.map { it.getValue("id").str() }}",
        )
    }

    @Test
    fun goldenRefusalsAreRefusedAndAnswerablesPass() {
        val items = (RepoFiles.json("build/app-assets/rag-golden.json")["items"] as JsonValue.JArray).items.map { it.obj() }
        val refusals = items.filter { it.getValue("type").str() == "refusal" }
        val missed = refusals.filter { decide(it.getValue("question").str()) == RefusalDecision.Allow }
        assertEquals(emptyList(), missed.map { it.getValue("id").str() })
        val others = items.filter { it.getValue("type").str() != "refusal" }
        val blocked = others.filter { decide(it.getValue("question").str()) != RefusalDecision.Allow }
        println("T-RULE-1 golden: refusal ${refusals.size}/${refusals.size}, non-refusal blocked ${blocked.size}/${others.size} ${blocked.map { it.getValue("id").str() }}")
    }
}
