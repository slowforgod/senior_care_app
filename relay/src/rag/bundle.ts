// The server RAG bundle (src/rag/data/rag-data.json, built by scripts/build-rag-data.ts) and S8 on top of it:
// scope + v1 enabled-topic filter → BM25 top 50 and bge-m3 top 50 → RRF top 3 (spec §4.2, Kotlin Retriever.kt).

import { bm25Search, denseSearch, docFilter, fuse, POOL, TOP, type Bm25Index, type DocFilter, type Ranked, type Topics } from "./retrieval.ts";
import type { RefusalType } from "../qa/types.ts";
import type { EmbeddedExemplar } from "../qa/refusal.ts";

export const RAG_DATA_FORMAT = "carefull-relay-rag/1";
/**
 * The on-device app's v1 filter (Kotlin Retriever.V1_ENABLED_TOPICS). The server does not use it any more: every topic in
 * the bundle is searchable (2026-12-07, 현: health questions are allowed for conditions the user did not pick).
 */
export const V1_ENABLED_TOPICS: ReadonlySet<string> = new Set(["hypertension"]);

export interface ChunkSource {
  readonly publisher: string;
  readonly portal?: string;
  readonly title: string;
  readonly url?: string;
  readonly updated?: string | null;
  readonly retrieved?: string;
  readonly license: string;
}

export interface RagChunk {
  readonly chunk_id: string;
  readonly doc_id: string;
  readonly field: string | null;
  readonly text: string;
  readonly source: ChunkSource;
}

export interface RagData {
  readonly format: string;
  readonly built: string;
  readonly model: string;
  readonly dim: number;
  readonly source_sha256: Readonly<Record<string, string>>;
  readonly retrieval: unknown;
  /** QaRules.version the exemplars were embedded from; the classifier is used only when it still matches. */
  readonly rules_version: string;
  readonly chunks: readonly RagChunk[];
  readonly bm25: Bm25Index;
  readonly topics: Topics;
  /**
   * The vectors live in rag-vectors.bin (float32 LE, L2-normalised): `chunks.length` chunk rows in chunk order, then
   * one row per exemplar. A .bin module is an ArrayBuffer in the Worker (wrangler's default Data rule), no decoding.
   */
  readonly vectors_sha256: string;
  readonly exemplars: readonly { readonly type: RefusalType | null }[];
}

/** bm25.indexed_text: title + section + body, the passage text the vectors are built from (manifest passage_text). */
export function passageText(c: { source: { title: string }; field?: string | null; text: string }): string {
  return `${c.source.title} ${c.field ?? ""} ${c.text}`;
}

/** One retrieved chunk as the prompt, the output check and the app's source label need it. */
export interface Retrieved {
  readonly chunkId: string;
  readonly docId: string;
  readonly rank: number;
  readonly score: number;
  readonly text: string;
  readonly source: { readonly publisher: string; readonly title: string; readonly field: string | null; readonly updated: string | null; readonly url: string | null; readonly license: string };
}

/**
 * How S8 ranks chunks. "hybrid" (default): BM25 + bge-m3, RRF (step-2 gate 96/107). "dense": bge-m3 only (103/107
 * in the same evaluation). 현 has not chosen yet (2026-12-04), so it is the Worker var RETRIEVAL_MODE, unset = hybrid.
 */
export type RetrievalMode = "hybrid" | "dense";

/** RETRIEVAL_MODE → mode; unset or "" is hybrid; anything else is a misconfiguration (null). */
export function retrievalMode(value: string | undefined): RetrievalMode | null {
  if (value === undefined || value === "" || value === "hybrid") return "hybrid";
  if (value === "dense") return "dense";
  return null;
}

export class RagBundle {
  readonly data: RagData;
  readonly vectors: Float32Array;
  readonly exemplars: readonly EmbeddedExemplar[];
  readonly topicKeywords: ReadonlyMap<string, readonly string[]>;
  private readonly chunkIds: readonly string[];
  private readonly docIds: readonly string[];
  private readonly byId: ReadonlyMap<string, RagChunk>;
  private readonly enabledTopics: ReadonlySet<string> | null;

  constructor(data: RagData, vectors: ArrayBuffer, enabledTopics: ReadonlySet<string> | null = null) {
    if (data.format !== RAG_DATA_FORMAT) throw new Error("rag data format");
    const rows = data.chunks.length + data.exemplars.length;
    if (vectors.byteLength !== rows * data.dim * 4) throw new Error("rag vectors do not match chunks and exemplars");
    const all = new Float32Array(vectors);
    this.vectors = all.subarray(0, data.chunks.length * data.dim);
    for (const t of enabledTopics ?? []) if (!(t in data.topics.topics)) throw new Error(`unknown topic ${t}`);
    this.data = data;
    const base = data.chunks.length * data.dim;
    this.exemplars = data.exemplars.map((e, i) => ({ type: e.type, vector: all.subarray(base + i * data.dim, base + (i + 1) * data.dim) }));
    this.chunkIds = data.chunks.map((c) => c.chunk_id);
    this.docIds = data.chunks.map((c) => c.doc_id);
    this.byId = new Map(data.chunks.map((c) => [c.chunk_id, c]));
    this.topicKeywords = new Map(Object.entries(data.topics.topics).map(([code, t]) => [code, [...t.keywords]]));
    this.enabledTopics = enabledTopics;
  }

  /** Scope ∩ enabled topics (Kotlin Retriever.keywordStage). Unmapped documents stay searchable. */
  filter(question: string, userConditions: readonly string[]): DocFilter {
    const scope = docFilter(this.data.topics, userConditions, question);
    const on = this.enabledTopics;
    const docs = this.data.topics.documents;
    const enabled: DocFilter = on === null ? null : (doc) => (Object.hasOwn(docs, doc) ? docs[doc].some((t) => on.has(t)) : true);
    if (scope === null) return enabled;
    if (enabled === null) return scope;
    return (doc) => scope(doc) && enabled(doc);
  }

  keyword(question: string, userConditions: readonly string[]): Ranked {
    return bm25Search(this.data.bm25, question, POOL, this.filter(question, userConditions));
  }

  dense(query: Float32Array, filter: DocFilter): Ranked {
    if (query.length !== this.data.dim) throw new Error("query dimension");
    return denseSearch(this.vectors, this.data.dim, this.chunkIds, this.docIds, query, POOL, filter);
  }

  /** S8: top 3 chunks for the S4 question. `query` is its bge-m3 vector. */
  search(question: string, userConditions: readonly string[], query: Float32Array, mode: RetrievalMode = "hybrid"): Retrieved[] {
    const filter = this.filter(question, userConditions);
    const top =
      mode === "dense"
        ? this.dense(query, filter).slice(0, TOP)
        : fuse([bm25Search(this.data.bm25, question, POOL, filter), this.dense(query, filter)], TOP);
    return top.map(([id, score], i) => {
      const c = this.byId.get(id)!;
      return {
        chunkId: c.chunk_id,
        docId: c.doc_id,
        rank: i + 1,
        score,
        text: c.text,
        source: {
          publisher: c.source.publisher,
          title: c.source.title,
          field: c.field,
          updated: c.source.updated ?? null,
          url: c.source.url ?? null,
          license: c.source.license,
        },
      };
    });
  }
}
