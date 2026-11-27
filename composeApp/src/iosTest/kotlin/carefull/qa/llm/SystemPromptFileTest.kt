package carefull.qa.llm

import carefull.platform.readFileBytes
import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** The reviewed prompt file and the copy compiled into the app must be identical (spec §7.2, §7.3a). */
class SystemPromptFileTest {
    @Test
    fun compiledPromptMatchesQaRulesFile() {
        val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
            ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")
        val path = "$repo/composeApp/src/commonMain/resources/qa-rules/system-prompt.ko.txt"
        val file = readFileBytes(path).decodeToString(throwOnInvalidSequence = true)
        assertEquals(file.trimEnd('\n'), SystemPrompt.KO)
    }
}
