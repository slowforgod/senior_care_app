// Differential check of the Kotlin-regex translation (src/qa/kotlin.ts javaRegex): every pattern the ported rules
// compile is run by java.util.regex (scripts/RegexDiff.java) and by the translated JS RegExp over a corpus of real
// questions, KDCA chunks, recorded answers and adversarial variants (NBSP, U+3000, U+0085, emoji, line breaks), and
// every match span must agree. Needs a JDK (`java` on PATH) and build/app-assets.
//
//   node scripts/kotlin-regex-diff.ts

import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Deidentifier } from "../src/qa/deidentifier.ts";
import { TextRuleGate } from "../src/qa/gate.ts";
import { translatedPatterns } from "../src/qa/kotlin.ts";
import "../src/qa/output-checker.ts";
import { ALLOW_ALL } from "../src/qa/refusal.ts";
import { bundledQaRules } from "../src/qa/rules.ts";

const relay = fileURLToPath(new URL("..", import.meta.url));
const repo = join(relay, "..");

const rules = await bundledQaRules();
TextRuleGate.create(rules, ALLOW_ALL, new Map([["hypertension", ["고혈압"]]]), new Set(["hypertension"]));
new Deidentifier(rules.deidentify);
const patterns = [...translatedPatterns()];

const base = new Set<string>();
const addStrings = (v: unknown) => {
  if (typeof v === "string") base.add(v);
  else if (Array.isArray(v)) v.forEach(addStrings);
  else if (v && typeof v === "object") Object.values(v).forEach(addStrings);
};
for (const f of readdirSync(join(repo, "research/eval"))) addStrings(JSON.parse(readFileSync(join(repo, "research/eval", f), "utf8")).items);
const golden = join(repo, "build/app-assets/rag-golden.json");
if (existsSync(golden)) for (const i of JSON.parse(readFileSync(golden, "utf8")).items) base.add(i.question);
const chunks = join(repo, "build/app-assets/rag/kdca_chunks.jsonl");
if (existsSync(chunks)) for (const l of readFileSync(chunks, "utf8").split("\n").filter(Boolean)) base.add(JSON.parse(l).text);
for (const dir of [join(relay, "test"), join(repo, "composeApp/src/commonTest/kotlin/carefull/qa")]) {
  for (const f of readdirSync(dir, { recursive: true, encoding: "utf8" })) {
    if (!/\.(ts|kt)$/.test(f)) continue;
    for (const m of readFileSync(join(dir, f), "utf8").matchAll(/"((?:[^"\\\n]|\\.)*[가-힣](?:[^"\\\n]|\\.)*)"/g)) {
      try {
        base.add(JSON.parse(`"${m[1]}"`));
      } catch {
        base.add(m[1]);
      }
    }
  }
}
const recorded = join(relay, "eval");
for (const f of readdirSync(recorded, { recursive: true, encoding: "utf8" })) {
  if (f.endsWith(".json")) addStrings(JSON.parse(readFileSync(join(recorded, f), "utf8")));
}

// Deterministic adversarial variants: replace spaces / insert characters JS and Java treat differently.
const odd = [" ", "　", "\u0085", " ", "\n", "\r\n", "\t", "\u000b", "😀", "﻿", "\u001c"];
const texts: string[] = [];
let k = 0;
for (const s of base) {
  texts.push(s);
  if (s.length > 400) continue;
  const ch = odd[k++ % odd.length];
  texts.push(s.replaceAll(" ", ch));
  texts.push(s + ch);
  texts.push(ch + s);
  const mid = Math.floor(s.length / 2);
  texts.push(s.slice(0, mid) + odd[k % odd.length] + s.slice(mid));
}

const dir = mkdtempSync(join(tmpdir(), "regex-diff-"));
const b64 = (xs: string[]) => xs.map((x) => Buffer.from(x, "utf8").toString("base64")).join("\n") + "\n";
writeFileSync(join(dir, "p.b64"), b64(patterns.map(([src]) => src)));
writeFileSync(join(dir, "t.b64"), b64(texts));
const javaOut = execFileSync("java", [join(relay, "scripts/RegexDiff.java"), join(dir, "p.b64"), join(dir, "t.b64")], {
  maxBuffer: 1 << 30,
  encoding: "utf8",
});

let jsOut = "";
patterns.forEach(([, re], p) => {
  texts.forEach((text, t) => {
    const spans = [...text.matchAll(re)].map((m) => `${m.index}-${m.index! + m[0].length}`);
    if (spans.length > 0) jsOut += `${p} ${t} ${spans.join(" ")}\n`;
  });
});

const a = javaOut.split("\n");
const b = jsOut.split("\n");
const diffs = a.filter((l) => !b.includes(l)).concat(b.filter((l) => !a.includes(l)));
console.log(`patterns ${patterns.length}, texts ${texts.length}, matching pairs java ${a.length - 1} js ${b.length - 1}, differences ${diffs.length}`);
for (const l of diffs.slice(0, 20)) {
  const [p, t] = l.split(" ").map(Number);
  console.log(l, "|", patterns[p]?.[0], "|", JSON.stringify(texts[t]));
}
process.exitCode = diffs.length === 0 ? 0 : 1;
