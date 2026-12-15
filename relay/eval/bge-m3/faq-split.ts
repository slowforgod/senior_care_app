// Experiment (2026-12-14): does "one FAQ Q&A pair per chunk" retrieve better than today's packing (Q&A pairs joined up
// to 600 chars)? Splits every shipped chunk that holds two or more `Q.` pairs at the pair boundary (text unchanged),
// embeds only the new pieces with Workers AI, reuses the shipped vectors for every other chunk, and scores the 107
// answerable eval questions like rescope.ts (dense, current server scope and the 2026-12-04 scope).
//
//   node eval/bge-m3/faq-split.ts     (from relay/, after rescope.ts has cached the query vectors; needs `npx wrangler login`)
//
// Sends only public KDCA chunk text to Workers AI. Nothing under src/ is changed.

import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { denseSearch, docFilter, l2Normalize, POOL, TOP, type Ranked } from "../../src/rag/retrieval.ts";
import { passageText } from "../../src/rag/bundle.ts";

const here = fileURLToPath(new URL(".", import.meta.url));
const repo = fileURLToPath(new URL("../../../", import.meta.url));
const out = here + "out/";
const data = JSON.parse(readFileSync(repo + "relay/src/rag/data/rag-data.json", "utf8"));
const bin = readFileSync(repo + "relay/src/rag/data/rag-vectors.bin");
const DIM = data.dim as number;
type Chunk = { chunk_id: string; doc_id: string; field: string | null; text: string; source: { title: string } };
const base = data.chunks as Chunk[];
const baseVec = new Float32Array(bin.buffer.slice(bin.byteOffset, bin.byteOffset + base.length * DIM * 4));

const Q = /^Q\s*[.:)]\s*|^Q\s+/u;
function pairs(text: string): string[] {
  const out: string[] = [];
  for (const p of text.split("\n\n").filter((p) => p.trim())) {
    if (Q.test(p) || out.length === 0) out.push(p);
    else out[out.length - 1] += "\n\n" + p;
  }
  return out;
}

// Split chunks; keep the vector row of unchanged chunks, mark new pieces for embedding.
const chunks: Chunk[] = [];
const rows: (Float32Array | null)[] = [];
let split = 0;
base.forEach((c, i) => {
  const ps = pairs(c.text);
  if (ps.filter((p) => Q.test(p)).length >= 2) {
    split++;
    ps.forEach((p, j) => { chunks.push({ ...c, chunk_id: `${c.chunk_id}.${j + 1}`, text: p }); rows.push(null); });
  } else {
    chunks.push(c);
    rows.push(baseVec.subarray(i * DIM, (i + 1) * DIM));
  }
});
const todo = chunks.map((c, i) => ({ c, i })).filter((x) => rows[x.i] === null);

const cache = out + "faq-split_pieces_bge-m3.f32";
let pieceVec: Float32Array;
if (existsSync(cache) && readFileSync(cache).byteLength === todo.length * DIM * 4) {
  const b = readFileSync(cache);
  pieceVec = new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
} else {
  const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: here + "wrangler.eval.toml" });
  pieceVec = new Float32Array(todo.length * DIM);
  for (let i = 0; i < todo.length; i += 16) {
    const batch = todo.slice(i, i + 16).map((x) => passageText(x.c));
    const r = (await env.AI.run(data.model, { text: batch })) as { data: number[][]; shape: number[] };
    if (r.shape[1] !== DIM || r.data.length !== batch.length) throw new Error(`unexpected shape ${r.shape}`);
    r.data.forEach((v, j) => pieceVec.set(l2Normalize(Float32Array.from(v)), (i + j) * DIM));
  }
  await dispose();
  writeFileSync(cache, Buffer.from(pieceVec.buffer));
}
todo.forEach((x, k) => { rows[x.i] = pieceVec.subarray(k * DIM, (k + 1) * DIM); });
const vectors = new Float32Array(chunks.length * DIM);
rows.forEach((r, i) => vectors.set(r!, i * DIM));

// Eval items (same as rescope.ts) and the cached query vectors.
interface Item { key: string; question: string; userConditions: string[]; expected: { doc: string; contains: string }[] }
const items: Item[] = [];
for (const f of readdirSync(repo + "research/eval").filter((f) => /^kdca-.*-v1\.json$/.test(f)).sort()) {
  const spec = JSON.parse(readFileSync(repo + "research/eval/" + f, "utf8"));
  for (const x of spec.items) if (x.type === "answerable") items.push({ key: `${spec.name}/${x.id}`, question: x.question, userConditions: spec.user_conditions ?? [], expected: x.expected });
}
const qb = readFileSync(out + "rescope_queries_bge-m3.f32");
if (qb.byteLength !== items.length * DIM * 4) throw new Error("run rescope.ts first");
const queries = new Float32Array(qb.buffer.slice(qb.byteOffset, qb.byteOffset + qb.byteLength));

const squash = (t: string) => t.replace(/\s+/gu, "");
function score(set: Chunk[], vec: Float32Array, it: Item, q: Float32Array, conditions: string[]) {
  const ids = set.map((c) => c.chunk_id), docs = set.map((c) => c.doc_id);
  const top: Ranked = denseSearch(vec, DIM, ids, docs, q, POOL, docFilter(data.topics, conditions, it.question)).slice(0, TOP);
  const gold = new Set(set.filter((c) => it.expected.some((e) => c.doc_id === e.doc && squash(c.text).includes(squash(e.contains)))).map((c) => c.chunk_id));
  return { hit: top.some(([id]) => gold.has(id)), top: top.map((x) => x[0]) };
}
const result = items.map((it, k) => {
  const q = queries.subarray(k * DIM, (k + 1) * DIM);
  const before = score(base, baseVec, it, q, []);
  const after = score(chunks, vectors, it, q, []);
  return {
    key: it.key, question: it.question,
    before_now: before.hit, after_now: after.hit,
    before_1204: score(base, baseVec, it, q, it.userConditions).hit, after_1204: score(chunks, vectors, it, q, it.userConditions).hit,
    before_top: before.top, after_top: after.top,
  };
});
const n = (k: keyof (typeof result)[number]) => result.filter((r) => r[k] === true).length;
const summary = {
  chunks_before: base.length, chunks_after: chunks.length, split_chunks: split, new_pieces: todo.length,
  answerable: items.length,
  dense_now_before: n("before_now"), dense_now_after: n("after_now"),
  dense_1204_before: n("before_1204"), dense_1204_after: n("after_1204"),
  gained_now: result.filter((r) => !r.before_now && r.after_now).map((r) => r.key),
  lost_now: result.filter((r) => r.before_now && !r.after_now).map((r) => r.key),
  top3_changed_now: result.filter((r) => r.before_top.join() !== r.after_top.join()).length,
};
writeFileSync(out + "faq-split-result.json", JSON.stringify({ date: new Date().toISOString(), summary, result }, null, 1) + "\n");
console.log(JSON.stringify(summary, null, 1));
