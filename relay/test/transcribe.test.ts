// Speech recognition route (/v1/transcribe) against a fake OpenAI transcription upstream. No real network.

import { test } from "node:test";
import assert from "node:assert/strict";
import { checkWav, parseTranscript, TRANSCRIBE_UPSTREAM_URL, WAV_LIMITS } from "../src/transcribe.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";
import { SESSION_TOKEN, SESSION_USER_ID, sessionDb } from "./session-fixture.ts";

const TOKEN = "install-token-for-tests-0123456789";
const SECRET_KEY = "ck-test-upstream-key";
const TRANSCRIPT = "혈압약은 아침에 먹어야 하나요 김철수";

/** A 16 kHz mono PCM16 WAV of [ms] milliseconds (a quiet tone so the bytes are not all zero). */
function wav(ms: number, opts: { rate?: number; channels?: number; bits?: number; format?: number } = {}): Uint8Array {
  const rate = opts.rate ?? 16_000;
  const channels = opts.channels ?? 1;
  const bits = opts.bits ?? 16;
  const samples = Math.round((rate * ms) / 1000) * channels;
  const dataBytes = samples * (bits / 8);
  const out = new Uint8Array(44 + dataBytes);
  const v = new DataView(out.buffer);
  const put = (at: number, s: string) => { for (let i = 0; i < 4; i++) out[at + i] = s.charCodeAt(i); };
  put(0, "RIFF"); v.setUint32(4, 36 + dataBytes, true); put(8, "WAVE");
  put(12, "fmt "); v.setUint32(16, 16, true); v.setUint16(20, opts.format ?? 1, true); v.setUint16(22, channels, true);
  v.setUint32(24, rate, true); v.setUint32(28, rate * channels * (bits / 8), true); v.setUint16(32, channels * (bits / 8), true);
  v.setUint16(34, bits, true);
  put(36, "data"); v.setUint32(40, dataBytes, true);
  for (let i = 44; i + 1 < out.length; i += 2) v.setInt16(i, Math.round(Math.sin(i / 20) * 800), true);
  return out;
}

function harness(opts: { upstream?: () => Response | Promise<Response>; allow?: boolean; env?: Partial<Env>; timeoutMs?: number } = {}) {
  const calls: { url: string; init: RequestInit }[] = [];
  const logs: LogEntry[] = [];
  const sttKeys: string[] = [];
  const otherKeys: string[] = [];
  const env: Env = {
    UPSTREAM_API_KEY: SECRET_KEY,
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    STT_MODEL_ID: "gpt-4o-mini-transcribe",
    RATE_LIMITER: { async limit({ key }) { otherKeys.push(key); return { success: true }; } },
    TTS_RATE_LIMITER: { async limit({ key }) { otherKeys.push(key); return { success: true }; } },
    STT_RATE_LIMITER: { async limit({ key }) { sttKeys.push(key); return { success: opts.allow ?? true }; } },
    ...opts.env,
  };
  let t = 1000;
  const deps: Deps = {
    fetch: async (url, init) => {
      calls.push({ url, init });
      if (opts.upstream) return opts.upstream();
      return new Response(JSON.stringify({ text: ` ${TRANSCRIPT} `, usage: { seconds: 2 } }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    },
    now: () => (t += 5),
    log: (e) => logs.push(e),
    upstreamTimeoutMs: opts.timeoutMs ?? 30_000,
  };
  return { env, deps, calls, logs, sttKeys, otherKeys };
}

async function withToken(env: Env): Promise<Env> {
  return { ALLOW_INSTALL_TOKEN: "1", APP_TOKEN_SHA256: `deadbeef, ${await sha256Hex(TOKEN)}`, ...env };
}

function post(body: Uint8Array | string, headers: Record<string, string> = {}): Request {
  return new Request("https://relay.example/v1/transcribe", {
    method: "POST",
    headers: { authorization: `Bearer ${TOKEN}`, "content-type": "audio/wav", ...headers },
    body,
  });
}

test("wav check: 16 kHz mono PCM16 up to 30 s passes; other formats, garbage and longer audio do not", () => {
  assert.deepEqual(checkWav(wav(1500)), { ok: true, durationMs: 1500 });
  assert.equal(checkWav(wav(30_000)).ok, true);
  assert.deepEqual(checkWav(wav(30_100)), { ok: false, status: 413 });
  assert.deepEqual(checkWav(wav(1000, { rate: 44_100 })), { ok: false, status: 415 });
  assert.deepEqual(checkWav(wav(1000, { channels: 2 })), { ok: false, status: 415 });
  assert.deepEqual(checkWav(wav(1000, { bits: 8 })), { ok: false, status: 415 });
  assert.deepEqual(checkWav(wav(1000, { format: 3 })), { ok: false, status: 415 });
  assert.deepEqual(checkWav(new TextEncoder().encode("ID3 not a wav file at all")), { ok: false, status: 400 });
  assert.deepEqual(checkWav(wav(1000).slice(0, 44)), { ok: false, status: 400 }, "header without samples");
});

test("transcript parse: text only, trimmed; anything else is null", () => {
  assert.equal(parseTranscript(JSON.stringify({ text: " 네 ", usage: {} })), "네");
  assert.equal(parseTranscript(JSON.stringify({ transcript: "x" })), null);
  assert.equal(parseTranscript("not json"), null);
});

test("transcribe: success forwards multipart to OpenAI and returns {text}; nothing logged carries the transcript", async () => {
  const h = harness();
  const audio = wav(2000);
  const res = await handle(post(audio), await withToken(h.env), h.deps);
  assert.equal(res.status, 200);
  assert.deepEqual(await res.json(), { text: TRANSCRIPT });
  assert.equal(h.calls.length, 1);
  assert.equal(h.calls[0].url, TRANSCRIBE_UPSTREAM_URL);
  const headers = h.calls[0].init.headers as Record<string, string>;
  assert.equal(headers.authorization, `Bearer ${SECRET_KEY}`);
  assert.equal(headers["content-type"], undefined, "fetch sets the multipart boundary itself");
  const form = h.calls[0].init.body as FormData;
  assert.ok(form instanceof FormData);
  assert.deepEqual([...form.keys()].sort(), ["file", "language", "model", "response_format"]);
  assert.equal(form.get("model"), "gpt-4o-mini-transcribe");
  assert.equal(form.get("language"), "ko");
  assert.equal(form.get("response_format"), "json");
  const file = form.get("file") as File;
  assert.equal(file.name, "audio.wav");
  assert.deepEqual(new Uint8Array(await file.arrayBuffer()), audio);
  for (const [, value] of form.entries()) if (typeof value === "string") assert.ok(!value.includes(TOKEN));
  assert.equal(h.sttKeys.length, 1, "own limiter");
  assert.equal(h.otherKeys.length, 0, "chat and speech limits untouched");
  assert.equal(h.logs.length, 1);
  const logged = JSON.stringify(h.logs);
  for (const secret of [TRANSCRIPT, "김철수", TOKEN, SECRET_KEY]) assert.ok(!logged.includes(secret));
  assert.deepEqual(Object.keys(h.logs[0]).sort(), ["credits", "latency_ms", "outcome", "status", "upstream_status"]);
  assert.deepEqual(h.logs[0], { status: 200, latency_ms: h.logs[0].latency_ms, outcome: "done", credits: null, upstream_status: 200 });
});

test("transcribe: auth failure is 401 before any upstream call", async () => {
  for (const authorization of ["Bearer wrong-token-0123456789", "Basic abc"]) {
    const h = harness();
    const res = await handle(post(wav(1000), { authorization }), await withToken(h.env), h.deps);
    assert.equal(res.status, 401);
    assert.deepEqual(await res.json(), { error: { code: "unauthorized" } });
    assert.equal(h.calls.length, 0);
    assert.equal(h.sttKeys.length, 0);
  }
});

test("transcribe: oversize body is 413 (declared or actual)", async () => {
  let h = harness();
  let res = await handle(post(new Uint8Array(WAV_LIMITS.maxBodyBytes + 1)), await withToken(h.env), h.deps);
  assert.equal(res.status, 413);
  assert.equal(h.calls.length, 0);

  // a body that lies about its size by streaming more than the cap
  h = harness();
  const big = new Uint8Array(WAV_LIMITS.maxBodyBytes + 10);
  const stream = new ReadableStream<Uint8Array>({
    start(c) { c.enqueue(big.slice(0, 600_000)); c.enqueue(big.slice(600_000)); c.close(); },
  });
  const req = new Request("https://relay.example/v1/transcribe", {
    method: "POST",
    headers: { authorization: `Bearer ${TOKEN}`, "content-type": "audio/wav" },
    body: stream,
    duplex: "half",
  } as RequestInit);
  res = await handle(req, await withToken(h.env), h.deps);
  assert.equal(res.status, 413);
  assert.equal(h.calls.length, 0);
});

test("transcribe: longer than 30 s by the WAV header is 413", async () => {
  const h = harness();
  const res = await handle(post(wav(31_000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 413);
  assert.equal(h.calls.length, 0);
});

test("transcribe: bad format is 415 (content type or WAV format) or 400 (not a WAV)", async () => {
  const cases: [Request, number][] = [
    [post(wav(1000), { "content-type": "application/json" }), 415],
    [post(wav(1000, { rate: 48_000 })), 415],
    [post(wav(1000, { channels: 2 })), 415],
    [post("RIFF....not really"), 400],
    [post(new Uint8Array()), 400],
  ];
  for (const [req, status] of cases) {
    const h = harness();
    const res = await handle(req, await withToken(h.env), h.deps);
    assert.equal(res.status, status);
    assert.deepEqual(await res.json(), { error: { code: "bad_request" } });
    assert.equal(h.calls.length, 0);
  }
});

test("transcribe: rate-limited caller gets 429 before the body is read", async () => {
  const h = harness({ allow: false });
  const res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 429);
  assert.deepEqual(await res.json(), { error: { code: "rate_limited" } });
  assert.equal(h.calls.length, 0);
});

test("transcribe: upstream errors, bad JSON, network failure and timeout are 502 with only an error code", async () => {
  const echo = () => new Response(JSON.stringify({ error: { message: TRANSCRIPT } }), { status: 500 });
  let h = harness({ upstream: echo });
  let res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 502);
  const text = await res.text();
  assert.deepEqual(JSON.parse(text), { error: { code: "upstream_error" } });
  assert.ok(!text.includes(TRANSCRIPT));
  assert.equal(h.logs[0].upstream_status, 500);
  assert.ok(!JSON.stringify(h.logs).includes(TRANSCRIPT));

  h = harness({ upstream: () => new Response("{}", { status: 429 }) });
  res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 502);
  assert.deepEqual(await res.json(), { error: { code: "rate_limited" } });

  h = harness({ upstream: () => new Response("<html>oops</html>", { status: 200 }) });
  res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 502);
  assert.deepEqual(await res.json(), { error: { code: "upstream_error" } });

  h = harness({ upstream: () => { throw new TypeError("network"); } });
  res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.deepEqual(await res.json(), { error: { code: "upstream_error" } });

  h = harness({ timeoutMs: 10 });
  h.deps.fetch = (_url, init) =>
    new Promise((_, reject) => init.signal?.addEventListener("abort", () => reject(new DOMException("aborted", "AbortError"))));
  res = await handle(post(wav(1000)), await withToken(h.env), h.deps);
  assert.equal(res.status, 502);
  assert.deepEqual(await res.json(), { error: { code: "upstream_timeout" } });
});

test("transcribe: missing model, key, limiter or token config fails closed with 503; GET is 405", async () => {
  for (const env of [{ STT_MODEL_ID: "" }, { STT_RATE_LIMITER: undefined }, { UPSTREAM_API_KEY: "" }, { APP_TOKEN_SHA256: "" }]) {
    const h = harness({ env });
    const res = await handle(post(wav(1000)), { ...(await withToken(h.env)), ...env }, h.deps);
    assert.equal(res.status, 503);
    assert.equal(h.calls.length, 0);
  }
  const h = harness();
  assert.equal((await handle(new Request("https://relay.example/v1/transcribe"), await withToken(h.env), h.deps)).status, 405);
});

test("transcribe: a Kakao session token is accepted without any install token and rate-limited per user", async () => {
  const db = await sessionDb();
  let h = harness({ env: { DB: db.asD1() } });
  let res = await handle(post(wav(1000), { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
  assert.equal(res.status, 200);
  assert.deepEqual(await res.json(), { text: TRANSCRIPT });
  assert.deepEqual(h.sttKeys, [await sha256Hex(SESSION_USER_ID)]);
  const form = h.calls[0].init.body as FormData;
  for (const [, value] of form.entries()) if (typeof value === "string") assert.ok(!value.includes(SESSION_TOKEN) && !value.includes(SESSION_USER_ID));

  // install token refused without ALLOW_INSTALL_TOKEN; expired session 401; D1 outage 503 — none reach OpenAI
  h = harness({ env: { DB: db.asD1(), APP_TOKEN_SHA256: await sha256Hex(TOKEN) } });
  assert.equal((await handle(post(wav(1000)), h.env, h.deps)).status, 401);
  h = harness({ env: { DB: (await sessionDb({ expiresAt: 1 })).asD1() } });
  assert.equal((await handle(post(wav(1000), { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps)).status, 401);
  db.failing = true;
  h = harness({ env: { DB: db.asD1() } });
  assert.equal((await handle(post(wav(1000), { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps)).status, 503);
  assert.equal(h.calls.length, 0);
});
