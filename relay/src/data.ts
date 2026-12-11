// Health-data routes of a signed-in user (cloud-history design §4-§8):
//   GET    /v1/conversations            the caller's turns of the last 7 days, newest first (≤ 50)
//   DELETE /v1/conversations            all of the caller's turns and check-in summaries; with ?before=<ms>&sent_at=<ms>
//                                       (device clock) only those up to the device's delete time, moved to server time
//                                       by the clock offset
//   DELETE /v1/conversations/{turn_id}  one of the caller's turns (404 when it is not theirs)
//   POST   /v1/sync/events              a batch of sync-event v1.0 (≤ 50 events, ≤ 64 KiB) → per-event status
//   GET    /v1/sync/records             current records, tombstone fences and conditions (restore after login)
//   GET    /v1/me/conditions            the registered condition codes
//   PUT    /v1/me/conditions            replace them (≤ 10 codes)
//
// Privacy rules (reviewers check this file):
//  - a live session is required; the legacy install token has no user and is refused (401)
//  - member accounts only: a family account's session is 403 wrong_role (family-sharing design §4.2, AC-03)
//  - deleting conversations also deletes the matching family topic lines and alerts (design §5.2, AC-10)
//  - every query is scoped by the session's user id
//  - health data is read or written only for an account whose consent version the server still accepts
//    (acceptedConsentVersions, as at login): otherwise 409 consent_version_outdated (review F11). Deletes stay allowed,
//    so a user can always remove their records
//  - without HEALTH_DATA_KEY every route fails closed (503): nothing is written or read in plaintext
//  - the log line is LogEntry with the route, status, latency and counts only: no bodies, user/turn/record/event ids

import { healthKey, aad, blobParam, open, seal, type HealthKey } from "./crypto.ts";
import { deleteAllCheckinSummaries, deleteAllTurns, deleteTurn, listTurns } from "./history.ts";
import { applyEvent, parseSyncBody, snapshot, SYNC_LIMITS, type SyncStatus } from "./sync.ts";
import { consentAccepted, findSession } from "./auth.ts";
import { deleteFamilyRecordsForTurn, deleteFamilyRecordsUpTo } from "./family.ts";
import { sha256Hex, type Deps, type Env, type LogEntry } from "./worker.ts";

export const CONDITIONS_PURPOSE = "user_conditions";
export const CONDITION_LIMITS = { maxCodes: 10, maxBodyBytes: 1024 } as const;
/** Condition codes are topic ids such as "hypertension"; the shape is checked, not a list (a bundle change must not
 *  make a stored set unreadable). */
const CONDITION_CODE = /^[a-z_]{1,40}$/; // as the app's SqlQaCodec, so a restored set always loads
const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
const RETRY_AFTER_SECONDS = 60;
const EPOCH_MS = /^(0|[1-9][0-9]{0,15})$/;

type DataErrorCode =
  | "bad_request"
  | "unauthorized"
  | "rate_limited"
  | "upstream_error"
  | "not_found"
  | "payload_too_large"
  | "consent_version_outdated"
  | "wrong_role";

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
    const res = json(status, { error: { code: code === "misconfigured" ? "upstream_error" : code } });
    // AC-L01: a limited caller is told when to try again (the limiter window is 60 s).
    if (status === 429) res.headers.set("retry-after", String(RETRY_AFTER_SECONDS));
    return res;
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
    if (session.role !== "member") return fail(403, "wrong_role");
    const userId = session.userId;
    const { success } = await env.DATA_RATE_LIMITER.limit({ key: await sha256Hex(userId) });
    if (!success) return fail(429, "rate_limited");
    if (request.method !== "DELETE" && !(await consentAccepted(db, env, userId))) return fail(409, "consent_version_outdated");

    switch (target.route) {
      case "conversations": {
        if (request.method === "DELETE") {
          const cutoff = deleteCutoff(new URL(request.url).searchParams, deps.now());
          if (cutoff === null) return fail(400, "bad_request");
          counts.deleted = await deleteAllTurns(db, userId, cutoff);
          // docs/checkin-plan.md Q4: "delete all" also takes the check-in summaries, up to the same cutoff
          counts.checkin_deleted = await deleteAllCheckinSummaries(db, userId, cutoff);
          // family sharing: topic lines up to the cutoff and alerts detected up to it (late arrivals included)
          counts.family_deleted = await deleteFamilyRecordsUpTo(db, userId, cutoff);
          return ok(204, null);
        }
        const { turns, unreadable } = await listTurns(db, key, userId, deps.now());
        counts.turns = turns.length;
        if (unreadable > 0) counts.unreadable = unreadable;
        return ok(200, { turns });
      }
      case "conversation": {
        const deleted = await deleteTurn(db, userId, target.turnId!);
        counts.deleted = deleted ? 1 : 0;
        // Runs even without a turn (older than 7 days, or a device-detected emergency that never had one; review F5).
        const familyDeleted = await deleteFamilyRecordsForTurn(db, userId, target.turnId!);
        counts.family_deleted = familyDeleted;
        return deleted || familyDeleted > 0 ? ok(204, null) : fail(404, "not_found");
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
        const unreadable = snap.unreadable + (conditions === null ? 1 : 0);
        if (unreadable > 0) counts.unreadable = unreadable;
        return ok(200, { records: snap.records, tombstones: snap.tombstones, conditions: conditions ?? [] });
      }
      case "conditions": {
        if (request.method === "GET") {
          const codes = await readConditions(db, key, userId);
          if (codes === null) counts.unreadable = 1;
          return ok(200, { codes: codes ?? [] });
        }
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

/** The stored codes ([] when none), or null when the stored row does not decrypt (counted by the caller). */
async function readConditions(db: D1Database, key: HealthKey, userId: string): Promise<string[] | null> {
  const row = await db
    .prepare("SELECT key_version, enc FROM user_conditions WHERE user_id = ?")
    .bind(userId)
    .first<{ key_version: number; enc: unknown }>();
  if (row === null) return [];
  try {
    const parsed = JSON.parse(await open(key, row.key_version, aad(CONDITIONS_PURPOSE, userId, "codes"), row.enc)) as { codes: string[] };
    return parsed.codes;
  } catch {
    return null;
  }
}

/**
 * DELETE /v1/conversations: no query → every turn (undefined); `before` and `sent_at` (device epoch ms, both or none)
 * → the server time of the device's delete: before + (server now − sent_at), so a device clock that is off does not
 * move the cutoff. Null for any other query (400).
 */
export function deleteCutoff(params: URLSearchParams, serverNow: number): number | undefined | null {
  const keys = [...params.keys()];
  if (keys.length === 0) return undefined;
  const before = params.get("before");
  const sentAt = params.get("sent_at");
  if (keys.length !== 2 || before === null || sentAt === null || !EPOCH_MS.test(before) || !EPOCH_MS.test(sentAt)) return null;
  if (Number(before) > Number(sentAt)) return null;
  return Number(before) + (serverNow - Number(sentAt));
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

/**
 * The JSON body text, "too_large" past [max] bytes (declared, or counted while reading: a body without a
 * content-length is never read past the cap), null for a missing/other content type or a body that is not UTF-8.
 */
export async function readJsonBody(request: Request, max: number): Promise<string | null | "too_large"> {
  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().startsWith("application/json")) return null;
  const declared = Number(request.headers.get("content-length") ?? "0");
  if (!Number.isFinite(declared) || declared > max) return "too_large";
  if (request.body === null) return "";
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > max) {
      await reader.cancel().catch(() => {});
      return "too_large";
    }
    chunks.push(value);
  }
  const bytes = new Uint8Array(total);
  let at = 0;
  for (const c of chunks) {
    bytes.set(c, at);
    at += c.byteLength;
  }
  try {
    return new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(bytes);
  } catch {
    return null;
  }
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}
