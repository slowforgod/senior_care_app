// A strict JSON reader for sync events (contracts/mvp-v1): numbers keep their source text (so 1.0 is not the integer
// 1) and an object with a repeated key is marked instead of silently keeping the last value (fixture 42). Mirrors the
// app's StrictJson closely enough for the contract fixtures; errors carry no input text.

export type JValue =
  | { k: "null" }
  | { k: "bool"; v: boolean }
  | { k: "num"; lexeme: string }
  | { k: "str"; v: string }
  | { k: "arr"; items: JValue[] }
  | { k: "obj"; members: Map<string, JValue>; duplicateKey: boolean };

export class StrictJsonError extends Error {
  constructor() {
    super("invalid json");
  }
}

const MAX_DEPTH = 32;

export function parseStrict(text: string): JValue {
  let i = 0;
  const fail = (): never => {
    throw new StrictJsonError();
  };
  const ws = () => {
    while (i < text.length && (text[i] === " " || text[i] === "\t" || text[i] === "\n" || text[i] === "\r")) i++;
  };
  const value = (depth: number): JValue => {
    if (depth > MAX_DEPTH) fail();
    ws();
    const c = text[i];
    if (c === "{") {
      i++;
      const members = new Map<string, JValue>();
      let duplicateKey = false;
      ws();
      if (text[i] === "}") {
        i++;
        return { k: "obj", members, duplicateKey };
      }
      for (;;) {
        ws();
        if (text[i] !== '"') fail();
        const key = string();
        ws();
        if (text[i] !== ":") fail();
        i++;
        const v = value(depth + 1);
        if (members.has(key)) duplicateKey = true;
        members.set(key, v);
        ws();
        if (text[i] === ",") {
          i++;
          continue;
        }
        if (text[i] === "}") {
          i++;
          return { k: "obj", members, duplicateKey };
        }
        fail();
      }
    }
    if (c === "[") {
      i++;
      const items: JValue[] = [];
      ws();
      if (text[i] === "]") {
        i++;
        return { k: "arr", items };
      }
      for (;;) {
        items.push(value(depth + 1));
        ws();
        if (text[i] === ",") {
          i++;
          continue;
        }
        if (text[i] === "]") {
          i++;
          return { k: "arr", items };
        }
        fail();
      }
    }
    if (c === '"') return { k: "str", v: string() };
    if (text.startsWith("null", i)) {
      i += 4;
      return { k: "null" };
    }
    if (text.startsWith("true", i)) {
      i += 4;
      return { k: "bool", v: true };
    }
    if (text.startsWith("false", i)) {
      i += 5;
      return { k: "bool", v: false };
    }
    const m = /^-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?/.exec(text.slice(i, i + 64));
    if (m === null || m[0].length === 0) fail();
    i += m![0].length;
    return { k: "num", lexeme: m![0] };
  };
  const string = (): string => {
    // text[i] === '"'
    const start = i;
    i++;
    for (;;) {
      if (i >= text.length) fail();
      const ch = text.charCodeAt(i);
      if (ch === 0x22) break;
      if (ch < 0x20) fail();
      if (ch === 0x5c) {
        const e = text[i + 1];
        if (e === "u") {
          if (!/^[0-9a-fA-F]{4}$/.test(text.slice(i + 2, i + 6))) fail();
          i += 6;
        } else if (e !== undefined && '"\\/bfnrt'.includes(e)) i += 2;
        else fail();
      } else i++;
    }
    i++;
    return JSON.parse(text.slice(start, i)) as string;
  };
  const root = value(0);
  ws();
  if (i !== text.length) fail();
  return root;
}

/** Plain JS value of a parsed tree (numbers via their lexeme). Used only for already-validated values. */
export function toPlain(v: JValue): unknown {
  switch (v.k) {
    case "null":
      return null;
    case "bool":
      return v.v;
    case "num":
      return Number(v.lexeme);
    case "str":
      return v.v;
    case "arr":
      return v.items.map(toPlain);
    case "obj":
      return Object.fromEntries([...v.members].map(([k, m]) => [k, toPlain(m)]));
  }
}
