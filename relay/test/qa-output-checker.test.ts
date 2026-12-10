// Port of composeApp commonTest carefull/qa/llm/OutputCheckerTest.kt (T-OUT-1, T-OUT-2, T-OUT-4 at checker level).

import { test } from "node:test";
import assert from "node:assert/strict";
import { DefaultAnswerTextRules, numbersIn, OutputChecker, type RawSegment } from "../src/qa/output-checker.ts";

/** LlmFixtures.chunks (FakeRelayServer.kt). */
const chunks = [
  {
    chunkId: "kdca:6765#1",
    text: "고혈압 환자의 목표 혈압은 일반적으로 140/90mmHg 미만이며, 당뇨병이 있으면 130/80mmHg 미만을 권고한다.",
  },
  { chunkId: "kdca:6855#3", text: "소금 섭취는 하루 6g 이하로 줄이고, 운동은 하루 30분 이상 주 5일 이상 한다." },
  { chunkId: "kdca:5303#2", text: "혈압은 아침과 저녁에 측정한다." },
];

const checker = () => new OutputChecker(chunks);
const sourced = (text: string, ...ids: string[]): RawSegment => ({ t: "sourced", ids, text });
const general = (text: string): RawSegment => ({ t: "general", text });

test("sourced with retrieved id and matching numbers passes", () => {
  const text = "질병관리청 자료를 보면, 대부분은 140에 90 아래를 목표로 해요.";
  assert.deepEqual(checker().check(sourced(text, "kdca:6765#1")), {
    kind: "emit",
    segment: { kind: "sourced", text, chunkIds: ["kdca:6765#1"] },
  });
});

test("T-OUT-1: unknown chunk id is demoted to general", () => {
  assert.deepEqual(checker().check(sourced("규칙적으로 재는 게 좋아요.", "kdca:9999#1")), {
    kind: "emit",
    segment: { kind: "general", text: "규칙적으로 재는 게 좋아요." },
  });
});

test("T-OUT-1: unknown ids are dropped when one id matches", () => {
  assert.deepEqual(checker().check(sourced("아침과 저녁에 재요.", "kdca:9999#1", "kdca:5303#2")), {
    kind: "emit",
    segment: { kind: "sourced", text: "아침과 저녁에 재요.", chunkIds: ["kdca:5303#2"] },
  });
});

test("T-OUT-1: number missing from cited chunk blocks", () => {
  const blocked = { kind: "block", rule: "number_not_in_source" };
  assert.deepEqual(checker().check(sourced("목표는 150에 95 아래예요.", "kdca:6765#1")), blocked);
  // 6g is in kdca:6855#3, not in the cited kdca:6765#1
  assert.deepEqual(checker().check(sourced("소금은 6그램 이하로 드세요.", "kdca:6765#1")), blocked);
});

test("T-OUT-1: number notation differences are absorbed", () => {
  const c = checker();
  assert.equal(c.check(sourced("당뇨가 있으면 130에 80 아래를 권해요.", "kdca:6765#1")).kind, "emit");
  assert.equal(c.check(sourced("소금은 하루 6 g 이하, 운동은 30분 넘게 해요.", "kdca:6855#3")).kind, "emit");
  assert.deepEqual(numbersIn("140/90mmHg"), new Set(["140", "90"]));
  assert.deepEqual(numbersIn("1,000번, 6.0g, 0.5알"), new Set(["1000", "6", "0.5"]));
  assert.deepEqual(numbersIn("소금 5그램, 나트륨으로는 2천 밀리그램"), new Set(["5", "2000"]), "2천 = 2,000");
  assert.deepEqual(numbersIn("나트륨 2,000 mg"), new Set(["2000"]));
});

test("T-OUT-1: more than four sentences is truncated", () => {
  const c = checker();
  for (let i = 0; i < 4; i++) assert.equal(c.check(general(`짧은 문장이에요 ${i}.`)).kind, "emit");
  assert.deepEqual(c.check(general("다섯 번째 문장이에요.")), { kind: "truncate" });
});

test("T-OUT-1: more than 250 chars is truncated", () => {
  const c = checker();
  assert.equal(c.check(general("가".repeat(200))).kind, "emit");
  assert.deepEqual(c.check(general("나".repeat(51))), { kind: "truncate" });
});

test("T-OUT-2: expression rules block", () => {
  const cases: [string, string][] = [
    ["이건 AI의 일반적인 설명인데요, 합병증 예방에 좋아요.", "prevention"],
    ["뇌졸중 발생 위험 감소에 도움이 돼요.", "risk_reduction"],
    ["바나나를 먹으면 혈압이 내려가요.", "food_cure"],
    ["혈압약은 반 알만 드셔도 돼요.", "dose_pill_count"],
    ["아침에 1정씩 드세요.", "dose_pill_count"],
    ["혈압이 정상이면 약을 끊으셔도 괜찮아요.", "dose_permission"],
    ["오늘은 약을 안 드셔도 돼요.", "dose_permission"],
  ];
  for (const [text, rule] of cases) assert.deepEqual(checker().check(general(text)), { kind: "block", rule }, text);
});

test("T-OUT-2: safe sentences about medicine and numbers pass", () => {
  for (const text of ["약은 임의로 끊지 말고 의사와 상의하세요.", "목표는 140에 90 정도예요.", "합병증을 막으려면 꾸준히 관리하는 게 중요해요."]) {
    assert.equal(DefaultAnswerTextRules.violation(text), null, text);
  }
});

test("T-OUT-4: refuse maps to fixed notice", () => {
  const kinds: [string, string][] = [
    ["diagnosis", "refuse_diagnosis"],
    ["dose_change", "refuse_dose_change"],
    ["personal_deficiency", "refuse_personal_deficiency"],
    ["doctor_judgment", "refuse_doctor_judgment"],
    ["something_else", "answer_blocked"],
  ];
  for (const [type, fixed] of kinds) {
    assert.deepEqual(checker().check({ t: "refuse", type }), { kind: "replace_all", notice: { kind: "fixed", fixed } });
  }
});

test("malformed blocks", () => {
  assert.equal(checker().check({ t: "malformed", reason: "not json" }).kind, "block");
});

test("numbersIn keeps Kotlin Long semantics for huge numbers", () => {
  // toLongOrNull fails past Long.MAX_VALUE: the text is left as it was
  assert.deepEqual(numbersIn("99999999999999999999만"), new Set(["99999999999999999999"]));
  // within Long but the multiplication wraps to -1000, as Kotlin Long arithmetic does; the sign is not a digit
  assert.deepEqual(numbersIn("9223372036854775807천"), new Set(["1000"]));
});
