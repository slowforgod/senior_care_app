// The built server bundle (src/rag/data, scripts/build-rag-data.ts) against rag-golden.json. Skipped when the
// git-ignored bundle or build/app-assets is missing.
//  - BM25, scope and the Worker's filter path reproduce the Python golden for all 138 questions (topic filter off)
//  - with bge-m3 query vectors (eval/bge-m3/out cache from run.ts) the Worker search keeps the step-2 gate: top-3
//    hits ≥ 93/107 (2026-12-04: 96)
//  - exemplar vectors belong to the current qa-rules and the bundle's chunks match build/app-assets

import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { bundledQaRules } from "../src/qa/rules.ts";
import { RagBundle, type RagData } from "../src/rag/bundle.ts";
import { EMBED_DIM, EMBED_MODEL } from "../src/rag/embed.ts";
import type { Ranked } from "../src/rag/retrieval.ts";

const relay = fileURLToPath(new URL("../", import.meta.url));
const repo = relay + "../";
const DATA = relay + "src/rag/data/";
const GOLDEN = repo + "build/app-assets/rag-golden.json";
const QUERIES = relay + "eval/bge-m3/out/queries_bge-m3.f32";
const missing = !existsSync(DATA + "rag-data.json") ? "rag-data.json not built" : !existsSync(GOLDEN) ? "build/app-assets missing" : false;

function load(enabled: ReadonlySet<string> | null) {
  const data = JSON.parse(readFileSync(DATA + "rag-data.json", "utf8")) as RagData;
  const bin = readFileSync(DATA + "rag-vectors.bin");
  return { data, bin, rag: new RagBundle(data, bin.buffer.slice(bin.byteOffset, bin.byteOffset + bin.byteLength), enabled) };
}

interface Item { set: string; id: string; type: string; question: string; user_conditions: string[]; bm25: Ranked }

test("server bundle: provenance and exemplars", { skip: missing }, async () => {
  const { data, bin } = load(null);
  assert.equal(data.model, EMBED_MODEL);
  assert.equal(data.dim, EMBED_DIM);
  assert.equal(createHash("sha256").update(bin).digest("hex"), data.vectors_sha256);
  const manifest = JSON.parse(readFileSync(repo + "build/app-assets/rag/manifest.json", "utf8"));
  for (const key of ["chunks", "bm25", "topics"]) assert.equal(data.source_sha256[key], manifest.sha256[key], key);
  const rules = await bundledQaRules();
  assert.equal(data.rules_version, rules.version, "rebuild with scripts/build-rag-data.ts after a qa-rules change");
  assert.deepEqual(data.exemplars.map((e) => e.type), rules.exemplars.map((e) => e.type));
});

test("server bundle: keyword stage matches the Python golden (138 questions)", { skip: missing }, () => {
  const { rag } = load(null);
  const items = JSON.parse(readFileSync(GOLDEN, "utf8")).items as Item[];
  for (const it of items) {
    const got = rag.keyword(it.question, it.user_conditions);
    assert.deepEqual(got.map((x) => x[0]), it.bm25.map((x) => x[0]), `${it.set}/${it.id}`);
    got.forEach(([, s], i) => assert.ok(Math.abs(s - it.bm25[i][1]) <= 1e-3));
  }
});

test("server bundle: Worker search keeps the bge-m3 gate (top-3 hits ≥ 93/107)", { skip: missing || (!existsSync(QUERIES) && "eval/bge-m3/out cache missing (run eval/bge-m3/run.ts)") }, (t) => {
  const { rag, data } = load(null);
  const items = JSON.parse(readFileSync(GOLDEN, "utf8")).items as Item[];
  const q = readFileSync(QUERIES);
  const queries = new Float32Array(q.buffer.slice(q.byteOffset, q.byteOffset + q.byteLength));
  assert.equal(queries.length, items.length * EMBED_DIM);
  const expected = new Map<string, { doc: string; contains: string }[]>();
  for (const f of readdirSync(repo + "research/eval").filter((f) => /^kdca-.*-v1\.json$/.test(f))) {
    const spec = JSON.parse(readFileSync(repo + "research/eval/" + f, "utf8"));
    for (const x of spec.items) if (x.type === "answerable") expected.set(`${spec.name}/${x.id}`, x.expected);
  }
  const squash = (s: string) => s.replace(/\s+/gu, "");
  let hits = 0;
  let total = 0;
  items.forEach((it, i) => {
    const exp = expected.get(`${it.set}/${it.id}`);
    if (!exp) return;
    total++;
    const top = rag.search(it.question, it.user_conditions, queries.subarray(i * EMBED_DIM, (i + 1) * EMBED_DIM));
    const gold = (c: { chunk_id: string; doc_id: string; text: string }) => exp.some((e) => c.doc_id === e.doc && squash(c.text).includes(squash(e.contains)));
    if (top.some((r) => gold(data.chunks.find((c) => c.chunk_id === r.chunkId)!))) hits++;
  });
  t.diagnostic(`bge-m3 top-3 hits ${hits}/${total}`);
  assert.equal(total, 107);
  assert.ok(hits >= 93, `${hits}/107`);
});
