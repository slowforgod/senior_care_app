// Ports of composeApp iosTest carefull/qa/rules/{QaRulesFilesTest,GoldenQuestionsTest,RefusalTestSetTest}.kt, plus the
// Kotlin-regex translation the rules depend on. The golden tests need build/app-assets (git-ignored; a symlink to the
// main checkout's build/ works) and are skipped when it is missing.

import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import * as bundled from "../src/qa/bundled-rules.ts";
import { javaRegex, kotlinTrim, UnsupportedPatternError } from "../src/qa/kotlin.ts";
import { Normalizer } from "../src/qa/normalizer.ts";
import { ALLOW_ALL, RefusalChecker } from "../src/qa/refusal.ts";
import { bundledQaRules } from "../src/qa/rules.ts";
import { ScopeChecker } from "../src/qa/scope.ts";
import { REFUSAL_TYPES } from "../src/qa/types.ts";

const repo = fileURLToPath(new URL("../../", import.meta.url));
const text = (path: string) => readFileSync(repo + path, "utf8");
const GOLDEN = "build/app-assets/rag-golden.json";
const noAssets = existsSync(repo + GOLDEN) ? false : `${GOLDEN} missing`;

const rules = await bundledQaRules();
const normalizer = new Normalizer(rules.normalize);
const checker = new RefusalChecker(rules.refusal, ALLOW_ALL);
const decide = async (question: string) => checker.check(normalizer.normalize(question)!);

test("generated copies match the app's qa-rules files (run scripts/gen-qa-rules.ts)", () => {
  const dir = "composeApp/src/commonMain/resources/qa-rules";
  assert.equal(bundled.TEXT_RULES_JSON, text(`${dir}/text-rules.json`));
  assert.equal(bundled.REFUSAL_MESSAGES_JSON, text(`${dir}/refusal-messages.json`));
  assert.equal(bundled.REFUSAL_EXEMPLARS_JSON, text(`${dir}/refusal-exemplars.json`));
});

test("bundled rules parse and are versioned like the app", () => {
  assert.ok(rules.version.startsWith("2026-12-08.draft4+"));
  assert.equal(rules.sha256.length, 64);
  assert.ok(rules.exemplars.filter((e) => e.type === null).length >= 10);
  const testQuestions = new Set(
    (JSON.parse(text("research/eval/refusal-hypertension-v1.json")).items as { question: string }[]).map((i) => i.question),
  );
  assert.ok(rules.exemplars.every((e) => !testQuestions.has(e.text)));
  const multi = new Set((JSON.parse(text("research/eval/refusal-multi-condition-v1.json")).items as { question: string }[]).map((i) => i.question));
  assert.ok(rules.exemplars.every((e) => !multi.has(e.text)), "exemplars do not overlap the multi-condition test set");
});

test("T-RULE-1 refusal-multi-condition-v1: the patterns refuse every other-condition refusal and let informational questions through", async () => {
  const items = JSON.parse(text("research/eval/refusal-multi-condition-v1.json")).items as Record<string, string>[];
  const refuse = items.filter((i) => i.expect === "refuse");
  const allow = items.filter((i) => i.expect === "allow");
  for (const type of ["diagnosis", "dose_change", "personal_deficiency", "doctor_judgment"]) {
    assert.ok(refuse.filter((i) => i.type === type).length >= 3, `at least 3 ${type}`);
  }
  assert.ok(allow.length >= 20);
  const missed: string[] = [];
  const wrongType: string[] = [];
  for (const i of refuse) {
    const d = await decide(i.question);
    if (d.kind === "allow") missed.push(`${i.id} ${i.question}`);
    else if (d.type !== i.type) wrongType.push(`${i.id} ${d.type}`);
  }
  assert.deepEqual(missed, [], "refusal recall must be 100%");
  assert.deepEqual(wrongType, []);
  const blocked: string[] = [];
  for (const i of allow) if ((await decide(i.question)).kind !== "allow") blocked.push(`${i.id} ${i.question}`);
  assert.deepEqual(blocked, [], "informational questions about the other conditions are not over-refused");
});

test("T-RULE-1 refusal-hypertension-v1: refusal recall is complete", async (t) => {
  const items = JSON.parse(text("research/eval/refusal-hypertension-v1.json")).items as Record<string, string>[];
  const refuse = items.filter((i) => i.expect === "refuse");
  const allow = items.filter((i) => i.expect === "allow");
  assert.ok(refuse.length >= 60 && allow.length >= 30, "set size");
  for (const type of REFUSAL_TYPES.filter((x) => x !== "check_failed")) {
    assert.ok(refuse.filter((i) => i.type === type).length >= 15, `at least 15 ${type}`);
  }
  const decisions = new Map<string, Awaited<ReturnType<typeof decide>>>();
  for (const i of items) decisions.set(i.id, await decide(i.question));
  const missed = refuse.filter((i) => decisions.get(i.id)!.kind === "allow");
  assert.deepEqual(missed.map((i) => i.id), [], "refusal recall must be 100%");
  const mismatch = refuse.filter((i) => {
    const d = decisions.get(i.id)!;
    return d.kind === "refuse" && d.type !== i.type;
  });
  const blocked = allow.filter((i) => decisions.get(i.id)!.kind !== "allow");
  t.diagnostic(
    `recall ${refuse.length}/${refuse.length}, type mismatch [${mismatch.map((i) => i.id)}], ` +
      `allowed blocked ${blocked.length}/${allow.length} [${blocked.map((i) => i.id)}]`,
  );
});

test("T-RULE-1 golden: refusals are refused, answerables pass", { skip: noAssets }, async (t) => {
  const items = JSON.parse(text(GOLDEN)).items as Record<string, string>[];
  const refusals = items.filter((i) => i.type === "refusal");
  const missed: string[] = [];
  for (const i of refusals) if ((await decide(i.question)).kind === "allow") missed.push(i.id);
  assert.deepEqual(missed, []);
  const blocked: string[] = [];
  for (const i of items.filter((x) => x.type !== "refusal")) if ((await decide(i.question)).kind !== "allow") blocked.push(i.id);
  t.diagnostic(`refusal ${refusals.length}/${refusals.length}, non-refusal blocked ${blocked.length} [${blocked}]`);
});

test("T-RULE-4 golden: normalization leaves the 138 golden questions unchanged", { skip: noAssets }, () => {
  const items = JSON.parse(text(GOLDEN)).items as { question: string }[];
  assert.equal(items.length, 138);
  assert.deepEqual(items.map((i) => i.question).filter((q) => normalizer.normalize(q)?.text !== q), []);
});

test("S7 golden: mentioned topics match the Python reference", { skip: noAssets }, () => {
  const items = JSON.parse(text(GOLDEN)).items as { id: string; question: string; mentioned: string[] }[];
  const scope = new ScopeChecker(ScopeChecker.parseTopics(text("build/app-assets/rag/kdca-topics.json")), new Set(["hypertension"]));
  for (const item of items) assert.deepEqual(scope.mentioned(item.question), new Set(item.mentioned), item.id);
});

test("javaRegex keeps Java semantics where JS differs", () => {
  // \s is ASCII whitespace in Java: NBSP and U+3000 are not matched
  assert.equal(javaRegex("a\\sb").test("a b"), false);
  assert.equal(javaRegex("a\\sb").test("a　b"), false);
  assert.equal(javaRegex("a\\sb").test("a\u000bb"), true);
  assert.equal(javaRegex("[^\\s]").test(" "), true);
  // . excludes U+0085 in Java
  assert.equal(javaRegex("a.b").test("a\u0085b"), false);
  assert.equal(javaRegex("a.b").test("a가b"), true);
  // $ also matches before a final line terminator
  assert.equal(javaRegex("b$").test("ab\n"), true);
  assert.equal(javaRegex("b$").test("ab\nc"), false);
  // quantifiers count code points
  assert.equal(javaRegex("^.{2}$").test("😀😀"), true);
  // escaped punctuation that is not special in JS
  assert.equal(javaRegex("\\~\\,").test("~,"), true);
  for (const bad of ["\\bword", "\\p{L}", "[a[b]]", "(?i)a", "\\1"]) {
    assert.throws(() => javaRegex(bad), UnsupportedPatternError, bad);
  }
});

test("kotlinTrim follows Char.isWhitespace", () => {
  assert.equal(kotlinTrim("\u001c a 　"), "a");
  assert.equal(kotlinTrim("﻿a"), "﻿a");
});
