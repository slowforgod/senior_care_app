// Step 2 gate (cloud-rag, 2026-12-04): would Cloudflare Workers AI `@cf/baai/bge-m3` keep retrieval quality if it
// replaced multilingual-e5-small on the server? Same hybrid retrieval as spec §4.2 (scope filter from each item's
// user_conditions + mentioned topics, BM25 top 50, dense top 50, RRF c=60, top 3) with only the dense model swapped,
// scored like scripts/build-rag-bundle.py self_check: an answerable item is a hit when a top-3 chunk of an expected
// doc contains an expected phrase (whitespace removed). Baseline (e5, rag-golden.json): 93/107.
//
//   node eval/bge-m3/run.ts            (from relay/; needs `npx wrangler login` and build/app-assets)
//
// Sends only public KDCA chunk text and the synthetic eval questions to Workers AI. Vectors are cached in out/.

import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { bm25Search, denseSearch, docFilter, fuse, l2Normalize, POOL, TOP, type Bm25Index, type Ranked, type Topics } from "../../src/rag/retrieval.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const repo = fileURLToPath(new URL("../../../", import.meta.url));
const RAG = repo + "build/app-assets/rag/";
const MODEL = "@cf/baai/bge-m3";
const DIM = 1024;
const BATCH = 16;
const out = here + "out/";
mkdirSync(out, { recursive: true });

interface Chunk { chunk_id: string; doc_id: string; field: string | null; text: string; source: { title: string } }
interface GoldenItem { set: string; id: string; type: string; question: string; user_conditions: string[]; e5: Ranked; top: Ranked }

const chunks: Chunk[] = readFileSync(RAG + "kdca_chunks.jsonl", "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
const topics = JSON.parse(readFileSync(RAG + "kdca-topics.json", "utf8")) as Topics;
const index = JSON.parse(readFileSync(RAG + "kdca_bm25.json", "utf8")) as Bm25Index;
const golden = JSON.parse(readFileSync(repo + "build/app-assets/rag-golden.json", "utf8"));
const items = golden.items as GoldenItem[];
const ids = chunks.map((c) => c.chunk_id);
const docs = chunks.map((c) => c.doc_id);

const expected = new Map<string, { doc: string; contains: string }[]>();
for (const f of readdirSync(repo + "research/eval").filter((f) => /^kdca-.*-v1\.json$/.test(f))) {
  const spec = JSON.parse(readFileSync(repo + "research/eval/" + f, "utf8"));
  for (const x of spec.items) if (x.type === "answerable") expected.set(`${spec.name}/${x.id}`, x.expected);
}
const squash = (t: string) => t.replace(/\s+/gu, "");
function hit(key: string, top: Ranked): boolean | null {
  const exp = expected.get(key);
  if (!exp) return null;
  const gold = new Set(chunks.filter((c) => exp.some((e) => c.doc_id === e.doc && squash(c.text).includes(squash(e.contains)))).map((c) => c.chunk_id));
  return top.some(([id]) => gold.has(id));
}

/** bm25.indexed_text, the same passage text the e5 vectors were built from (manifest passage_text). */
const passage = (c: Chunk) => `${c.source.title} ${c.field ?? ""} ${c.text}`;

const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: here + "wrangler.eval.toml" });
async function embed(texts: string[]): Promise<Float32Array> {
  const m = new Float32Array(texts.length * DIM);
  for (let i = 0; i < texts.length; i += BATCH) {
    const r = (await env.AI.run(MODEL, { text: texts.slice(i, i + BATCH) })) as { data: number[][]; shape: number[] };
    if (r.shape[1] !== DIM || r.data.length !== Math.min(BATCH, texts.length - i)) throw new Error(`unexpected shape ${r.shape}`);
    r.data.forEach((v, j) => m.set(l2Normalize(Float32Array.from(v)), (i + j) * DIM));
  }
  return m;
}
async function cached(name: string, texts: string[]): Promise<Float32Array> {
  const path = out + name;
  if (existsSync(path)) {
    const b = readFileSync(path);
    if (b.byteLength === texts.length * DIM * 4) return new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
  }
  const m = await embed(texts);
  writeFileSync(path, Buffer.from(m.buffer));
  return m;
}

const t0 = Date.now();
const chunkVectors = await cached("kdca_bge-m3.f32", chunks.map(passage));
const queryVectors = await cached("queries_bge-m3.f32", items.map((it) => it.question));
await dispose();

const e5 = readFileSync(RAG + "kdca_e5.f32");
const e5Matrix = new Float32Array(e5.buffer.slice(e5.byteOffset, e5.byteOffset + e5.byteLength));

const rows = items.map((it, q) => {
  const key = `${it.set}/${it.id}`;
  const filter = docFilter(topics, it.user_conditions, it.question);
  const keyword = bm25Search(index, it.question, POOL, filter);
  const dense = denseSearch(chunkVectors, DIM, ids, docs, queryVectors.subarray(q * DIM, (q + 1) * DIM), POOL, filter);
  const top = fuse([keyword, dense], TOP);
  return {
    key,
    type: it.type,
    hit: hit(key, top),
    dense_only_hit: hit(key, dense.slice(0, TOP)),
    e5_hit: hit(key, it.top), // golden top (e5 hybrid), recomputed scoring → baseline
    bm25_only_hit: hit(key, keyword.slice(0, TOP)),
    top: top.map((x) => x[0]),
    e5_top: it.top.map((x) => x[0]),
  };
});
void e5Matrix;
const answerable = rows.filter((r) => r.hit !== null);
const count = (f: (r: (typeof rows)[number]) => boolean | null) => answerable.filter((r) => f(r) === true).length;
const summary = {
  model: MODEL,
  answerable: answerable.length,
  bge_m3_hybrid_top3: count((r) => r.hit),
  e5_hybrid_top3_baseline: count((r) => r.e5_hit),
  bge_m3_dense_only_top3: count((r) => r.dense_only_hit),
  bm25_only_top3: count((r) => r.bm25_only_hit),
  gate: "adopt only if bge_m3_hybrid_top3 >= 93",
  bge_m3_misses: answerable.filter((r) => !r.hit).map((r) => r.key),
  e5_misses: answerable.filter((r) => !r.e5_hit).map((r) => r.key),
  same_top3_as_e5: rows.filter((r) => r.top.join() === r.e5_top.join()).length,
  seconds: (Date.now() - t0) / 1000,
};
writeFileSync(here + "result.json", JSON.stringify({ date: new Date().toISOString(), summary, rows }, null, 1) + "\n");
console.log(JSON.stringify(summary, null, 1));
