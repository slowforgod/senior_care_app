// Port of composeApp commonMain carefull/qa/rules/RuleTypes.kt (spec §3, §5).

/** S4 output (spec §3). Never empty. */
export interface NormalizedQuestion {
  readonly text: string;
}

export function normalizedQuestion(text: string): NormalizedQuestion {
  if (text.length === 0) throw new Error("normalized question is empty");
  return { text };
}

/** S5 hit. `patternId` names the matched `emergency[].id` in text-rules.json; `notice` is that entry's notice. */
export interface EmergencyHit {
  readonly patternId: string;
  readonly notice: EmergencyNotice;
}

/** S6 refusal types (spec §5.3), in the Kotlin enum's order. */
export const REFUSAL_TYPES = ["diagnosis", "dose_change", "personal_deficiency", "doctor_judgment", "check_failed"] as const;
export type RefusalType = (typeof REFUSAL_TYPES)[number];

export function refusalTypeFromCode(code: string): RefusalType {
  const t = REFUSAL_TYPES.find((x) => x === code);
  if (t === undefined) throw new QaRulesError(`unknown refusal type: ${code}`);
  return t;
}

/** Which defence line refused. Not shown to the user. */
export type RefusalLayer = "pattern" | "classifier" | "failure";

export type RefusalDecision =
  | { readonly kind: "allow" }
  | { readonly kind: "refuse"; readonly type: RefusalType; readonly layer: RefusalLayer };

export const ALLOW: RefusalDecision = { kind: "allow" };
export function refuse(type: RefusalType, layer: RefusalLayer): RefusalDecision & { kind: "refuse" } {
  return { kind: "refuse", type, layer };
}

/** S7 output. `mentionedTopics` are topic codes (kdca-topics.json) named in the question. */
export interface ScopeDecision {
  readonly inScope: boolean;
  readonly mentionedTopics: ReadonlySet<string>;
}

/** S9 output: the only form of the question that may be sent upstream (spec §2, §5.5). */
export interface DeidentifiedText {
  readonly text: string;
}

/** One earlier turn: the question and the answer sentences that were shown. */
export interface HistoryTurn {
  readonly question: string;
  readonly answerSentences: readonly string[];
}

/** S9 output for the earlier turns; same shape, every string de-identified. */
export interface DeidentifiedHistory {
  readonly turns: readonly HistoryTurn[];
}

/** Fixed notices shown without any external call (refusal-messages.json keys), in the Kotlin enum's order. */
export const FIXED_NOTICES = [
  "emergency",
  "emergency_self_harm", // self-harm or suicide words: a warm fixed reply, no phone number (2026-12-08, 현)
  "emergency_blood_overdose", // vomiting blood, a whole bottle / handful of medicine: 119 (2026-12-08, 현)
  "diagnosis",
  "diagnosis_symptom",
  "diagnosis_bp_very_high",
  "diagnosis_bp_hypertension",
  "diagnosis_bp_between",
  "diagnosis_bp_normal",
  "dose_change",
  "personal_deficiency",
  "doctor_judgment",
  "check_failed",
  "out_of_scope",
] as const;
export type FixedNotice = (typeof FIXED_NOTICES)[number];

/** The notices an `emergency[]` entry may choose (Kotlin FixedNotice.EMERGENCY_NOTICES). A detector failure shows `emergency`. */
export const EMERGENCY_NOTICES = ["emergency", "emergency_self_harm", "emergency_blood_overdose"] as const satisfies readonly FixedNotice[];
export type EmergencyNotice = (typeof EMERGENCY_NOTICES)[number];

export function noticeForRefusal(type: RefusalType): FixedNotice {
  return type; // the four refusal codes and check_failed are also notice codes
}

/** A blood pressure stated in the question: a pair "150에 95", or a systolic value alone (`diastolic` null). */
export interface BloodPressureReading {
  readonly systolic: number;
  readonly diastolic: number | null;
}

/** How the notice repeats it: "혈압 150에 95" or "수축기 혈압 170". */
export function spokenReading(r: BloodPressureReading): string {
  return r.diastolic === null ? `수축기 혈압 ${r.systolic}` : `혈압 ${r.systolic}에 ${r.diastolic}`;
}

export class QaRulesError extends Error {}
