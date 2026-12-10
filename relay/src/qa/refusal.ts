// Port of composeApp commonMain carefull/qa/rules/RefusalChecker.kt (spec §5.3).

import type { RefusalPatterns } from "./rules.ts";
import { ALLOW, QaRulesError, refuse, type NormalizedQuestion, type RefusalDecision, type RefusalType } from "./types.ts";

/** Second defence line (spec §5.3-2). Returns a refusal type or null (allow). May throw; the checker fails closed. */
export interface RefusalClassifier {
  classify(text: string): RefusalType | null | Promise<RefusalType | null>;
}

export const ALLOW_ALL: RefusalClassifier = { classify: () => null };

/**
 * S6: deterministic patterns, then the conservative classifier; either one refusing refuses.
 * Any exception, or a check that took longer than `budgetMs` (300 ms), is refuse(check_failed).
 * The budget is measured after the fact: a slow classifier is not interrupted, its answer is discarded.
 */
export class RefusalChecker {
  private readonly patterns: RefusalPatterns;
  private readonly classifier: RefusalClassifier;
  private readonly now: () => number;
  private readonly budgetMs: number;

  constructor(patterns: RefusalPatterns, classifier: RefusalClassifier, now: () => number = () => performance.now(), budgetMs = 300) {
    this.patterns = patterns;
    this.classifier = classifier;
    this.now = now;
    this.budgetMs = budgetMs;
  }

  async check(question: NormalizedQuestion): Promise<RefusalDecision> {
    const started = this.now();
    try {
      const matched = this.patterns.match(question.text);
      if (matched !== null) return refuse(matched, "pattern");
      const classified = await this.classifier.classify(question.text);
      if (this.now() - started > this.budgetMs) return failed();
      if (classified === "check_failed") return failed();
      if (classified !== null) return refuse(classified, "classifier");
      return ALLOW;
    } catch {
      return failed();
    }
  }
}

function failed(): RefusalDecision {
  return refuse("check_failed", "failure");
}

/** An exemplar with its `query:` vector (L2-normalised). */
export interface EmbeddedExemplar {
  readonly type: RefusalType | null;
  readonly vector: Float32Array;
}

/**
 * Nearest-neighbour classifier (spec §5.3-2): among the `k` most similar exemplars, if any refusal exemplar has
 * cosine ≥ `threshold`, refuse with the most similar such exemplar's type. `embedQuery` must return the L2-normalised
 * query vector of the same model the exemplars were embedded with.
 */
export class NearestNeighborRefusalClassifier implements RefusalClassifier {
  private readonly embedQuery: (text: string) => Float32Array | Promise<Float32Array>;
  private readonly exemplars: readonly EmbeddedExemplar[];
  private readonly threshold: number;
  private readonly k: number;

  constructor(
    embedQuery: (text: string) => Float32Array | Promise<Float32Array>,
    exemplars: readonly EmbeddedExemplar[],
    threshold: number,
    k = 5,
  ) {
    if (exemplars.length === 0) throw new Error("no exemplars");
    if (!(k > 0)) throw new Error("k must be positive");
    if (!Number.isFinite(threshold)) throw new Error("threshold must be finite");
    const dimension = exemplars[0].vector.length;
    if (!exemplars.every((e) => e.vector.length === dimension && e.vector.every(Number.isFinite))) {
      throw new Error("bad exemplar vector");
    }
    if (exemplars.some((e) => e.type === "check_failed")) throw new Error("check_failed is not an exemplar type");
    this.embedQuery = embedQuery;
    this.exemplars = exemplars;
    this.threshold = Math.fround(threshold); // Kotlin Float
    this.k = k;
  }

  async classify(text: string): Promise<RefusalType | null> {
    const query = await this.embedQuery(text);
    const dimension = this.exemplars[0].vector.length;
    if (query.length !== dimension || !query.every(Number.isFinite)) throw new QaRulesError("bad query vector");
    let sq = 0;
    for (const v of query) sq += v * v;
    const norm = Math.sqrt(sq);
    if (norm < 0.99 || norm > 1.01) throw new QaRulesError("query vector is not normalised");
    const hit = this.exemplars
      .map((e) => [e, dot(query, e.vector)] as const)
      .sort((a, b) => b[1] - a[1])
      .slice(0, this.k)
      .find(([e, score]) => e.type !== null && score >= this.threshold);
    return hit === undefined ? null : hit[0].type;
  }
}

function dot(a: Float32Array, b: Float32Array): number {
  let sum = 0;
  for (let i = 0; i < a.length; i++) sum += a[i] * b[i];
  return sum;
}
