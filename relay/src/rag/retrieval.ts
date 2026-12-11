// Port of scripts/content_ingest/{bm25,scope,dense,retrieve}.py (spec §4.2): scope filter, BM25 top 50 over the
// prebuilt index, dense top 50 over precomputed chunk vectors, reciprocal rank fusion (c = 60) → top 3.
// Python is the reference; tie-breaks and rounding follow it (golden `tie_break`).

export const POOL = 50;
export const TOP = 3;
export const RRF_C = 60;

/** Python `round(x, n)` for the positive scores used here (exact halfway ties are not reachable in practice). */
export function pyRound(x: number, digits: number): number {
  return Number(x.toFixed(digits));
}

export type Ranked = readonly (readonly [chunkId: string, score: number])[];

// ---- scope.py ----

export interface Topics {
  /** `label` (e.g. "고혈압") names the condition in the family topic line (src/family.ts topicLine). */
  readonly topics: Readonly<Record<string, { readonly keywords: readonly string[]; readonly label?: string }>>;
  readonly documents: Readonly<Record<string, readonly string[]>>;
}

export function mentioned(config: Topics, question: string): Set<string> {
  const text = (question ?? "").normalize("NFC");
  const out = new Set<string>();
  for (const [code, topic] of Object.entries(config.topics)) if (topic.keywords.some((w) => text.includes(w))) out.add(code);
  return out;
}

/** Set of doc ids to search, or null for no restriction. */
export function allowedDocs(config: Topics, userTopics: readonly string[], question: string): Set<string> | null {
  const unknown = userTopics.filter((t) => !(t in config.topics));
  if (unknown.length > 0) throw new Error(`unknown topic codes: ${[...new Set(unknown)].sort().join(", ")}`);
  const wanted = new Set([...userTopics, ...mentioned(config, question)]);
  if (wanted.size === 0) return null;
  const out = new Set<string>();
  for (const [doc, topics] of Object.entries(config.documents)) if (topics.some((t) => wanted.has(t))) out.add(doc);
  return out;
}

export type DocFilter = ((docId: string) => boolean) | null;

/** Docs in the allowed set, plus docs without a topic mapping (always searchable). */
export function docFilter(config: Topics, userTopics: readonly string[], question: string): DocFilter {
  const allowed = allowedDocs(config, userTopics, question);
  if (allowed === null) return null;
  return (docId) => allowed.has(docId) || !(docId in config.documents);
}

// ---- bm25.py ----

const RUN = /[가-힣]+|[a-z0-9]+(?:\.[0-9]+)?/gu;

export function bm25Tokenize(text: string): string[] {
  const lowered = (text ?? "").normalize("NFC").toLowerCase();
  const tokens: string[] = [];
  for (const [run] of lowered.matchAll(RUN)) {
    if (run[0] >= "가" && run[0] <= "힣") {
      if (run.length === 1) tokens.push(run);
      else for (let i = 0; i < run.length - 1; i++) tokens.push(run.slice(i, i + 2));
    } else tokens.push(run);
  }
  return tokens;
}

export interface Bm25Index {
  readonly k1: number;
  readonly b: number;
  readonly doc_count: number;
  readonly avgdl: number;
  readonly docs: readonly { readonly chunk_id: string; readonly doc_id: string; readonly length: number }[];
  readonly postings: Readonly<Record<string, readonly (readonly [number, number])[]>>;
}

export function bm25Search(index: Bm25Index, query: string, k = 5, filter: DocFilter = null): Ranked {
  const { k1, b } = index;
  const avgdl = index.avgdl || 1.0;
  const counts = new Map<string, number>();
  for (const t of bm25Tokenize(query)) counts.set(t, (counts.get(t) ?? 0) + 1);
  const scores = new Map<number, number>();
  for (const [term, qtf] of counts) {
    const posting = Object.hasOwn(index.postings, term) ? index.postings[term] : undefined;
    if (!posting || posting.length === 0) continue;
    const df = posting.length;
    const idf = Math.log(1 + (index.doc_count - df + 0.5) / (df + 0.5));
    for (const [number, tf] of posting) {
      if (filter !== null && !filter(index.docs[number].doc_id)) continue;
      const length = index.docs[number].length;
      const part = (idf * tf * (k1 + 1)) / (tf + k1 * (1 - b + (b * length) / avgdl));
      scores.set(number, (scores.get(number) ?? 0.0) + part * qtf);
    }
  }
  return [...scores]
    .sort((x, y) => y[1] - x[1] || x[0] - y[0])
    .slice(0, k)
    .map(([n, s]) => [index.docs[n].chunk_id, pyRound(s, 4)] as const);
}

// ---- dense.py ----

/** Cosine search over L2-normalised row vectors (`dim` floats per chunk, chunk order). */
export function denseSearch(
  matrix: Float32Array,
  dim: number,
  chunkIds: readonly string[],
  docIds: readonly string[],
  query: Float32Array,
  k = 5,
  filter: DocFilter = null,
): Ranked {
  const hits: [string, number][] = [];
  for (let n = 0; n < chunkIds.length; n++) {
    if (filter !== null && !filter(docIds[n])) continue;
    let s = 0;
    const row = n * dim;
    for (let i = 0; i < dim; i++) s += matrix[row + i] * query[i];
    hits.push([chunkIds[n], pyRound(Math.fround(s), 4)]);
  }
  // Ties on the rounded score go to chunk_id order.
  hits.sort((x, y) => y[1] - x[1] || compareStr(x[0], y[0]));
  return hits.slice(0, k);
}

/** Reciprocal rank fusion of several rankings. */
export function fuse(rankings: readonly Ranked[], k = 5, c = RRF_C): Ranked {
  const total = new Map<string, number>();
  for (const ranking of rankings) {
    ranking.forEach(([chunkId], i) => total.set(chunkId, (total.get(chunkId) ?? 0.0) + 1.0 / (c + i + 1)));
  }
  return [...total]
    .sort((x, y) => y[1] - x[1] || compareStr(x[0], y[0]))
    .slice(0, k)
    .map(([id, s]) => [id, pyRound(s, 5)] as const);
}

function compareStr(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** L2-normalise in place (float32), as the bundle vectors are. */
export function l2Normalize(v: Float32Array): Float32Array {
  let sq = 0;
  for (const x of v) sq += x * x;
  const norm = Math.sqrt(sq);
  for (let i = 0; i < v.length; i++) v[i] = v[i] / norm;
  return v;
}
