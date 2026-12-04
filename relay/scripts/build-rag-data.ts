// Builds src/rag/data/rag-data.json + rag-vectors.bin, the server RAG bundle the Worker imports (committed, with SHA256SUMS):
// KDCA chunks, the BM25 index and topic map from build/app-assets/rag (the app's carefull-rag/1 bundle, unchanged),
// plus bge-m3 vectors for every chunk passage and every refusal-classifier exemplar, embedded with Workers AI.
//
//   node scripts/build-rag-data.ts     (from relay/; needs `npx wrangler login` and build/app-assets)
//
// Sends only public KDCA text and the rule-file exemplar sentences to Workers AI.

import { createHash } from "node:crypto";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { getPlatformProxy } from "wrangler";
import { bundledQaRules } from "../src/qa/rules.ts";
import { embed, EMBED_DIM, EMBED_MODEL } from "../src/rag/embed.ts";
import { RAG_DATA_FORMAT, passageText, type RagData } from "../src/rag/bundle.ts";

const relay = fileURLToPath(new URL("..", import.meta.url));
const RAG = `${relay}../build/app-assets/rag/`;
const read = (f: string) => readFileSync(RAG + f);
const sha = (b: Buffer) => createHash("sha256").update(b).digest("hex");

const manifest = JSON.parse(read("manifest.json").toString("utf8"));
for (const key of ["chunks", "bm25", "topics"] as const) {
  if (sha(read(manifest.files[key])) !== manifest.sha256[key]) throw new Error(`${key} does not match manifest.json`);
}
const chunks = read(manifest.files.chunks).toString("utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
const rules = await bundledQaRules();

const { env, dispose } = await getPlatformProxy<{ AI: Ai }>({ configPath: `${relay}eval/bge-m3/wrangler.eval.toml` });
async function embedAll(texts: string[]): Promise<Float32Array> {
  const out = new Float32Array(texts.length * EMBED_DIM);
  for (let i = 0; i < texts.length; i += 16) (await embed(env.AI as never, texts.slice(i, i + 16))).forEach((v, j) => out.set(v, (i + j) * EMBED_DIM));
  return out;
}
const vectors = await embedAll(chunks.map(passageText));
const exemplarVectors = await embedAll(rules.exemplars.map((e) => e.text));
await dispose();

const bin = Buffer.concat([Buffer.from(vectors.buffer), Buffer.from(exemplarVectors.buffer)]);
const data: RagData = {
  format: RAG_DATA_FORMAT,
  built: new Date().toISOString(),
  model: EMBED_MODEL,
  dim: EMBED_DIM,
  source_sha256: { chunks: manifest.sha256.chunks, bm25: manifest.sha256.bm25, topics: manifest.sha256.topics },
  retrieval: manifest.retrieval,
  rules_version: rules.version,
  chunks: chunks.map((c: Record<string, unknown>) => ({ chunk_id: c.chunk_id, doc_id: c.doc_id, field: c.field ?? null, text: c.text, source: c.source })) as RagData["chunks"],
  bm25: JSON.parse(read(manifest.files.bm25).toString("utf8")),
  topics: JSON.parse(read(manifest.files.topics).toString("utf8")),
  vectors_sha256: sha(bin),
  exemplars: rules.exemplars.map((e) => ({ type: e.type })),
};
mkdirSync(`${relay}src/rag/data`, { recursive: true });
const json = JSON.stringify(data);
writeFileSync(`${relay}src/rag/data/rag-data.json`, json);
writeFileSync(`${relay}src/rag/data/rag-vectors.bin`, bin);
const sums = [["rag-data.json", Buffer.from(json)], ["rag-vectors.bin", bin]] as const;
writeFileSync(`${relay}src/rag/data/SHA256SUMS`, sums.map(([f, b]) => `${sha(b)}  ${f}\n`).join(""));
console.log(
  `rag-data.json ${(json.length / 1e6).toFixed(2)} MB + rag-vectors.bin ${(bin.length / 1e6).toFixed(2)} MB: ` +
    `${chunks.length} chunks, ${rules.exemplars.length} exemplars, vectors sha256 ${data.vectors_sha256}`,
);
