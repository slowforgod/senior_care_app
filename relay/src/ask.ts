// POST /v1/ask (cloud-rag, 2026-12-04): the question pipeline on the server (MVP §6.9.1 steps 4-9).
// question text → S4-S7 text rules (+ bge-m3 refusal classifier) → S9 de-identification → S8 server RAG (BM25 +
// bge-m3, scope + v1 topic filter, RRF top 3) → S10 prompt → S11 OpenAI → S12 output checks → only checked lines out.
//
// Privacy rules (MVP §6.9-7, §7.1; reviewers check this file):
//  - question, history and answers are never logged; the log line carries only status, latency and category codes
//    (LogEntry.qa, LogEntry.history_write)
//  - with a session and a `turn_id`, the turn the user saw (question as sent + the checked lines, no history, chunk
//    text or raw model output) is stored only encrypted in conversation_turns for 7 days (src/history.ts), and only
//    when the answer stream ended normally; without HEALTH_DATA_KEY nothing is stored
//  - the upstream LLM receives only the PromptBuilder messages: de-identified question/history and public chunks;
//    `conditions` is accepted but no longer narrows retrieval, and is never put into the prompt; no request_id, token or user id leaves
//  - Workers AI (Cloudflare, the same provider as this Worker) receives the S4 question text for its embedding, and
//    only after the emergency check has passed
//
// Response: 200 text/event-stream in the /v1/chat framing. Each `data: {"delta": …}` is exactly one complete NDJSON
// line + "\n" (already checked), then `{"done":true,"usage":{"credits":null}}`; infrastructure failures end with
// `{"error":{"code"}}` instead. Lines (README "Ask"):
//   {"t":"stop","reason":"empty|emergency|refused|out_of_scope","notice":{"code","text","ids"}|null}   gate stop
//   (out_of_scope is kept in the protocol but not produced since 2026-12-07: every topic of the bundle is in scope)
//   {"t":"sources","chunks":[{"id","publisher","title","section","updated","url","license"}]}          retrieved
//   {"t":"sourced","ids":[…],"text":…} / {"t":"general","text":…}                                     checked sentence
//   {"t":"refuse","type":…}                                    model refused: replace the answer with the notice
//   {"t":"notice","code":"answer_blocked|answer_incomplete"}   S12 stopped the answer / the model's stream was cut
//   {"t":"end"}                                                 always the last line when the answer stream ended

import { LIMITS, sseEvent, type ErrorCode, type RelayEvent } from "./contract.ts";
import { gateNotice, TextRuleGate, type GateResult } from "./qa/gate.ts";
import { Deidentifier } from "./qa/deidentifier.ts";
import { EmergencyDetector, Normalizer } from "./qa/normalizer.ts";
import { DefaultAnswerTextRules, OutputChecker, type RawSegment } from "./qa/output-checker.ts";
import { DeidentificationFailed, PromptBuilder } from "./qa/prompt.ts";
import { NearestNeighborRefusalClassifier, RefusalChecker, type RefusalClassifier } from "./qa/refusal.ts";
import { bundledQaRules, type QaRules } from "./qa/rules.ts";
import { ScopeChecker } from "./qa/scope.ts";
import { SegmentParser } from "./qa/segments.ts";
import type { HistoryTurn } from "./qa/types.ts";
import { retrievalMode, type RagBundle, type Retrieved, type RetrievalMode } from "./rag/bundle.ts";
import { embed, EMBED_MODEL, type AiBinding } from "./rag/embed.ts";
import { buildUpstreamBody, mapUpstreamStatus, translateUpstream, upstreamUrl } from "./upstream.ts";
import { authConfigured, authenticate, jsonError, type AuthResult, type Deps, type Env, type LogEntry } from "./worker.ts";
import { consentAccepted } from "./auth.ts";
import { healthKey } from "./crypto.ts";
import { storeTurn, turnOutcome } from "./history.ts";
import { ALERT_KINDS, recordAlert, storeFamilyTopic, topicLine } from "./family.ts";

/**
 * PROVISIONAL (2026-12-04, keep until a reviewed refusal set exists): bge-m3 cosine threshold for the refusal
 * classifier (spec §5.3-2): eval/bge-m3/calibrate.ts on
 * 2026-12-04 (draft refusal set + golden) — lowest tested value with no allowed or golden question blocked; refusal
 * recall stays 66/66 with the patterns. The app's e5 value 0.94 does not carry over to another model.
 */
export const CLASSIFIER_THRESHOLD = 0.84;
/** The classifier now includes a Workers AI call, so its after-the-fact budget is wider than the app's 300 ms. */
export const CLASSIFIER_BUDGET_MS = 5_000;
/** 2026-11-27 현: show and read only the best sentence (QaPipelineFactory.ANSWER_SENTENCES). */
export const ANSWER_SENTENCES = 1;
/** Symptom-detail answers (system prompt rule 8; LlmAnswerer.LONGER_*). */
export const LONGER_SENTENCES = 3;
export const LONGER_CHARS = 400;

const MAX_COMPLETION_TOKENS = 4096;

export const ASK_LIMITS = {
  maxBodyBytes: 16 * 1024,
  maxQuestionChars: 1_000,
  maxHistoryTurns: 4,
  maxAnswerSentences: 8,
  maxConditions: 10,
} as const;

export interface AskRequest {
  question: string;
  history: HistoryTurn[];
  /** The user's registered condition codes: narrow retrieval only (MVP §7.1), never sent upstream. */
  conditions: string[];
  symptomFollowUp: boolean;
  /** The app's turn id: with a session, the finished turn is stored under it (first write wins). */
  turnId: string | null;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ASK_KEYS: ReadonlySet<string> = new Set(["request_id", "turn_id", "question", "history", "conditions", "symptom_follow_up"]);
const isStr = (v: unknown, max: number): v is string => typeof v === "string" && v.length <= max;

/** Strict body check; unknown keys are rejected. Null for any invalid body (the reason could echo content). */
export function parseAskRequest(raw: string): AskRequest | null {
  if (new TextEncoder().encode(raw).length > ASK_LIMITS.maxBodyBytes) return null;
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const o = body as Record<string, unknown>;
  if (Object.keys(o).some((k) => !ASK_KEYS.has(k))) return null;
  if (typeof o.request_id !== "string" || !UUID_RE.test(o.request_id)) return null;
  if (o.turn_id !== undefined && (typeof o.turn_id !== "string" || !UUID_RE.test(o.turn_id))) return null;
  if (!isStr(o.question, ASK_LIMITS.maxQuestionChars) || o.question.length === 0) return null;
  const history: HistoryTurn[] = [];
  if (o.history !== undefined) {
    if (!Array.isArray(o.history) || o.history.length > ASK_LIMITS.maxHistoryTurns) return null;
    for (const t of o.history) {
      if (typeof t !== "object" || t === null || Array.isArray(t)) return null;
      const turn = t as Record<string, unknown>;
      const keys = Object.keys(turn);
      if (keys.length !== 2 || !keys.includes("question") || !keys.includes("answer")) return null;
      if (!isStr(turn.question, ASK_LIMITS.maxQuestionChars)) return null;
      if (!Array.isArray(turn.answer) || turn.answer.length > ASK_LIMITS.maxAnswerSentences) return null;
      if (!turn.answer.every((a) => isStr(a, 600))) return null;
      history.push({ question: turn.question, answerSentences: turn.answer as string[] });
    }
  }
  let conditions: string[] = [];
  if (o.conditions !== undefined) {
    if (!Array.isArray(o.conditions) || o.conditions.length > ASK_LIMITS.maxConditions) return null;
    if (!o.conditions.every((c) => isStr(c, 40))) return null;
    conditions = o.conditions as string[];
  }
  if (o.symptom_follow_up !== undefined && typeof o.symptom_follow_up !== "boolean") return null;
  return {
    question: o.question,
    history,
    conditions,
    symptomFollowUp: o.symptom_follow_up === true,
    turnId: typeof o.turn_id === "string" ? o.turn_id : null,
  };
}

interface Compiled {
  topics: ReadonlyMap<string, readonly string[]>;
  deidentifier: Deidentifier;
  normalizer: Normalizer;
  emergency: EmergencyDetector;
  scope: ScopeChecker;
}
const compiledCache = new WeakMap<QaRules, WeakMap<RagBundle, Compiled>>();

/** The regex-heavy rule objects, built once per isolate (rules and bundle never change while it lives). */
function compiled(rules: QaRules, rag: RagBundle): Compiled {
  let byRag = compiledCache.get(rules);
  if (byRag === undefined) compiledCache.set(rules, (byRag = new WeakMap()));
  let c = byRag.get(rag);
  if (c === undefined) {
    c = {
      topics: rag.topicKeywords,
      deidentifier: new Deidentifier(rules.deidentify),
      normalizer: new Normalizer(rules.normalize),
      emergency: new EmergencyDetector(rules.emergency),
      scope: new ScopeChecker(rag.topicKeywords, new Set(rag.topicKeywords.keys())),
    };
    byRag.set(rag, c);
  }
  return c;
}

/** The answer's ending, as LlmAnswerer's AnswerOutcome. */
type Outcome = "completed" | "truncated" | "refused" | "blocked" | "incomplete";

type Line = Record<string, unknown>;

/** One question through the gate, retrieval and the answer checks. Everything yielded is safe to show. */
export async function* answer(
  ask: AskRequest,
  rules: QaRules,
  rag: RagBundle,
  ai: AiBinding,
  upstream: (messages: ReturnType<PromptBuilder["build"]>, signal: AbortSignal) => AsyncGenerator<RelayEvent>,
  now: () => number,
  report: (qa: string) => void,
  mode: RetrievalMode = "hybrid",
): AsyncGenerator<{ line: Line } | { error: ErrorCode }> {
  // The S4 question is embedded at most once, lazily: patterns and the emergency check run first, so a question they
  // stop never reaches Workers AI. Retrieval reuses the same vector.
  let vector: Promise<Float32Array> | null = null;
  let vectorText: string | null = null;
  const queryVector = (text: string) => {
    if (vector === null || vectorText !== text) {
      vectorText = text;
      vector = embed(ai, [text]).then((v) => v[0]);
      vector.catch(() => {}); // awaited by the caller; avoid an unhandled rejection in between
    }
    return vector;
  };
  const classifier: RefusalClassifier =
    rag.data.rules_version === rules.version && rag.data.model === EMBED_MODEL
      ? new NearestNeighborRefusalClassifier(queryVector, rag.exemplars, CLASSIFIER_THRESHOLD)
      : {
          classify: () => {
            throw new Error("exemplar vectors were built from other rules"); // fail closed until rebuilt
          },
        };
  const { deidentifier, normalizer, emergency, scope } = compiled(rules, rag);
  const gate = new TextRuleGate({
    normalizer,
    emergency,
    refusal: new RefusalChecker(rules.refusal, classifier, now, CLASSIFIER_BUDGET_MS),
    scope,
    deidentifier,
    bloodPressure: rules.bloodPressure,
    symptom: rules.symptom,
  });

  const gated: GateResult = await gate.evaluate(ask.question, ask.history, ask.symptomFollowUp);
  if (gated.kind !== "proceed") {
    const code = gateNotice(gated);
    const reason = gated.kind === "refused" || gated.kind === "deidentification_failed" ? "refused" : gated.kind;
    let notice: Line | null = null;
    if (code !== null) {
      const reading = gated.kind === "refused" ? gated.reading : null;
      let text: string;
      try {
        text = rules.message(code, reading);
      } catch {
        text = rules.message("check_failed");
      }
      notice = { code, text, ids: [...(rules.sources.get(code) ?? [])] };
    }
    report(gated.kind === "refused" ? `refused:${gated.decision.type}` : gated.kind);
    yield { line: { t: "stop", reason, notice } };
    return;
  }

  let chunks: Retrieved[];
  try {
    // The user's own conditions no longer narrow retrieval: a question naming a condition searches that condition's
    // documents (the user's or not), and a question naming none searches every document in the bundle.
    chunks = rag.search(gated.question.text, [], await queryVector(gated.question.text), mode);
  } catch {
    report("retrieval_failed");
    yield { error: "upstream_error" };
    return;
  }
  yield {
    line: {
      t: "sources",
      chunks: chunks.map((c) => ({
        id: c.chunkId,
        publisher: c.source.publisher,
        title: c.source.title,
        section: c.source.field,
        updated: c.source.updated,
        url: c.source.url,
        license: c.source.license,
      })),
    },
  };

  let messages;
  try {
    // The gate's S9 output is fed through S9 again inside PromptBuilder, exactly as the app does (idempotent rules).
    messages = new PromptBuilder((t) => deidentifier.deidentify(t).text).build(
      gated.outboundQuestion.text,
      gated.outboundHistory.turns,
      chunks,
      gated.symptomDetail,
    );
  } catch (e) {
    if (!(e instanceof DeidentificationFailed)) throw e;
    report("deidentification_failed");
    yield { line: { t: "stop", reason: "refused", notice: { code: "check_failed", text: rules.message("check_failed"), ids: [] } } };
    return;
  }

  const parser = new SegmentParser();
  const checker = gated.symptomDetail
    ? new OutputChecker(chunks, DefaultAnswerTextRules, Math.max(ANSWER_SENTENCES, LONGER_SENTENCES), LONGER_CHARS)
    : new OutputChecker(chunks, DefaultAnswerTextRules, ANSWER_SENTENCES);
  let outcome: Outcome | null = null;
  let shown = 0;
  const out: Line[] = [];
  const apply = (raw: RawSegment) => {
    const v = checker.check(raw);
    switch (v.kind) {
      case "emit":
        shown++;
        out.push(
          v.segment.kind === "sourced"
            ? { t: "sourced", ids: [...v.segment.chunkIds], text: v.segment.text }
            : { t: "general", text: (v.segment as { text: string }).text },
        );
        break;
      case "replace_all":
        outcome = "refused";
        out.push({ t: "refuse", type: raw.t === "refuse" ? refuseCode(raw.type) : "answer_blocked" });
        break;
      case "block":
        outcome = "blocked";
        out.push({ t: "notice", code: "answer_blocked" });
        break;
      case "truncate":
        outcome = "truncated";
        break;
      case "end":
        if (shown === 0) {
          outcome = "blocked"; // an answer with no sentence is not an answer
          out.push({ t: "notice", code: "answer_blocked" });
        } else outcome = "completed";
        break;
    }
  };

  const abort = new AbortController();
  try {
    for await (const event of upstream(messages, abort.signal)) {
      if ("delta" in event) {
        for (const raw of parser.push(event.delta)) {
          apply(raw);
          if (outcome !== null) break;
        }
      } else if ("done" in event) {
        for (const raw of parser.finish()) {
          apply(raw);
          if (outcome !== null) break;
        }
      } else {
        if (outcome === null) {
          yield* out.splice(0).map((line) => ({ line }));
          report(`upstream:${event.error.code}`);
          yield { error: event.error.code };
          return;
        }
      }
      yield* out.splice(0).map((line) => ({ line }));
      if (outcome !== null || "done" in event) break;
    }
  } catch {
    if (outcome === null) {
      outcome = "blocked"; // a checking error is fail-closed (LlmAnswerer)
      out.push({ t: "notice", code: "answer_blocked" });
    }
  } finally {
    abort.abort(); // stop paying for the rest of the model's output
  }
  if (outcome === null) {
    outcome = "incomplete";
    out.push({ t: "notice", code: "answer_incomplete" });
  }
  yield* out.splice(0).map((line) => ({ line }));
  report(outcome);
  yield { line: { t: "end" } };
}

/** The model's own refusal type; anything unknown is passed on as answer_blocked (OutputChecker.refusalKind). */
function refuseCode(type: string): string {
  return ["diagnosis", "dose_change", "personal_deficiency", "doctor_judgment"].includes(type) ? type : "answer_blocked";
}

export async function handleAsk(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  let upstreamStatus: number | null = null;
  let qa: string | undefined;
  let historyWrite: LogEntry["history_write"];
  let familyWrite: LogEntry["family_write"];
  let familyAlert: string | undefined;
  const finish = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({
      status,
      latency_ms: deps.now() - started,
      outcome,
      credits: null,
      upstream_status: upstreamStatus,
      ...(qa ? { qa } : {}),
      ...(historyWrite ? { history_write: historyWrite } : {}),
      ...(familyWrite ? { family_write: familyWrite } : {}),
      ...(familyAlert ? { family_alert: familyAlert } : {}),
    });

  if (request.method !== "POST") {
    finish(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: "POST" } });
  }
  const rag = deps.rag?.() ?? null;
  const base = env.UPSTREAM_BASE_URL;
  const mode = retrievalMode(env.RETRIEVAL_MODE);
  if (mode === null || !env.UPSTREAM_API_KEY || !base?.startsWith("https://") || !env.MODEL_ID || !authConfigured(env) || !env.RATE_LIMITER || !env.AI || rag === null) {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  let auth: AuthResult | "wrong_role" | null;
  try {
    auth = await authenticate(request, env, deps.now());
  } catch {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  if (auth === null) {
    finish(401, "unauthorized");
    return jsonError(401, "unauthorized");
  }
  if (auth === "wrong_role") {
    finish(403, "wrong_role");
    return jsonError(403, "wrong_role");
  }
  // Review F12: an account on a withdrawn consent text sends nothing upstream and stores nothing (same 409 as the data routes).
  if (auth.userId !== null) {
    let accepted: boolean;
    try {
      accepted = await consentAccepted(env.DB!, env, auth.userId);
    } catch {
      finish(503, "misconfigured");
      return jsonError(503, "upstream_error");
    }
    if (!accepted) {
      finish(409, "consent_version_outdated");
      return new Response(JSON.stringify({ error: { code: "consent_version_outdated" } }), {
        status: 409,
        headers: { "content-type": "application/json", "cache-control": "no-store" },
      });
    }
  }
  // One /v1/ask is one upstream chat call, so it shares the chat limiter (no new namespace).
  const { success } = await env.RATE_LIMITER.limit({ key: auth.rateKey });
  if (!success) {
    finish(429, "rate_limited");
    return jsonError(429, "rate_limited");
  }
  const contentType = request.headers.get("content-type") ?? "";
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!contentType.toLowerCase().startsWith("application/json") || declared > ASK_LIMITS.maxBodyBytes) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }
  const ask = parseAskRequest(await request.text());
  if (ask === null) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }

  const config = {
    baseUrl: base,
    apiKey: env.UPSTREAM_API_KEY,
    modelId: env.MODEL_ID,
    reasoningEffort: env.REASONING_EFFORT ?? "",
    maxCompletionTokens: MAX_COMPLETION_TOKENS,
  };
  let timedOut = false;
  async function* upstream(messages: ReturnType<PromptBuilder["build"]>, signal: AbortSignal): AsyncGenerator<RelayEvent> {
    if (messages.some((m) => m.content.length > LIMITS.maxContentChars)) {
      yield { error: { code: "bad_request" } };
      return;
    }
    const abort = new AbortController();
    signal.addEventListener("abort", () => abort.abort());
    const timer = setTimeout(() => {
      timedOut = true;
      abort.abort();
    }, deps.upstreamTimeoutMs);
    try {
      let response: Response;
      try {
        response = await deps.fetch(upstreamUrl(config.baseUrl), {
          method: "POST",
          headers: { authorization: `Bearer ${config.apiKey}`, "content-type": "application/json", accept: "text/event-stream" },
          body: buildUpstreamBody(config, messages),
          signal: abort.signal,
        });
      } catch {
        yield { error: { code: timedOut ? "upstream_timeout" : "upstream_error" } };
        return;
      }
      upstreamStatus = response.status;
      if (!response.ok || response.body === null) {
        await response.body?.cancel().catch(() => {}); // the upstream error body is discarded unread
        yield { error: { code: mapUpstreamStatus(response.status) } };
        return;
      }
      try {
        yield* translateUpstream(response.body);
      } catch {
        yield { error: { code: timedOut ? "upstream_timeout" : "upstream_error" } };
      } finally {
        await response.body.cancel().catch(() => {});
      }
    } finally {
      clearTimeout(timer);
    }
  }

  const rules = await bundledQaRules();
  const iterator = answer(ask, rules, rag, env.AI, upstream, deps.now, (code) => (qa = code), mode);
  const encoder = new TextEncoder();
  let logged = false;
  const logOnce = (outcome: LogEntry["outcome"], status = 200) => {
    if (logged) return;
    logged = true;
    finish(status, outcome);
  };
  // What the user is shown, kept for the turn row. Sources keep only what the source label needs (public metadata).
  const shown: Line[] = [];
  // The lines exactly as streamed (the sources line keeps `section`): the family topic line is built from them.
  const streamed: Line[] = [];
  const userId = auth.userId;
  const storeShownTurn = async () => {
    if (userId === null || ask.turnId === null || !env.DB) {
      historyWrite = userId === null ? undefined : "skipped";
      return;
    }
    await recordServerAlert(env.DB, userId, ask.turnId);
    const key = await healthKey(env);
    if (key === null) {
      historyWrite = "no_key";
      familyWrite = "no_key"; // fail closed: no topic line without the key
      return;
    }
    let added = false;
    try {
      added = await storeTurn(env.DB, key, userId, ask.turnId, deps.now(), turnOutcome(qa), { question: ask.question, lines: shown });
      historyWrite = added ? "stored" : "duplicate";
    } catch {
      historyWrite = "failed"; // the answer was already shown; the app keeps its own copy
    }
    if (!added) return;
    // Family sharing (design §5.1): a topic line from source metadata, written only while sharing is on and a family
    // is linked. A failure never touches the answer or the stored turn.
    const topic = topicLine(qa, ask.question, streamed, rag.data.topics.topics);
    if (topic === null) return;
    try {
      familyWrite = await storeFamilyTopic(env.DB, key, userId, ask.turnId, deps.now(), topic);
    } catch {
      familyWrite = "failed";
    }
  };
  // The server's own emergency check stopped this question (the app's rules may differ): record and send the family
  // alert under the turn id, so the app's own report of the same turn is a duplicate (design §4.4).
  const recordServerAlert = async (db: D1Database, uid: string, turnId: string) => {
    if (qa !== "emergency") return;
    const stop = streamed.find((l) => l.t === "stop");
    const code = (stop?.notice as { code?: unknown } | null | undefined)?.code;
    if (typeof code !== "string" || !Object.hasOwn(ALERT_KINDS, code)) return;
    try {
      const result = await recordAlert(db, deps, { userId: uid, alertId: turnId, code, source: "ask", detectedAt: deps.now() });
      familyAlert = result.duplicate ? `duplicate:${result.push}` : result.status === "sharing_off" ? "sharing_off" : result.push;
    } catch {
      familyAlert = "failed";
    }
  };
  const stream = new ReadableStream<Uint8Array>({
    async pull(controller) {
      let next;
      try {
        next = await iterator.next();
      } catch {
        next = { done: false as const, value: { error: "upstream_error" as ErrorCode } };
      }
      if (next.done) {
        // Stored before `done` is sent, so a turn is kept only when the stream ended normally.
        await storeShownTurn();
        controller.enqueue(encoder.encode(sseEvent({ done: true, usage: { credits: null } })));
        logOnce("done");
        controller.close();
        return;
      }
      const item = next.value;
      if ("error" in item) {
        controller.enqueue(encoder.encode(sseEvent({ error: { code: item.error } })));
        logOnce(item.error);
        await iterator.return(undefined);
        controller.close();
        return;
      }
      const line = item.line;
      streamed.push(line);
      shown.push(
        line.t === "sources"
          ? {
              t: "sources",
              chunks: (line.chunks as Record<string, unknown>[]).map((c) => ({ id: c.id, publisher: c.publisher, title: c.title, updated: c.updated })),
            }
          : line,
      );
      controller.enqueue(encoder.encode(sseEvent({ delta: JSON.stringify(line) + "\n" })));
    },
    async cancel() {
      await iterator.return(undefined); // runs the answer's finally: aborts the upstream
      logOnce("upstream_error", 499);
    },
  });
  return new Response(stream, {
    status: 200,
    headers: { "content-type": "text/event-stream; charset=utf-8", "cache-control": "no-store" },
  });
}
