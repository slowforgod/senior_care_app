// Re-score (2026-12-14): the 107 answerable eval questions against the bundle the server ships (src/rag/data), under
// the server's current scope rule — user conditions are no longer sent (2026-12-08), so only conditions named in the
// question narrow the search — next to the 2026-12-04 scope (each set's user_conditions + named conditions).
// Same scoring as run.ts: a hit when a top-3 chunk of an expected doc contains an expected phrase (whitespace removed).
//
//   node eval/bge-m3/rescope.ts     (from relay/; needs `npx wrangler login`)
//
// Sends only the synthetic eval questions to Workers AI; chunk vectors come from src/rag/data/rag-vectors.bin.

import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { bm25Search, denseSearch, docFilter, fuse, l2Normalize, POOL, TOP, type Ranked } from "../../src/rag/retrieval.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const repo = fileURLToPath(new URL("../../../", import.meta.url));
const data = JSON.parse(readFileSync(repo + "relay/src/rag/data/rag-data.json", "utf8"));
const bin = readFileSync(repo + "relay/src/rag/data/rag-vectors.bin");
const DIM = data.dim as number;
const chunks = data.chunks as { chunk_id: string; doc_id: string; text: string }[];
const vectors = new Float32Array(bin.buffer.slice(bin.byteOffset, bin.byteOffset + chunks.length * DIM * 4));
const ids = chunks.map((c) => c.chunk_id);
const docs = chunks.map((c) => c.doc_id);
const out = here + "out/";
mkdirSync(out, { recursive: true });

interface Item { key: string; question: string; userConditions: string[]; expected: { doc: string; contains: string }[] }
const items: Item[] = [];
for (const f of readdirSync(repo + "research/eval").filter((f) => /^kdca-.*-v1\.json$/.test(f)).sort()) {
  const spec = JSON.parse(readFileSync(repo + "research/eval/" + f, "utf8"));
  for (const x of spec.items) {
    if (x.type === "answerable") items.push({ key: `${spec.name}/${x.id}`, question: x.question, userConditions: spec.user_conditions ?? [], expected: x.expected });
  }
}

const squash = (t: string) => t.replace(/\s+/gu, "");
function hit(it: Item, top: Ranked): boolean {
  const gold = new Set(chunks.filter((c) => it.expected.some((e) => c.doc_id === e.doc && squash(c.text).includes(squash(e.contains)))).map((c) => c.chunk_id));
  return top.slice(0, TOP).some(([id]) => gold.has(id));
}

const cache = out + "rescope_queries_bge-m3.f32";
let queries: Float32Array;
if (existsSync(cache) && readFileSync(cache).byteLength === items.length * DIM * 4) {
  const b = readFileSync(cache);
  queries = new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
} else {
  const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: here + "wrangler.eval.toml" });
  queries = new Float32Array(items.length * DIM);
  for (let i = 0; i < items.length; i += 16) {
    const batch = items.slice(i, i + 16).map((x) => x.question);
    const r = (await env.AI.run(data.model, { text: batch })) as { data: number[][]; shape: number[] };
    if (r.shape[1] !== DIM || r.data.length !== batch.length) throw new Error(`unexpected shape ${r.shape}`);
    r.data.forEach((v, j) => queries.set(l2Normalize(Float32Array.from(v)), (i + j) * DIM));
  }
  await dispose();
  writeFileSync(cache, Buffer.from(queries.buffer));
}

const rows = items.map((it, q) => {
  const qv = queries.subarray(q * DIM, (q + 1) * DIM);
  const run = (conditions: string[]) => {
    const filter = docFilter(data.topics, conditions, it.question);
    const dense = denseSearch(vectors, DIM, ids, docs, qv, POOL, filter);
    const keyword = bm25Search(data.bm25, it.question, POOL, filter);
    return { dense: dense.slice(0, TOP), hybrid: fuse([keyword, dense], TOP), keyword: keyword.slice(0, TOP) };
  };
  const now = run([]);
  const then = run(it.userConditions);
  return {
    key: it.key,
    question: it.question,
    now_dense: hit(it, now.dense),
    now_hybrid: hit(it, now.hybrid),
    now_keyword: hit(it, now.keyword),
    then_dense: hit(it, then.dense),
    then_hybrid: hit(it, then.hybrid),
    now_dense_top: now.dense.map((x) => x[0]),
  };
});
const count = (k: keyof (typeof rows)[number]) => rows.filter((r) => r[k] === true).length;
const summary = {
  answerable: rows.length,
  server_now_dense: count("now_dense"),
  server_now_hybrid: count("now_hybrid"),
  server_now_keyword_only: count("now_keyword"),
  scope_20261204_dense: count("then_dense"),
  scope_20261204_hybrid: count("then_hybrid"),
  now_dense_misses: rows.filter((r) => !r.now_dense).map((r) => r.key),
  lost_vs_20261204: rows.filter((r) => r.then_dense && !r.now_dense).map((r) => r.key),
};
writeFileSync(out + "rescope-result.json", JSON.stringify({ date: new Date().toISOString(), summary, rows }, null, 1) + "\n");
console.log(JSON.stringify(summary, null, 1));
