package carefull.qa.rules

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.readFileBytes
import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reads repository files (CAREFULL_REPO is set by the iosX64Test task). */
internal object RepoFiles {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
        ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")

    fun text(path: String): String {
        val bytes = readFileBytes("$repo/$path")
        check(bytes.isNotEmpty()) { "missing or empty: $path" }
        return bytes.decodeToString()
    }

    fun json(path: String): Map<String, JsonValue> = StrictJson.parse(text(path)).obj()
}

internal fun JsonValue.str(): String = (this as JsonValue.JString).value

class QaRulesFilesTest {
    @Test
    fun compiledCopiesMatchTheJsonFiles() {
        val dir = "composeApp/src/commonMain/resources/qa-rules"
        assertEquals(RepoFiles.text("$dir/text-rules.json"), BundledQaRules.TEXT_RULES_JSON, "run scripts/gen-qa-rules-kotlin.py")
        assertEquals(RepoFiles.text("$dir/refusal-messages.json"), BundledQaRules.REFUSAL_MESSAGES_JSON)
        assertEquals(RepoFiles.text("$dir/refusal-exemplars.json"), BundledQaRules.REFUSAL_EXEMPLARS_JSON)
    }

    @Test
    fun bundledRulesParseAndAreVersioned() {
        val rules = QaRules.bundled()
        assertTrue(rules.version.startsWith("2026-12-08.draft4+"))
        assertEquals(64, rules.sha256.length)
        assertTrue(rules.exemplars.count { it.type == null } >= 10)
        // Exemplars must not leak the test set they are later calibrated against.
        val testQuestions = RepoFiles.json("research/eval/refusal-hypertension-v1.json")["items"]
            .let { (it as JsonValue.JArray).items.map { item -> item.obj().getValue("question").str() } }.toSet()
        assertTrue(rules.exemplars.none { it.text in testQuestions })
    }
}
