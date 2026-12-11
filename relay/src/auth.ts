// Kakao login and server accounts (MVP §6.1, §7.1; spec §0a, 2026-12-04).
//
// Privacy rules enforced here (reviewers check this file):
//  - only the Kakao member number and nickname are stored; no name, email, phone
//  - the Kakao access token is used for the two Kakao verification calls and then dropped; never stored or logged
//  - the session token is returned once; only its sha256 is stored
//  - log lines are LogEntry only (status, latency, outcome, Kakao HTTP status): no tokens, ids or nickname
//  - withdrawal deletes every row in USER_DATA_TABLES, then the users row, then unlinks the Kakao account
//  - an account has one role for life (member | family, family-sharing design §4.2): a login with the other role is
//    409 role_conflict and changes nothing

import type { Deps, Env, LogEntry } from "./worker.ts";
import { sha256Hex } from "./worker.ts";
import { linkRemovalStatements } from "./family.ts";

export const KAKAO_API = "https://kapi.kakao.com";
export const SESSION_TTL_MS = 90 * 24 * 60 * 60 * 1000;
export const REQUIRED_CONSENTS = ["account", "health_data_server_storage", "external_ai_overseas_transfer"] as const;
/** A family account (family-sharing design §4.2, §5.4) agrees to this one item only. */
export const FAMILY_REQUIRED_CONSENTS = ["family_account"] as const;
const KNOWN_CONSENTS: Record<Role, ReadonlySet<string>> = {
  member: new Set(REQUIRED_CONSENTS),
  family: new Set(FAMILY_REQUIRED_CONSENTS),
};
export type Role = "member" | "family";
/**
 * Consent texts a family account may sign up with. The prefix keeps them apart from ACCEPTED_CONSENT_VERSIONS (and its
 * env override), so a family version never passes a member check and the other way round.
 */
export const FAMILY_CONSENT_VERSIONS: readonly string[] = ["family-2026-12-11-draft"];
const KAKAO_TIMEOUT_MS = 10_000;
const MAX_LOGIN_BODY_BYTES = 4 * 1024;
/**
 * Consent texts the server accepts (version strings the app sends with the three items). A login with any other
 * version is 409 consent_version_outdated (distinct from a missing item, so the app asks for an update instead of
 * asking the user to agree again), and an outdated app cannot record consent to an old text. Overridable with the
 * comma-separated var ACCEPTED_CONSENT_VERSIONS; add the approved version here (or there) when the wording ships.
 */
export const ACCEPTED_CONSENT_VERSIONS: readonly string[] = [
  "2026-12-08-draft", // 2026-12-08: + check-in mood summaries kept 90 days, check-in replies sent to OpenAI (docs/checkin-plan.md §6)
  "2026-12-06-draft", // 2026-12-06: + 30-day backup deletion
];

/**
 * Consent texts that cover the morning/evening check-in (docs/checkin-plan.md §6): its mood summaries are a new kind of
 * stored health data, so POST /v1/checkin/reply needs an account on one of these (and still on an accepted version).
 * An account on an older text keeps the other features and is answered 409 consent_version_outdated here until it
 * agrees again. Add each later version that keeps the check-in wording.
 */
export const CHECKIN_CONSENT_VERSIONS: readonly string[] = ["2026-12-08-draft"];

/** The account agreed to a consent text the server still accepts (users.consent_version, written at every login). */
export async function consentAccepted(db: D1Database, env: Env, userId: string): Promise<boolean> {
  const row = await db.prepare("SELECT consent_version FROM users WHERE id = ?").bind(userId).first<{ consent_version: string | null }>();
  return row !== null && row.consent_version !== null && acceptedConsentVersions(env).includes(row.consent_version);
}

/** The account agreed to a text that covers the check-in and that the server still accepts. */
export async function checkinConsentAccepted(db: D1Database, env: Env, userId: string): Promise<boolean> {
  const row = await db.prepare("SELECT consent_version FROM users WHERE id = ?").bind(userId).first<{ consent_version: string | null }>();
  const v = row?.consent_version ?? null;
  return v !== null && CHECKIN_CONSENT_VERSIONS.includes(v) && acceptedConsentVersions(env).includes(v);
}

export function acceptedConsentVersions(env: Env): string[] {
  const fromEnv = (env.ACCEPTED_CONSENT_VERSIONS ?? "").split(",").map((v) => v.trim()).filter((v) => v.length > 0);
  return fromEnv.length > 0 ? fromEnv : [...ACCEPTED_CONSENT_VERSIONS];
}

/**
 * Tables holding a user's rows, deleted on withdrawal in this order before the `users` row (one batch).
 * Every new table with user data must be added here with its user column (test/auth.test.ts checks the schema).
 */
export const USER_DATA_TABLES: ReadonlyArray<{ table: string; column: string }> = [
  { table: "sessions", column: "user_id" },
  { table: "consents", column: "user_id" },
  // cloud-history (migrations/0002_cloud_history.sql)
  { table: "conversation_turns", column: "user_id" },
  { table: "care_records", column: "user_id" },
  { table: "care_record_history", column: "user_id" },
  { table: "care_event_receipts", column: "user_id" },
  { table: "care_tombstones", column: "user_id" },
  { table: "user_conditions", column: "user_id" },
  // check-in (migrations/0003_checkin_summaries.sql)
  { table: "checkin_summaries", column: "user_id" },
  // family sharing (migrations/0004_family_sharing.sql): family_links holds the member and the family, so it is listed
  // with both columns. Withdrawal of a family account also runs the "last family gone" clean-up (deleteUserData).
  { table: "family_code_attempts", column: "family_id" },
  { table: "push_tokens", column: "user_id" },
  { table: "family_alerts", column: "user_id" },
  { table: "family_question_topics", column: "user_id" },
  { table: "family_links", column: "user_id" },
  { table: "family_links", column: "family_id" },
  { table: "family_invites", column: "user_id" },
  { table: "family_shares", column: "user_id" },
];

export type AuthErrorCode =
  | "bad_request"
  | "unauthorized"
  | "consent_required"
  | "consent_version_outdated"
  | "rate_limited"
  | "upstream_error"
  | "role_conflict";

export interface LoginRequest {
  kakaoAccessToken: string;
  consentVersion: string;
  items: string[];
  role: Role;
}

/**
 * `{kakao_access_token, consents:{version, items[]}, role?}` and nothing else. `role` is "member" (default, older
 * apps send none) or "family". Consent items unknown for that role are rejected.
 */
export function parseLoginRequest(raw: string): LoginRequest | null {
  if (new TextEncoder().encode(raw).length > MAX_LOGIN_BODY_BYTES) return null;
  let body: unknown;
  try {
    body = JSON.parse(raw);
  } catch {
    return null;
  }
  if (!isPlainObject(body)) return null;
  if (!sameKeys(body, ["kakao_access_token", "consents"]) && !sameKeys(body, ["kakao_access_token", "consents", "role"])) return null;
  const role = Object.hasOwn(body, "role") ? body.role : "member";
  if (role !== "member" && role !== "family") return null;
  const token = body.kakao_access_token;
  if (typeof token !== "string" || !/^[A-Za-z0-9._~+\/=-]{8,1024}$/.test(token)) return null;
  const consents = body.consents;
  if (!isPlainObject(consents) || !sameKeys(consents, ["version", "items"])) return null;
  const { version, items } = consents;
  if (typeof version !== "string" || !/^[A-Za-z0-9._-]{1,32}$/.test(version)) return null;
  if (!Array.isArray(items) || items.length > 16) return null;
  for (const item of items) if (typeof item !== "string" || !KNOWN_CONSENTS[role].has(item)) return null;
  return { kakaoAccessToken: token, consentVersion: version, items: [...new Set(items as string[])], role };
}

export function missingConsents(items: readonly string[], role: Role = "member"): string[] {
  const required: readonly string[] = role === "family" ? FAMILY_REQUIRED_CONSENTS : REQUIRED_CONSENTS;
  return required.filter((r) => !items.includes(r));
}

/** The family account agreed to a family consent text the server still accepts. */
export async function familyConsentAccepted(db: D1Database, userId: string): Promise<boolean> {
  const row = await db.prepare("SELECT consent_version FROM users WHERE id = ?").bind(userId).first<{ consent_version: string | null }>();
  return row !== null && row.consent_version !== null && FAMILY_CONSENT_VERSIONS.includes(row.consent_version);
}

/** Random 32-byte session token, base64url without padding (43 chars). */
export function newSessionToken(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export async function handleAuthRoute(request: Request, env: Env, deps: Deps, pathname: string): Promise<Response> {
  const started = deps.now();
  let kakaoStatus: number | null = null;
  const respond = (status: number, outcome: LogEntry["outcome"], body: unknown): Response => {
    deps.log({ status, latency_ms: deps.now() - started, outcome, credits: null, upstream_status: kakaoStatus });
    return json(status, body);
  };
  const fail = (status: number, code: AuthErrorCode | "misconfigured"): Response =>
    respond(status, code, { error: { code: code === "misconfigured" ? "upstream_error" : code } });

  const allowed: Record<string, string> = { "/v1/auth/kakao": "POST", "/v1/auth/logout": "POST", "/v1/me": "GET,DELETE" };
  if (!allowed[pathname].split(",").includes(request.method)) {
    deps.log({ status: 405, latency_ms: deps.now() - started, outcome: "method_not_allowed", credits: null, upstream_status: null });
    return new Response(null, { status: 405, headers: { allow: allowed[pathname].replace(",", ", ") } });
  }
  if (!env.DB) return fail(503, "misconfigured");
  const db = env.DB;

  try {
    if (pathname === "/v1/auth/kakao") {
      if (!env.KAKAO_APP_ID || !env.AUTH_RATE_LIMITER) return fail(503, "misconfigured");
      // No user yet: limit per client IP (hashed; the IP itself is never stored or logged).
      const ip = request.headers.get("cf-connecting-ip") ?? "unknown";
      const { success } = await env.AUTH_RATE_LIMITER.limit({ key: await sha256Hex(`ip:${ip}`) });
      if (!success) return fail(429, "rate_limited");
      const contentType = request.headers.get("content-type") ?? "";
      if (!contentType.toLowerCase().startsWith("application/json")) return fail(400, "bad_request");
      // Refuse an oversized body before reading it (parseLoginRequest re-checks the actual size).
      const declared = Number(request.headers.get("content-length") ?? "0");
      if (!Number.isFinite(declared) || declared > MAX_LOGIN_BODY_BYTES) return fail(400, "bad_request");
      const login = parseLoginRequest(await request.text());
      if (login === null) return fail(400, "bad_request");
      if (missingConsents(login.items, login.role).length > 0) return fail(403, "consent_required");
      const versions = login.role === "family" ? FAMILY_CONSENT_VERSIONS : acceptedConsentVersions(env);
      if (!versions.includes(login.consentVersion)) return fail(409, "consent_version_outdated");

      const kakao = await verifyKakao(login.kakaoAccessToken, env.KAKAO_APP_ID, deps, (s) => (kakaoStatus = s));
      if (kakao === "unauthorized") return fail(401, "unauthorized");
      if (kakao === "unavailable") return fail(502, "upstream_error");

      // One D1 batch (one transaction): the user upsert, the per-item consents and the session either all land or
      // none do. Later statements find the user by kakao_id, so the id (new or existing) never leaves SQL. Every
      // statement is guarded by the role, so a login with the account's other role writes nothing (role_conflict).
      const now = deps.now();
      const token = newSessionToken();
      const expiresAt = now + SESSION_TTL_MS;
      const userIdSql = "(SELECT id FROM users WHERE kakao_id = ? AND role = ?)";
      await db.batch([
        db
          .prepare(
            `INSERT INTO users (id, kakao_id, nickname, created_at, consent_version, consented_at, role) VALUES (?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(kakao_id) DO UPDATE SET nickname = excluded.nickname,
               consent_version = excluded.consent_version, consented_at = excluded.consented_at
             WHERE users.role = excluded.role`,
          )
          .bind(crypto.randomUUID(), kakao.kakaoId, kakao.nickname, now, login.consentVersion, now, login.role),
        ...login.items.map((item) =>
          db
            .prepare(
              `INSERT OR IGNORE INTO consents (user_id, item, version, agreed_at) SELECT id, ?, ?, ? FROM users WHERE kakao_id = ? AND role = ?`,
            )
            .bind(item, login.consentVersion, now, kakao.kakaoId, login.role),
        ),
        db.prepare(`DELETE FROM sessions WHERE user_id = ${userIdSql} AND expires_at <= ?`).bind(kakao.kakaoId, login.role, now),
        db
          .prepare(
            `INSERT INTO sessions (token_sha256, user_id, created_at, expires_at) SELECT ?, id, ?, ? FROM users WHERE kakao_id = ? AND role = ?`,
          )
          .bind(await sha256Hex(token), now, expiresAt, kakao.kakaoId, login.role),
      ]);
      // account_ref lets the app check, before it stores the session, that the device's records belong to this account
      // (cloud-history review F2).
      const user = await db.prepare("SELECT id, role FROM users WHERE kakao_id = ?").bind(kakao.kakaoId).first<{ id: string; role: string }>();
      if (user === null) return fail(503, "upstream_error");
      if (user.role !== login.role) return fail(409, "role_conflict");
      return respond(200, "done", {
        session_token: token,
        expires_at: expiresAt,
        user: { nickname: kakao.nickname },
        role: login.role,
        account_ref: await accountRef(user.id),
      });
    }

    const session = await findSession(request, env, deps.now());
    if (session === null) return fail(401, "unauthorized");

    if (pathname === "/v1/auth/logout") {
      await db.prepare("DELETE FROM sessions WHERE token_sha256 = ?").bind(session.tokenHash).run();
      return respond(200, "done", { logged_out: true });
    }

    if (request.method === "GET") {
      const user = await db.prepare("SELECT nickname FROM users WHERE id = ?").bind(session.userId).first<{ nickname: string | null }>();
      if (user === null) return fail(401, "unauthorized");
      const { results } = await db
        .prepare("SELECT item, version, agreed_at FROM consents WHERE user_id = ? ORDER BY agreed_at, item")
        .bind(session.userId)
        .all<{ item: string; version: string; agreed_at: number }>();
      return respond(200, "done", {
        nickname: user.nickname,
        role: session.role,
        consents: results,
        account_ref: await accountRef(session.userId),
      });
    }

    // DELETE /v1/me: withdrawal
    const user = await db.prepare("SELECT kakao_id FROM users WHERE id = ?").bind(session.userId).first<{ kakao_id: string }>();
    if (user === null) return fail(401, "unauthorized");
    await deleteUserData(db, session.userId, deps.now());
    const unlinked = await unlinkKakao(user.kakao_id, env.KAKAO_ADMIN_KEY, deps, (s) => (kakaoStatus = s));
    return respond(200, "done", { deleted: true, kakao_unlinked: unlinked });
  } catch {
    // DB or unexpected failure: nothing from the error is logged or returned (it may carry ids). 503 like chat/speech,
    // so the app treats it as an outage and keeps the session.
    return fail(503, "upstream_error");
  }
}

/**
 * An opaque, stable reference to the account for the app's device-store binding (cloud-history): the app syncs its
 * local records only to the account the store was first bound to, so a second Kakao account on the same phone never
 * receives the first one's records. A hash of our random user id: reveals nothing, not usable to authenticate.
 */
export function accountRef(userId: string): Promise<string> {
  return sha256Hex(`carefull:account-ref:v1:${userId}`);
}

/**
 * Deletes the user's rows from every table in USER_DATA_TABLES, then the users row, in one batch. For a family account
 * the same batch runs the "last family gone" clean-up for every member it was linked to (design §5.2: a member whose
 * last family leaves keeps no shared data); for a member, its families lose their push tokens when no link is left.
 */
export async function deleteUserData(db: D1Database, userId: string, now: number): Promise<void> {
  const { results: links } = await db
    .prepare("SELECT user_id, family_id FROM family_links WHERE user_id = ? OR family_id = ?")
    .bind(userId, userId)
    .all<{ user_id: string; family_id: string }>();
  const members = [...new Set(links.filter((l) => l.family_id === userId).map((l) => l.user_id))];
  const families = [...new Set(links.filter((l) => l.user_id === userId).map((l) => l.family_id))];
  await db.batch([
    ...USER_DATA_TABLES.map(({ table, column }) => db.prepare(`DELETE FROM ${table} WHERE ${column} = ?`).bind(userId)),
    ...linkRemovalStatements(db, { members, families }, now),
    db.prepare("DELETE FROM users WHERE id = ?").bind(userId),
  ]);
}

/** A live (not expired) session for the request's bearer token, or null. Throws only on DB failure. */
export async function findSession(
  request: Request,
  env: Env,
  now: number,
): Promise<{ userId: string; tokenHash: string; role: Role } | null> {
  if (!env.DB) return null;
  const m = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.get("authorization") ?? "");
  if (m === null) return null;
  const tokenHash = await sha256Hex(m[1]);
  const row = await env.DB
    .prepare(
      `SELECT s.user_id AS user_id, u.role AS role FROM sessions s JOIN users u ON u.id = s.user_id
       WHERE s.token_sha256 = ? AND s.expires_at > ?`,
    )
    .bind(tokenHash, now)
    .first<{ user_id: string; role: string }>();
  // Only member and family are ever written; any other value passes no role check (fail closed).
  if (row === null || (row.role !== "member" && row.role !== "family")) return null;
  return { userId: row.user_id, tokenHash, role: row.role };
}

type KakaoUser = { kakaoId: string; nickname: string | null };

async function verifyKakao(
  accessToken: string,
  appId: string,
  deps: Deps,
  onStatus: (status: number) => void,
): Promise<KakaoUser | "unauthorized" | "unavailable"> {
  const headers = { authorization: `Bearer ${accessToken}` };
  const info = await kakaoGet(`${KAKAO_API}/v1/user/access_token_info`, headers, deps, onStatus);
  if (typeof info === "string") return info;
  if (String(info.app_id) !== appId.trim()) return "unauthorized";
  const me = await kakaoGet(`${KAKAO_API}/v2/user/me`, headers, deps, onStatus);
  if (typeof me === "string") return me;
  if ((typeof me.id !== "number" && typeof me.id !== "string") || String(me.id) !== String(info.id)) return "unauthorized";
  const properties = isPlainObject(me.properties) ? me.properties : {};
  const account = isPlainObject(me.kakao_account) ? me.kakao_account : {};
  const profile = isPlainObject(account.profile) ? account.profile : {};
  const nick = typeof properties.nickname === "string" ? properties.nickname : profile.nickname;
  return { kakaoId: String(me.id), nickname: typeof nick === "string" ? nick.slice(0, 100) : null };
}

async function kakaoGet(
  url: string,
  headers: Record<string, string>,
  deps: Deps,
  onStatus: (status: number) => void,
): Promise<Record<string, unknown> | "unauthorized" | "unavailable"> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), KAKAO_TIMEOUT_MS);
  try {
    const res = await deps.fetch(url, { method: "GET", headers, signal: abort.signal });
    onStatus(res.status);
    if (!res.ok) {
      await res.body?.cancel().catch(() => {});
      return res.status === 400 || res.status === 401 ? "unauthorized" : "unavailable";
    }
    const body: unknown = await res.json();
    return isPlainObject(body) ? body : "unavailable";
  } catch {
    return "unavailable";
  } finally {
    clearTimeout(timer);
  }
}

/** Kakao unlink with the app admin key. Returns false when the key is missing or Kakao does not confirm. */
async function unlinkKakao(
  kakaoId: string,
  adminKey: string | undefined,
  deps: Deps,
  onStatus: (status: number) => void,
): Promise<boolean> {
  if (!adminKey) return false;
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), KAKAO_TIMEOUT_MS);
  try {
    const res = await deps.fetch(`${KAKAO_API}/v1/user/unlink`, {
      method: "POST",
      headers: { authorization: `KakaoAK ${adminKey}`, "content-type": "application/x-www-form-urlencoded;charset=utf-8" },
      body: new URLSearchParams({ target_id_type: "user_id", target_id: kakaoId }).toString(),
      signal: abort.signal,
    });
    onStatus(res.status);
    await res.body?.cancel().catch(() => {});
    return res.ok;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

function sameKeys(obj: Record<string, unknown>, keys: string[]): boolean {
  const own = Object.keys(obj);
  return own.length === keys.length && keys.every((k) => own.includes(k));
}
