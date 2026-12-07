// Port of composeApp commonMain carefull/qa/rules/QaRules.kt: the three qa-rules files parsed, validated and
// fingerprinted. `version` equals the app's QaRules.version for the same bytes.

import { REFUSAL_EXEMPLARS_JSON, REFUSAL_MESSAGES_JSON, TEXT_RULES_JSON } from "./bundled-rules.ts";
import { containsMatchIn, findAll, group, javaRegex, kotlinIsBlank } from "./kotlin.ts";
import {
  EMERGENCY_NOTICES,
  FIXED_NOTICES,
  QaRulesError,
  REFUSAL_TYPES,
  refusalTypeFromCode,
  spokenReading,
  type BloodPressureReading,
  type EmergencyNotice,
  type FixedNotice,
  type RefusalType,
} from "./types.ts";

export interface NormalizeRules {
  readonly leadingFillers: readonly string[];
  readonly hallucinations: readonly string[];
}

/** One `emergency[]` entry; `notice` is its optional `notice` code (default `emergency`). */
export interface EmergencyPattern {
  readonly id: string;
  readonly regex: RegExp;
  readonly notice: EmergencyNotice;
}

/** Deterministic refusal patterns, checked type by type in `order`. */
export class RefusalPatterns {
  readonly order: readonly RefusalType[];
  readonly patterns: ReadonlyMap<RefusalType, readonly RegExp[]>;

  constructor(order: readonly RefusalType[], patterns: ReadonlyMap<RefusalType, readonly RegExp[]>) {
    this.order = order;
    this.patterns = patterns;
  }

  /** First matching type, or null. Also used by the answer check (spec §8-5). */
  match(text: string): RefusalType | null {
    return this.order.find((type) => this.patterns.get(type)!.some((re) => containsMatchIn(re, text))) ?? null;
  }
}

export interface DeidentifyRules {
  readonly surnames: readonly string[];
  readonly notNames: ReadonlySet<string>;
  readonly titles: readonly string[];
  readonly genericHospitals: ReadonlySet<string>;
  readonly notPlaces: readonly string[];
}

export interface IntRange {
  readonly first: number;
  readonly last: number;
}

const inRange = (n: number, r: IntRange) => n >= r.first && n <= r.last;

/** KDCA blood-pressure bands for a diagnosis question that states a blood pressure (text-rules.json `blood_pressure`). */
export interface BloodPressureConfig {
  readonly pair: RegExp; // global
  readonly single: RegExp; // global
  readonly systolicRange: IntRange;
  readonly diastolicRange: IntRange;
  readonly veryHighSystolic: number;
  readonly veryHighDiastolic: number;
  readonly hypertensionSystolic: number;
  readonly hypertensionDiastolic: number;
  readonly normalSystolicBelow: number;
  readonly normalDiastolicBelow: number;
}

export class BloodPressureRules {
  private readonly c: BloodPressureConfig;

  constructor(config: BloodPressureConfig) {
    this.c = config;
  }

  find(text: string): BloodPressureReading | null {
    let paired: BloodPressureReading | null = null;
    const c = this.c;
    const pairs = findAll(c.pair, text);
    for (const m of pairs) {
      const systolic = Number.parseInt(group(m, 1), 10);
      const diastolic = Number.parseInt(group(m, 2), 10);
      if (inRange(systolic, c.systolicRange) && inRange(diastolic, c.diastolicRange) && systolic > diastolic) {
        paired = { systolic, diastolic };
        break;
      }
    }
    if (paired !== null || pairs.length > 0) return paired;
    for (const m of findAll(c.single, text)) {
      const systolic = Number.parseInt(group(m, 1), 10);
      if (inRange(systolic, c.systolicRange) && systolic >= c.hypertensionSystolic) return { systolic, diastolic: null };
    }
    return null;
  }

  notice(reading: BloodPressureReading): FixedNotice {
    const c = this.c;
    const d = reading.diastolic;
    if (reading.systolic >= c.veryHighSystolic || (d !== null && d >= c.veryHighDiastolic)) return "diagnosis_bp_very_high";
    if (reading.systolic >= c.hypertensionSystolic || (d !== null && d >= c.hypertensionDiastolic)) {
      return "diagnosis_bp_hypertension";
    }
    if (d !== null && reading.systolic < c.normalSystolicBelow && d < c.normalDiastolicBelow) return "diagnosis_bp_normal";
    return "diagnosis_bp_between";
  }
}

export interface RefusalExemplar {
  readonly type: RefusalType | null;
  readonly text: string;
}

export const BP_NOTICES: ReadonlySet<FixedNotice> = new Set<FixedNotice>([
  "diagnosis_bp_very_high",
  "diagnosis_bp_hypertension",
  "diagnosis_bp_between",
  "diagnosis_bp_normal",
]);

export interface QaRulesParts {
  readonly normalize: NormalizeRules;
  readonly emergency: readonly EmergencyPattern[];
  readonly refusal: RefusalPatterns;
  readonly deidentify: DeidentifyRules;
  readonly bloodPressure: BloodPressureRules;
  /** Symptom words: a diagnosis refusal without a blood pressure that matches asks for details instead. */
  readonly symptom: RegExp;
  readonly messages: ReadonlyMap<FixedNotice, string>;
  /** Chunk ids behind a notice (only the KDCA-based blood-pressure notices have any). */
  readonly sources: ReadonlyMap<FixedNotice, readonly string[]>;
  readonly exemplars: readonly RefusalExemplar[];
  readonly textRulesVersion: string;
}

export class QaRules {
  readonly normalize: NormalizeRules;
  readonly emergency: readonly EmergencyPattern[];
  readonly refusal: RefusalPatterns;
  readonly deidentify: DeidentifyRules;
  readonly bloodPressure: BloodPressureRules;
  readonly symptom: RegExp;
  readonly messages: ReadonlyMap<FixedNotice, string>;
  readonly sources: ReadonlyMap<FixedNotice, readonly string[]>;
  readonly exemplars: readonly RefusalExemplar[];
  readonly textRulesVersion: string;
  readonly sha256: string;

  private constructor(p: QaRulesParts, sha256: string) {
    this.normalize = p.normalize;
    this.emergency = p.emergency;
    this.refusal = p.refusal;
    this.deidentify = p.deidentify;
    this.bloodPressure = p.bloodPressure;
    this.symptom = p.symptom;
    this.messages = p.messages;
    this.sources = p.sources;
    this.exemplars = p.exemplars;
    this.textRulesVersion = p.textRulesVersion;
    this.sha256 = sha256;
  }

  get version(): string {
    return `${this.textRulesVersion}+${this.sha256.slice(0, 12)}`;
  }

  /** The notice text; blood-pressure notices need the `reading` that chose them. */
  message(notice: FixedNotice, reading: BloodPressureReading | null = null): string {
    const text = this.messages.get(notice)!;
    if (!BP_NOTICES.has(notice)) return text;
    if (reading === null) throw new Error(`${notice} needs the blood-pressure reading`);
    return text.replaceAll("{reading}", spokenReading(reading));
  }

  static async parse(textRulesJson: string, messagesJson: string, exemplarsJson: string): Promise<QaRules> {
    let parts: QaRulesParts;
    try {
      const rules = obj(JSON.parse(textRulesJson));
      expect(str(rules, "format"), "carefull-qa-rules/1");
      const messagesRoot = obj(JSON.parse(messagesJson));
      expect(str(messagesRoot, "format"), "carefull-qa-messages/1");
      const exemplarsRoot = obj(JSON.parse(exemplarsJson));
      expect(str(exemplarsRoot, "format"), "carefull-qa-exemplars/1");

      const n = objAt(rules, "normalize");
      const normalize: NormalizeRules = { leadingFillers: strs(n, "leading_fillers"), hallucinations: strs(n, "hallucinations") };
      const emergency = arr(rules, "emergency").map((e) => {
        const o = obj(e);
        let notice: EmergencyNotice = "emergency";
        if (o["notice"] !== undefined) {
          const n = o["notice"];
          if (typeof n !== "string") throw new QaRulesError("emergency notice");
          const found = EMERGENCY_NOTICES.find((x) => x === n);
          if (found === undefined) throw new QaRulesError(`emergency notice: ${n}`);
          notice = found;
        }
        return { id: str(o, "id"), regex: javaRegex(str(o, "pattern")), notice };
      });
      const refusalRoot = objAt(rules, "refusal");
      const order = strs(refusalRoot, "order").map(refusalTypeFromCode);
      const patternRoot = objAt(refusalRoot, "patterns");
      const patterns = new Map(order.map((type) => [type, strs(patternRoot, type).map((p) => javaRegex(p))] as const));
      const four = REFUSAL_TYPES.filter((t) => t !== "check_failed");
      if (!sameSet(order, four)) throw new QaRulesError("refusal.order must list the four refusal types once each");
      if (!sameSet(Object.keys(patternRoot), order)) throw new QaRulesError("refusal.patterns keys");
      const d = objAt(rules, "deidentify");
      const deidentify: DeidentifyRules = {
        surnames: str(d, "surnames").split("|").filter((s) => s.length > 0),
        notNames: new Set(strs(d, "not_names")),
        titles: str(d, "titles").split("|").filter((s) => s.length > 0),
        genericHospitals: new Set(strs(d, "generic_hospitals")),
        notPlaces: strs(d, "not_places"),
      };
      const bp = objAt(rules, "blood_pressure");
      const bloodPressure = new BloodPressureRules({
        pair: javaRegex(str(bp, "pair_pattern"), true),
        single: javaRegex(str(bp, "single_pattern"), true),
        systolicRange: intRange(bp, "systolic_range"),
        diastolicRange: intRange(bp, "diastolic_range"),
        veryHighSystolic: int(objAt(bp, "very_high_at_least"), "systolic"),
        veryHighDiastolic: int(objAt(bp, "very_high_at_least"), "diastolic"),
        hypertensionSystolic: int(objAt(bp, "hypertension_at_least"), "systolic"),
        hypertensionDiastolic: int(objAt(bp, "hypertension_at_least"), "diastolic"),
        normalSystolicBelow: int(objAt(bp, "normal_below"), "systolic"),
        normalDiastolicBelow: int(objAt(bp, "normal_below"), "diastolic"),
      });
      const symptom = javaRegex(str(objAt(rules, "symptom"), "pattern"));
      const messageRoot = objAt(messagesRoot, "messages");
      if (!sameSet(Object.keys(messageRoot), FIXED_NOTICES)) {
        throw new QaRulesError(`messages must have exactly ${FIXED_NOTICES.join(", ")}`);
      }
      const messages = new Map(FIXED_NOTICES.map((code) => [code, str(messageRoot, code)] as const));
      if ([...messages.values()].some(kotlinIsBlank)) throw new QaRulesError("blank message");
      for (const notice of BP_NOTICES) {
        if (!messages.get(notice)!.includes("{reading}")) throw new QaRulesError(`${notice} needs {reading}`);
      }
      const sourceRoot = objAt(messagesRoot, "sources");
      const sources = new Map<FixedNotice, readonly string[]>();
      for (const code of Object.keys(sourceRoot)) {
        const notice = FIXED_NOTICES.find((x) => x === code);
        if (notice === undefined) throw new QaRulesError(`sources: ${code}`);
        sources.set(notice, strs(sourceRoot, code));
      }
      if ([...BP_NOTICES].some((n) => (sources.get(n) ?? []).length === 0)) {
        throw new QaRulesError("blood-pressure notices need sources");
      }
      const exemplars = arr(exemplarsRoot, "exemplars").map((e): RefusalExemplar => {
        const o = obj(e);
        const t = o["type"];
        let type: RefusalType | null;
        if (t === null) type = null;
        else if (typeof t === "string") {
          type = refusalTypeFromCode(t);
          if (type === "check_failed") throw new QaRulesError("check_failed exemplar");
        } else throw new QaRulesError("exemplar type");
        return { type, text: str(o, "text") };
      });
      parts = {
        normalize, emergency, refusal: new RefusalPatterns(order, patterns), deidentify, bloodPressure, symptom, messages,
        sources, exemplars, textRulesVersion: str(rules, "version"),
      };
    } catch (e) {
      if (e instanceof QaRulesError) throw e;
      throw new QaRulesError(`invalid qa-rules: ${(e as Error).message}`, { cause: e });
    }
    const inner = await Promise.all([textRulesJson, messagesJson, exemplarsJson].map((t) => sha256Hex(t)));
    return new QaRules(parts, await sha256Hex(inner.join("")));
  }
}

let bundled: Promise<QaRules> | undefined;

/** The copies generated from the app's qa-rules (see scripts/gen-qa-rules.ts). Parsed once per isolate. */
export function bundledQaRules(): Promise<QaRules> {
  bundled ??= QaRules.parse(TEXT_RULES_JSON, REFUSAL_MESSAGES_JSON, REFUSAL_EXEMPLARS_JSON);
  return bundled;
}

async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

type JsonObject = Record<string, unknown>;

function expect(value: string, wanted: string) {
  if (value !== wanted) throw new QaRulesError(`unexpected format: ${value}`);
}

function sameSet(a: readonly string[], b: readonly string[]): boolean {
  const x = new Set(a);
  const y = new Set(b);
  return x.size === y.size && [...x].every((v) => y.has(v));
}

function obj(v: unknown): JsonObject {
  if (typeof v !== "object" || v === null || Array.isArray(v)) throw new QaRulesError("expected object");
  return v as JsonObject;
}

function objAt(o: JsonObject, key: string): JsonObject {
  if (!(key in o)) throw new QaRulesError(`missing ${key}`);
  return obj(o[key]);
}

function arr(o: JsonObject, key: string): unknown[] {
  const v = o[key];
  if (!Array.isArray(v)) throw new QaRulesError(`expected array: ${key}`);
  return v;
}

function str(o: JsonObject, key: string): string {
  const v = o[key];
  if (typeof v !== "string") throw new QaRulesError(`expected string: ${key}`);
  return v;
}

function strs(o: JsonObject, key: string): string[] {
  return arr(o, key).map((v) => {
    if (typeof v !== "string") throw new QaRulesError(`expected strings: ${key}`);
    return v;
  });
}

function isInt32(v: unknown): v is number {
  return typeof v === "number" && Number.isInteger(v) && v >= -2147483648 && v <= 2147483647;
}

function int(o: JsonObject, key: string): number {
  const v = o[key];
  if (!isInt32(v)) throw new QaRulesError(`expected integer: ${key}`);
  return v;
}

function intRange(o: JsonObject, key: string): IntRange {
  const bounds = arr(o, key).map((v) => {
    if (!isInt32(v)) throw new QaRulesError(`range: ${key}`);
    return v;
  });
  if (bounds.length !== 2 || bounds[0] > bounds[1]) throw new QaRulesError(`range: ${key}`);
  return { first: bounds[0], last: bounds[1] };
}
