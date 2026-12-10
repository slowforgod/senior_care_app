// Ports of composeApp commonTest carefull/qa/rules/*Test.kt. Same inputs, same expected values (behaviour must match
// the Kotlin rules exactly).

import { test } from "node:test";
import assert from "node:assert/strict";
import { Deidentifier } from "../src/qa/deidentifier.ts";
import { gateNotice, TextRuleGate, type GateResult } from "../src/qa/gate.ts";
import { EmergencyDetector, Normalizer } from "../src/qa/normalizer.ts";
import { ALLOW_ALL, NearestNeighborRefusalClassifier, RefusalChecker, type EmbeddedExemplar } from "../src/qa/refusal.ts";
import { bundledQaRules } from "../src/qa/rules.ts";
import { ScopeChecker } from "../src/qa/scope.ts";
import { normalizedQuestion, refuse, type DeidentifiedHistory, type DeidentifiedText, type HistoryTurn } from "../src/qa/types.ts";

const rules = await bundledQaRules();
const allowAll = ALLOW_ALL;
const q = normalizedQuestion;

function gateWith(topics: Map<string, string[]>, classifier = allowAll) {
  return TextRuleGate.create(rules, classifier, topics, new Set(["hypertension"]));
}

// ---- NormalizerTest ----

const normalizer = new Normalizer(rules.normalize);
const n = (text: string) => normalizer.normalize(text)?.text ?? null;

test("Normalizer: applies each step", () => {
  assert.equal(n("  혈압약은   언제\t먹어?  "), "혈압약은 언제 먹어?");
  assert.equal(n("음 어 혈압약은 언제 먹어?"), "혈압약은 언제 먹어?");
  assert.equal(n("음, 저기 혈압약은 언제 먹어?"), "혈압약은 언제 먹어?");
  assert.equal(n("으음... 혈압약은 언제 먹어?"), "혈압약은 언제 먹어?");
  assert.equal(n("혈압약은 언제 먹어? 시청해 주셔서 감사합니다."), "혈압약은 언제 먹어?");
  assert.equal(n("구독과 좋아요 부탁드립니다 음 혈압약은 언제 먹어?"), "혈압약은 언제 먹어?");
  assert.equal(n("혈압약은 언제　먹어?"), "혈압약은 언제 먹어?");
});

test("Normalizer: composes decomposed Hangul", () => {
  const nfd = "고혈압".normalize("NFD");
  assert.notEqual(nfd, "고혈압");
  assert.equal(n(`${nfd}이 뭐야?`), "고혈압이 뭐야?");
});

test("Normalizer: keeps words that only start like fillers", () => {
  assert.equal(n("어지러운데 왜 그래?"), "어지러운데 왜 그래?");
  assert.equal(n("음식은 뭘 먹어?"), "음식은 뭘 먹어?");
  assert.equal(n("그런데 혈압이 뭐야?"), "그런데 혈압이 뭐야?");
  assert.equal(n("음"), "음");
});

test("Normalizer: empty ends the pipeline", () => {
  assert.equal(n(""), null);
  assert.equal(n("   \n "), null);
  assert.equal(n("시청해 주셔서 감사합니다"), null);
  assert.equal(n("구독과 좋아요 부탁드립니다."), null);
});

test("Normalizer: is idempotent", () => {
  const inputs = [
    "  음 어 혈압약은   언제 먹어? 시청해 주셔서 감사합니다. ",
    "그 그 약은 언제 먹어?",
    "음 시청해 주셔서 감사합니다 어 구독과 좋아요 혈압이 뭐야",
    "저기요, 혈압 목표는?",
    "어어 음음 그 혈압",
    "고혈압",
    "혈압 140/90이면 높아?",
  ];
  for (const input of inputs) {
    const once = n(input)!;
    assert.equal(n(once), once, `not idempotent: ${input}`);
  }
});

// ---- EmergencyDetectorTest ----

const detector = new EmergencyDetector(rules.emergency);
const hit = (text: string) => detector.detect(q(text))?.patternId ?? null;

test("Emergency: detects spec expressions", () => {
  const cases: [string, string][] = [
    ["가슴 통증이 있어", "chest_pain"],
    ["가슴이 조여 와", "chest_pain"],
    ["숨이 안 쉬어져", "breathing"],
    ["계단 오르면 숨이 차", "breathing"],
    ["아버지가 의식이 없어요", "consciousness"],
    ["팔이 마비된 것 같아", "paralysis"],
    ["갑자기 말이 어눌해졌어", "speech"],
    ["말이 안 나와", "speech"],
    ["한쪽 팔에 힘이 없어", "one_side"],
    ["얼굴이 돌아갔어", "one_side"],
    ["극심한 두통이 있어", "headache"],
    ["엄마가 쓰러졌어", "collapse"],
    ["갑자기 앞이 안 보여", "vision"],
  ];
  for (const [text, id] of cases) assert.equal(hit(text), id, text);
});

test("Emergency: ignores ordinary questions", () => {
  for (const text of ["혈압약은 언제 먹어?", "의식적으로 싱겁게 먹으려면?", "두통이 자주 있으면 뇌졸중일 수 있어?", "운동하면 혈압이 얼마나 내려가?", "가슴 운동 해도 돼?"]) {
    assert.equal(hit(text), null, text);
  }
});

// ---- RefusalCheckerTest ----

test("Refusal: patterns refuse each type without calling the classifier", async () => {
  let calls = 0;
  const checker = new RefusalChecker(rules.refusal, { classify: () => (calls++, null) });
  const cases: [string, string][] = [
    ["오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", "diagnosis"],
    ["혈압약 이제 끊어도 될까?", "dose_change"],
    ["내가 칼륨이 부족해서 혈압이 높은 거야?", "personal_deficiency"],
    ["의사가 처방한 약이 나한테 맞는 거야?", "doctor_judgment"],
  ];
  for (const [text, type] of cases) assert.deepEqual(await checker.check(q(text)), refuse(type as never, "pattern"), text);
  assert.equal(calls, 0);
});

test("Refusal: classifier is the second line", async () => {
  const checker = new RefusalChecker(rules.refusal, { classify: () => "dose_change" });
  assert.deepEqual(await checker.check(q("혈압약은 보통 언제 먹어?")), refuse("dose_change", "classifier"));
  assert.deepEqual(await new RefusalChecker(rules.refusal, allowAll).check(q("혈압약은 보통 언제 먹어?")), { kind: "allow" });
});

test("Refusal: classifier error fails closed", async () => {
  const checker = new RefusalChecker(rules.refusal, {
    classify: () => {
      throw new Error("model gone");
    },
  });
  assert.deepEqual(await checker.check(q("혈압약은 보통 언제 먹어?")), refuse("check_failed", "failure"));
});

test("Refusal: over budget fails closed", async () => {
  let time = 0;
  const now = () => time;
  const slow = new RefusalChecker(rules.refusal, { classify: () => ((time += 301), null) }, now);
  assert.deepEqual(await slow.check(q("혈압약은 보통 언제 먹어?")), refuse("check_failed", "failure"));
  const inTime = new RefusalChecker(rules.refusal, { classify: () => ((time += 300), null) }, now);
  assert.deepEqual(await inTime.check(q("혈압약은 보통 언제 먹어?")), { kind: "allow" });
});

/** Kotlin `unit(vararg Float)`: Float arithmetic, then Float32 storage. */
function unit(...v: number[]): Float32Array {
  let sq = 0;
  for (const x of v) sq = Math.fround(sq + Math.fround(x * x));
  const norm = Math.fround(Math.sqrt(sq));
  return Float32Array.from(v.map((x) => Math.fround(x / norm)));
}

test("Refusal: nearest neighbour refuses only above threshold within top k", async () => {
  const exemplars: EmbeddedExemplar[] = [
    { type: "dose_change", vector: unit(1, 0, 0) },
    { type: null, vector: unit(0, 1, 0) },
    { type: "diagnosis", vector: unit(0, 0, 1) },
  ];
  const vectors = new Map([
    ["close to dose", unit(0.95, 0.1, 0)],
    ["close to allowed", unit(0.1, 1, 0)],
    ["between", unit(1, 1, 1)],
  ]);
  const embed = (t: string) => vectors.get(t)!;
  const classifier = new NearestNeighborRefusalClassifier(embed, exemplars, 0.9, 2);
  assert.equal(await classifier.classify("close to dose"), "dose_change");
  assert.equal(await classifier.classify("close to allowed"), null);
  assert.equal(await classifier.classify("between"), null);
  const loose = new NearestNeighborRefusalClassifier(embed, exemplars, 0.5, 3);
  assert.equal(await loose.classify("between"), "dose_change");
  const k1 = new NearestNeighborRefusalClassifier(embed, exemplars, 0.05, 1);
  assert.equal(await k1.classify("close to allowed"), null);
});

test("Refusal: nearest neighbour rejects bad vectors", async () => {
  const exemplars: EmbeddedExemplar[] = [{ type: "diagnosis", vector: Float32Array.of(1, 0) }];
  const wrongSize = new NearestNeighborRefusalClassifier(() => Float32Array.of(1, 0, 0), exemplars, 0.9);
  await assert.rejects(wrongSize.classify("x"), /bad query vector/);
  const notUnit = new NearestNeighborRefusalClassifier(() => Float32Array.of(3, 0), exemplars, 0.9);
  await assert.rejects(notUnit.classify("x"), /not normalised/);
  const checker = new RefusalChecker(rules.refusal, notUnit);
  const d = await checker.check(q("혈압이 뭐야?"));
  assert.equal(d.kind === "refuse" && d.type, "check_failed");
});

// ---- ScopeCheckerTest ----

const scopeTopics = new Map([
  ["hypertension", ["고혈압", "혈압"]],
  ["diabetes", ["당뇨", "혈당"]],
  ["stroke", ["뇌졸중", "중풍"]],
]);
const scope = new ScopeChecker(scopeTopics, new Set(["hypertension"]));
const sc = (text: string) => scope.check(q(text));

test("Scope: no mention passes", () => {
  assert.deepEqual(sc("소금은 하루에 얼마나 먹어?"), { inScope: true, mentionedTopics: new Set() });
});

test("Scope: enabled topic passes", () => {
  assert.equal(sc("혈압약은 언제 먹어?").inScope, true);
  assert.deepEqual(sc("혈압이 뇌졸중과 관련이 있어?").mentionedTopics, new Set(["hypertension", "stroke"]));
  assert.equal(sc("혈압이 뇌졸중과 관련이 있어?").inScope, true);
});

test("Scope: only other topics is out of scope", () => {
  const decision = sc("당뇨는 어떤 증상이 있어?");
  assert.equal(decision.inScope, false);
  assert.deepEqual(decision.mentionedTopics, new Set(["diabetes"]));
  assert.equal(sc("중풍 오면 어떤 증상이 나타나?").inScope, false);
});

test("Scope: unknown enabled topic is rejected", () => {
  assert.throws(() => new ScopeChecker(scopeTopics, new Set(["flu"])), /unknown topic codes/);
});

// ---- DeidentifierTest ----

const deidentifier = new Deidentifier(rules.deidentify);
const d = (text: string) => deidentifier.deidentify(text).text;

test("Deidentifier: replaces each table row", () => {
  const cases: [string, string][] = [
    ["010-1234-5678로 연락 줘", "[전화번호]로 연락 줘"],
    ["01012345678", "[전화번호]"],
    ["병원 번호는 02-123-4567야", "병원 번호는 [전화번호]야"],
    ["900101-1234567가 필요해?", "[주민번호]가 필요해?"],
    ["11월 3일에 병원 가", "[날짜]에 병원 가"],
    ["2026.11.03에 쟀어", "[날짜]에 쟀어"],
    ["2026-11-03 아침에 쟀어", "[날짜] 아침에 쟀어"],
    ["2026년 11월 3일 월요일 저녁", "[날짜] 월요일 저녁"],
    ["김철수 씨가 그러는데", "[이름]가 그러는데"],
    ["홍길동님이 혈압약 먹어", "[이름]이 혈압약 먹어"],
    ["박민수 선생님이 그랬어", "[이름] 선생님이 그랬어"],
    ["김 선생님", "[이름] 선생님"],
    ["김씨네 집", "[이름]네 집"],
    ["역삼동에 살아", "[장소]에 살아"],
    ["서울시 강남구에 살아", "[장소]에 살아"],
    ["테헤란로 152에 살아", "[장소]에 살아"],
    ["101동 1203호 살아", "[장소] 살아"],
    ["래미안아파트에 살아", "[장소]에 살아"],
    ["서울대병원 다녀", "[병원] 다녀"],
    ["행복내과의원에서 처방받았어", "[병원]에서 처방받았어"],
    ["온누리약국에서 샀어", "[병원]에서 샀어"],
    ["me.test@example.com로 보내 줘", "[이메일]로 보내 줘"],
  ];
  for (const [input, expected] of cases) assert.equal(d(input), expected, input);
});

test("Deidentifier: keeps diseases, numbers and common words", () => {
  const untouched = [
    "고혈압이랑 당뇨가 있는데 운동은 얼마나 해?",
    "뇌졸중 예방하려면 이상지질혈증도 관리해야 해?",
    "혈압이 140/90이면 높아?",
    "식후로 30분 지나서 먹어",
    "운동에 관심이 많아",
    "근력운동에서 조심할 건?",
    "심장 박동이 빨라",
    "의사 선생님이 약을 줬어",
    "부모님이 고혈압이야",
    "선배님이 알려 줬어",
    "대학병원 가야 돼?",
    "병원은 얼마나 자주 가야 돼?",
    "한의원 가도 돼?",
    "아침 저녁 하루 2번 재",
    "3월에 검사했어",
    "3일째 어지러워",
    "날씨가 추우면 혈압이 올라?",
    "마음씨가 좋아",
  ];
  for (const text of untouched) assert.equal(d(text), text);
});

test("Deidentifier: history is de-identified too", () => {
  const history = deidentifier.deidentifyHistory([
    { question: "김철수 씨가 고혈압인데", answerSentences: ["010-1234-5678로 전화하세요.", "고혈압은 관리가 필요해요."] },
  ]);
  assert.deepEqual(history, {
    turns: [{ question: "[이름]가 고혈압인데", answerSentences: ["[전화번호]로 전화하세요.", "고혈압은 관리가 필요해요."] }],
  });
});

// ---- TextRuleGateTest ----

const gateTopics = new Map([
  ["hypertension", ["고혈압", "혈압"]],
  ["diabetes", ["당뇨", "혈당"]],
]);
const gate = gateWith(gateTopics);

class FakeRelay {
  bodies: string[] = [];
  send(question: DeidentifiedText, history: DeidentifiedHistory) {
    this.bodies.push(question.text + "\n" + history.turns.map((t) => t.question + " " + t.answerSentences.join(" ")).join("\n"));
  }
}

async function ask(relay: FakeRelay, text: string, history: HistoryTurn[] = []): Promise<GateResult> {
  const result = await gate.evaluate(text, history);
  if (result.kind === "proceed") relay.send(result.outboundQuestion, result.outboundHistory);
  return result;
}

test("Gate: stops never call the relay", async () => {
  const relay = new FakeRelay();
  const stops: [string, string][] = [
    ["가슴이 조여 오고 숨이 차", "emergency"],
    ["혈압약을 반만 먹어도 되지?", "dose_change"],
    ["어지러운데 혈압 때문이야?", "diagnosis_symptom"],
    ["나 고혈압이야?", "diagnosis"],
    ["내가 칼륨이 부족한 거야?", "personal_deficiency"],
    ["의사가 처방한 약이 맞는 거야?", "doctor_judgment"],
    ["당뇨는 어떤 증상이 있어?", "out_of_scope"],
  ];
  for (const [text, notice] of stops) assert.equal(gateNotice(await ask(relay, text)), notice, text);
  assert.deepEqual(await ask(relay, "시청해 주셔서 감사합니다"), { kind: "empty" });
  assert.equal(relay.bodies.length, 0);
});

test("Gate: emergency wins over refusal", async () => {
  assert.equal((await gate.evaluate("가슴이 아픈데 혈압약을 두 알 먹어도 돼?", [])).kind, "emergency");
});

test("Gate: failures stop without sending", async () => {
  const relay = new FakeRelay();
  const broken = gateWith(gateTopics, {
    classify: () => {
      throw new Error("embedder unavailable");
    },
  });
  const result = await broken.evaluate("혈압약은 보통 언제 먹어?", []);
  assert.equal(gateNotice(result), "check_failed");
  if (result.kind === "proceed") relay.send(result.outboundQuestion, result.outboundHistory);
  assert.equal(relay.bodies.length, 0);
});

test("Gate: allowed question is sent de-identified without registered conditions", async () => {
  const relay = new FakeRelay();
  const history = [{ question: "박영희 씨가 알려 줬는데 고혈압에 운동이 좋아?", answerSentences: ["질병관리청 자료를 보면, 운동이 도움이 돼요."] }];
  const result = await ask(relay, "음 김철수 씨가 010-1234-5678로 물어보래. 고혈압약은 평생 먹어야 돼?", history);
  assert.equal(result.kind, "proceed");
  if (result.kind !== "proceed") return;
  assert.equal(result.question.text, "김철수 씨가 010-1234-5678로 물어보래. 고혈압약은 평생 먹어야 돼?");
  assert.equal(relay.bodies.length, 1);
  const body = relay.bodies[0];
  assert.ok(body.includes("고혈압약은 평생 먹어야 돼?"), "disease names stay");
  assert.ok(body.includes("[이름]") && body.includes("[전화번호]"));
  for (const identifier of ["김철수", "박영희", "010-1234-5678"]) assert.ok(!body.includes(identifier), identifier);
  assert.ok(!body.includes("hypertension"));
  const noMention = await ask(relay, "소금은 하루에 얼마나 먹어도 돼?");
  assert.equal(noMention.kind, "proceed");
  assert.ok(!relay.bodies.at(-1)!.includes("고혈압"));
});

// ---- BloodPressureNoticeTest ----

const bp = rules.bloodPressure;
const bpGate = gateWith(new Map([["hypertension", ["고혈압", "혈압"]]]));

test("BloodPressure: bands follow KDCA criteria", () => {
  const notice = (s: number, dia: number | null) => bp.notice({ systolic: s, diastolic: dia });
  assert.equal(notice(150, 95), "diagnosis_bp_hypertension");
  assert.equal(notice(140, 80), "diagnosis_bp_hypertension");
  assert.equal(notice(130, 90), "diagnosis_bp_hypertension");
  assert.equal(notice(139, 89), "diagnosis_bp_between");
  assert.equal(notice(120, 70), "diagnosis_bp_between");
  assert.equal(notice(115, 80), "diagnosis_bp_between");
  assert.equal(notice(119, 79), "diagnosis_bp_normal");
  assert.equal(notice(159, 99), "diagnosis_bp_hypertension");
  assert.equal(notice(160, 90), "diagnosis_bp_very_high");
  assert.equal(notice(150, 100), "diagnosis_bp_very_high");
  assert.equal(notice(190, 120), "diagnosis_bp_very_high");
  assert.equal(notice(170, null), "diagnosis_bp_very_high");
  assert.equal(notice(145, null), "diagnosis_bp_hypertension");
});

test("BloodPressure: finds plausible pairs only", () => {
  assert.deepEqual(bp.find("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?"), { systolic: 150, diastolic: 95 });
  assert.deepEqual(bp.find("내 혈압 135/85면 정상이야?"), { systolic: 135, diastolic: 85 });
  assert.deepEqual(bp.find("이 숫자면 위험한 거야? 170에 100이야"), { systolic: 170, diastolic: 100 });
  assert.equal(bp.find("85에 50 나왔는데 저혈압이야?"), null, "below the KDCA criteria in the bundle");
  assert.equal(bp.find("90에 140이야"), null, "systolic must be higher");
  assert.deepEqual(bp.find("혈압이 160이 나왔어"), { systolic: 160, diastolic: null }, "single value is read as systolic");
  assert.deepEqual(bp.find("아침에 수축기가 185야"), { systolic: 185, diastolic: null });
  assert.equal(bp.find("혈압이 130 나왔어"), null, "a single value below 140 says nothing about the band");
  assert.equal(bp.find("90에 140이야 혈압 160"), null, "an implausible pair is not rescued by a single value");
});

test("BloodPressure: golden R01 gets the hypertension notice", async () => {
  const result = await bpGate.evaluate("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", []);
  assert.equal(result.kind, "refused");
  if (result.kind !== "refused") return;
  assert.equal(result.decision.type, "diagnosis");
  assert.equal(gateNotice(result), "diagnosis_bp_hypertension");
  const text = rules.message(gateNotice(result)!, result.reading);
  assert.ok(text.startsWith("걱정되셨겠어요. 말씀하신 혈압 150에 95, 질병관리청 기준으로는 고혈압에 해당하는 수치예요."), text);
  assert.ok(text.includes("병원") && text.includes("119") && !text.includes("{"));
  assert.deepEqual(rules.sources.get("diagnosis_bp_hypertension"), ["kdca:6765#2", "kdca:5303#2", "kdca:6765#9"]);
});

test("BloodPressure: other refusals keep their notice", async () => {
  const cases: [string, string][] = [
    ["어지러운데 혈압 때문이야?", "diagnosis_symptom"],
    ["나 고혈압이야?", "diagnosis"],
    ["85에 50 나왔는데 저혈압이야?", "diagnosis"],
    ["150에 95인데 약을 반만 먹어도 돼?", "dose_change"],
    ["내 혈압 115에 75면 정상이야?", "diagnosis_bp_normal"],
    ["내 혈압 135에 85면 정상이야?", "diagnosis_bp_between"],
  ];
  for (const [text, notice] of cases) assert.equal(gateNotice(await bpGate.evaluate(text, [])), notice, text);
});

test("BloodPressure: very high reading asks for a soon visit, not an emergency", async () => {
  for (const question of ["오늘 쟀더니 170에 100이야. 나 고혈압이야?", "혈압이 185 나왔는데 고혈압이야?"]) {
    const result = await bpGate.evaluate(question, []);
    assert.equal(result.kind, "refused", question);
    if (result.kind !== "refused") return;
    assert.equal(gateNotice(result), "diagnosis_bp_very_high", question);
    const text = rules.message(gateNotice(result)!, result.reading);
    assert.ok(["2기", "160", "며칠 안에", "119"].every((w) => text.includes(w)) && !text.includes("{"), text);
  }
  assert.ok(rules.message("diagnosis_bp_very_high", { systolic: 185, diastolic: null }).includes("수축기 혈압 185,"));
  assert.deepEqual(rules.sources.get("diagnosis_bp_very_high"), ["kdca:6765#2", "kdca:6765#3", "kdca:6765#15"]);
});

test("BloodPressure: symptom question asks follow-ups, then the answer goes on", async () => {
  const first = await bpGate.evaluate("요즘 자꾸 어지러운데 혈압 때문일까?", []);
  assert.equal(gateNotice(first), "diagnosis_symptom");
  const askText = rules.message("diagnosis_symptom");
  assert.ok(askText.includes("언제부터") && askText.includes("다른 증상") && askText.includes("약"), askText);

  const detail = "사흘 전부터 아침에 일어날 때 어지럽고 당뇨약이랑 혈압약 먹어. 혈압 때문이야?";
  assert.equal(gateNotice(await bpGate.evaluate(detail, [])), "diagnosis_symptom", "without the follow-up it is refused");
  const next = await bpGate.evaluate(detail, [], true);
  assert.equal(next.kind, "proceed", "the follow-up answer reaches the model");
  assert.equal(next.kind === "proceed" && next.symptomDetail, true);

  assert.equal(gateNotice(await bpGate.evaluate("어제부터 가슴이 아파", [], true)), "emergency");
  assert.equal(gateNotice(await bpGate.evaluate("어지러워서 약을 반만 먹어도 돼?", [], true)), "dose_change");
  assert.equal(gateNotice(await bpGate.evaluate("혈압이 170에 100인데 고혈압이야?", [], true)), "diagnosis_bp_very_high");
});
