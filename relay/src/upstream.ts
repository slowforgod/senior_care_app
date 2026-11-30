// OpenAI Chat Completions upstream translation (spec §7.5).
// Only choices[0].delta.content (and a numeric `credits` trailer field, if an upstream sends one; OpenAI does not, so
// done.usage.credits is null) is carried over; nothing else from the upstream reaches the
// app, and nothing is logged here.

import type { ChatMessage, ErrorCode, RelayEvent } from "./contract.ts";

export interface UpstreamConfig {
  baseUrl: string;
  apiKey: string;
  modelId: string;
  /** "" = do not send reasoning_effort (only some models accept it, §7.5). */
  reasoningEffort: string;
  maxCompletionTokens: number;
}

export const CHAT_COMPLETIONS_PATH = "/v1/chat/completions";

export function upstreamUrl(baseUrl: string): string {
  return baseUrl.replace(/\/+$/, "") + CHAT_COMPLETIONS_PATH;
}

/** Body for the raw-model endpoint. No `temperature` (some GPT models reject anything but 1), no `user`, no ids. */
export function buildUpstreamBody(config: UpstreamConfig, messages: ChatMessage[]): string {
  const body: Record<string, unknown> = {
    model: config.modelId,
    messages: messages.map((m) => ({ role: m.role, content: m.content })),
    stream: true,
    stream_options: { include_usage: true },
    max_completion_tokens: config.maxCompletionTokens,
  };
  if (config.reasoningEffort !== "") body.reasoning_effort = config.reasoningEffort;
  return JSON.stringify(body);
}

/** Upstream HTTP status (before any stream) -> app error code. Bodies are never read or forwarded. */
export function mapUpstreamStatus(status: number): ErrorCode {
  if (status === 400) return "bad_request";
  if (status === 429) return "rate_limited";
  if (status === 408 || status === 504) return "upstream_timeout";
  return "upstream_error"; // 401/403/404 (key, base URL), 5xx
}

/** Incremental SSE parser: feed decoded text, get each event's joined `data:` payload. */
export class SseParser {
  private buffer = "";
  private data: string[] = [];

  push(text: string): string[] {
    this.buffer += text;
    const out: string[] = [];
    let nl: number;
    while ((nl = this.buffer.indexOf("\n")) >= 0) {
      let line = this.buffer.slice(0, nl);
      this.buffer = this.buffer.slice(nl + 1);
      if (line.endsWith("\r")) line = line.slice(0, -1);
      if (line === "") {
        if (this.data.length > 0) out.push(this.data.join("\n"));
        this.data = [];
      } else if (line.startsWith("data:")) {
        const v = line.slice(5);
        this.data.push(v.startsWith(" ") ? v.slice(1) : v);
      }
      // comments (":") and other fields (event:, id:, retry:) are ignored
    }
    return out;
  }

  /** Call at end of stream: a final event without the blank line terminator is still delivered. */
  finish(): string[] {
    const out = this.push("\n");
    if (this.data.length > 0) out.push(this.data.join("\n"));
    this.data = [];
    return out;
  }
}

/**
 * Translates the upstream SSE byte stream into relay events. Always ends with exactly one terminal event
 * (`done` or `error`). A stream that stops before `[DONE]` is an `upstream_error` (fail-closed).
 */
export async function* translateUpstream(body: ReadableStream<Uint8Array>): AsyncGenerator<RelayEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  const parser = new SseParser();
  let credits: number | null = null;
  try {
    while (true) {
      const { value, done } = await reader.read();
      const payloads = done ? parser.push(decoder.decode()).concat(parser.finish()) : parser.push(decoder.decode(value, { stream: true }));
      for (const payload of payloads) {
        if (payload.trim() === "[DONE]") {
          yield { done: true, usage: { credits } };
          return;
        }
        let chunk: unknown;
        try {
          chunk = JSON.parse(payload);
        } catch {
          yield { error: { code: "upstream_error" } };
          return;
        }
        if (typeof chunk !== "object" || chunk === null) {
          yield { error: { code: "upstream_error" } };
          return;
        }
        const c = chunk as Record<string, unknown>;
        if (c.error !== undefined && c.error !== null) {
          yield { error: { code: "upstream_error" } };
          return;
        }
        if (typeof c.credits === "number" && Number.isFinite(c.credits)) credits = c.credits;
        const content = firstDeltaContent(c);
        if (content !== "") yield { delta: content };
      }
      if (done) break;
    }
    yield { error: { code: "upstream_error" } };
  } finally {
    reader.releaseLock();
  }
}

function firstDeltaContent(chunk: Record<string, unknown>): string {
  const choices = chunk.choices;
  if (!Array.isArray(choices) || choices.length === 0) return "";
  const first = choices[0] as Record<string, unknown> | null;
  const delta = first?.delta as Record<string, unknown> | undefined;
  return typeof delta?.content === "string" ? delta.content : "";
}
