// Speech route (/v1/speech) against a fake OpenAI speech upstream. No real network.

import { test } from "node:test";
import assert from "node:assert/strict";
import { buildElevenLabsBody, buildSpeechBody, parseSpeechRequest, SPEECH_LIMITS } from "../src/speech.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";

const TOKEN = "install-token-for-tests-0123456789";
const SECRET_KEY = "ck-test-upstream-key";
const SENTENCE = "혈압은 140에 90 밑으로 관리하는 게 좋아요.";
const MP3 = new Uint8Array([0x49, 0x44, 0x33, 1, 2, 3, 4]);

function harness(opts: { upstream?: () => Response | Promise<Response>; allow?: boolean; env?: Partial<Env>; timeoutMs?: number } = {}) {
  const calls: { url: string; init: RequestInit }[] = [];
  const logs: LogEntry[] = [];
  const rateKeys: string[] = [];
  const chatKeys: string[] = [];
  const env: Env = {
    UPSTREAM_API_KEY: SECRET_KEY,
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    TTS_MODEL_ID: "gpt-4o-mini-tts",
    TTS_VOICE: "coral",
    TTS_INSTRUCTIONS: "차분하게",
    RATE_LIMITER: { async limit({ key }) { chatKeys.push(key); return { success: true }; } },
    TTS_RATE_LIMITER: { async limit({ key }) { rateKeys.push(key); return { success: opts.allow ?? true }; } },
    ...opts.env,
  };
  let t = 1000;
  const deps: Deps = {
    fetch: async (url, init) => {
      calls.push({ url, init });
      if (opts.upstream) return opts.upstream();
      return new Response(MP3, { status: 200, headers: { "content-type": "audio/mpeg" } });
    },
    now: () => (t += 5),
    log: (e) => logs.push(e),
    upstreamTimeoutMs: opts.timeoutMs ?? 30_000,
  };
  return { env, deps, calls, logs, rateKeys, chatKeys };
}

async function withToken(env: Env): Promise<Env> {
  return { ALLOW_INSTALL_TOKEN: "1", APP_TOKEN_SHA256: `deadbeef, ${await sha256Hex(TOKEN)}`, ...env };
}

function post(body: string, headers: Record<string, string> = {}): Request {
  return new Request("https://relay.example/v1/speech", {
    method: "POST",
    headers: { authorization: `Bearer ${TOKEN}`, "content-type": "application/json", ...headers },
    body,
  });
}

test("speech request: only {text}, trimmed, length-capped", () => {
  assert.equal(parseSpeechRequest(JSON.stringify({ text: `  ${SENTENCE} ` })), SENTENCE);
  assert.equal(parseSpeechRequest(JSON.stringify({ text: SENTENCE, user: "u1" })), null);
  assert.equal(parseSpeechRequest(JSON.stringify({ text: "   " })), null);
  assert.equal(parseSpeechRequest(JSON.stringify({ text: "가".repeat(SPEECH_LIMITS.maxTextChars + 1) })), null);
  assert.equal(parseSpeechRequest(JSON.stringify([SENTENCE])), null);
  assert.equal(parseSpeechRequest("not json"), null);
});

test("speech body: model, voice, input, instructions, mp3; nothing else", () => {
  const body = JSON.parse(buildSpeechBody({ provider: "openai", baseUrl: "", apiKey: "", model: "m", voice: "v", instructions: "i" }, SENTENCE));
  assert.deepEqual(body, { model: "m", voice: "v", input: SENTENCE, response_format: "mp3", instructions: "i" });
  const noInstr = JSON.parse(buildSpeechBody({ provider: "openai", baseUrl: "", apiKey: "", model: "m", voice: "v", instructions: "" }, SENTENCE));
  assert.equal("instructions" in noInstr, false);
});

test("speech: happy path returns the MP3, upstream gets key and sentence only, logs carry no content", async () => {
  const h = harness();
  const res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.equal(res.status, 200);
  assert.equal(res.headers.get("content-type"), "audio/mpeg");
  assert.deepEqual(new Uint8Array(await res.arrayBuffer()), MP3);
  assert.equal(h.calls.length, 1);
  assert.equal(h.calls[0].url, "https://upstream.example/v1/audio/speech");
  assert.equal((h.calls[0].init.headers as Record<string, string>).authorization, `Bearer ${SECRET_KEY}`);
  const sent = String(h.calls[0].init.body);
  assert.equal(JSON.parse(sent).input, SENTENCE);
  assert.ok(!sent.includes(TOKEN));
  assert.equal(h.rateKeys.length, 1, "speech uses its own limiter");
  assert.equal(h.chatKeys.length, 0, "chat limit untouched");
  assert.equal(h.logs.length, 1);
  const logged = JSON.stringify(h.logs);
  for (const secret of [SENTENCE, TOKEN, SECRET_KEY]) assert.ok(!logged.includes(secret));
  assert.deepEqual(Object.keys(h.logs[0]).sort(), ["credits", "latency_ms", "outcome", "status", "upstream_status"]);
});

test("speech: auth, rate limit and body checks happen before any upstream call", async () => {
  const cases: [Request, Partial<Env>, number, boolean?][] = [
    [post(JSON.stringify({ text: SENTENCE }), { authorization: "Bearer wrong-token-0123456789" }), {}, 401],
    [post(JSON.stringify({ text: SENTENCE, id: 1 })), {}, 400],
    [post(JSON.stringify({ text: SENTENCE }), { "content-type": "text/plain" }), {}, 400],
    [post(JSON.stringify({ text: SENTENCE })), {}, 429, false],
  ];
  for (const [req, env, status, allow] of cases) {
    const h = harness({ allow, env });
    const res = await handle(req, await withToken(h.env), h.deps);
    assert.equal(res.status, status);
    assert.equal(h.calls.length, 0);
  }
});

test("speech: missing config fails closed with 503", async () => {
  for (const env of [{ TTS_MODEL_ID: "" }, { TTS_VOICE: "" }, { TTS_RATE_LIMITER: undefined }, { UPSTREAM_API_KEY: "" }, { UPSTREAM_BASE_URL: "http://plain.example" }]) {
    const h = harness({ env });
    const res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
    assert.equal(res.status, 503);
    assert.equal(h.calls.length, 0);
  }
});

test("speech: upstream errors, empty audio, timeouts and network failures become JSON errors, body not forwarded", async () => {
  const echo = () => new Response(JSON.stringify({ error: { message: SENTENCE } }), { status: 429 });
  let h = harness({ upstream: echo });
  let res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.equal(res.status, 502);
  const text = await res.text();
  assert.deepEqual(JSON.parse(text), { error: { code: "rate_limited" } });
  assert.ok(!text.includes(SENTENCE));

  h = harness({ upstream: () => new Response(new Uint8Array(), { status: 200 }) });
  res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.deepEqual(await res.json(), { error: { code: "upstream_error" } });

  h = harness({ upstream: () => { throw new TypeError("network"); } });
  res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.deepEqual(await res.json(), { error: { code: "upstream_error" } });

  h = harness({ timeoutMs: 10 });
  h.deps.fetch = (_url, init) =>
    new Promise((_, reject) => init.signal?.addEventListener("abort", () => reject(new DOMException("aborted", "AbortError"))));
  res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.deepEqual(await res.json(), { error: { code: "upstream_timeout" } });
});

test("speech: GET is 405", async () => {
  const h = harness();
  const res = await handle(new Request("https://relay.example/v1/speech"), await withToken(h.env), h.deps);
  assert.equal(res.status, 405);
});

test("elevenlabs: voice in the path, key in xi-api-key, Korean pinned on v2.5 models, no OpenAI key sent", async () => {
  const h = harness({ env: { TTS_PROVIDER: "elevenlabs", ELEVENLABS_API_KEY: "el-secret", ELEVENLABS_VOICE_ID: "voice/1", ELEVENLABS_MODEL_ID: "eleven_flash_v2_5" } });
  const res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
  assert.equal(res.status, 200);
  assert.deepEqual(new Uint8Array(await res.arrayBuffer()), MP3);
  assert.equal(h.calls[0].url, "https://api.elevenlabs.io/v1/text-to-speech/voice%2F1?output_format=mp3_44100_128");
  const headers = h.calls[0].init.headers as Record<string, string>;
  assert.equal(headers["xi-api-key"], "el-secret");
  assert.equal(headers.authorization, undefined);
  const sent = String(h.calls[0].init.body);
  assert.deepEqual(JSON.parse(sent), { text: SENTENCE, model_id: "eleven_flash_v2_5", language_code: "ko" });
  assert.ok(!sent.includes(SECRET_KEY) && !sent.includes(TOKEN));
  assert.ok(!JSON.stringify(h.logs).includes("el-secret"));
});

test("elevenlabs: v2 model gets no language_code; missing key or voice fails closed", async () => {
  const cfg = { provider: "elevenlabs" as const, baseUrl: "", apiKey: "", model: "eleven_multilingual_v2", voice: "v", instructions: "" };
  assert.deepEqual(JSON.parse(buildElevenLabsBody(cfg, SENTENCE)), { text: SENTENCE, model_id: "eleven_multilingual_v2" });
  for (const env of [{ ELEVENLABS_API_KEY: "" }, { ELEVENLABS_VOICE_ID: "" }]) {
    const h = harness({ env: { TTS_PROVIDER: "elevenlabs", ELEVENLABS_API_KEY: "k", ELEVENLABS_VOICE_ID: "v", ELEVENLABS_MODEL_ID: "eleven_flash_v2_5", ...env } });
    const res = await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps);
    assert.equal(res.status, 503);
    assert.equal(h.calls.length, 0);
  }
  const h = harness({ env: { TTS_PROVIDER: "other" } });
  assert.equal((await handle(post(JSON.stringify({ text: SENTENCE })), await withToken(h.env), h.deps)).status, 503);
});
