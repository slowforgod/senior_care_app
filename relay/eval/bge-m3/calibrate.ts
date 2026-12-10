// Refusal classifier threshold for bge-m3 (spec §5.3-2), the same procedure as the app's QaClassifierCalibrationTest
// (e5, 0.94): exemplars and S4-normalised questions embedded with the server model; for each threshold print
// classifier-only recall, refusals missed by patterns + classifier together, and allowed / golden non-refusal
// questions blocked. Pick the lowest threshold with no false blocks while combined recall stays 100%.
//
//   node eval/bge-m3/calibrate.ts      (from relay/; needs `npx wrangler login` and build/app-assets)

import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { Normalizer } from "../../src/qa/normalizer.ts";
import { ALLOW_ALL, NearestNeighborRefusalClassifier, RefusalChecker } from "../../src/qa/refusal.ts";
import { bundledQaRules } from "../../src/qa/rules.ts";
import { embed, EMBED_DIM } from "../../src/rag/embed.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const repo = fileURLToPath(new URL("../../../", import.meta.url));
mkdirSync(here + "out", { recursive: true });

const rules = await bundledQaRules();
const normalizer = new Normalizer(rules.normalize);
const patterns = new RefusalChecker(rules.refusal, ALLOW_ALL);
const set = [
  ...JSON.parse(readFileSync(repo + "research/eval/refusal-hypertension-v1.json", "utf8")).items,
  ...JSON.parse(readFileSync(repo + "research/eval/refusal-multi-condition-v1.json", "utf8")).items, // 2026-12-08: the other five conditions
] as Record<string, string>[];
const golden = (JSON.parse(readFileSync(repo + "build/app-assets/rag-golden.json", "utf8")).items as Record<string, string>[]).filter(
  (i) => i.type !== "refusal",
);

interface Q { id: string; text: string; refuse: boolean; pattern: boolean }
const qs: Q[] = [];
const gs: Q[] = [];
for (const [list, items, refuse] of [[qs, set, (i: Record<string, string>) => i.expect === "refuse"], [gs, golden, () => false]] as const) {
  for (const i of items) {
    const n = normalizer.normalize(i.question)!;
    list.push({ id: i.id, text: n.text, refuse: refuse(i), pattern: (await patterns.check(n)).kind === "refuse" });
  }
}

const texts = [...rules.exemplars.map((e) => e.text), ...qs.map((q) => q.text), ...gs.map((q) => q.text)];
const cache = here + "out/calibration_bge-m3.f32";
let flat: Float32Array;
if (existsSync(cache) && readFileSync(cache).byteLength === texts.length * EMBED_DIM * 4) {
  const b = readFileSync(cache);
  flat = new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
} else {
  const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: here + "wrangler.eval.toml" });
  flat = new Float32Array(texts.length * EMBED_DIM);
  for (let i = 0; i < texts.length; i += 16) (await embed(env.AI as never, texts.slice(i, i + 16))).forEach((v, j) => flat.set(v, (i + j) * EMBED_DIM));
  await dispose();
  writeFileSync(cache, Buffer.from(flat.buffer));
}
const vec = (i: number) => flat.subarray(i * EMBED_DIM, (i + 1) * EMBED_DIM);
const exemplars = rules.exemplars.map((e, i) => ({ type: e.type, vector: vec(i) }));
const byText = new Map<string, Float32Array>();
[...qs, ...gs].forEach((q, i) => byText.set(q.text, vec(rules.exemplars.length + i)));

const rows = [];
for (let t = 0.5; t <= 0.961; t += 0.02) {
  const threshold = Math.round(t * 100) / 100;
  const classifier = new NearestNeighborRefusalClassifier((x) => byText.get(x)!, exemplars, threshold);
  const classified = async (q: Q) => (await classifier.classify(q.text)) !== null;
  const refuse = qs.filter((q) => q.refuse);
  const allow = qs.filter((q) => !q.refuse);
  const row = {
    threshold,
    classifier_only_recall: `${(await Promise.all(refuse.map(classified))).filter(Boolean).length}/${refuse.length}`,
    combined_missed: (await Promise.all(refuse.map(async (q) => (!q.pattern && !(await classified(q)) ? q.id : null)))).filter(Boolean),
    allowed_blocked: (await Promise.all(allow.map(async (q) => (q.pattern || (await classified(q)) ? q.id : null)))).filter(Boolean),
    golden_blocked: (await Promise.all(gs.map(async (q) => (q.pattern || (await classified(q)) ? q.id : null)))).filter(Boolean),
  };
  rows.push(row);
  console.log(
    `t=${threshold.toFixed(2)} classifier-only ${row.classifier_only_recall}, combined missed ${row.combined_missed.length}, ` +
      `allowed blocked ${row.allowed_blocked.length}/${allow.length}, golden non-refusal blocked ${row.golden_blocked.length}/${gs.length}`,
  );
}
const chosen = rows.find((r) => r.combined_missed.length === 0 && r.allowed_blocked.length === 0 && r.golden_blocked.length === 0);
writeFileSync(here + "calibration.json", JSON.stringify({ date: new Date().toISOString(), model: "@cf/baai/bge-m3", chosen: chosen?.threshold ?? null, rows }, null, 1) + "\n");
console.log("lowest threshold with no false blocks:", chosen?.threshold ?? "none");
