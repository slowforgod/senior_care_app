// App <-> relay contract (docs/voice-qa-pipeline-spec.md §7.4). The app only knows this shape; the upstream (OpenAI)
// format is translated in upstream.ts. Nothing in this file logs or stores message content.

export type Role = "system" | "user" | "assistant";

export interface ChatMessage {
  role: Role;
  content: string;
}

export interface AppChatRequest {
  request_id: string;
  messages: ChatMessage[];
  stream: true;
}

export type ErrorCode =
  | "upstream_timeout"
  | "rate_limited"
  | "bad_request"
  | "upstream_error"
  | "unauthorized";

/** One SSE event the relay sends to the app. */
export type RelayEvent =
  | { delta: string }
  | { done: true; usage: { credits: number | null } }
  | { error: { code: ErrorCode } };

export const LIMITS = {
  maxBodyBytes: 32 * 1024,
  maxMessages: 12,
  maxContentChars: 12_000,
} as const;

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ROLES: ReadonlySet<string> = new Set(["system", "user", "assistant"]);
const ALLOWED_KEYS: ReadonlySet<string> = new Set(["request_id", "messages", "stream"]);

/**
 * Validates the app's request body. Unknown top-level keys are rejected so that nothing extra (a user id, the
 * registered condition) can ride along to the upstream by accident (spec §7.3, §7.4).
 * Returns null for any invalid body; the reason is deliberately not reported (it could echo content).
 */
export function parseAppRequest(raw: string): AppChatRequest | null {
  if (new TextEncoder().encode(raw).length > LIMITS.maxBodyBytes) return null;
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const obj = body as Record<string, unknown>;
  for (const key of Object.keys(obj)) if (!ALLOWED_KEYS.has(key)) return null;
  if (typeof obj.request_id !== "string" || !UUID_RE.test(obj.request_id)) return null;
  if (obj.stream !== true) return null;
  const messages = obj.messages;
  if (!Array.isArray(messages) || messages.length === 0 || messages.length > LIMITS.maxMessages) return null;
  const out: ChatMessage[] = [];
  for (const m of messages) {
    if (typeof m !== "object" || m === null || Array.isArray(m)) return null;
    const keys = Object.keys(m);
    if (keys.length !== 2 || !keys.includes("role") || !keys.includes("content")) return null;
    const { role, content } = m as Record<string, unknown>;
    if (typeof role !== "string" || !ROLES.has(role)) return null;
    if (typeof content !== "string" || content.length === 0 || content.length > LIMITS.maxContentChars) return null;
    out.push({ role: role as Role, content });
  }
  if (out[out.length - 1].role !== "user") return null;
  return { request_id: obj.request_id, messages: out, stream: true };
}

export function sseEvent(event: RelayEvent): string {
  return `data: ${JSON.stringify(event)}\n\n`;
}
