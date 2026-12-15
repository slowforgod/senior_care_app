// Experiment (2026-12-14): numbered-item chunks (src/rag/data, 353 chunks) embedded with the headings above them
// (bracket title, parent numbered items) prepended to the passage — embedding input only, chunk text unchanged.
// Contexts come from out/heading-contexts.json (computed from the chunker). Scores the 107 answerable questions with
// dense search under the current server scope and the 2026-12-04 scope, like rescope.ts.
//
//   node eval/bge-m3/heading-context.ts     (from relay/, after rescope.ts cached the query vectors)
//
// Sends only public KDCA chunk text to Workers AI.

import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { denseSearch, docFilter, l2Normalize, POOL, TOP, type Ranked } from "../../src/rag/retrieval.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const repo = fileURLToPath(new URL("../../../", import.meta.url));
const out = here + "out/";
const data = JSON.parse(readFileSync(repo + "relay/src/rag/data/rag-data.json", "utf8"));
const bin = readFileSync(repo + "relay/src/rag/data/rag-vectors.bin");
const DIM = data.dim as number;
type Chunk = { chunk_id: string; doc_id: string; field: string | null; text: string; source: { title: string } };
const chunks = data.chunks as Chunk[];
const base = new Float32Array(bin.buffer.slice(bin.byteOffset, bin.byteOffset + chunks.length * DIM * 4));
const ctx = JSON.parse(readFileSync(out + "heading-contexts.json", "utf8")) as Record<string, string>;
if (chunks.some((c) => !(c.chunk_id in ctx))) throw new Error("contexts do not match rag-data.json");
const todo = chunks.map((c, i) => ({ c, i })).filter((x) => ctx[x.c.chunk_id]);

const cache = out + "heading-context_bge-m3.f32";
let fresh: Float32Array;
if (existsSync(cache) && readFileSync(cache).byteLength === todo.length * DIM * 4) {
  const b = readFileSync(cache);
  fresh = new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
} else {
  const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: here + "wrangler.eval.toml" });
  fresh = new Float32Array(todo.length * DIM);
  for (let i = 0; i < todo.length; i += 16) {
    const batch = todo.slice(i, i + 16).map(({ c }) => `${c.source.title} ${c.field ?? ""} ${ctx[c.chunk_id]} ${c.text}`);
    const r = (await env.AI.run(data.model, { text: batch })) as { data: number[][]; shape: number[] };
    if (r.shape[1] !== DIM || r.data.length !== batch.length) throw new Error(`unexpected shape ${r.shape}`);
    r.data.forEach((v, j) => fresh.set(l2Normalize(Float32Array.from(v)), (i + j) * DIM));
  }
  await dispose();
  writeFileSync(cache, Buffer.from(fresh.buffer));
}
const withCtx = Float32Array.from(base);
todo.forEach((x, k) => withCtx.set(fresh.subarray(k * DIM, (k + 1) * DIM), x.i * DIM));

interface Item { key: string; question: string; userConditions: string[]; expected: { doc: string; contains: string }[] }
const items: Item[] = [];
for (const f of readdirSync(repo + "research/eval").filter((f) => /^kdca-.*-v1\.json$/.test(f)).sort()) {
  const spec = JSON.parse(readFileSync(repo + "research/eval/" + f, "utf8"));
  for (const x of spec.items) if (x.type === "answerable") items.push({ key: `${spec.name}/${x.id}`, question: x.question, userConditions: spec.user_conditions ?? [], expected: x.expected });
}
const qb = readFileSync(out + "rescope_queries_bge-m3.f32");
const queries = new Float32Array(qb.buffer.slice(qb.byteOffset, qb.byteOffset + qb.byteLength));
const ids = chunks.map((c) => c.chunk_id), docs = chunks.map((c) => c.doc_id);
const squash = (t: string) => t.replace(/\s+/gu, "");
function run(vec: Float32Array, it: Item, q: Float32Array, conditions: string[]) {
  const top: Ranked = denseSearch(vec, DIM, ids, docs, q, POOL, docFilter(data.topics, conditions, it.question)).slice(0, TOP);
  const gold = new Set(chunks.filter((c) => it.expected.some((e) => c.doc_id === e.doc && squash(c.text).includes(squash(e.contains)))).map((c) => c.chunk_id));
  return { hit: top.some(([id]) => gold.has(id)), top: top.map((x) => x[0]) };
}
const rows = items.map((it, k) => {
  const q = queries.subarray(k * DIM, (k + 1) * DIM);
  const a = run(base, it, q, []), b = run(withCtx, it, q, []);
  return { key: it.key, question: it.question, plain_now: a.hit, ctx_now: b.hit, ctx_1204: run(withCtx, it, q, it.userConditions).hit, plain_top: a.top, ctx_top: b.top };
});
const n = (k: "plain_now" | "ctx_now" | "ctx_1204") => rows.filter((r) => r[k]).length;
const summary = {
  chunks: chunks.length, with_context: todo.length, answerable: items.length,
  numbered_plain_now: n("plain_now"), numbered_with_headings_now: n("ctx_now"), numbered_with_headings_1204: n("ctx_1204"),
  gained: rows.filter((r) => !r.plain_now && r.ctx_now).map((r) => r.key),
  lost: rows.filter((r) => r.plain_now && !r.ctx_now).map((r) => r.key),
  misses: rows.filter((r) => !r.ctx_now).map((r) => r.key),
};
writeFileSync(out + "heading-context-result.json", JSON.stringify({ date: new Date().toISOString(), summary, rows }, null, 1) + "\n");
console.log(JSON.stringify(summary, null, 1));
