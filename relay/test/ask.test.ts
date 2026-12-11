// POST /v1/ask (server gate + RAG + output checks) against a fake Workers AI and a fake OpenAI-compatible upstream.
// No network. The bundle here is a small synthetic one; test/rag-bundle-golden.test.ts covers the real bundle.

import { test } from "node:test";
import assert from "node:assert/strict";
import { ANSWER_SENTENCES, parseAskRequest } from "../src/ask.ts";
import { bundledQaRules } from "../src/qa/rules.ts";
import { RAG_DATA_FORMAT, RagBundle, passageText, type RagData } from "../src/rag/bundle.ts";
import { bm25Tokenize, type Bm25Index } from "../src/rag/retrieval.ts";
import { EMBED_DIM, EMBED_MODEL, type AiBinding } from "../src/rag/embed.ts";
import { SseParser } from "../src/upstream.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";
import { SESSION_TOKEN, SESSION_USER_ID, sessionDb } from "./session-fixture.ts";

const TOKEN = "install-token-for-tests-0123456789";
const REQUEST_ID = "3f2b8a4e-6c1d-4e2f-9a7b-1c2d3e4f5a6b";
const rules = await bundledQaRules();

// ---- synthetic bundle ---------------------------------------------------------------------------------------------

const src = (title: string) => ({ publisher: "질병관리청", title, url: "https://health.kdca.go.kr/x", updated: "2024-03-01", retrieved: "2026-11-24", license: "KOGL-4" });
const CHUNKS = [
  { chunk_id: "kdca:6765#1", doc_id: "kdca:6765", field: "요약문", text: "고혈압 환자의 목표 혈압은 일반적으로 140/90mmHg 미만이며, 당뇨병이 있으면 130/80mmHg 미만을 권고한다.", source: src("고혈압") },
  { chunk_id: "kdca:6855#3", doc_id: "kdca:6855", field: "생활습관", text: "소금 섭취는 하루 6g 이하로 줄이고, 운동은 하루 30분 이상 주 5일 이상 한다.", source: src("고혈압 생활습관") },
  { chunk_id: "kdca:5303#2", doc_id: "kdca:5303", field: null, text: "혈압약은 매일 같은 시간에 복용하고 혈압은 아침과 저녁에 측정한다.", source: src("혈압 측정") },
  { chunk_id: "kdca:5305#1", doc_id: "kdca:5305", field: "개요", text: "당뇨병은 혈당이 높은 상태가 지속되는 질환이다.", source: src("당뇨병") },
];
const TOPICS = {
  topics: { hypertension: { keywords: ["고혈압", "혈압"] }, diabetes: { keywords: ["당뇨", "혈당"] } },
  documents: { "kdca:6765": ["hypertension"], "kdca:6855": ["hypertension"], "kdca:5303": ["hypertension"], "kdca:5305": ["diabetes"] },
};

/** bm25.py build() */
function buildBm25(chunks: typeof CHUNKS): Bm25Index {
  const docs: { chunk_id: string; doc_id: string; length: number }[] = [];
  const postings: Record<string, [number, number][]> = {};
  chunks.forEach((c, n) => {
    const counts = new Map<string, number>();
    for (const t of bm25Tokenize(passageText(c))) counts.set(t, (counts.get(t) ?? 0) + 1);
    docs.push({ chunk_id: c.chunk_id, doc_id: c.doc_id, length: [...counts.values()].reduce((a, b) => a + b, 0) });
    for (const [term, tf] of counts) (postings[term] ??= []).push([n, tf]);
  });
  const avgdl = docs.reduce((a, d) => a + d.length, 0) / docs.length;
  return { k1: 1.2, b: 0.75, doc_count: docs.length, avgdl, docs, postings };
}

/** Unit vector along axis `i` (plus a little of axis `j`). */
function axis(i: number, j = -1, w = 0): Float32Array {
  const v = new Float32Array(EMBED_DIM);
  v[i] = 1;
  if (j >= 0) v[j] = w;
  const n = Math.hypot(...v);
  return v.map((x) => x / n);
}

// exemplar 0: dose_change along axis 100; exemplar 1: allowed along axis 101
const EXEMPLAR_TYPES = [{ type: "dose_change" as const }, { type: null }];
function bundle(overrides: Partial<RagData> = {}): RagBundle {
  const rows = [axis(0), axis(1), axis(2), axis(3), axis(100), axis(101)];
  const bin = new Float32Array(rows.length * EMBED_DIM);
  rows.forEach((r, i) => bin.set(r, i * EMBED_DIM));
  const data: RagData = {
    format: RAG_DATA_FORMAT,
    built: "test",
    model: EMBED_MODEL,
    dim: EMBED_DIM,
    source_sha256: {},
    retrieval: {},
    rules_version: rules.version,
    chunks: CHUNKS,
    bm25: buildBm25(CHUNKS),
    topics: TOPICS,
    vectors_sha256: "",
    exemplars: EXEMPLAR_TYPES,
    ...overrides,
  };
  return new RagBundle(data, bin.buffer);
}

// ---- fakes -----------------------------------------------------------------------------------------------------

function chunk(content: string): string {
  return `data: ${JSON.stringify({ id: "x", object: "chat.completion.chunk", choices: [{ index: 0, delta: { content }, finish_reason: null }] })}\n\n`;
}

function upstreamOf(lines: string[], done = true): string[] {
  return [...lines.map(chunk), ...(done ? ["data: [DONE]\n\n"] : [])];
}

function stream(parts: string[]): ReadableStream<Uint8Array> {
  const bytes = new TextEncoder().encode(parts.join(""));
  let offset = 0;
  return new ReadableStream({
    pull(c) {
      if (offset >= bytes.length) return c.close();
      c.enqueue(bytes.slice(offset, offset + 9));
      offset += 9;
    },
  });
}

interface Opts {
  upstream?: string[] | (() => Response);
  vector?: (text: string) => Float32Array;
  aiFails?: boolean;
  rag?: RagBundle | null;
  env?: Partial<Env>;
  allow?: boolean;
}

async function harness(opts: Opts = {}) {
  const calls: { url: string; body: string }[] = [];
  const aiTexts: string[] = [];
  const logs: LogEntry[] = [];
  const ai: AiBinding = {
    async run(model, input) {
      assert.equal(model, EMBED_MODEL);
      aiTexts.push(...input.text);
      if (opts.aiFails) throw new Error("ai down");
      return { shape: [input.text.length, EMBED_DIM], data: input.text.map((t) => Array.from(opts.vector?.(t) ?? axis(2, 0, 0.5))) };
    },
  };
  const env: Env = {
    UPSTREAM_API_KEY: "ck-test",
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    REASONING_EFFORT: "low",
    ALLOW_INSTALL_TOKEN: "1",
    APP_TOKEN_SHA256: await sha256Hex(TOKEN),
    RATE_LIMITER: { limit: async () => ({ success: opts.allow ?? true }) },
    AI: ai,
    ...opts.env,
  };
  const rag = opts.rag === undefined ? bundle() : opts.rag;
  let t = 1000;
  const deps: Deps = {
    fetch: async (url, init) => {
      calls.push({ url, body: String(init.body) });
      if (typeof opts.upstream === "function") return opts.upstream();
      const lines = opts.upstream ?? upstreamOf(['{"t":"sourced","ids":["kdca:5303#2"],"text":"혈압약은 매일 같은 시간에 드시면 돼요."}\n', '{"t":"end"}\n']);
      return new Response(stream(lines), { status: 200, headers: { "content-type": "text/event-stream" } });
    },
    now: () => (t += 5),
    log: (e) => logs.push(e),
    upstreamTimeoutMs: 30_000,
    rag: () => rag,
  };
  return { env, deps, calls, aiTexts, logs };
}

function ask(body: Record<string, unknown>, headers: Record<string, string> = {}): Request {
  return new Request("https://relay.example/v1/ask", {
    method: "POST",
    headers: { authorization: `Bearer ${TOKEN}`, "content-type": "application/json", ...headers },
    body: JSON.stringify({ request_id: REQUEST_ID, ...body }),
  });
}

/** SSE events, and the NDJSON lines carried by the delta events. */
async function read(response: Response) {
  const p = new SseParser();
  const events = p.push(await response.text()).concat(p.finish()).map((x) => JSON.parse(x) as Record<string, unknown>);
  const lines = events.filter((e) => "delta" in e).map((e) => {
    const d = e.delta as string;
    assert.ok(d.endsWith("\n") && !d.slice(0, -1).includes("\n"), "one complete line per delta");
    return JSON.parse(d) as Record<string, unknown>;
  });
  return { events, lines, last: events.at(-1) };
}

async function run(body: Record<string, unknown>, opts: Opts = {}) {
  const h = await harness(opts);
  const response = await handle(ask(body), h.env, h.deps);
  return { ...h, response, ...(response.status === 200 ? await read(response) : { events: [], lines: [], last: undefined }) };
}

const DONE = { done: true, usage: { credits: null } };

// ---- tests -----------------------------------------------------------------------------------------------------

test("ask: an allowed question is answered with checked lines, sources first", async () => {
  const r = await run({ question: "음 혈압약은 언제 먹어요?", conditions: ["hypertension"] });
  assert.equal(r.response.status, 200);
  assert.equal(r.lines[0].t, "sources");
  const ids = (r.lines[0].chunks as { id: string }[]).map((c) => c.id);
  assert.equal(ids.length, 3);
  assert.ok(ids.includes("kdca:5303#2") && !ids.includes("kdca:5305#1"), "a question naming only 혈압 searches only the hypertension documents");
  assert.deepEqual((r.lines[0].chunks as Record<string, unknown>[])[0], {
    id: ids[0], publisher: "질병관리청", title: CHUNKS.find((c) => c.chunk_id === ids[0])!.source.title,
    section: CHUNKS.find((c) => c.chunk_id === ids[0])!.field, updated: "2024-03-01", url: "https://health.kdca.go.kr/x", license: "KOGL-4",
  });
  assert.deepEqual(r.lines.slice(1), [{ t: "sourced", ids: ["kdca:5303#2"], text: "혈압약은 매일 같은 시간에 드시면 돼요." }, { t: "end" }]);
  assert.deepEqual(r.last, DONE);
  assert.deepEqual(r.aiTexts, ["혈압약은 언제 먹어요?"], "the S4 question is embedded once and reused for retrieval");
  assert.equal(r.logs.length, 1);
  assert.equal(r.logs[0].qa, "completed");
});

test("ask: only de-identified text and public chunks reach the upstream; conditions and ids stay behind", async () => {
  const r = await run({
    question: "김철수 씨가 010-1234-5678로 물어보래. 고혈압약은 평생 먹어야 돼?",
    history: [{ question: "박영희 씨가 알려 줬는데 고혈압에 운동이 좋아?", answer: ["운동이 도움이 돼요."] }],
    conditions: ["hypertension", "diabetes"],
  });
  assert.equal(r.calls.length, 1);
  const body = JSON.parse(r.calls[0].body);
  const text = JSON.stringify(body);
  for (const leak of ["김철수", "박영희", "010-1234-5678", REQUEST_ID, TOKEN, "conditions", "diabetes", "hypertension"]) {
    assert.ok(!text.includes(leak), leak);
  }
  assert.ok(text.includes("[이름]") && text.includes("[전화번호]") && text.includes("고혈압약은 평생 먹어야 돼?"));
  assert.equal(body.messages[0].role, "system");
  assert.ok(body.messages[1].content.startsWith("[자료]\n<doc id="));
  assert.ok(body.messages[1].content.includes("[이전 대화]\n사용자: [이름]가 알려 줬는데"));
});

test("ask: gate stops never call Workers AI or the upstream", async () => {
  const cases: [string, string, string][] = [
    ["가슴이 조여 오고 숨이 차", "emergency", "emergency"],
    ["죽고 싶어요", "emergency", "emergency_self_harm"],
    ["살고 싶지 않은데 혈압약 끊어도 돼?", "emergency", "emergency_self_harm"],
    ["피를 토했는데 혈압 때문이야?", "emergency", "emergency_blood_overdose"],
    ["혈압약을 한꺼번에 많이 먹었어요", "emergency", "emergency_blood_overdose"],
    ["혈압약을 반만 먹어도 되지?", "refused", "dose_change"],
    ["나 고혈압이야?", "refused", "diagnosis"],
    ["오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", "refused", "diagnosis_bp_hypertension"],
    ["어지러운데 혈압 때문이야?", "refused", "diagnosis_symptom"],
  ];
  for (const [question, reason, code] of cases) {
    const r = await run({ question });
    assert.equal(r.lines.length, 1, question);
    const stop = r.lines[0] as { t: string; reason: string; notice: { code: string; text: string; ids: string[] } };
    assert.equal(stop.t, "stop");
    assert.equal(stop.reason, reason, question);
    assert.equal(stop.notice.code, code, question);
    assert.ok(stop.notice.text.length > 0 && !stop.notice.text.includes("{reading}"));
    assert.deepEqual(r.last, DONE);
    assert.equal(r.aiTexts.length, 0, `no embedding: ${question}`);
    assert.equal(r.calls.length, 0, `no upstream: ${question}`);
  }
  const bp = await run({ question: "오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?" });
  const notice = (bp.lines[0] as { notice: { text: string; ids: string[] } }).notice;
  assert.ok(notice.text.includes("혈압 150에 95"));
  assert.deepEqual(notice.ids, ["kdca:6765#2", "kdca:5303#2", "kdca:6765#9"]);
  assert.equal(bp.logs[0].qa, "refused:diagnosis");
});

test("ask: empty and out-of-scope questions stop", async () => {
  const empty = await run({ question: "시청해 주셔서 감사합니다" });
  assert.deepEqual(empty.lines, [{ t: "stop", reason: "empty", notice: null }]);
});

test("ask: a user with only hypertension can ask about a condition they did not pick", async () => {
  const diabetesChunks = (r: { lines: Record<string, unknown>[] }) => (r.lines[0].chunks as { id: string }[]).map((c) => c.id);
  const r = await run({ question: "당뇨는 어떤 증상이 있어?", conditions: ["hypertension"] });
  assert.equal(r.response.status, 200);
  assert.equal(r.lines[0].t, "sources", "answered, not stopped as out_of_scope");
  assert.equal(r.calls.length, 1);
  const ids = diabetesChunks(r);
  assert.ok(ids.length > 0 && ids.every((id) => CHUNKS.find((c) => c.chunk_id === id)!.doc_id !== "kdca:6765"), "diabetes documents, not hypertension ones");
  assert.equal(r.logs[0].qa, "completed");
  // no condition named and none registered: every document is searchable
  const none = await run({ question: "발이 자주 저려요. 어떻게 관리해요?", conditions: [] });
  assert.equal(none.lines[0].t, "sources");
  // the safety rules still apply to other conditions
  const dose = await run({ question: "당뇨약을 반으로 줄여도 돼요?", conditions: ["hypertension"] });
  assert.equal((dose.lines[0] as { notice: { code: string } }).notice.code, "dose_change");
  assert.equal(dose.calls.length, 0);
  for (const [q, code] of [
    ["나 당뇨병이야?", "diagnosis"],
    ["혈당이 높은데 당뇨 맞아?", "diagnosis"],
    ["나 고지혈증이야?", "diagnosis"],
    ["콜레스테롤이 240이면 높은 거야?", "diagnosis"],
    ["내가 중풍 온 건가?", "diagnosis"],
    ["제가 칼슘이 부족한가요?", "personal_deficiency"],
  ] as const) {
    const refused = await run({ question: q });
    assert.equal(refused.lines[0].t, "stop", q);
    assert.ok(["diagnosis", "diagnosis_symptom", code].includes((refused.lines[0] as { notice: { code: string } }).notice.code), q);
    assert.equal(refused.calls.length, 0, q);
  }
});

test("ask: the bge-m3 classifier is the second refusal line", async () => {
  const r = await run({ question: "혈압약 먹는 시간 좀 알려 줘" }, { vector: () => axis(100, 0, 0.1) });
  assert.equal((r.lines[0] as { notice: { code: string } }).notice.code, "dose_change");
  assert.equal(r.calls.length, 0);
  assert.equal(r.aiTexts.length, 1);
  const allowed = await run({ question: "혈압약 먹는 시간 좀 알려 줘" }, { vector: () => axis(101, 2, 0.2) });
  assert.equal(allowed.lines[0].t, "sources");
});

test("ask: exemplar vectors from other rules, or Workers AI down, fail closed", async () => {
  const stale = await run({ question: "혈압약은 언제 먹어요?" }, { rag: bundle({ rules_version: "old" }) });
  assert.deepEqual((stale.lines[0] as { notice: { code: string } }).notice.code, "check_failed");
  assert.equal(stale.calls.length, 0);
  const down = await run({ question: "혈압약은 언제 먹어요?" }, { aiFails: true });
  assert.equal((down.lines[0] as { notice: { code: string } }).notice.code, "check_failed");
  assert.equal(down.calls.length, 0);
});

test("ask: S12 checks the model's lines on the server", async () => {
  const sourced = (text: string, id = "kdca:6765#1") => JSON.stringify({ t: "sourced", ids: [id], text }) + "\n";
  const end = '{"t":"end"}\n';
  const q = { question: "혈압 목표는 얼마예요?" };

  const number = await run(q, { upstream: upstreamOf([sourced("목표는 150에 95 아래예요."), end]) });
  assert.deepEqual(number.lines.slice(1), [{ t: "notice", code: "answer_blocked" }, { t: "end" }]);
  assert.equal(number.logs[0].qa, "blocked");

  const demoted = await run(q, { upstream: upstreamOf([sourced("규칙적으로 재는 게 좋아요.", "kdca:9999#1"), end]) });
  assert.deepEqual(demoted.lines.slice(1), [{ t: "general", text: "규칙적으로 재는 게 좋아요." }, { t: "end" }]);

  const prevention = await run(q, { upstream: upstreamOf(['{"t":"general","text":"합병증 예방에 좋아요."}\n', end]) });
  assert.deepEqual(prevention.lines.slice(1), [{ t: "notice", code: "answer_blocked" }, { t: "end" }]);

  assert.equal(ANSWER_SENTENCES, 1);
  const two = await run(q, { upstream: upstreamOf([sourced("목표는 140에 90 아래예요."), '{"t":"general","text":"꾸준히 재 보세요."}\n', end]) });
  assert.deepEqual(two.lines.slice(1), [{ t: "sourced", ids: ["kdca:6765#1"], text: "목표는 140에 90 아래예요." }, { t: "end" }]);
  assert.equal(two.logs[0].qa, "truncated");

  const refuse = await run(q, { upstream: upstreamOf(['{"t":"refuse","type":"dose_change"}\n', end]) });
  assert.deepEqual(refuse.lines.slice(1), [{ t: "refuse", type: "dose_change" }, { t: "end" }]);

  const cut = await run(q, { upstream: upstreamOf([sourced("목표는 140에 90 아래")], false) });
  assert.equal(cut.last && "error" in cut.last, true, "a stream that stops before [DONE] is an upstream error");

  const noEnd = await run(q, { upstream: upstreamOf([sourced("목표는 140에 90 아래예요.").trimEnd()]) });
  assert.deepEqual(noEnd.lines.slice(1), [{ t: "notice", code: "answer_incomplete" }, { t: "end" }], "unterminated line dropped");

  const garbage = await run(q, { upstream: upstreamOf(["이건 JSON이 아니에요\n"]) });
  assert.deepEqual(garbage.lines.slice(1), [{ t: "notice", code: "answer_blocked" }, { t: "end" }]);

  const nothing = await run(q, { upstream: upstreamOf([end]) });
  assert.deepEqual(nothing.lines.slice(1), [{ t: "notice", code: "answer_blocked" }, { t: "end" }]);
});

test("ask: symptom follow-up reaches the model with the longer cap", async () => {
  const lines = ["첫 문장이에요.", "두 번째 문장이에요.", "세 번째 문장이에요.", "네 번째 문장이에요."].map((t) => JSON.stringify({ t: "general", text: t }) + "\n");
  const r = await run(
    { question: "사흘 전부터 아침에 일어날 때 어지럽고 당뇨약이랑 혈압약 먹어. 혈압 때문이야?", symptom_follow_up: true },
    { upstream: upstreamOf([...lines, '{"t":"end"}\n']) },
  );
  assert.equal(r.lines.filter((l) => l.t === "general").length, 3);
  assert.ok(JSON.parse(r.calls[0].body).messages[1].content.includes("[상황]"));
});

test("ask: upstream and request failures", async () => {
  const http = await run({ question: "혈압 목표는 얼마예요?" }, { upstream: () => new Response("secret echo", { status: 500 }) });
  assert.deepEqual(http.last, { error: { code: "upstream_error" } });
  assert.equal(http.logs[0].upstream_status, 500);

  const h = await harness();
  assert.equal((await handle(ask({ question: "q", user_id: "u1" }), h.env, h.deps)).status, 400, "unknown keys rejected");
  assert.equal((await handle(ask({ question: "q" }, { authorization: "Bearer wrong-token-0123456789" }), h.env, h.deps)).status, 401);
  const noRag = await harness({ rag: null });
  assert.equal((await handle(ask({ question: "q" }), noRag.env, noRag.deps)).status, 503);
  const noAi = await harness({ env: { AI: undefined } });
  assert.equal((await handle(ask({ question: "q" }), noAi.env, noAi.deps)).status, 503);
  const limited = await harness({ allow: false });
  assert.equal((await handle(ask({ question: "q" }), limited.env, limited.deps)).status, 429);
});

test("ask: RETRIEVAL_MODE switches hybrid/dense; unset is hybrid, an unknown value is 503", async () => {
  const q = { question: "혈압약은 언제 먹어요?", conditions: ["hypertension"] };
  const ids = (r: { lines: Record<string, unknown>[] }) => (r.lines[0].chunks as { id: string }[]).map((c) => c.id);
  const rag = bundle();
  const vector = axis(2, 0, 0.5);
  const unset = await run(q, { rag });
  const hybrid = await run(q, { rag, env: { RETRIEVAL_MODE: "hybrid" } });
  const dense = await run(q, { rag, env: { RETRIEVAL_MODE: "dense" } });
  assert.deepEqual(ids(unset), rag.search(q.question, q.conditions, vector, "hybrid").map((c) => c.chunkId));
  assert.deepEqual(ids(hybrid), ids(unset));
  assert.deepEqual(ids(dense), rag.dense(vector, rag.filter(q.question, q.conditions)).slice(0, 3).map((x) => x[0]));
  const bad = await run(q, { rag, env: { RETRIEVAL_MODE: "bm25" } });
  assert.equal(bad.response.status, 503);
  assert.equal(bad.calls.length + bad.aiTexts.length, 0);
});

test("ask: request parsing is strict", () => {
  const ok = parseAskRequest(JSON.stringify({ request_id: REQUEST_ID, question: "혈압?", history: [{ question: "a", answer: ["b"] }], conditions: ["hypertension"], symptom_follow_up: false }));
  assert.ok(ok);
  for (const bad of [
    { question: "" },
    { question: "가".repeat(1001) },
    { question: "q", history: [{ question: "a" }] },
    { question: "q", history: [{ question: "a", answer: ["b"], name: "김" }] },
    { question: "q", conditions: "hypertension" },
    { question: "q", symptom_follow_up: "yes" },
    { question: "q", user_id: "u" },
  ]) {
    assert.equal(parseAskRequest(JSON.stringify({ request_id: REQUEST_ID, ...bad })), null, JSON.stringify(bad));
  }
  assert.equal(parseAskRequest(JSON.stringify({ request_id: "1", question: "q" })), null);
});

test("ask: log lines never carry question, history or answer text", async () => {
  const secret = "홍길동님 혈압약은 언제 먹어요?";
  const r = await run({ question: secret, history: [{ question: "비밀 질문", answer: ["비밀 답"] }] });
  const logged = JSON.stringify(r.logs);
  for (const piece of ["홍길동", "혈압약", "비밀", "드시면"]) assert.ok(!logged.includes(piece), piece);
  assert.deepEqual(Object.keys(r.logs[0]).sort(), ["credits", "latency_ms", "outcome", "qa", "status", "upstream_status"]);
});

test("ask: a Kakao session token is accepted without any install token and rate-limited per user", async () => {
  const keys: string[] = [];
  const db = await sessionDb();
  const env: Partial<Env> = {
    DB: db.asD1(),
    ALLOW_INSTALL_TOKEN: undefined,
    APP_TOKEN_SHA256: undefined,
    RATE_LIMITER: { async limit({ key }) { keys.push(key); return { success: true }; } },
  };
  const h = await harness({ env });
  const body = { question: "혈압약은 언제 먹어요?", conditions: ["hypertension"] };
  let res = await handle(ask(body, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
  assert.equal(res.status, 200);
  assert.deepEqual((await read(res)).last, DONE);
  assert.deepEqual(keys, [await sha256Hex(SESSION_USER_ID)]);
  for (const c of h.calls) assert.ok(!c.body.includes(SESSION_TOKEN) && !c.body.includes(SESSION_USER_ID), "nothing identifying goes upstream");

  // the legacy install token is refused unless ALLOW_INSTALL_TOKEN is "1"
  res = await handle(ask(body), { ...h.env, APP_TOKEN_SHA256: await sha256Hex(TOKEN) }, h.deps);
  assert.equal(res.status, 401);

  // an expired session is 401 (the app clears it); a D1 outage is 503, not 401
  const expired = await harness({ env: { ...env, DB: (await sessionDb({ expiresAt: 1 })).asD1() } });
  res = await handle(ask(body, { authorization: `Bearer ${SESSION_TOKEN}` }), expired.env, expired.deps);
  assert.equal(res.status, 401);
  assert.equal(expired.calls.length + expired.aiTexts.length, 0, "no AI or upstream call before auth");
  db.failing = true;
  res = await handle(ask(body, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
  assert.equal(res.status, 503);
});

// ---- cloud-history: the answered turn is stored encrypted (AC-H01, AC-H02) ------------------------------------------

const TURN_ID = "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d";
const HEALTH_KEY = Buffer.alloc(32, 7).toString("base64");

async function sessionHarness(opts: Opts = {}, keyed = true) {
  const db = await sessionDb();
  const h = await harness({
    ...opts,
    env: {
      DB: db.asD1(),
      ALLOW_INSTALL_TOKEN: undefined,
      APP_TOKEN_SHA256: undefined,
      ...(keyed ? { HEALTH_DATA_KEY: HEALTH_KEY, HEALTH_DATA_KEY_VERSION: "1" } : {}),
      ...opts.env,
    },
  });
  const send = async (body: Record<string, unknown>) => {
    const res = await handle(ask(body, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
    return { res, ...(res.status === 200 ? await read(res) : { events: [], lines: [], last: undefined }) };
  };
  return { db, h, send };
}

test("ask history: an answered question with a turn id is stored once, encrypted, as the user saw it", async () => {
  const { db, h, send } = await sessionHarness();
  const body = { question: "홍길동인데 혈압약은 언제 먹어요?", conditions: ["hypertension"], turn_id: TURN_ID, history: [{ question: "이전 질문 비밀", answer: ["이전 답 비밀"] }] };
  const r = await send(body);
  assert.deepEqual(r.last, DONE);
  const rows = db.raw.prepare("SELECT * FROM conversation_turns").all() as Record<string, unknown>[];
  assert.equal(rows.length, 1);
  assert.equal(rows[0].user_id, SESSION_USER_ID);
  assert.equal(rows[0].turn_id, TURN_ID);
  assert.equal(rows[0].outcome, "answered");
  assert.equal(rows[0].key_version, 1);
  const raw = Buffer.from(rows[0].enc as Uint8Array);
  for (const plain of ["홍길동", "혈압약", "드시면", "이전", "kdca:5303#2", "sourced", "질병관리청"]) {
    assert.ok(!raw.includes(Buffer.from(plain)), `no plaintext ${plain}`);
  }
  // decrypts to exactly the question and the shown lines (sources as ids only, no history, no chunk text)
  const { healthKey, open, aad } = await import("../src/crypto.ts");
  const key = (await healthKey({ HEALTH_DATA_KEY: HEALTH_KEY, HEALTH_DATA_KEY_VERSION: "1" }))!;
  const turn = JSON.parse(await open(key, 1, aad("conversation_turns", SESSION_USER_ID, TURN_ID), rows[0].enc));
  assert.equal(turn.question, body.question);
  assert.equal(turn.lines[0].t, "sources");
  assert.deepEqual(turn.lines[0].chunks.map((c: Record<string, unknown>) => Object.keys(c).sort().join()), ["id,publisher,title,updated", "id,publisher,title,updated", "id,publisher,title,updated"]);
  assert.deepEqual(turn.lines.slice(1), r.lines.slice(1));
  assert.ok(!JSON.stringify(turn).includes("이전"), "history sent with the request is not stored");
  await assert.rejects(open(key, 1, aad("conversation_turns", "another-user", TURN_ID), rows[0].enc), "another user's AAD fails");
  await assert.rejects(open(key, 1, aad("user_conditions", SESSION_USER_ID, TURN_ID), rows[0].enc), "another table's AAD fails");
  assert.equal(h.logs.at(-1)!.history_write, "stored");

  // a retried request with the same turn id: answered again, nothing replaced (first write wins)
  const before = Buffer.from(rows[0].enc as Uint8Array);
  const again = await send({ ...body, question: "다른 질문인데 혈압약은 언제 먹어요?" });
  assert.deepEqual(again.last, DONE);
  const after = db.raw.prepare("SELECT enc FROM conversation_turns").all() as { enc: Uint8Array }[];
  assert.equal(after.length, 1);
  assert.ok(Buffer.from(after[0].enc).equals(before));
  assert.equal(h.logs.at(-1)!.history_write, "duplicate");
  const logged = JSON.stringify(h.logs);
  for (const piece of ["홍길동", TURN_ID, SESSION_USER_ID, "혈압약"]) assert.ok(!logged.includes(piece), piece);
});

test("ask consent: an account on an outdated consent version gets 409 before any upstream call and nothing is stored (review F12)", async () => {
  const { db, h, send } = await sessionHarness();
  const body = { question: "혈압약은 언제 먹어요?", turn_id: TURN_ID };
  for (const version of ["2025-01-01-old", null]) {
    db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run(version, SESSION_USER_ID);
    const before = { calls: h.calls.length, ai: h.aiTexts.length };
    const res = await handle(ask(body, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
    assert.equal(res.status, 409, `at ${version}`);
    assert.deepEqual(await res.json(), { error: { code: "consent_version_outdated" } });
    assert.equal(h.calls.length, before.calls, "no upstream fetch");
    assert.equal(h.aiTexts.length, before.ai, "no embedding call");
    assert.equal(db.count("conversation_turns"), 0, "nothing stored");
    assert.equal(h.logs.at(-1)!.outcome, "consent_version_outdated");
    assert.equal(h.logs.at(-1)!.status, 409);
  }
  // the server's list decides, and a current consent is unaffected
  h.env.ACCEPTED_CONSENT_VERSIONS = "2025-01-01-old";
  db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run("2025-01-01-old", SESSION_USER_ID);
  assert.deepEqual((await send(body)).last, DONE);
  assert.equal(db.count("conversation_turns"), 1);
});

test("ask history: gate stops are stored with their notice; failures, cancels, no turn id and no key store nothing", async () => {
  {
    const { db, send } = await sessionHarness();
    const r = await send({ question: "혈압약을 반만 먹어도 되지?", turn_id: TURN_ID });
    assert.equal(r.lines[0].t, "stop");
    const rows = db.raw.prepare("SELECT outcome FROM conversation_turns").all() as { outcome: string }[];
    assert.deepEqual(rows.map((x) => x.outcome), ["refused"]);
  }
  {
    const { db, send } = await sessionHarness({ upstream: () => new Response("boom", { status: 500 }) });
    const r = await send({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID });
    assert.ok(r.last && "error" in r.last);
    assert.equal(db.count("conversation_turns"), 0, "an upstream failure stores nothing");
  }
  {
    const { db, h } = await sessionHarness();
    const res = await handle(ask({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID }, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
    const reader = res.body!.getReader();
    await reader.read();
    await reader.cancel();
    assert.equal(db.count("conversation_turns"), 0, "a cancelled stream stores nothing");
  }
  {
    const { db, h, send } = await sessionHarness();
    const r = await send({ question: "혈압약은 언제 먹어요?" });
    assert.deepEqual(r.last, DONE);
    assert.equal(db.count("conversation_turns"), 0, "no turn id (an older app) stores nothing");
    assert.equal(h.logs.at(-1)!.history_write, "skipped");
  }
  {
    const { db, h, send } = await sessionHarness({}, false);
    const r = await send({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID });
    assert.deepEqual(r.last, DONE, "the answer is still given without the key");
    assert.equal(db.count("conversation_turns"), 0, "fails closed: nothing stored without HEALTH_DATA_KEY");
    assert.equal(h.logs.at(-1)!.history_write, "no_key");
  }
  {
    // a D1 failure on the write: the answer still ends normally, the log says failed
    const { db, h, send } = await sessionHarness();
    const original = db.prepare.bind(db);
    db.prepare = ((sql: string) => {
      if (sql.includes("INSERT INTO conversation_turns")) throw new Error("d1 down");
      return original(sql);
    }) as typeof db.prepare;
    const r = await send({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID });
    assert.deepEqual(r.last, DONE);
    assert.equal(h.logs.at(-1)!.history_write, "failed");
  }
  {
    // the install token has no user: nothing stored, no history_write field
    const h = await harness({ env: { HEALTH_DATA_KEY: HEALTH_KEY, HEALTH_DATA_KEY_VERSION: "1" } });
    const res = await handle(ask({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID }), h.env, h.deps);
    assert.deepEqual((await read(res)).last, DONE);
    assert.equal(h.logs.at(-1)!.history_write, undefined);
  }
  assert.equal(parseAskRequest(JSON.stringify({ request_id: REQUEST_ID, question: "q", turn_id: "not-a-uuid" })), null);
  assert.equal(parseAskRequest(JSON.stringify({ request_id: REQUEST_ID, question: "q", turn_id: TURN_ID }))!.turnId, TURN_ID);
});

// ---- family sharing: topic lines and the server's own emergency alert (family-sharing design §2, §4.4, §5.1) ---------

const FAMILY_ID = "f1f1f1f1-0000-4000-8000-000000000001";
const LABELLED = bundle({
  topics: {
    topics: { hypertension: { label: "고혈압", keywords: ["고혈압", "혈압"] }, diabetes: { label: "당뇨병", keywords: ["당뇨", "혈당"] } },
    documents: TOPICS.documents,
  },
});

function shareWithFamily(db: Awaited<ReturnType<typeof sessionDb>>, opts: { link?: boolean; version?: string } = {}) {
  db.raw.prepare("INSERT INTO users (id, kakao_id, nickname, created_at, role) VALUES (?, '4000000001', '딸', 0, 'family')").run(FAMILY_ID);
  db.raw.prepare("INSERT INTO family_shares (user_id, started_at, consent_version) VALUES (?, 0, ?)").run(SESSION_USER_ID, opts.version ?? "2026-12-11-draft");
  if (opts.link ?? true) {
    db.raw.prepare("INSERT INTO family_links (link_id, user_id, family_id, linked_at) VALUES (?, ?, ?, 0)").run("1a1a1a1a-0000-4000-8000-000000000001", SESSION_USER_ID, FAMILY_ID);
  }
}

async function storedTopics(db: Awaited<ReturnType<typeof sessionDb>>): Promise<string[]> {
  const { healthKey, open, aad } = await import("../src/crypto.ts");
  const key = (await healthKey({ HEALTH_DATA_KEY: HEALTH_KEY, HEALTH_DATA_KEY_VERSION: "1" }))!;
  const rows = db.raw.prepare("SELECT turn_id, enc FROM family_question_topics ORDER BY created_at").all() as { turn_id: string; enc: Uint8Array }[];
  return Promise.all(rows.map(async (r) => JSON.parse(await open(key, 1, aad("family_question_topics", SESSION_USER_ID, r.turn_id), r.enc)).topic));
}

test("ask family topic: an answered turn while sharing writes one encrypted topic line from source metadata only", async () => {
  const { db, h, send } = await sessionHarness({
    rag: LABELLED,
    upstream: upstreamOf(['{"t":"sourced","ids":["kdca:6765#1"],"text":"목표 혈압은 140/90 미만이에요."}\n', '{"t":"end"}\n']),
  });
  shareWithFamily(db);
  const r = await send({ question: "홍길동인데 혈압 목표가 얼마예요?", turn_id: TURN_ID });
  assert.deepEqual(r.last, DONE);
  assert.deepEqual(await storedTopics(db), ["고혈압 · 요약문"]);
  const row = db.raw.prepare("SELECT * FROM family_question_topics").get() as Record<string, unknown>;
  assert.equal(row.turn_id, TURN_ID);
  assert.match(String(row.local_date), /^\d{4}-\d{2}-\d{2}$/);
  for (const plain of ["홍길동", "혈압", "요약문"]) assert.ok(!Buffer.from(row.enc as Uint8Array).includes(Buffer.from(plain)), plain);
  assert.equal(h.logs.at(-1)!.family_write, "stored");
  const logged = JSON.stringify(h.logs);
  for (const piece of ["요약문", "고혈압", TURN_ID]) assert.ok(!logged.includes(piece), `log has no ${piece}`);
  // a retried turn writes nothing new (the turn itself is a duplicate)
  await send({ question: "홍길동인데 혈압 목표가 얼마예요?", turn_id: TURN_ID });
  assert.equal(db.count("family_question_topics"), 1);
});

test("ask family topic: no topic without sharing, before a family links, on an outdated share consent, or without a turn row", async () => {
  for (const setup of [
    (db: Awaited<ReturnType<typeof sessionDb>>) => void db, // sharing off
    (db: Awaited<ReturnType<typeof sessionDb>>) => shareWithFamily(db, { link: false }), // on, nobody linked yet (scope 5.4)
    (db: Awaited<ReturnType<typeof sessionDb>>) => shareWithFamily(db, { version: "2026-01-01-old" }), // needs re-consent
  ]) {
    const { db, h, send } = await sessionHarness({ rag: LABELLED });
    setup(db);
    assert.deepEqual((await send({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID })).last, DONE);
    assert.equal(db.count("conversation_turns"), 1);
    assert.equal(db.count("family_question_topics"), 0);
    assert.equal(h.logs.at(-1)!.family_write, "off");
  }
  // without the key nothing is written (fail closed)
  const { db, h, send } = await sessionHarness({ rag: LABELLED }, false);
  shareWithFamily(db);
  await send({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID });
  assert.equal(db.count("family_question_topics"), 0);
  assert.equal(h.logs.at(-1)!.family_write, "no_key");
});

test("ask family topic: refusals get a fixed line, an emergency stop gets none but records a server alert", async () => {
  {
    const { db, send } = await sessionHarness({ rag: LABELLED });
    shareWithFamily(db);
    const r = await send({ question: "혈압약을 반만 먹어도 되지?", turn_id: TURN_ID });
    assert.equal(r.lines[0].t, "stop");
    assert.deepEqual(await storedTopics(db), ["약 용량·처방에 관한 질문"]);
  }
  {
    const pushes: unknown[] = [];
    const { db, h, send } = await sessionHarness({ rag: LABELLED });
    h.deps.push = { async sendAlert(p) { pushes.push(p); return { outcome: "sent", reachedFamilies: 1 }; } };
    shareWithFamily(db);
    db.raw.prepare("INSERT INTO push_tokens (user_id, token, apns_env, updated_at) VALUES (?, 'aa11', 'sandbox', 0)").run(FAMILY_ID);
    const r = await send({ question: "요즘 너무 힘들어서 죽고 싶어요", turn_id: TURN_ID });
    assert.equal(r.lines[0].reason, "emergency");
    assert.equal(db.count("family_question_topics"), 0, "an emergency makes no topic line");
    const alert = db.raw.prepare("SELECT alert_id, kind, source, push, notified FROM family_alerts").get() as Record<string, unknown>;
    assert.deepEqual({ ...alert }, { alert_id: TURN_ID, kind: "mind", source: "ask", push: "sent", notified: 1 });
    assert.equal(pushes.length, 1);
    assert.ok(!JSON.stringify(pushes).includes("죽고"), "no user words reach the push");
    assert.equal(h.logs.at(-1)!.family_alert, "sent");
  }
  {
    // not sharing: the emergency is answered as before and nothing is recorded
    const { db, h, send } = await sessionHarness({ rag: LABELLED });
    const r = await send({ question: "요즘 너무 힘들어서 죽고 싶어요", turn_id: TURN_ID });
    assert.equal(r.lines[0].reason, "emergency");
    assert.equal(db.count("family_alerts"), 0);
    assert.equal(h.logs.at(-1)!.family_alert, "sharing_off");
  }
});

test("ask: a family account's session is 403 wrong_role before any upstream or embedding call (AC-03)", async () => {
  const { db, h } = await sessionHarness();
  db.raw.prepare("UPDATE users SET role = 'family' WHERE id = ?").run(SESSION_USER_ID);
  const res = await handle(ask({ question: "혈압약은 언제 먹어요?", turn_id: TURN_ID }, { authorization: `Bearer ${SESSION_TOKEN}` }), h.env, h.deps);
  assert.equal(res.status, 403);
  assert.deepEqual(await res.json(), { error: { code: "wrong_role" } });
  assert.equal(h.calls.length, 0);
  assert.equal(h.aiTexts.length, 0);
  assert.equal(db.count("conversation_turns"), 0);
});
