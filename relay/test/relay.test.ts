// Relay unit tests against a fake OpenAI-compatible upstream (spec §13 M3b: "가짜 상류로 단위 테스트").
// No real network: every upstream call goes through the fake fetch below.

import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { parseAppRequest } from "../src/contract.ts";
import { buildUpstreamBody, SseParser, translateUpstream, upstreamUrl } from "../src/upstream.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";

const TOKEN = "install-token-for-tests-0123456789";
const SECRET_KEY = "ck-test-upstream-key";
const QUESTION = "혈압 목표는 얼마예요? 김철수";
const SYSTEM = "너는 건강 정보 도우미다.";
const REQUEST_ID = "3f2b8a4e-6c1d-4e2f-9a7b-1c2d3e4f5a6b";

function appBody(overrides: Record<string, unknown> = {}): string {
  return JSON.stringify({
    request_id: REQUEST_ID,
    messages: [
      { role: "system", content: SYSTEM },
      { role: "user", content: QUESTION },
    ],
    stream: true,
    ...overrides,
  });
}

function chunk(content: string | null, extra: Record<string, unknown> = {}): string {
  const choices = content === null ? [] : [{ index: 0, delta: { content }, finish_reason: null }];
  return `data: ${JSON.stringify({ id: "x", object: "chat.completion.chunk", choices, ...extra })}\n\n`;
}

const HAPPY_UPSTREAM = [
  chunk('{"t":"general","text":"이건'),
  chunk(' AI의 설명이에요."}\n'),
  chunk('{"t":"end"}'),
  `data: ${JSON.stringify({ id: "x", choices: [{ index: 0, delta: {}, finish_reason: "stop" }] })}\n\n`,
  chunk(null, { usage: null, credits: 3 }),
  "data: [DONE]\n\n",
];

/** Splits text into byte chunks of `size`, cutting through multi-byte Korean characters on purpose. */
function byteStream(parts: string[], size = 7): ReadableStream<Uint8Array> {
  const bytes = new TextEncoder().encode(parts.join(""));
  let offset = 0;
  return new ReadableStream({
    pull(controller) {
      if (offset >= bytes.length) return controller.close();
      controller.enqueue(bytes.slice(offset, offset + size));
      offset += size;
    },
  });
}

interface Recorded {
  url: string;
  init: RequestInit;
}

function harness(opts: { upstream?: () => Response | Promise<Response>; allow?: boolean; env?: Partial<Env>; timeoutMs?: number } = {}) {
  const calls: Recorded[] = [];
  const logs: LogEntry[] = [];
  const rateKeys: string[] = [];
  const env: Env = {
    UPSTREAM_API_KEY: SECRET_KEY,
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    REASONING_EFFORT: "low",
    RATE_LIMITER: {
      async limit({ key }) {
        rateKeys.push(key);
        return { success: opts.allow ?? true };
      },
    },
    ...opts.env,
  };
  let t = 1000;
  const deps: Deps = {
    fetch: async (url, init) => {
      calls.push({ url, init });
      if (opts.upstream) return opts.upstream();
      return new Response(byteStream(HAPPY_UPSTREAM), { status: 200, headers: { "content-type": "text/event-stream" } });
    },
    now: () => (t += 5),
    log: (e) => logs.push(e),
    upstreamTimeoutMs: opts.timeoutMs ?? 30_000,
  };
  return { env, deps, calls, logs, rateKeys };
}

async function withTokenHash(env: Env): Promise<Env> {
  return { ALLOW_INSTALL_TOKEN: "1", APP_TOKEN_SHA256: `deadbeef, ${await sha256Hex(TOKEN)}`, ...env };
}

function post(body: string, headers: Record<string, string> = {}): Request {
  return new Request("https://relay.example/v1/chat", {
    method: "POST",
    headers: { authorization: `Bearer ${TOKEN}`, "content-type": "application/json", ...headers },
    body,
  });
}

async function events(response: Response): Promise<unknown[]> {
  const text = await response.text();
  const parser = new SseParser();
  return parser.push(text).concat(parser.finish()).map((p) => JSON.parse(p));
}

// ---- contract --------------------------------------------------------------------------------------------------

test("app request: valid body is accepted", () => {
  const parsed = parseAppRequest(appBody());
  assert.ok(parsed);
  assert.equal(parsed.messages.length, 2);
});

test("app request: extra fields (user id, registered condition) are rejected, not forwarded", () => {
  assert.equal(parseAppRequest(appBody({ user_id: "u-1" })), null);
  assert.equal(parseAppRequest(appBody({ condition: "hypertension" })), null);
  const extraInMessage = JSON.stringify({
    request_id: REQUEST_ID,
    stream: true,
    messages: [{ role: "user", content: "q", name: "김철수" }],
  });
  assert.equal(parseAppRequest(extraInMessage), null);
});

test("app request: malformed bodies are rejected", () => {
  for (const bad of [
    "not json",
    appBody({ request_id: "123" }),
    appBody({ stream: false }),
    appBody({ messages: [] }),
    appBody({ messages: [{ role: "user", content: "" }] }),
    appBody({ messages: [{ role: "tool", content: "x" }] }),
    appBody({ messages: [{ role: "user", content: "q" }, { role: "assistant", content: "a" }] }),
    appBody({ messages: Array.from({ length: 13 }, () => ({ role: "user", content: "q" })) }),
    appBody({ messages: [{ role: "user", content: "가".repeat(12_001) }] }),
  ]) {
    assert.equal(parseAppRequest(bad), null, bad.slice(0, 80));
  }
});

// ---- upstream translation ---------------------------------------------------------------------------------------

test("upstream body: raw-model endpoint shape, no temperature/user/request id", () => {
  const body = JSON.parse(
    buildUpstreamBody(
      { baseUrl: "x", apiKey: "k", modelId: "gpt-6-luna", reasoningEffort: "low", maxCompletionTokens: 4096 },
      [{ role: "user", content: "q" }],
    ),
  );
  assert.deepEqual(Object.keys(body).sort(), ["max_completion_tokens", "messages", "model", "reasoning_effort", "stream", "stream_options"]);
  assert.equal(body.model, "gpt-6-luna");
  assert.equal(body.stream, true);
  assert.deepEqual(body.stream_options, { include_usage: true });
  assert.ok(body.max_completion_tokens >= 4096);
  const noEffort = JSON.parse(
    buildUpstreamBody({ baseUrl: "x", apiKey: "k", modelId: "m", reasoningEffort: "", maxCompletionTokens: 4096 }, []),
  );
  assert.equal("reasoning_effort" in noEffort, false);
  assert.equal(upstreamUrl("https://h.example/"), "https://h.example/v1/chat/completions");
});

async function collect(parts: string[], size = 7): Promise<unknown[]> {
  const out: unknown[] = [];
  for await (const e of translateUpstream(byteStream(parts, size))) out.push(e);
  return out;
}

test("translate: deltas only from choices[0].delta.content, credits trailer -> done.usage", async () => {
  for (const size of [1, 3, 7, 64, 4096]) {
    const out = await collect(HAPPY_UPSTREAM, size);
    const deltas = out.filter((e: any) => "delta" in e).map((e: any) => e.delta).join("");
    assert.equal(deltas, '{"t":"general","text":"이건 AI의 설명이에요."}\n{"t":"end"}', `chunk size ${size}`);
    assert.deepEqual(out.at(-1), { done: true, usage: { credits: 3 } });
  }
});

test("translate: upstream error event after credits trailer -> single error", async () => {
  const out = await collect([chunk("부분"), chunk(null, { credits: 1 }), `data: ${JSON.stringify({ error: { message: "secret detail" } })}\n\n`, "data: [DONE]\n\n"]);
  assert.deepEqual(out, [{ delta: "부분" }, { error: { code: "upstream_error" } }]);
  assert.equal(JSON.stringify(out).includes("secret detail"), false);
});

test("translate: stream cut before [DONE] or garbage -> upstream_error (fail-closed)", async () => {
  assert.deepEqual(await collect([chunk("a")]), [{ delta: "a" }, { error: { code: "upstream_error" } }]);
  assert.deepEqual(await collect(["data: {not json\n\n"]), [{ error: { code: "upstream_error" } }]);
  assert.deepEqual(await collect([": keep-alive\n\n", "data: [DONE]"]), [{ done: true, usage: { credits: null } }]);
});

// ---- handler ----------------------------------------------------------------------------------------------------

test("handle: happy path streams deltas then done, upstream gets key but no app identifiers", async () => {
  const h = harness();
  const res = await handle(post(appBody()), await withTokenHash(h.env), h.deps);
  assert.equal(res.status, 200);
  assert.match(res.headers.get("content-type") ?? "", /^text\/event-stream/);
  const evs = await events(res);
  assert.deepEqual(evs.at(-1), { done: true, usage: { credits: 3 } });
  assert.equal(evs.filter((e: any) => "delta" in e).map((e: any) => e.delta).join(""), '{"t":"general","text":"이건 AI의 설명이에요."}\n{"t":"end"}');

  assert.equal(h.calls.length, 1);
  const call = h.calls[0];
  assert.equal(call.url, "https://upstream.example/v1/chat/completions");
  assert.equal((call.init.headers as Record<string, string>).authorization, `Bearer ${SECRET_KEY}`);
  const upstreamBody = String(call.init.body);
  assert.equal(upstreamBody.includes(REQUEST_ID), false);
  assert.equal(upstreamBody.includes(TOKEN), false);
  assert.deepEqual(JSON.parse(upstreamBody).messages, [
    { role: "system", content: SYSTEM },
    { role: "user", content: QUESTION },
  ]);
  assert.deepEqual(h.rateKeys, [await sha256Hex(TOKEN)]);
});

test("handle: logs carry only status/latency/outcome/credits/upstream_status, never bodies, keys, tokens or ids", async () => {
  const h = harness();
  const res = await handle(post(appBody()), await withTokenHash(h.env), h.deps);
  await res.text();
  assert.equal(h.logs.length, 1);
  assert.deepEqual(Object.keys(h.logs[0]).sort(), ["credits", "latency_ms", "outcome", "status", "upstream_status"]);
  assert.equal(h.logs[0].outcome, "done");
  assert.equal(h.logs[0].upstream_status, 200);
  assert.equal(h.logs[0].credits, 3);
  const dumped = JSON.stringify(h.logs);
  for (const secret of [QUESTION, SYSTEM, "김철수", TOKEN, SECRET_KEY, REQUEST_ID, "AI의 설명"]) {
    assert.equal(dumped.includes(secret), false, secret);
  }
});

test("handle: auth, rate limit and body validation happen before any upstream call", async () => {
  const cases: Array<[string, Request, number, string, boolean?]> = [
    ["no auth", post(appBody(), { authorization: "" }), 401, "unauthorized"],
    ["wrong token", post(appBody(), { authorization: "Bearer another-token-0000000000" }), 401, "unauthorized"],
    ["rate limited", post(appBody()), 429, "rate_limited", false],
    ["bad body", post(appBody({ user_id: "u" })), 400, "bad_request"],
    ["wrong content type", post(appBody(), { "content-type": "text/plain" }), 400, "bad_request"],
  ];
  for (const [name, req, status, code, allow] of cases) {
    const h = harness({ allow });
    const res = await handle(req, await withTokenHash(h.env), h.deps);
    assert.equal(res.status, status, name);
    assert.deepEqual(await res.json(), { error: { code } }, name);
    assert.equal(h.calls.length, 0, name);
  }
});

test("handle: missing secrets or limiter fail closed with 503", async () => {
  for (const env of [{ UPSTREAM_API_KEY: "" }, { APP_TOKEN_SHA256: "" }, { RATE_LIMITER: undefined }, { UPSTREAM_BASE_URL: "http://plain.example" }]) {
    const h = harness();
    const res = await handle(post(appBody()), { ...(await withTokenHash(h.env)), ...env }, h.deps);
    assert.equal(res.status, 503);
    assert.equal(h.calls.length, 0);
  }
});

test("handle: routing", async () => {
  const h = harness();
  const env = await withTokenHash(h.env);
  assert.equal((await handle(new Request("https://relay.example/v1/other", { method: "POST" }), env, h.deps)).status, 404);
  assert.equal((await handle(new Request("https://relay.example/v1/chat"), env, h.deps)).status, 405);
});

test("handle: upstream HTTP errors map to codes inside the event stream, body not forwarded", async () => {
  const expected: Array<[number, string]> = [
    [400, "bad_request"],
    [401, "upstream_error"],
    [403, "upstream_error"],
    [404, "upstream_error"],
    [429, "rate_limited"],
    [502, "upstream_error"],
  ];
  for (const [status, code] of expected) {
    const h = harness({ upstream: () => new Response(`{"error":"echo ${QUESTION}"}`, { status }) });
    const res = await handle(post(appBody()), await withTokenHash(h.env), h.deps);
    const text = await res.text();
    assert.equal(text, `data: ${JSON.stringify({ error: { code } })}\n\n`, String(status));
    assert.equal(h.logs[0].outcome, code);
  }
});

test("handle: upstream that never finishes -> upstream_timeout", async () => {
  const h = harness({
    timeoutMs: 20,
    upstream: () =>
      new Response(
        new ReadableStream({
          start(controller) {
            controller.enqueue(new TextEncoder().encode(chunk("느린")));
          },
        }),
        { status: 200 },
      ),
  });
  // a real fetch body errors once its request signal aborts; emulate that for the fake
  const realFetch = h.deps.fetch;
  h.deps.fetch = async (url, init) => {
    const res = await realFetch(url, init);
    const reader = res.body!.getReader();
    const body = new ReadableStream<Uint8Array>({
      async pull(controller) {
        const aborted = new Promise<never>((_, reject) => init.signal!.addEventListener("abort", () => reject(new Error("aborted"))));
        const { value, done } = await Promise.race([reader.read(), aborted]);
        if (done) controller.close();
        else controller.enqueue(value);
      },
    });
    return new Response(body, { status: 200 });
  };
  const res = await handle(post(appBody()), await withTokenHash(h.env), h.deps);
  assert.deepEqual(await events(res), [{ delta: "느린" }, { error: { code: "upstream_timeout" } }]);
  assert.equal(h.logs[0].outcome, "upstream_timeout");
});

test("handle: network failure reaching upstream -> upstream_error", async () => {
  const h = harness({
    upstream: () => {
      throw new TypeError("network down");
    },
  });
  const res = await handle(post(appBody()), await withTokenHash(h.env), h.deps);
  assert.deepEqual(await events(res), [{ error: { code: "upstream_error" } }]);
});

// ---- static review checks ---------------------------------------------------------------------------------------

test("source: the only console call is the structured LogEntry line in index.ts", () => {
  const dir = new URL("../src/", import.meta.url);
  const hits: string[] = [];
  for (const file of readdirSync(dir, { recursive: true, encoding: "utf8" })) {
    if (!file.endsWith(".ts")) continue;
    const text = readFileSync(new URL(file, dir), "utf8");
    for (const line of text.split("\n")) if (/console\./.test(line)) hits.push(`${file}: ${line.trim()}`);
  }
  assert.deepEqual(hits, ["index.ts: const log = (entry: LogEntry) => console.log(JSON.stringify(entry));"]);
});

test("config: no secret values in wrangler.toml", () => {
  const toml = readFileSync(new URL("../wrangler.toml", import.meta.url), "utf8");
  assert.doesNotMatch(toml, /^\s*(UPSTREAM_API_KEY|APP_TOKEN_SHA256)\s*=/m);
  assert.match(toml, /MODEL_ID = "gpt-6-luna"/);
  assert.match(toml, /invocation_logs = false/);
});
