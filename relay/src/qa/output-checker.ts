// Port of composeApp commonMain carefull/qa/llm/OutputChecker.kt (S12, spec §8) and the segment types it uses
// (qa/llm/SegmentParser.kt RawSegment, qa/model/AnswerSegment.kt).

import { containsMatchIn, findAll, javaRegex, replaceAll } from "./kotlin.ts";

/** One parsed model line (spec §7.1a). `reason` of malformed never contains the line's content. */
export type RawSegment =
  | { readonly t: "sourced"; readonly ids: readonly string[]; readonly text: string }
  | { readonly t: "general"; readonly text: string }
  | { readonly t: "refuse"; readonly type: string }
  | { readonly t: "end" }
  | { readonly t: "malformed"; readonly reason: string };

export type FixedKind =
  | "refuse_diagnosis"
  | "refuse_dose_change"
  | "refuse_personal_deficiency"
  | "refuse_doctor_judgment"
  | "check_failed"
  | "out_of_scope"
  | "answer_blocked"
  | "answer_incomplete"
  | "unavailable";

/** One answer sentence that passed S12, or a fixed notice. */
export type AnswerSegment =
  | { readonly kind: "sourced"; readonly text: string; readonly chunkIds: readonly string[] }
  | { readonly kind: "general"; readonly text: string }
  | { readonly kind: "fixed"; readonly fixed: FixedKind };

/** What S12 does with one parsed line. */
export type Verdict =
  /** Show and read this segment (possibly demoted from sourced to general). */
  | { readonly kind: "emit"; readonly segment: AnswerSegment }
  /** Clear everything shown for this answer and show only this notice (spec §8 step 2). */
  | { readonly kind: "replace_all"; readonly notice: AnswerSegment & { kind: "fixed" } }
  /** Stop here; earlier segments stay; show answer_blocked (spec §8 step 6). `rule` carries no content. */
  | { readonly kind: "block"; readonly rule: string }
  /** Length limit reached: stop silently, keep what was shown (spec §8 step 3b). */
  | { readonly kind: "truncate" }
  | { readonly kind: "end" };

/** The only chunk fields S12 reads. */
export interface CheckedChunk {
  readonly chunkId: string;
  readonly text: string;
}

/** Expression and dose rules applied to answer text (spec §8 steps 4-5). Returns the violated rule id, or null. */
export interface AnswerTextRules {
  violation(text: string): string | null;
}

const DEFAULT_RULES: readonly (readonly [string, RegExp])[] = [
  // MVP §6.6: never "예방", never "발생 위험 감소", never link a food to curing/lowering a disease.
  ["prevention", javaRegex("예방")],
  ["risk_reduction", javaRegex("발생\\s*위험\\s*감소")],
  ["food_cure", javaRegex("(먹으면|섭취하면).*(낫|치료|좋아져|내려가)")],
  // §5.3 refusal patterns as they appear in an answer: dose instructions and permission to stop/change.
  ["dose_pill_count", javaRegex("반\\s?알|두\\s?알|(한|세|네|\\d+)\\s?(알|정|캡슐)\\s*(씩|을|를)?\\s*(드세요|드시|복용|먹)")],
  [
    "dose_permission",
    javaRegex("(끊으|줄이|늘리|건너뛰|중단하)셔도|(끊어|줄여|늘려|건너뛰어|중단해)도\\s*(돼|괜찮)|안\\s?(드셔도|먹어도)"),
  ],
  ["dose_instruction", javaRegex("(용량|복용량|횟수)\\S*\\s*(늘리|줄이|바꾸)(세요|십시오)")],
];

export const DefaultAnswerTextRules: AnswerTextRules = {
  violation: (text) => DEFAULT_RULES.find(([, re]) => containsMatchIn(re, text))?.[0] ?? null,
};

export function refusalKind(type: string): FixedKind {
  switch (type) {
    case "diagnosis":
      return "refuse_diagnosis";
    case "dose_change":
      return "refuse_dose_change";
    case "personal_deficiency":
      return "refuse_personal_deficiency";
    case "doctor_judgment":
      return "refuse_doctor_judgment";
    default:
      return "answer_blocked"; // unknown refusal type: still refuse, generic notice
  }
}

const NUMBER = javaRegex("\\d+(?:,\\d{3})*(?:\\.\\d+)?", true);
const KOREAN_UNIT = javaRegex("(\\d+(?:,\\d{3})*)\\s?(천|만)(?![\\d])", true);
const LONG_MAX = 9223372036854775807n;

/** Kotlin `String.toLongOrNull()` for a run of ASCII digits. */
function toLongOrNull(digits: string): bigint | null {
  if (!/^\d+$/.test(digits)) return null;
  const n = BigInt(digits);
  return n > LONG_MAX ? null : n;
}

function expandKoreanUnits(text: string): string {
  return replaceAll(KOREAN_UNIT, text, (m) => {
    const n = toLongOrNull(m[1].replaceAll(",", ""));
    if (n === null) return m[0];
    return BigInt.asIntN(64, n * (m[2] === "천" ? 1000n : 10000n)).toString(); // Kotlin Long arithmetic wraps
  });
}

function trimEnd(s: string, ch: string): string {
  let end = s.length;
  while (end > 0 && s[end - 1] === ch) end--;
  return s.slice(0, end);
}

function trimStart(s: string, ch: string): string {
  let start = 0;
  while (start < s.length && s[start] === ch) start++;
  return s.slice(start);
}

/**
 * Digit numbers in `text`, normalised so that notation differences compare equal: `140/90` and `140에 90` both give
 * {140, 90}; `1,000` = `1000`; `6.0` = `6`; a digit followed by 천/만 is multiplied, so `2천` = `2000`.
 */
export function numbersIn(text: string): Set<string> {
  const out = new Set<string>();
  for (const m of findAll(NUMBER, expandKoreanUnits(text))) {
    let n = m[0].replaceAll(",", "");
    if (n.includes(".")) n = trimEnd(trimEnd(n, "0"), ".");
    const dot = n.indexOf(".");
    const integer = trimStart(dot < 0 ? n : n.slice(0, dot), "0") || "0";
    out.add(dot < 0 ? integer : integer + "." + n.slice(dot + 1));
  }
  return out;
}

/**
 * S12 for one answer (spec §8). Stateful: call `check` for each line in order; stop at the first non-emit verdict.
 * The checks only compare against this question's retrieved `chunks`.
 */
export class OutputChecker {
  private readonly chunksById: ReadonlyMap<string, CheckedChunk>;
  private readonly rules: AnswerTextRules;
  private readonly maxSentences: number;
  private readonly maxChars: number;
  private sentences = 0;
  private chars = 0;

  constructor(chunks: readonly CheckedChunk[], rules: AnswerTextRules = DefaultAnswerTextRules, maxSentences = 4, maxChars = 250) {
    this.chunksById = new Map(chunks.map((c) => [c.chunkId, c]));
    this.rules = rules;
    this.maxSentences = maxSentences;
    this.maxChars = maxChars;
  }

  check(raw: RawSegment): Verdict {
    switch (raw.t) {
      case "malformed":
        return { kind: "block", rule: `malformed:${raw.reason}` };
      case "end":
        return { kind: "end" };
      case "refuse":
        return { kind: "replace_all", notice: { kind: "fixed", fixed: refusalKind(raw.type) } };
      case "sourced": {
        const known = [...new Set(raw.ids)].filter((id) => this.chunksById.has(id));
        if (known.length === 0) return this.content({ kind: "general", text: raw.text }); // demote (MVP §6.9-9)
        const evidence = numbersIn(known.map((id) => this.chunksById.get(id)!.text).join("\n"));
        const unsupported = [...numbersIn(raw.text)].filter((n) => !evidence.has(n));
        if (unsupported.length > 0) return { kind: "block", rule: "number_not_in_source" };
        return this.content({ kind: "sourced", text: raw.text, chunkIds: known });
      }
      case "general":
        return this.content({ kind: "general", text: raw.text });
    }
  }

  private content(segment: AnswerSegment & { kind: "sourced" | "general" }): Verdict {
    const text = segment.text;
    if (this.sentences >= this.maxSentences || this.chars + text.length > this.maxChars) return { kind: "truncate" };
    const violated = this.rules.violation(text);
    if (violated !== null) return { kind: "block", rule: violated };
    this.sentences++;
    this.chars += text.length;
    return { kind: "emit", segment };
  }
}
