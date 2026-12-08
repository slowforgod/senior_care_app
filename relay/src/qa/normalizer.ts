// Port of composeApp commonMain carefull/qa/rules/Normalizer.kt and EmergencyDetector.kt (spec §5.1, §5.2).

import { containsMatchIn, javaRegex, kotlinTrim, nfc, replaceAll } from "./kotlin.ts";
import type { EmergencyPattern, NormalizeRules } from "./rules.ts";
import { QaRulesError, normalizedQuestion, type EmergencyHit, type EmergencyNotice, type NormalizedQuestion } from "./types.ts";

const SPACE = javaRegex("[\\s\\u00A0\\u3000]+", true);
const SPACE_PATTERN = "[\\s\\u00A0\\u3000]*";
const META = "\\^$.|?*+()[]{}";
const MAX_PASSES = 8;

function escape(literal: string): string {
  let out = "";
  for (const ch of literal) out += (META.includes(ch) ? "\\" : "") + ch;
  return out;
}

/**
 * S4: NFC → Whisper hallucination phrases removed → whitespace collapsed and trimmed → leading fillers removed.
 * Repeated to a fixed point, so it is idempotent.
 */
export class Normalizer {
  private readonly hallucination: RegExp | null;
  private readonly leadingFiller: RegExp | null;

  constructor(rules: NormalizeRules) {
    const phrases = [...rules.hallucinations].sort((a, b) => b.length - a.length);
    this.hallucination =
      phrases.length === 0
        ? null
        : javaRegex(
            `(?:${phrases.map((p) => kotlinTrim(p).split(SPACE).map(escape).join(SPACE_PATTERN)).join("|")})[.!~]*`,
            true,
          );
    this.leadingFiller =
      rules.leadingFillers.length === 0
        ? null
        : javaRegex(`^(?:${rules.leadingFillers.join("|")})[\\s\\u00A0\\u3000,.~]+`);
  }

  /** Null when nothing is left (the pipeline ends, spec §3). */
  normalize(text: string): NormalizedQuestion | null {
    let current = text;
    for (let i = 0; i < MAX_PASSES; i++) {
      const next = this.pass(current);
      if (next === current) return current.length === 0 ? null : normalizedQuestion(current);
      current = next;
    }
    throw new QaRulesError("normalization did not settle");
  }

  private pass(input: string): string {
    let s = nfc(input);
    if (this.hallucination !== null) s = replaceAll(this.hallucination, s, () => " ");
    s = kotlinTrim(replaceAll(SPACE, s, () => " "));
    if (this.leadingFiller !== null) {
      for (;;) {
        const m = this.leadingFiller.exec(s);
        if (m === null) break;
        const end = m.index + m[0].length;
        if (end >= s.length) break; // a filler alone stays: it is the whole question
        s = s.slice(end);
      }
    }
    return s;
  }
}

/**
 * S5: emergency expressions. Only matches words; it never decides whether something is an emergency. The first
 * matching entry wins, so its order in text-rules.json decides which notice (119 or the self-harm reply) is shown.
 */
export class EmergencyDetector {
  private readonly patterns: readonly EmergencyPattern[];

  constructor(patterns: readonly EmergencyPattern[]) {
    this.patterns = patterns;
  }

  detect(question: NormalizedQuestion): EmergencyHit | null {
    const p = this.patterns.find((x) => containsMatchIn(x.regex, question.text));
    return p === undefined ? null : { patternId: p.id, notice: p.notice };
  }

  /** The notice for `question`, or null. A detector failure counts as an emergency (`emergency`). */
  noticeOrFailSafe(question: NormalizedQuestion): EmergencyNotice | null {
    try {
      return this.detect(question)?.notice ?? null;
    } catch {
      return "emergency";
    }
  }
}
