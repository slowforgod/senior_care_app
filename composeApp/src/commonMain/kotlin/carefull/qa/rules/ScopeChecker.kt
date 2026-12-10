package carefull.qa.rules

import carefull.core.json.StrictJson

/**
 * S7 (spec §5.4). A topic is mentioned when any of its keywords appears in the NFC question (same rule as
 * scripts/content_ingest/scope.py `mentioned`). Out of scope only when topics are mentioned and none is enabled.
 */
class ScopeChecker(private val topicKeywords: Map<String, List<String>>, private val enabledTopics: Set<String>) {
    init {
        val unknown = enabledTopics - topicKeywords.keys
        require(unknown.isEmpty()) { "unknown topic codes: ${unknown.sorted()}" }
    }

    fun mentioned(text: String): Set<String> {
        val normalized = nfc(text)
        return topicKeywords.filterValues { words -> words.any { it in normalized } }.keys
    }

    fun check(question: NormalizedQuestion): ScopeDecision {
        val mentioned = mentioned(question.text)
        return ScopeDecision(inScope = mentioned.isEmpty() || mentioned.any { it in enabledTopics }, mentioned)
    }

    companion object {
        /** `topics.<code>.keywords` from the RAG bundle's kdca-topics.json. */
        fun parseTopics(kdcaTopicsJson: String): Map<String, List<String>> =
            StrictJson.parse(kdcaTopicsJson).obj().obj("topics").mapValues { (_, topic) -> topic.obj().strings("keywords") }
    }
}
