// Relay request handler (spec §7.4). Kept free of Cloudflare globals so it runs under node:test with fakes.
//
// Privacy rules enforced here (MVP §6.9-7, §7.1; reviewers check this file):
//  - request and response bodies are never logged or stored; the only log line per request is LogEntry below
//  - the upstream (OpenAI) key never leaves this process except in the upstream Authorization header
//  - nothing identifying the app install (token, request_id) is forwarded upstream

import { parseAppRequest, sseEvent, type ErrorCode, type RelayEvent } from "./contract.ts";
import { buildUpstreamBody, mapUpstreamStatus, translateUpstream, upstreamUrl, type UpstreamConfig } from "./upstream.ts";
import { handleSpeech } from "./speech.ts";
import { handleAsk } from "./ask.ts";
import { handleCheckin } from "./checkin.ts";
import type { AiBinding } from "./rag/embed.ts";
import type { RagBundle } from "./rag/bundle.ts";
import { handleTranscribe } from "./transcribe.ts";
import { findSession, handleAuthRoute } from "./auth.ts";
import { dataRoute, handleDataRoute } from "./data.ts";
import { familyRoute, handleFamilyRoute, type FamilyPush } from "./family.ts";

export interface Env {
  UPSTREAM_API_KEY?: string;
  /** Accounts, consents and sessions (migrations/0001_users.sql). */
  DB?: D1Database;
  /** Kakao native app id; /v1/auth/kakao requires access_token_info.app_id to equal it. */
  KAKAO_APP_ID?: string;
  /** Kakao Admin key (secret), only for unlink on withdrawal. Missing -> data is still deleted, kakao_unlinked:false. */
  KAKAO_ADMIN_KEY?: string;
  /** Per-client-IP limit on POST /v1/auth/kakao (key = sha256 of CF-Connecting-IP). */
  AUTH_RATE_LIMITER?: RateLimiter;
  /** "1" keeps the legacy shared install token (APP_TOKEN_SHA256) working until the app ships login. */
  ALLOW_INSTALL_TOKEN?: string;
  /** Optional comma-separated consent versions accepted at login; default ACCEPTED_CONSENT_VERSIONS in src/auth.ts. */
  ACCEPTED_CONSENT_VERSIONS?: string;
  /** Legacy: comma-separated lowercase sha256 hex of accepted app install tokens (secret). Only with ALLOW_INSTALL_TOKEN. */
  APP_TOKEN_SHA256?: string;
  UPSTREAM_BASE_URL?: string;
  MODEL_ID?: string;
  REASONING_EFFORT?: string;
  RATE_LIMITER?: RateLimiter;
  /** Answer read-aloud (spec §10.6, 2026-12-03): OpenAI speech model, voice and speaking-style instructions. */
  TTS_MODEL_ID?: string;
  TTS_VOICE?: string;
  TTS_INSTRUCTIONS?: string;
  /** "openai" (default) or "elevenlabs" (현 2026-12-03). ElevenLabs key is a secret; voice and model are vars. */
  TTS_PROVIDER?: string;
  ELEVENLABS_API_KEY?: string;
  ELEVENLABS_VOICE_ID?: string;
  ELEVENLABS_MODEL_ID?: string;
  /** Separate per-token limit: speech is one call per sentence, so it cannot share the chat limit. */
  TTS_RATE_LIMITER?: RateLimiter;
  /** Workers AI (bge-m3 query embeddings for /v1/ask, 2026-12-04). */
  AI?: AiBinding;
  /** /v1/ask retrieval: unset or "hybrid" (default, BM25 + bge-m3) or "dense" (bge-m3 only); other values → 503. */
  RETRIEVAL_MODE?: string;
  /** Speech recognition (MVP §6.9.1, 2026-12-04): OpenAI transcription model, e.g. "gpt-4o-mini-transcribe". */
  STT_MODEL_ID?: string;
  /** Own per-caller limit for /v1/transcribe (one call per spoken question). */
  STT_RATE_LIMITER?: RateLimiter;
  /**
   * Health data at rest (cloud-history, src/crypto.ts): secret, base64 of 32 bytes, and its version (positive integer).
   * Missing or malformed: the data routes answer 503 and /v1/ask stores no turn (fails closed, never plaintext).
   */
  HEALTH_DATA_KEY?: string;
  HEALTH_DATA_KEY_VERSION?: string;
  /** Per-user limit for /v1/conversations*, /v1/sync/*, /v1/me/conditions (src/data.ts). */
  DATA_RATE_LIMITER?: RateLimiter;
}

export interface RateLimiter {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

/** The only thing ever logged. No message content, no token, no request_id. */
export interface LogEntry {
  status: number;
  latency_ms: number;
  outcome:
    | "done"
    | ErrorCode
    | "consent_required"
    | "consent_version_outdated"
    | "not_found"
    | "method_not_allowed"
    | "misconfigured"
    | "payload_too_large"
    | "wrong_role"
    | "role_conflict"
    | "sharing_off"
    | "family_full"
    | "code_invalid"
    | "link_gone";
  credits: number | null;
  /** Upstream HTTP status, or null when no upstream call was made or it failed before a response. */
  upstream_status: number | null;
  /**
   * /v1/ask only: how the question ended, as a category code (a gate stop such as "refused:dose_change", or the answer
   * outcome such as "completed"). Never question or answer text (MVP §7.1: counts per refusal type are allowed).
   */
  qa?: string;
  /** Data routes and the daily job (src/data.ts, src/index.ts): the route name, e.g. "sync_events" or "cron:purge". */
  route?: string;
  /** Data routes: counts only (events, applied, duplicate, invalid, turns, deleted, …). Never ids or content. */
  counts?: Record<string, number>;
  /** /v1/ask with a session: whether the answered turn was stored (cloud-history design §4). */
  history_write?: "stored" | "duplicate" | "failed" | "no_key" | "skipped";
  /**
   * /v1/checkin/reply only (src/checkin.ts): the slot, how the reply was classified, whether the shown reply is the
   * model's or the fixed sentence, and whether a summary was stored. Codes only: never the reply, prompt or summary.
   */
  checkin?: {
    slot: "morning" | "night";
    intent: string;
    reply?: "model" | "fallback";
    summary_write?: "stored" | "duplicate" | "failed" | "no_key" | "none";
  };
  /** /v1/ask with a session: whether a family topic line was written (family-sharing design §5.1). Codes only. */
  family_write?: "stored" | "duplicate" | "failed" | "off" | "no_key";
  /** /v1/ask and /v1/checkin/reply when the server itself stopped on emergency words: the alert result code. */
  family_alert?: string;
}

export interface Deps {
  fetch: (input: string, init: RequestInit) => Promise<Response>;
  now: () => number;
  log: (entry: LogEntry) => void;
  /** Whole-request upstream deadline (ms). */
  upstreamTimeoutMs: number;
  /** Server RAG bundle for /v1/ask; null when it is not built into this deployment (then /v1/ask answers 503). */
  rag?: () => RagBundle | null;
  /** Family push sender (src/family.ts FamilyPush). Missing: alerts are recorded, nothing is sent (no_config). */
  push?: FamilyPush;
}

export const DEFAULT_UPSTREAM_TIMEOUT_MS = 30_000;
const MAX_COMPLETION_TOKENS = 4096;

export async function handle(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  let upstreamStatus: number | null = null;
  const finish = (status: number, outcome: LogEntry["outcome"], credits: number | null = null) =>
    deps.log({ status, latency_ms: deps.now() - started, outcome, credits, upstream_status: upstreamStatus });

  const url = new URL(request.url);
  if (url.pathname === "/v1/speech") return handleSpeech(request, env, deps);
  if (url.pathname === "/v1/ask") return handleAsk(request, env, deps);
  if (url.pathname === "/v1/checkin/reply") return handleCheckin(request, env, deps);
  if (url.pathname === "/v1/transcribe") return handleTranscribe(request, env, deps);
  const data = dataRoute(url.pathname);
  if (data !== null) return handleDataRoute(request, env, deps, data);
  const family = familyRoute(url.pathname);
  if (family !== null) return handleFamilyRoute(request, env, deps, family);
  if (url.pathname === "/v1/auth/kakao" || url.pathname === "/v1/auth/logout" || url.pathname === "/v1/me") {
    return handleAuthRoute(request, env, deps, url.pathname);
  }
  if (url.pathname !== "/v1/chat") {
    finish(404, "not_found");
    return new Response(null, { status: 404 });
  }
  if (request.method !== "POST") {
    finish(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: "POST" } });
  }

  const config = upstreamConfig(env);
  if (config === null || !authConfigured(env) || !env.RATE_LIMITER) {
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

  const { success } = await env.RATE_LIMITER.limit({ key: auth.rateKey });
  if (!success) {
    finish(429, "rate_limited");
    return jsonError(429, "rate_limited");
  }

  const contentType = request.headers.get("content-type") ?? "";
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!contentType.toLowerCase().startsWith("application/json") || declared > 32 * 1024) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }
  const appRequest = parseAppRequest(await request.text());
  if (appRequest === null) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }

  // From here on the response is always an event stream ending in exactly one done/error event.
  const abort = new AbortController();
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    abort.abort();
  }, deps.upstreamTimeoutMs);

  async function* events(): AsyncGenerator<RelayEvent> {
    let upstream: Response;
    try {
      upstream = await deps.fetch(upstreamUrl(config!.baseUrl), {
        method: "POST",
        headers: {
          authorization: `Bearer ${config!.apiKey}`,
          "content-type": "application/json",
          accept: "text/event-stream",
        },
        body: buildUpstreamBody(config!, appRequest!.messages),
        signal: abort.signal,
      });
    } catch {
      yield { error: { code: timedOut ? "upstream_timeout" : "upstream_error" } };
      return;
    }
    upstreamStatus = upstream.status;
    if (!upstream.ok || upstream.body === null) {
      // the upstream error body is discarded unread (it may echo the prompt)
      await upstream.body?.cancel().catch(() => {});
      yield { error: { code: mapUpstreamStatus(upstream.status) } };
      return;
    }
    try {
      yield* translateUpstream(upstream.body);
    } catch {
      yield { error: { code: timedOut ? "upstream_timeout" : "upstream_error" } };
    }
  }

  const iterator = events();
  let terminalLogged = false;
  const logTerminal = (event: RelayEvent | null) => {
    if (terminalLogged) return;
    terminalLogged = true;
    clearTimeout(timer);
    if (event !== null && "done" in event) finish(200, "done", event.usage.credits);
    else finish(200, event !== null && "error" in event ? event.error.code : "upstream_error");
  };

  const encoder = new TextEncoder();
  const stream = new ReadableStream<Uint8Array>({
    async pull(controller) {
      const { value, done } = await iterator.next();
      if (done) {
        logTerminal(null);
        controller.close();
        return;
      }
      controller.enqueue(encoder.encode(sseEvent(value)));
      if ("done" in value || "error" in value) {
        logTerminal(value);
        await iterator.return(undefined);
        controller.close();
      }
    },
    async cancel() {
      // the app went away: stop paying for the upstream
      abort.abort();
      clearTimeout(timer);
      await iterator.return(undefined);
      if (!terminalLogged) {
        terminalLogged = true;
        finish(499 as number, "upstream_error");
      }
    },
  });

  return new Response(stream, {
    status: 200,
    headers: { "content-type": "text/event-stream; charset=utf-8", "cache-control": "no-store" },
  });
}

function upstreamConfig(env: Env): UpstreamConfig | null {
  if (!env.UPSTREAM_API_KEY || !env.UPSTREAM_BASE_URL || !env.MODEL_ID) return null;
  if (!env.UPSTREAM_BASE_URL.startsWith("https://")) return null;
  return {
    baseUrl: env.UPSTREAM_BASE_URL,
    apiKey: env.UPSTREAM_API_KEY,
    modelId: env.MODEL_ID,
    reasoningEffort: env.REASONING_EFFORT ?? "",
    maxCompletionTokens: MAX_COMPLETION_TOKENS,
  };
}

export function jsonError(status: number, code: ErrorCode | "wrong_role"): Response {
  return new Response(JSON.stringify({ error: { code } }), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

export interface AuthResult {
  /** Our server user id; null only for the legacy shared install token (no account). */
  userId: string | null;
  /** Per-user rate-limit key: sha256(userId), or sha256(install token) for the legacy path. */
  rateKey: string;
  /** Always "member": a family session is answered "wrong_role" by authenticate() (family-sharing design §4.2). */
  role: "member";
}

/** Whether any accepted way to authenticate is configured (else routes fail closed with 503). */
export function authConfigured(env: Env): boolean {
  return Boolean(env.DB) || (env.ALLOW_INSTALL_TOKEN === "1" && Boolean(env.APP_TOKEN_SHA256));
}

/**
 * The one authentication check for app routes (/v1/chat, /v1/speech, /v1/ask, /v1/checkin/reply, /v1/transcribe).
 * A live session token in D1 wins; the shared install token is accepted only when ALLOW_INSTALL_TOKEN is "1".
 * These routes are member-only: a family account's session is "wrong_role" (403, AC-03) — the one role check for
 * them, so a new app route that calls this cannot forget it. Returns null when the request is not authenticated.
 * Throws only when D1 itself fails.
 */
export async function authenticate(request: Request, env: Env, now: number = Date.now()): Promise<AuthResult | "wrong_role" | null> {
  const session = await findSession(request, env, now);
  if (session !== null) {
    if (session.role !== "member") return "wrong_role";
    return { userId: session.userId, rateKey: await sha256Hex(session.userId), role: "member" };
  }
  if (env.ALLOW_INSTALL_TOKEN !== "1" || !env.APP_TOKEN_SHA256) return null;
  const tokenHash = await bearerTokenHash(request.headers.get("authorization"));
  if (tokenHash === null || !tokenAccepted(tokenHash, env.APP_TOKEN_SHA256)) return null;
  return { userId: null, rateKey: tokenHash, role: "member" };
}

export async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

export async function bearerTokenHash(header: string | null): Promise<string | null> {
  if (header === null) return null;
  const m = /^Bearer ([A-Za-z0-9._~+\/=-]{16,512})$/.exec(header);
  return m === null ? null : sha256Hex(m[1]);
}

/** Constant-time over every configured hash, so timing does not reveal which entry (if any) matched. */
export function tokenAccepted(hash: string, configured: string): boolean {
  let accepted = false;
  for (const entry of configured.split(",")) {
    const candidate = entry.trim().toLowerCase();
    if (candidate.length !== hash.length) continue;
    let diff = 0;
    for (let i = 0; i < hash.length; i++) diff |= hash.charCodeAt(i) ^ candidate.charCodeAt(i);
    if (diff === 0) accepted = true;
  }
  return accepted;
}
