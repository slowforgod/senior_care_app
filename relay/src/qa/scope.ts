// Port of composeApp commonMain carefull/qa/rules/ScopeChecker.kt (spec §5.4).

import { nfc } from "./kotlin.ts";
import { QaRulesError, type NormalizedQuestion, type ScopeDecision } from "./types.ts";

/**
 * S7. A topic is mentioned when any of its keywords appears in the NFC question (same rule as
 * scripts/content_ingest/scope.py `mentioned`). Out of scope only when topics are mentioned and none is enabled.
 */
export class ScopeChecker {
  private readonly topicKeywords: ReadonlyMap<string, readonly string[]>;
  private readonly enabledTopics: ReadonlySet<string>;

  constructor(topicKeywords: ReadonlyMap<string, readonly string[]>, enabledTopics: ReadonlySet<string>) {
    const unknown = [...enabledTopics].filter((t) => !topicKeywords.has(t)).sort();
    if (unknown.length > 0) throw new Error(`unknown topic codes: [${unknown.join(", ")}]`);
    this.topicKeywords = topicKeywords;
    this.enabledTopics = enabledTopics;
  }

  mentioned(text: string): Set<string> {
    const normalized = nfc(text);
    const out = new Set<string>();
    for (const [code, words] of this.topicKeywords) if (words.some((w) => normalized.includes(w))) out.add(code);
    return out;
  }

  check(question: NormalizedQuestion): ScopeDecision {
    const mentioned = this.mentioned(question.text);
    return { inScope: mentioned.size === 0 || [...mentioned].some((t) => this.enabledTopics.has(t)), mentionedTopics: mentioned };
  }

  /** `topics.<code>.keywords` from the RAG bundle's kdca-topics.json. */
  static parseTopics(kdcaTopicsJson: string): Map<string, string[]> {
    const root = JSON.parse(kdcaTopicsJson) as unknown;
    const topics = (root as { topics?: unknown })?.topics;
    if (typeof topics !== "object" || topics === null || Array.isArray(topics)) throw new QaRulesError("expected object");
    const out = new Map<string, string[]>();
    for (const [code, topic] of Object.entries(topics)) {
      const keywords = (topic as { keywords?: unknown })?.keywords;
      if (!Array.isArray(keywords) || !keywords.every((k) => typeof k === "string")) {
        throw new QaRulesError("expected strings: keywords");
      }
      out.set(code, keywords);
    }
    return out;
  }
}
