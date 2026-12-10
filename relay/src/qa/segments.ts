// Port of composeApp commonMain carefull/qa/llm/SegmentParser.kt (spec §7.1a): the model's NDJSON lines.

import { kotlinTrim } from "./kotlin.ts";
import type { RawSegment } from "./output-checker.ts";

/**
 * Splits the delta stream into complete lines and parses each one strictly: exact key sets, non-empty text and ids.
 * A line is only parsed once its newline has arrived, so the last line of a stream that stops without `end` is never
 * emitted.
 */
export class SegmentParser {
  private buffer = "";
  private ended = false;
  private readonly maxLineChars: number;

  constructor(maxLineChars = 2_000) {
    this.maxLineChars = maxLineChars;
  }

  push(delta: string): RawSegment[] {
    if (this.ended) return [];
    this.buffer += delta;
    const out: RawSegment[] = [];
    while (!this.ended) {
      const nl = this.buffer.indexOf("\n");
      if (nl < 0) break;
      const line = kotlinTrim(this.buffer.slice(0, nl));
      this.buffer = this.buffer.slice(nl + 1);
      if (line.length === 0) continue;
      const segment = parseLine(line);
      out.push(segment);
      if (segment.t === "end" || segment.t === "malformed") this.ended = true;
    }
    if (!this.ended && this.buffer.length > this.maxLineChars) {
      this.ended = true;
      out.push({ t: "malformed", reason: "line too long" });
    }
    return out;
  }

  /** End of stream: a complete `end` or `refuse` left without its newline still counts; other tails are dropped. */
  finish(): RawSegment[] {
    if (this.ended) return [];
    const tail = kotlinTrim(this.buffer);
    this.buffer = "";
    this.ended = true;
    if (tail.length === 0) return [];
    const last = parseLine(tail);
    return last.t === "end" || last.t === "refuse" ? [last] : [];
  }
}

export function parseLine(line: string): RawSegment {
  let parsed: unknown;
  try {
    parsed = JSON.parse(line);
  } catch {
    return { t: "malformed", reason: "not json" };
  }
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) return { t: "malformed", reason: "not an object" };
  const m = parsed as Record<string, unknown>;
  const type = typeof m.t === "string" ? m.t : null;
  if (type === null) return { t: "malformed", reason: "missing t" };
  const keys = (...expected: string[]) => {
    const k = Object.keys(m);
    return k.length === expected.length && expected.every((e) => k.includes(e));
  };
  const text = () => {
    if (typeof m.text !== "string") return null;
    const t = kotlinTrim(m.text);
    return t.length > 0 ? t : null;
  };
  switch (type) {
    case "sourced": {
      const ids = Array.isArray(m.ids) ? m.ids.map((x) => (typeof x === "string" ? x : null)) : null;
      const t = text();
      if (!keys("t", "ids", "text") || ids === null || ids.length === 0 || ids.some((x) => x === null || kotlinTrim(x).length === 0) || t === null) {
        return { t: "malformed", reason: "bad sourced" };
      }
      return { t: "sourced", ids: ids as string[], text: t };
    }
    case "general": {
      const t = text();
      return !keys("t", "text") || t === null ? { t: "malformed", reason: "bad general" } : { t: "general", text: t };
    }
    case "refuse":
      return !keys("t", "type") || typeof m.type !== "string" ? { t: "malformed", reason: "bad refuse" } : { t: "refuse", type: m.type };
    case "end":
      return keys("t") ? { t: "end" } : { t: "malformed", reason: "bad end" };
    default:
      return { t: "malformed", reason: "unknown t" };
  }
}
