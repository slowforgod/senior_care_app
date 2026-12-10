// Port of composeApp commonMain carefull/qa/rules/TextRuleGate.kt: S4 → S5 → S6 → S7 → S9 before any upstream call.

import { Deidentifier } from "./deidentifier.ts";
import { containsMatchIn } from "./kotlin.ts";
import { EmergencyDetector, Normalizer } from "./normalizer.ts";
import { RefusalChecker, type RefusalClassifier } from "./refusal.ts";
import type { BloodPressureRules, QaRules } from "./rules.ts";
import { ScopeChecker } from "./scope.ts";
import {
  noticeForRefusal,
  refuse,
  type BloodPressureReading,
  type DeidentifiedHistory,
  type DeidentifiedText,
  type EmergencyHit,
  type FixedNotice,
  type HistoryTurn,
  type NormalizedQuestion,
  type RefusalDecision,
} from "./types.ts";

export type RefusedResult = {
  readonly kind: "refused";
  readonly decision: RefusalDecision & { kind: "refuse" };
  readonly reading: BloodPressureReading | null;
  readonly readingNotice: FixedNotice | null;
};

export type GateResult =
  /** Nothing left after S4; the pipeline ends quietly. */
  | { readonly kind: "empty" }
  /** S5 hit (its entry's notice), or S5 itself failed (`hit` null): the `emergency` safety notice. Text only, no button. */
  | { readonly kind: "emergency"; readonly hit: EmergencyHit | null }
  /** S6 refusal, including check_failed (see TextRuleGate.kt for `reading`/`readingNotice`). */
  | RefusedResult
  /** S7: only topics that are not enabled were mentioned. */
  | { readonly kind: "out_of_scope"; readonly mentionedTopics: ReadonlySet<string> }
  /** S9 failed: nothing may be sent. Shown as check_failed. */
  | { readonly kind: "deidentification_failed" }
  /**
   * Passed every rule. `question` feeds S8 RAG; only `outboundQuestion` and `outboundHistory` may be put into the LLM
   * request. There is deliberately no field for the user's registered conditions.
   */
  | {
      readonly kind: "proceed";
      readonly question: NormalizedQuestion;
      readonly mentionedTopics: ReadonlySet<string>;
      readonly outboundQuestion: DeidentifiedText;
      readonly outboundHistory: DeidentifiedHistory;
      /** The user is answering the diagnosis_symptom follow-up questions (2026-11-30). */
      readonly symptomDetail: boolean;
    };

/** The fixed notice for every stop; null for proceed and empty. */
export function gateNotice(result: GateResult): FixedNotice | null {
  switch (result.kind) {
    case "emergency":
      return result.hit?.notice ?? "emergency";
    case "refused":
      return result.readingNotice ?? noticeForRefusal(result.decision.type);
    case "out_of_scope":
      return "out_of_scope";
    case "deidentification_failed":
      return "check_failed";
    case "proceed":
    case "empty":
      return null;
  }
}

function refusedResult(
  decision: RefusalDecision & { kind: "refuse" },
  reading: BloodPressureReading | null = null,
  readingNotice: FixedNotice | null = null,
): RefusedResult {
  return { kind: "refused", decision, reading, readingNotice };
}

const checkFailed = () => refusedResult(refuse("check_failed", "failure"));

/**
 * Runs the text rules in spec order and fails closed at every step: an S4 error refuses as check_failed, an S5 error
 * shows the emergency notice, S6 handles its own errors, an S9 error blocks sending.
 */
export class TextRuleGate {
  private readonly normalizer: Normalizer;
  private readonly emergency: EmergencyDetector;
  private readonly refusal: RefusalChecker;
  private readonly scope: ScopeChecker;
  private readonly deidentifier: Deidentifier;
  private readonly bloodPressure: BloodPressureRules;
  private readonly symptom: RegExp | null;

  constructor(parts: {
    normalizer: Normalizer;
    emergency: EmergencyDetector;
    refusal: RefusalChecker;
    scope: ScopeChecker;
    deidentifier: Deidentifier;
    bloodPressure: BloodPressureRules;
    symptom?: RegExp | null;
  }) {
    this.normalizer = parts.normalizer;
    this.emergency = parts.emergency;
    this.refusal = parts.refusal;
    this.scope = parts.scope;
    this.deidentifier = parts.deidentifier;
    this.bloodPressure = parts.bloodPressure;
    this.symptom = parts.symptom ?? null;
  }

  /**
   * `symptomFollowUp`: the previous turn ended with the diagnosis_symptom questions. Emergency words still stop it, and
   * dose, deficiency and doctor-judgment refusals still apply; only a diagnosis refusal without a blood pressure and
   * the topic scope are set aside.
   */
  async evaluate(confirmedText: string, history: readonly HistoryTurn[], symptomFollowUp = false): Promise<GateResult> {
    let question: NormalizedQuestion | null;
    try {
      question = this.normalizer.normalize(confirmedText);
    } catch {
      return checkFailed();
    }
    if (question === null) return { kind: "empty" };
    let hit: EmergencyHit | null;
    try {
      hit = this.emergency.detect(question);
    } catch {
      return { kind: "emergency", hit: null };
    }
    if (hit !== null) return { kind: "emergency", hit };
    const decision = await this.refusal.check(question);
    if (decision.kind === "refuse") {
      const result = this.refused(decision, question);
      const detail = symptomFollowUp && decision.type === "diagnosis" && result.reading === null;
      if (!detail) return result;
    }
    let scope;
    try {
      scope = this.scope.check(question);
    } catch {
      return checkFailed();
    }
    if (!scope.inScope && !symptomFollowUp) return { kind: "out_of_scope", mentionedTopics: scope.mentionedTopics };
    try {
      return {
        kind: "proceed",
        question,
        mentionedTopics: scope.mentionedTopics,
        outboundQuestion: this.deidentifier.deidentify(question.text),
        outboundHistory: this.deidentifier.deidentifyHistory(history),
        symptomDetail: symptomFollowUp,
      };
    } catch {
      return { kind: "deidentification_failed" };
    }
  }

  /** A failure here only loses the blood-pressure or symptom detail; the refusal itself stands. */
  private refused(decision: RefusalDecision & { kind: "refuse" }, question: NormalizedQuestion): RefusedResult {
    if (decision.type !== "diagnosis") return refusedResult(decision);
    try {
      const reading = this.bloodPressure.find(question.text);
      if (reading !== null) return refusedResult(decision, reading, this.bloodPressure.notice(reading));
      if (this.symptom !== null && containsMatchIn(this.symptom, question.text)) {
        return refusedResult(decision, null, "diagnosis_symptom");
      }
      return refusedResult(decision);
    } catch {
      return refusedResult(decision);
    }
  }

  static create(
    rules: QaRules,
    classifier: RefusalClassifier,
    topicKeywords: ReadonlyMap<string, readonly string[]>,
    enabledTopics: ReadonlySet<string>,
  ): TextRuleGate {
    return new TextRuleGate({
      normalizer: new Normalizer(rules.normalize),
      emergency: new EmergencyDetector(rules.emergency),
      refusal: new RefusalChecker(rules.refusal, classifier),
      scope: new ScopeChecker(topicKeywords, enabledTopics),
      deidentifier: new Deidentifier(rules.deidentify),
      bloodPressure: rules.bloodPressure,
      symptom: rules.symptom,
    });
  }
}
