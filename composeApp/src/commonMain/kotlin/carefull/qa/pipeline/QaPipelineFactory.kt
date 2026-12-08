package carefull.qa.pipeline

import carefull.qa.llm.LlmAnswerer
import carefull.qa.llm.PromptBuilder
import carefull.qa.llm.RelayClient
import carefull.qa.platform.TextEmbedder
import carefull.qa.rag.RagBundle
import carefull.qa.rag.Retriever
import carefull.qa.rules.Deidentifier
import carefull.qa.rules.EmbeddedExemplar
import carefull.qa.rules.NearestNeighborRefusalClassifier
import carefull.qa.rules.QaRules
import carefull.qa.rules.TextRuleGate

/**
 * Wires M1 (RAG), M2 (rules), M3 (prompt, relay, output checks) into a [QaPipeline]. Blocking: it embeds the refusal
 * exemplars with [embedder] (64 Core ML calls), so call it off the main thread once at start-up.
 */
object QaPipelineFactory {
    /**
     * Classifier cosine threshold (spec §5.3-2), provisional (2026-11-27, QaClassifierCalibrationTest, draft set).
     * e5 similarity separates refusals poorly: at 0.90 it blocks 20/38 allowed questions and 9/120 golden answerable
     * ones. 0.94 is the lowest tested value with no false blocks on either set; refusal recall stays 100% because
     * the patterns alone catch every refusal item. Recalibrate when 현 revises the refusal guidelines and the set.
     */
    const val DEFAULT_CLASSIFIER_THRESHOLD = 0.94f

    /** 2026-11-27 현: show and read only the first (best) sentence; the prompt also asks for one sentence. */
    const val ANSWER_SENTENCES = 1

    fun create(
        bundle: RagBundle,
        embedder: TextEmbedder,
        relay: RelayClient?,
        userConditions: () -> Collection<String>,
        rules: QaRules = QaRules.bundled(),
        classifierThreshold: Float = DEFAULT_CLASSIFIER_THRESHOLD,
        enabledTopics: Set<String> = Retriever.V1_ENABLED_TOPICS,
    ): QaPipeline {
        val embedQuery = queryEmbedding(bundle, embedder)
        val exemplars = rules.exemplars.map { EmbeddedExemplar(it.type, embedQuery(it.text)) }
        val gate = TextRuleGate.create(
            rules, NearestNeighborRefusalClassifier(embedQuery, exemplars, classifierThreshold),
            bundle.topics.keywords, enabledTopics,
        )
        val retriever = Retriever(bundle, embedder, enabledTopics)
        val deidentifier = Deidentifier(rules.deidentify)
        return QaPipeline(
            rules = rules,
            gate = gate,
            retriever = { q, c -> retriever.search(q, c) },
            prompts = PromptBuilder({ deidentifier.deidentify(it).text }),
            answerer = relay?.let { LlmAnswerer(it, maxSentences = ANSWER_SENTENCES) },
            userConditions = userConditions,
            knownConditions = bundle.topics.keywords.keys,
        )
    }

    /** e5 `query:` vector of a text: the same tokenizer and model as retrieval. */
    fun queryEmbedding(bundle: RagBundle, embedder: TextEmbedder): (String) -> FloatArray =
        { text -> embedder.embed(bundle.tokenizer.encode(bundle.queryPrefix + text, bundle.maxTokens)) }
}
