// S5 crisis words (2026-12-08, 현): self-harm → a warm fixed reply with no phone number; vomiting blood (incl. coffee-ground /
// black vomit), coughing blood, bloody or black stool, pesticide/bleach swallowed and overdose → 119, text only.
// Ties the relay to the app: the Kotlin copies of the rule files, the Kotlin notice codes and the very same case lists
// (composeApp commonTest carefull/qa/rules/EmergencyCases.kt, read here) must give the same results on both sides.

import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import * as bundled from "../src/qa/bundled-rules.ts";
import { gateNotice, TextRuleGate } from "../src/qa/gate.ts";
import { EmergencyDetector, Normalizer } from "../src/qa/normalizer.ts";
import { ALLOW_ALL } from "../src/qa/refusal.ts";
import { bundledQaRules, QaRules } from "../src/qa/rules.ts";
import { EMERGENCY_NOTICES, FIXED_NOTICES, QaRulesError, normalizedQuestion } from "../src/qa/types.ts";

const repo = fileURLToPath(new URL("../../", import.meta.url));
const read = (path: string) => readFileSync(repo + path, "utf8");
const KT_RULES = "composeApp/src/commonMain/kotlin/carefull/qa/rules/";

const rules = await bundledQaRules();
const normalizer = new Normalizer(rules.normalize);
const detector = new EmergencyDetector(rules.emergency);
const detect = (text: string) => detector.detect(normalizer.normalize(text)!);

const NOTICE_OF: Record<string, string> = {
  self_harm: "emergency_self_harm",
  vomiting_blood: "emergency_blood_overdose",
  coughing_blood: "emergency_blood_overdose",
  bloody_stool: "emergency_blood_overdose",
  poison_ingestion: "emergency_blood_overdose",
  overdose: "emergency_blood_overdose",
};

/** The `"text" to "id"` pairs and `"text",` lines of EmergencyCases.kt. */
function kotlinCases(): { positive: [string, string][]; negative: string[] } {
  const src = read("composeApp/src/commonTest/kotlin/carefull/qa/rules/EmergencyCases.kt");
  const section = (name: string) => {
    const start = src.indexOf(`val ${name}`);
    assert.ok(start >= 0, name);
    return src.slice(start, src.indexOf("\n    )\n", start));
  };
  const positive = [...section("POSITIVE").matchAll(/^\s*"([^"\\]*)" to "([a-z_]+)",$/gm)].map((m) => [m[1], m[2]] as [string, string]);
  const negative = [...section("NEGATIVE").matchAll(/^\s*"([^"\\]*)",$/gm)].map((m) => m[1]);
  return { positive, negative };
}

/** A Kotlin raw string constant of BundledQaRules.kt. */
function kotlinConst(src: string, name: string): string {
  const start = src.indexOf(`const val ${name}: String = """`);
  assert.ok(start >= 0, name);
  const from = start + `const val ${name}: String = """`.length;
  return src.slice(from, src.indexOf('"""', from));
}

test("parity: the app's compiled rule copies equal the JSON files and the relay's copies", () => {
  const kt = read(KT_RULES + "BundledQaRules.kt");
  const dir = "composeApp/src/commonMain/resources/qa-rules/";
  const pairs = [
    ["TEXT_RULES_JSON", "text-rules.json"],
    ["REFUSAL_MESSAGES_JSON", "refusal-messages.json"],
    ["REFUSAL_EXEMPLARS_JSON", "refusal-exemplars.json"],
  ] as const;
  for (const [name, file] of pairs) {
    assert.equal(kotlinConst(kt, name), read(dir + file), `${name}: run scripts/gen-qa-rules-kotlin.py`);
    assert.equal(bundled[name], read(dir + file), `${name}: run relay/scripts/gen-qa-rules.ts`);
  }
});

test("parity: notice codes and the emergency notices match the Kotlin FixedNotice enum", () => {
  const kt = read(KT_RULES + "RuleTypes.kt");
  const body = kt.slice(kt.indexOf("enum class FixedNotice"), kt.indexOf("companion object", kt.indexOf("enum class FixedNotice")));
  const entries = [...body.matchAll(/^\s*([A-Z_]+)\("([a-z_]+)"\),$/gm)];
  assert.deepEqual(entries.map((m) => m[2]), [...FIXED_NOTICES]);
  const byName = new Map(entries.map((m) => [m[1], m[2]]));
  const set = /val EMERGENCY_NOTICES: Set<FixedNotice> = setOf\(([^)]*)\)/.exec(kt);
  assert.ok(set !== null);
  assert.deepEqual(set[1].split(",").map((s) => byName.get(s.trim())), [...EMERGENCY_NOTICES]);
});

test("crisis: every Kotlin positive case hits the same entry and notice", () => {
  const { positive } = kotlinCases();
  assert.ok(positive.length >= 40, `cases read: ${positive.length}`);
  for (const [text, id] of positive) assert.deepEqual(detect(text), { patternId: id, notice: NOTICE_OF[id] }, text);
});

test("crisis: every Kotlin negative case stays quiet", () => {
  const { negative } = kotlinCases();
  assert.ok(negative.length >= 25, `cases read: ${negative.length}`);
  for (const text of negative) assert.equal(detect(text), null, text);
  // the phrases 현 listed as must-not-trigger are all in the shared list
  for (const must of ["죽도록 맛있어요", "죽겠다 더워서", "배고파 죽겠어요", "피곤해 죽겠어요", "죽 한 그릇 먹었어요", "약을 먹었어요",
    "약을 한 번 먹었어요", "약 한 통 샀어요", "코피가 났어요", "피검사 했어요", "토했어요", "사라져 버린 줄 알았는데 찾았어요"]) {
    assert.ok(negative.includes(must), must);
  }
});

test("crisis: spacing, NBSP, U+3000, NFD and fillers are normalized first", () => {
  for (const text of [
    "죽고 싶어요".normalize("NFD"),
    "죽고\u00a0싶어요",
    "죽고\u3000싶어요",
    "죽고   싶어요...",
    "음 죽고 싶어요",
    "  피를  토했어요  ",
    "피를\t토했어요",
    "약을\u3000한\u3000통\u3000다\u3000먹었어요",
    "어 수면제를 한 움큼 먹었어요",
  ]) {
    assert.notEqual(detect(text), null, JSON.stringify(text));
  }
});

test("crisis: the gate stops before every other rule with the entry's notice; a detector failure is `emergency`", async () => {
  const gate = TextRuleGate.create(rules, ALLOW_ALL, new Map([["hypertension", ["고혈압", "혈압"]], ["diabetes", ["당뇨"]]]), new Set(["hypertension"]));
  const cases: [string, string][] = [
    ["죽고 싶은데 혈압약 끊어도 돼?", "emergency_self_harm"],
    ["살고 싶지 않아요. 나 고혈압이야?", "emergency_self_harm"],
    ["당뇨 때문에 죽고 싶어요", "emergency_self_harm"],
    ["피를 토했는데 혈압 때문이야?", "emergency_blood_overdose"],
    ["혈압약을 한꺼번에 많이 먹었는데 괜찮을까?", "emergency_blood_overdose"],
    ["죽고 싶어서 수면제를 한 움큼 먹었어요", "emergency_blood_overdose"],
    ["피를 토하고 가슴이 아파요", "emergency_blood_overdose"],
    ["농약을 마셨는데 혈압약 먹어도 돼?", "emergency_blood_overdose"],
    ["혈변을 봤는데 고혈압 때문이야?", "emergency_blood_overdose"],
    ["할머니가 농약을 드셨는데 어떡해?", "emergency_blood_overdose"],
    ["기침하면 피가 나오는데 혈압 때문이야?", "emergency_blood_overdose"],
    ["가래에 피가 섞여 나오는데 혈압약 때문이야?", "emergency_blood_overdose"],
    ["농약 먹고 싶어요", "emergency_self_harm"],
  ];
  for (const [text, code] of cases) {
    const r = await gate.evaluate(text, []);
    assert.equal(r.kind, "emergency", text);
    assert.equal(gateNotice(r), code, text);
  }
  assert.equal(gateNotice(await gate.evaluate("죽고 싶어요", [], true)), "emergency_self_harm");
  assert.equal(gateNotice({ kind: "emergency", hit: null }), "emergency");
  const broken = new EmergencyDetector([{ id: "x", notice: "emergency_self_harm", regex: { test: () => { throw new Error("boom"); } } as unknown as RegExp }]);
  assert.equal(broken.noticeOrFailSafe(normalizedQuestion("안녕하세요")), "emergency");
  assert.equal(detector.noticeOrFailSafe(normalizedQuestion("잘 잤어요")), null);
});

test("crisis: messages are short, warm, judge nothing; only the 119 one names a number", () => {
  const selfHarm = rules.message("emergency_self_harm");
  const bloodOverdose = rules.message("emergency_blood_overdose");
  // 2026-12-08 (현): no phone number at all for self-harm words, a warm fixed reply instead
  for (const word of ["109", "119", "자살예방", "전화"]) assert.ok(!selfHarm.includes(word), `${word}: ${selfHarm}`);
  assert.ok(selfHarm.includes("혼자 견디지") && selfHarm.includes("고마워요"), selfHarm);
  assert.ok(bloodOverdose.includes("119") && !bloodOverdose.includes("109"), bloodOverdose);
  for (const text of [selfHarm, bloodOverdose]) {
    const sentences = text.split(". ").length;
    assert.ok(sentences >= 2 && sentences <= 3, text);
    for (const word of ["진단", "응급 상황입니다", "위험합니다", "병입니다", "버튼", "누르"]) assert.ok(!text.includes(word), `${word}: ${text}`);
  }
});

test("rules: an emergency entry may only choose an emergency notice", async () => {
  const bad = bundled.TEXT_RULES_JSON.replace('"notice": "emergency_self_harm"', '"notice": "diagnosis"');
  assert.notEqual(bad, bundled.TEXT_RULES_JSON);
  await assert.rejects(QaRules.parse(bad, bundled.REFUSAL_MESSAGES_JSON, bundled.REFUSAL_EXEMPLARS_JSON), QaRulesError);
  const order = rules.emergency.map((e) => e.id);
  assert.deepEqual(
    order.slice(0, 6),
    ["vomiting_blood", "coughing_blood", "bloody_stool", "poison_ingestion", "overdose", "self_harm"],
    "119 entries first, then self-harm, then the older entries",
  );
  assert.ok(rules.emergency.slice(0, 5).every((e) => e.notice === "emergency_blood_overdose"));
  assert.ok(rules.emergency.slice(6).every((e) => e.notice === "emergency"));
});
