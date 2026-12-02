// Answer read-aloud through the relay (spec §7.4a, §10.6; 현 2026-12-03). The app sends one answer sentence and
// gets back MP3 audio from the OpenAI speech endpoint. Same privacy rules as the chat route (worker.ts): bodies are
// never logged or stored, the upstream key only goes in the upstream Authorization header, and nothing identifying
// the install reaches the upstream.

import type { ErrorCode } from "./contract.ts";
import { mapUpstreamStatus } from "./upstream.ts";
import { bearerTokenHash, jsonError, tokenAccepted, type Deps, type Env, type LogEntry } from "./worker.ts";

export const SPEECH_PATH = "/v1/audio/speech";
export const SPEECH_LIMITS = { maxBodyBytes: 4 * 1024, maxTextChars: 600 } as const;
export const SPEECH_TIMEOUT_MS = 15_000;

export interface SpeechConfig {
  baseUrl: string;
  apiKey: string;
  model: string;
  voice: string;
  instructions: string;
}

/** `{"text": "..."}` and nothing else; anything extra is rejected so no identifiers can ride along. */
export function parseSpeechRequest(raw: string): string | null {
  if (new TextEncoder().encode(raw).length > SPEECH_LIMITS.maxBodyBytes) return null;
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const keys = Object.keys(body);
  if (keys.length !== 1 || keys[0] !== "text") return null;
  const text = (body as Record<string, unknown>).text;
  if (typeof text !== "string") return null;
  const trimmed = text.trim();
  if (trimmed.length === 0 || trimmed.length > SPEECH_LIMITS.maxTextChars) return null;
  return trimmed;
}

/** Upstream body: model, voice, the sentence, optional style instructions, MP3. No user, no ids. */
export function buildSpeechBody(config: SpeechConfig, text: string): string {
  const body: Record<string, unknown> = { model: config.model, voice: config.voice, input: text, response_format: "mp3" };
  if (config.instructions !== "") body.instructions = config.instructions;
  return JSON.stringify(body);
}

export async function handleSpeech(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  let upstreamStatus: number | null = null;
  const finish = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({ status, latency_ms: deps.now() - started, outcome, credits: null, upstream_status: upstreamStatus });

  if (request.method !== "POST") {
    finish(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: "POST" } });
  }
  const config = speechConfig(env);
  if (config === null || !env.APP_TOKEN_SHA256 || !env.TTS_RATE_LIMITER) {
    finish(503, "misconfigured");
    return jsonError(503, "upstream_error");
  }
  const tokenHash = await bearerTokenHash(request.headers.get("authorization"));
  if (tokenHash === null || !tokenAccepted(tokenHash, env.APP_TOKEN_SHA256)) {
    finish(401, "unauthorized");
    return jsonError(401, "unauthorized");
  }
  const { success } = await env.TTS_RATE_LIMITER.limit({ key: tokenHash });
  if (!success) {
    finish(429, "rate_limited");
    return jsonError(429, "rate_limited");
  }
  const contentType = request.headers.get("content-type") ?? "";
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!contentType.toLowerCase().startsWith("application/json") || declared > SPEECH_LIMITS.maxBodyBytes) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }
  const text = parseSpeechRequest(await request.text());
  if (text === null) {
    finish(400, "bad_request");
    return jsonError(400, "bad_request");
  }

  const abort = new AbortController();
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    abort.abort();
  }, Math.min(deps.upstreamTimeoutMs, SPEECH_TIMEOUT_MS));
  try {
    const upstream = await deps.fetch(config.baseUrl.replace(/\/+$/, "") + SPEECH_PATH, {
      method: "POST",
      headers: { authorization: `Bearer ${config.apiKey}`, "content-type": "application/json", accept: "audio/mpeg" },
      body: buildSpeechBody(config, text),
      signal: abort.signal,
    });
    upstreamStatus = upstream.status;
    if (!upstream.ok || upstream.body === null) {
      // the upstream error body is discarded unread (it may echo the sentence)
      await upstream.body?.cancel().catch(() => {});
      const code = mapUpstreamStatus(upstream.status);
      finish(502, code);
      return jsonError(502, code);
    }
    // Buffer the (short) clip so a timeout or cut stream becomes an error, never half an MP3.
    const audio = await upstream.arrayBuffer();
    if (audio.byteLength === 0) {
      finish(502, "upstream_error");
      return jsonError(502, "upstream_error");
    }
    finish(200, "done");
    return new Response(audio, { status: 200, headers: { "content-type": "audio/mpeg", "cache-control": "no-store" } });
  } catch {
    const code: ErrorCode = timedOut ? "upstream_timeout" : "upstream_error";
    finish(502, code);
    return jsonError(502, code);
  } finally {
    clearTimeout(timer);
  }
}

function speechConfig(env: Env): SpeechConfig | null {
  if (!env.UPSTREAM_API_KEY || !env.UPSTREAM_BASE_URL || !env.TTS_MODEL_ID || !env.TTS_VOICE) return null;
  if (!env.UPSTREAM_BASE_URL.startsWith("https://")) return null;
  return {
    baseUrl: env.UPSTREAM_BASE_URL,
    apiKey: env.UPSTREAM_API_KEY,
    model: env.TTS_MODEL_ID,
    voice: env.TTS_VOICE,
    instructions: env.TTS_INSTRUCTIONS ?? "",
  };
}
