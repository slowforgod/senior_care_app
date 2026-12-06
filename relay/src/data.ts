// Health-data routes of a signed-in user (cloud-history design §4-§8):
//   GET    /v1/conversations            the caller's turns of the last 7 days, newest first (≤ 50)
//   DELETE /v1/conversations            all of the caller's turns
//   DELETE /v1/conversations/{turn_id}  one of the caller's turns (404 when it is not theirs)
//   POST   /v1/sync/events              a batch of sync-event v1.0 (≤ 50 events, ≤ 64 KiB) → per-event status
//   GET    /v1/sync/records             current records, tombstone fences and conditions (restore after login)
//   GET    /v1/me/conditions            the registered condition codes
//   PUT    /v1/me/conditions            replace them (≤ 10 codes)
//
// Privacy rules (reviewers check this file):
//  - a live session is required; the legacy install token has no user and is refused (401)
//  - every query is scoped by the session's user id
//  - without HEALTH_DATA_KEY every route fails closed (503): nothing is written or read in plaintext
//  - the log line is LogEntry with the route, status, latency and counts only: no bodies, user/turn/record/event ids

import { healthKey, aad, blobParam, open, seal, type HealthKey } from "./crypto.ts";
import { deleteAllTurns, deleteTurn, listTurns } from "./history.ts";
import { applyEvent, parseSyncBody, snapshot, SYNC_LIMITS, type SyncStatus } from "./sync.ts";
import { findSession } from "./auth.ts";
import { sha256Hex, type Deps, type Env, type LogEntry } from "./worker.ts";

export const CONDITIONS_PURPOSE = "user_conditions";
export const CONDITION_LIMITS = { maxCodes: 10, maxBodyBytes: 1024 } as const;
/** Condition codes are topic ids such as "hypertension"; the shape is checked, not a list (a bundle change must not
 *  make a stored set unreadable). */
const CONDITION_CODE = /^[a-z_]{1,40}$/; // as the app's SqlQaCodec, so a restored set always loads
const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

type DataErrorCode = "bad_request" | "unauthorized" | "rate_limited" | "upstream_error" | "not_found" | "payload_too_large";

/** The route a path belongs to, or null when it is not a data route. */
export function dataRoute(pathname: string): { route: string; turnId?: string } | null {
  if (pathname === "/v1/conversations") return { route: "conversations" };
  if (pathname.startsWith("/v1/conversations/")) return { route: "conversation", turnId: pathname.slice("/v1/conversations/".length) };
  if (pathname === "/v1/sync/events") return { route: "sync_events" };
  if (pathname === "/v1/sync/records") return { route: "sync_records" };
  if (pathname === "/v1/me/conditions") return { route: "conditions" };
  return null;
}

const METHODS: Record<string, string> = {
  conversations: "GET,DELETE",
  conversation: "DELETE",
  sync_events: "POST",
  sync_records: "GET",
  conditions: "GET,PUT",
};

export async function handleDataRoute(request: Request, env: Env, deps: Deps, target: { route: string; turnId?: string }): Promise<Response> {
  const started = deps.now();
  const counts: Record<string, number> = {};
  const log = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({
      status,
      latency_ms: deps.now() - started,
      outcome,
      credits: null,
      upstream_status: null,
      route: target.route,
      ...(Object.keys(counts).length > 0 ? { counts } : {}),
    });
  const fail = (status: number, code: DataErrorCode | "misconfigured"): Response => {
    log(status, code === "misconfigured" ? "misconfigured" : code);
    return json(status, { error: { code: code === "misconfigured" ? "upstream_error" : code } });
  };
  const ok = (status: number, body: unknown): Response => {
    log(status, "done");
    return status === 204 ? new Response(null, { status: 204, headers: { "cache-control": "no-store" } }) : json(status, body);
  };

  const allowed = METHODS[target.route];
  if (!allowed.split(",").includes(request.method)) {
    log(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: allowed.replace(",", ", ") } });
  }
  if (target.turnId !== undefined && !UUID.test(target.turnId)) return fail(404, "not_found");
  if (!env.DB || !env.DATA_RATE_LIMITER) return fail(503, "misconfigured");
  const key = await healthKey(env);
  if (key === null) return fail(503, "misconfigured");
  const db = env.DB;

  try {
    const session = await findSession(request, env, deps.now());
    if (session === null) return fail(401, "unauthorized");
    const userId = session.userId;
    const { success } = await env.DATA_RATE_LIMITER.limit({ key: await sha256Hex(userId) });
    if (!success) return fail(429, "rate_limited");

    switch (target.route) {
      case "conversations": {
        if (request.method === "DELETE") {
          counts.deleted = await deleteAllTurns(db, userId);
          return ok(204, null);
        }
        const turns = await listTurns(db, key, userId, deps.now());
        counts.turns = turns.length;
        return ok(200, { turns });
      }
      case "conversation": {
        const deleted = await deleteTurn(db, userId, target.turnId!);
        counts.deleted = deleted ? 1 : 0;
        return deleted ? ok(204, null) : fail(404, "not_found");
      }
      case "sync_events": {
        const body = await readJsonBody(request, SYNC_LIMITS.maxBodyBytes);
        if (body === "too_large") return fail(413, "payload_too_large");
        if (body === null) return fail(400, "bad_request");
        const events = parseSyncBody(body);
        if (events === null) return fail(400, "bad_request");
        counts.events = events.length;
        const results: { event_id: string | null; status: SyncStatus }[] = [];
        for (const e of events) {
          const status: SyncStatus = e === null ? "invalid" : await applyEvent(db, key, userId, e, deps.now());
          counts[status] = (counts[status] ?? 0) + 1;
          results.push({ event_id: e?.eventId ?? null, status });
        }
        return ok(200, { results });
      }
      case "sync_records": {
        const snap = await snapshot(db, key, userId);
        const conditions = await readConditions(db, key, userId);
        counts.records = snap.records.length;
        counts.tombstones = snap.tombstones.length;
        return ok(200, { records: snap.records, tombstones: snap.tombstones, conditions });
      }
      case "conditions": {
        if (request.method === "GET") return ok(200, { codes: await readConditions(db, key, userId) });
        const body = await readJsonBody(request, CONDITION_LIMITS.maxBodyBytes);
        if (body === "too_large") return fail(413, "payload_too_large");
        const codes = body === null ? null : parseConditions(body);
        if (codes === null) return fail(400, "bad_request");
        const enc = await seal(key, aad(CONDITIONS_PURPOSE, userId, "codes"), JSON.stringify({ codes }));
        await db
          .prepare(
            `INSERT INTO user_conditions (user_id, updated_at, key_version, enc) VALUES (?, ?, ?, ?)
             ON CONFLICT(user_id) DO UPDATE SET updated_at = excluded.updated_at, key_version = excluded.key_version, enc = excluded.enc`,
          )
          .bind(userId, deps.now(), key.version, blobParam(enc))
          .run();
        counts.codes = codes.length;
        return ok(200, { codes });
      }
    }
    return fail(404, "not_found");
  } catch {
    // D1, decryption or a concurrent write: nothing from the error is logged or returned. Events applied before the
    // failure have receipts, so the app's resend of the whole batch is answered `duplicate` for them.
    return fail(503, "upstream_error");
  }
}

async function readConditions(db: D1Database, key: HealthKey, userId: string): Promise<string[]> {
  const row = await db
    .prepare("SELECT key_version, enc FROM user_conditions WHERE user_id = ?")
    .bind(userId)
    .first<{ key_version: number; enc: unknown }>();
  if (row === null) return [];
  const parsed = JSON.parse(await open(key, row.key_version, aad(CONDITIONS_PURPOSE, userId, "codes"), row.enc)) as { codes: string[] };
  return parsed.codes;
}

/** `{"codes":[…]}`: ≤ 10 distinct codes of the topic-id shape, and nothing else. */
export function parseConditions(raw: string): string[] | null {
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const keys = Object.keys(body);
  if (keys.length !== 1 || keys[0] !== "codes") return null;
  const codes = (body as { codes: unknown }).codes;
  if (!Array.isArray(codes) || codes.length > CONDITION_LIMITS.maxCodes) return null;
  if (!codes.every((c) => typeof c === "string" && CONDITION_CODE.test(c))) return null;
  if (new Set(codes).size !== codes.length) return null;
  return [...(codes as string[])].sort();
}

/** The JSON body text, "too_large" past [max] bytes (declared or actual), null for a missing/other content type. */
async function readJsonBody(request: Request, max: number): Promise<string | null | "too_large"> {
  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().startsWith("application/json")) return null;
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!Number.isFinite(declared) || declared > max) return "too_large";
  const text = await request.text();
  return new TextEncoder().encode(text).length > max ? "too_large" : text;
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}
