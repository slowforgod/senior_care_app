// The retrieval port (src/rag/retrieval.ts) against the Python reference traces in build/app-assets/rag-golden.json
// (spec §4.4): BM25 top 50 exact order with score diff ≤ 1e-3, mentioned/allowed docs exact, RRF of the golden lists
// reproduces golden `top` exactly, and dense search over the bundle e5 vectors with the golden query vector matches
// the golden e5 list under the 1+4 rule (swaps only between hits whose scores differ ≤ 2e-4). Skipped without assets.

import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { allowedDocs, bm25Search, bm25Tokenize, denseSearch, docFilter, fuse, mentioned, POOL, type Bm25Index, type Ranked, type Topics } from "../src/rag/retrieval.ts";

const repo = fileURLToPath(new URL("../../", import.meta.url));
const RAG = repo + "build/app-assets/rag/";
const GOLDEN = repo + "build/app-assets/rag-golden.json";
const skip = existsSync(GOLDEN) ? false : "build/app-assets missing";

/** Golden field as JSON (kept as a function so the call sites read like the Python trace keys). */
function pyRepr<T>(v: unknown): T {
  return v as T;
}

interface Item {
  set: string;
  id: string;
  question: string;
  user_conditions: string[];
  mentioned: string[];
  allowed_docs: string[] | null;
  bm25_terms: string[];
  bm25: Ranked;
  query_vector: number[];
  e5: Ranked;
  top: Ranked;
}

function sameRanked(actual: Ranked, expected: Ranked, eps = 1e-3) {
  assert.deepEqual(actual.map((x) => x[0]), expected.map((x) => x[0]));
  const ref = new Map(expected);
  for (const [id, s] of actual) assert.ok(Math.abs(s - ref.get(id)!) <= eps, `${id} ${s} vs ${ref.get(id)}`);
}

/** spec §4.4 1+4: order may differ only among hits whose reference scores are within 2e-4. */
function near(expected: Ranked, actual: Ranked, eps = 2e-4): boolean {
  if (expected.length !== actual.length) return false;
  const d = new Map(expected);
  return expected.every(([, sa], i) => {
    const [bi, sb] = actual[i];
    const ref = d.get(bi) ?? sb;
    return Math.abs(ref - sa) <= eps && !(d.has(bi) && Math.abs(sb - d.get(bi)!) > 1e-3);
  });
}

test("retrieval port reproduces the Python golden traces", { skip }, () => {
  const items = (JSON.parse(readFileSync(GOLDEN, "utf8")).items as Item[]);
  const topics = JSON.parse(readFileSync(RAG + "kdca-topics.json", "utf8")) as Topics;
  const index = JSON.parse(readFileSync(RAG + "kdca_bm25.json", "utf8")) as Bm25Index;
  const chunks = readFileSync(RAG + "kdca_chunks.jsonl", "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
  const buf = readFileSync(RAG + "kdca_e5.f32");
  const matrix = new Float32Array(buf.buffer, buf.byteOffset, buf.byteLength / 4);
  const ids = chunks.map((c: { chunk_id: string }) => c.chunk_id);
  const docs = chunks.map((c: { doc_id: string }) => c.doc_id);
  assert.equal(items.length, 138);
  let strictE5 = 0;
  for (const it of items) {
    const label = `${it.set}/${it.id}`;
    const conditions = pyRepr<string[]>(it.user_conditions);
    assert.deepEqual(bm25Tokenize(it.question), pyRepr(it.bm25_terms), label);
    assert.deepEqual([...mentioned(topics, it.question)].sort(), pyRepr(it.mentioned), label);
    const allowed = allowedDocs(topics, conditions, it.question);
    assert.deepEqual(allowed === null ? null : [...allowed].sort(), pyRepr(it.allowed_docs), label);
    const filter = docFilter(topics, conditions, it.question);
    const keyword = bm25Search(index, it.question, POOL, filter);
    sameRanked(keyword, pyRepr(it.bm25));
    sameRanked(fuse([pyRepr(it.bm25), pyRepr(it.e5)], 3), pyRepr(it.top), 0);
    const vector = denseSearch(matrix, 384, ids, docs, Float32Array.from(pyRepr<number[]>(it.query_vector)), POOL, filter);
    assert.ok(near(pyRepr(it.e5), vector), label);
    if (vector.map((x) => x[0]).join() === pyRepr<Ranked>(it.e5).map((x) => x[0]).join()) strictE5++;
  }
  // query_vector is stored rounded to 6 decimals, so strict e5 order is reported, not required
  assert.ok(strictE5 >= 130, `strict e5 order ${strictE5}/138`);
});
