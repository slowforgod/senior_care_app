// Workers AI bge-m3 embeddings (2026-12-04 step 2 gate: 96/107 vs e5 93/107). One model for chunk vectors (built
// offline by scripts/build-rag-data.ts), query vectors and the refusal-classifier exemplars, so they must not drift
// apart: the bundle records the model id and `embedQuery` refuses any other output shape.

import { l2Normalize } from "./retrieval.ts";

export const EMBED_MODEL = "@cf/baai/bge-m3";
export const EMBED_DIM = 1024;

/** The slice of the Workers AI binding used here (env.AI). */
export interface AiBinding {
  run(model: string, input: { text: string[] }): Promise<unknown>;
}

/** L2-normalised bge-m3 vectors for `texts` (no instruction prefix: bge-m3 does not use one). */
export async function embed(ai: AiBinding, texts: readonly string[]): Promise<Float32Array[]> {
  const r = (await ai.run(EMBED_MODEL, { text: [...texts] })) as { data?: unknown; shape?: unknown };
  const data = r?.data;
  if (!Array.isArray(data) || data.length !== texts.length) throw new Error("embedding: unexpected response");
  return data.map((v) => {
    if (!Array.isArray(v) || v.length !== EMBED_DIM || !v.every((x) => typeof x === "number" && Number.isFinite(x))) {
      throw new Error("embedding: unexpected vector");
    }
    return l2Normalize(Float32Array.from(v));
  });
}
