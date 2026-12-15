// Speech recognition through the relay (MVP §6.9.1, §7.1; spec §0a, 현 2026-12-04: replaces on-device Whisper).
// The app sends the recorded question as a WAV (16 kHz mono PCM16, at most 30 s) and gets back `{"text": "..."}`.
//
// Privacy rules (same as worker.ts, reviewers check this file):
//  - the audio is held only in this request's memory and forwarded once; it is never stored or logged
//  - the transcript is never logged; the only log line is LogEntry (status, latency, outcome, upstream status)
//  - nothing identifying the caller (token, user id) is sent upstream; the upload is named "audio.wav"

import type { ErrorCode } from "./contract.ts";
import { mapUpstreamStatus } from "./upstream.ts";
import { authConfigured, authenticate, jsonError, type AuthResult, type Deps, type Env, type LogEntry } from "./worker.ts";

export const TRANSCRIBE_UPSTREAM_URL = "https://api.openai.com/v1/audio/transcriptions";
export const TRANSCRIBE_TIMEOUT_MS = 20_000;
export const WAV_LIMITS = {
  /** 30 s of 16 kHz mono PCM16 is 960 000 bytes of samples plus a header. */
  maxBodyBytes: 1_200_000,
  maxDurationMs: 30_000,
  sampleRate: 16_000,
  channels: 1,
  bitsPerSample: 16,
} as const;

const WAV_CONTENT_TYPES = ["audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave"];

export type WavCheck =
  | { ok: true; durationMs: number }
  | { ok: false; status: 400 | 413 | 415 };

/**
 * Reads only the RIFF header chunks: 400 when the bytes are not a WAV at all, 415 when it is a WAV in another format
 * (not PCM16, mono, 16 kHz), 413 when the sample data is longer than 30 s.
 */
export function checkWav(bytes: Uint8Array): WavCheck {
  if (bytes.length < 12) return { ok: false, status: 400 };
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const tag = (at: number) => String.fromCharCode(bytes[at], bytes[at + 1], bytes[at + 2], bytes[at + 3]);
  if (tag(0) !== "RIFF" || tag(8) !== "WAVE") return { ok: false, status: 400 };
  let offset = 12;
  let fmtOk: boolean | null = null;
  while (offset + 8 <= bytes.length) {
    const id = tag(offset);
    const size = view.getUint32(offset + 4, true);
    const body = offset + 8;
    if (id === "fmt ") {
      if (size < 16 || body + 16 > bytes.length) return { ok: false, status: 400 };
      const format = view.getUint16(body, true);
      const channels = view.getUint16(body + 2, true);
      const rate = view.getUint32(body + 4, true);
      const bits = view.getUint16(body + 14, true);
      fmtOk = format === 1 && channels === WAV_LIMITS.channels && rate === WAV_LIMITS.sampleRate && bits === WAV_LIMITS.bitsPerSample;
    } else if (id === "data") {
      if (fmtOk === null) return { ok: false, status: 400 };
      if (!fmtOk) return { ok: false, status: 415 };
      const available = Math.min(size, bytes.length - body);
      if (available <= 0 || available % 2 !== 0) return { ok: false, status: 400 };
      const durationMs = (available / 2 / WAV_LIMITS.sampleRate) * 1000;
      if (durationMs > WAV_LIMITS.maxDurationMs) return { ok: false, status: 413 };
      return { ok: true, durationMs };
    }
    offset = body + size + (size % 2);
  }
  return { ok: false, status: fmtOk === false ? 415 : 400 };
}

/** Multipart body for OpenAI: the audio, the model, Korean, JSON. No user, no ids, no prompt. */
export function buildTranscribeForm(wav: Uint8Array, model: string): FormData {
  const form = new FormData();
  form.append("file", new Blob([wav], { type: "audio/wav" }), "audio.wav");
  form.append("model", model);
  form.append("language", "ko");
  form.append("response_format", "json");
  return form;
}

/** `{"text": string}` from the upstream, or null. Extra fields (usage, logprobs) are dropped. */
export function parseTranscript(raw: string): string | null {
  try {
    const body: unknown = JSON.parse(raw);
    if (typeof body !== "object" || body === null) return null;
    const text = (body as Record<string, unknown>).text;
    return typeof text === "string" ? text.trim() : null;
  } catch {
    return null;
  }
}

export async function handleTranscribe(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  let upstreamStatus: number | null = null;
  const finish = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({ status, latency_ms: deps.now() - started, outcome, credits: null, upstream_status: upstreamStatus });
  const reject = (status: number) => {
    finish(status, "bad_request");
    return jsonError(status, "bad_request");
  };

  if (request.method !== "POST") {
    finish(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: "POST" } });
  }
  if (!env.UPSTREAM_API_KEY || !authConfigured(env) || !env.STT_MODEL_ID || !env.STT_RATE_LIMITER) {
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
  const { success } = await env.STT_RATE_LIMITER.limit({ key: auth.rateKey });
  if (!success) {
    finish(429, "rate_limited");
    return jsonError(429, "rate_limited");
  }

  const contentType = (request.headers.get("content-type") ?? "").split(";")[0].trim().toLowerCase();
  if (!WAV_CONTENT_TYPES.includes(contentType)) return reject(415);
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (declared > WAV_LIMITS.maxBodyBytes) return reject(413);
  const wav = await readCapped(request, WAV_LIMITS.maxBodyBytes);
  if (wav === null) return reject(413);
  const check = checkWav(wav);
  if (!check.ok) return reject(check.status);

  const abort = new AbortController();
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    abort.abort();
  }, Math.min(deps.upstreamTimeoutMs, TRANSCRIBE_TIMEOUT_MS));
  try {
    const upstream = await deps.fetch(TRANSCRIBE_UPSTREAM_URL, {
      method: "POST",
      // multipart boundary is set by fetch from the FormData body
      headers: { authorization: `Bearer ${env.UPSTREAM_API_KEY}`, accept: "application/json" },
      body: buildTranscribeForm(wav, env.STT_MODEL_ID),
      signal: abort.signal,
    });
    upstreamStatus = upstream.status;
    if (!upstream.ok) {
      // the upstream error body is discarded unread
      await upstream.body?.cancel().catch(() => {});
      const code = mapUpstreamStatus(upstream.status);
      finish(502, code);
      return jsonError(502, code);
    }
    const text = parseTranscript(await upstream.text());
    if (text === null) {
      finish(502, "upstream_error");
      return jsonError(502, "upstream_error");
    }
    finish(200, "done");
    return new Response(JSON.stringify({ text }), {
      status: 200,
      headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
    });
  } catch {
    const code: ErrorCode = timedOut ? "upstream_timeout" : "upstream_error";
    finish(502, code);
    return jsonError(502, code);
  } finally {
    clearTimeout(timer);
    wav.fill(0); // drop the audio from memory as soon as the request is done
  }
}

/** The whole body, or null once it exceeds [max] bytes (a lying or missing Content-Length cannot get past this). */
async function readCapped(request: Request, max: number): Promise<Uint8Array | null> {
  if (request.body === null) return new Uint8Array();
  const reader = request.body.getReader();
  const parts: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > max) {
      await reader.cancel().catch(() => {});
      for (const p of parts) p.fill(0);
      return null;
    }
    parts.push(value);
  }
  const out = new Uint8Array(total);
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.byteLength;
    p.fill(0);
  }
  return out;
}
