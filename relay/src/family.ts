// Family sharing (harness/02-architecture/family-sharing-2026-12-11/design.md §4-§5): a member shares a short daily
// report (check-in summaries, question topic lines, emergency alerts) with up to two family accounts.
//
// Member routes (a family session is 403 wrong_role):
//   GET    /v1/family/share              sharing state, linked families, live invite expiry
//   PUT    /v1/family/share              turn sharing on (consent) or update checkin_enabled / re-consent
//   DELETE /v1/family/share              turn sharing off: every shared row is deleted in one batch
//   POST   /v1/family/invites            a new 6-digit code (24 h, one live code per member, shown only here)
//   DELETE /v1/family/links/{link_id}    unlink one family (the last one gone = sharing off)
//   POST   /v1/family/alerts             the app reports an emergency it detected (§4.4)
// Family routes (a member session is 403 wrong_role):
//   POST   /v1/family/link               link with a code
//   DELETE /v1/family/link/{link_id}     leave a member (the last family gone = sharing off for that member)
//   GET    /v1/family/members            the members this family account receives from
//   GET    /v1/family/feed?link_id=&date= one day's report, assembled when it is read (§4.5)
//
// Privacy rules (reviewers check this file):
//  - a family app only ever sees a random link_id, never the member's user id; every query is scoped by the session
//  - topic lines and alerts are written only while sharing is on (allowed consent version) and a family is linked, by
//    one conditional INSERT, so turning sharing off at the same moment leaves no row (review F3, F4)
//  - topic lines are built from public source metadata (chunk field, condition label) only, never the user's words
//  - a family sees nothing from before max(share start, link time) and nothing older than 90 days
//  - invite codes are stored only as a keyed MAC; guessing is capped per family account and globally per day
//  - removing a link and turning sharing off run as one D1 batch with conditional deletes (no read-then-delete race)
//  - log lines are LogEntry with the route, status and counts only: no bodies, codes, ids, nicknames or topic text
//  - push sending is behind the FamilyPush interface (APNs in push.ts after the T0 probe); without it alerts are
//    recorded and nothing is sent

import { aad, blobParam, healthKey, mac, open, seal, type HealthKey } from "./crypto.ts";
import { consentAccepted, familyConsentAccepted, findSession } from "./auth.ts";
import { readJsonBody } from "./data.ts";
import { CHECKIN_SUMMARY_PURPOSE, checkinSummaryRow, type CheckinSlot } from "./history.ts";
import { parseStrict, type JValue } from "./strict-json.ts";
import { sha256Hex, type Deps, type Env, type LogEntry } from "./worker.ts";

/** Consent texts for sharing with family (design §5.4). A share on another version needs re-consent. */
export const FAMILY_SHARING_CONSENT_VERSIONS: readonly string[] = ["2026-12-11-draft"];
export const MAX_FAMILIES = 2;
export const INVITE_TTL_MS = 24 * 60 * 60 * 1000;
export const FAMILY_RETENTION_MS = 90 * 24 * 60 * 60 * 1000;
export const CODE_FAILURES_PER_FAMILY = 10;
export const CODE_FAILURES_GLOBAL = 200;
export const ALERT_RATE_WINDOW_MS = 60 * 60 * 1000;
export const ALERT_LATE_MS = 60 * 60 * 1000;
export const ALERT_TOO_LATE_MS = 24 * 60 * 60 * 1000;
export const ALERT_MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000;
export const ALERT_STALE_SENDING_MS = 3 * 60 * 1000;
export const ALERT_MAX_ATTEMPTS = 6;
export const TOPIC_PURPOSE = "family_question_topics";
export const GENERAL_TOPIC = "그 밖의 건강 질문";
const SEOUL_OFFSET_MS = 9 * 60 * 60 * 1000; // Asia/Seoul, no daylight saving
const DAY_MS = 24 * 60 * 60 * 1000;
const RETRY_AFTER_SECONDS = 60;
const MAX_BODY_BYTES = 1024;
const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
const INT = /^(0|[1-9][0-9]{0,15})$/;
const DATE = /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/;

// ---- time ----------------------------------------------------------------------------------------------------------

/** The Asia/Seoul calendar date of a server time. */
export function seoulDate(ms: number): string {
  return new Date(ms + SEOUL_OFFSET_MS).toISOString().slice(0, 10);
}

/** Server time of 00:00 Asia/Seoul on [date] (YYYY-MM-DD), or null for an invalid date. */
export function seoulDayStart(date: string): number | null {
  if (!DATE.test(date)) return null;
  const ms = Date.parse(`${date}T00:00:00Z`);
  if (Number.isNaN(ms) || new Date(ms).toISOString().slice(0, 10) !== date) return null;
  return ms - SEOUL_OFFSET_MS;
}

function utcDay(ms: number): string {
  return new Date(ms).toISOString().slice(0, 10);
}

// ---- shared SQL --------------------------------------------------------------------------------------------------

const placeholders = (n: number) => Array.from({ length: n }, () => "?").join(", ");

/**
 * "Sharing is on for this user and at least one family is linked" as an SQL condition, with its bind values.
 * Topic and alert writes are conditional on it inside the INSERT itself (review F3, F4).
 */
function sharingActive(userId: string): { sql: string; binds: unknown[] } {
  return {
    sql: `EXISTS (SELECT 1 FROM family_shares WHERE user_id = ? AND consent_version IN (${placeholders(FAMILY_SHARING_CONSENT_VERSIONS.length)}))
          AND EXISTS (SELECT 1 FROM family_links WHERE user_id = ?)`,
    binds: [userId, ...FAMILY_SHARING_CONSENT_VERSIONS, userId],
  };
}

/**
 * Statements to run in the same batch right after family_links rows were deleted (design §5.2):
 *  - for each member: when no link is left, every shared row goes too (as turning sharing off) and the withdrawal of
 *    the sharing consent is recorded. Each delete carries `NOT EXISTS (link)`, so a family that links in between keeps
 *    the member's sharing intact (review F3)
 *  - for each family: when it receives from nobody any more, its push tokens are deleted (scope 5.4)
 */
export function linkRemovalStatements(
  db: D1Database,
  affected: { members: readonly string[]; families: readonly string[] },
  now: number,
): D1PreparedStatement[] {
  const out: D1PreparedStatement[] = [];
  const noLink = "NOT EXISTS (SELECT 1 FROM family_links WHERE user_id = ?)";
  for (const m of affected.members) {
    out.push(
      db
        .prepare(
          `INSERT INTO consents (user_id, item, version, agreed_at)
           SELECT user_id, 'family_sharing_withdrawn', consent_version, ? FROM family_shares WHERE user_id = ? AND ${noLink}
           ON CONFLICT(user_id, item, version) DO UPDATE SET agreed_at = excluded.agreed_at`,
        )
        .bind(now, m, m),
    );
    for (const table of ["family_alerts", "family_question_topics", "family_invites", "family_shares"]) {
      out.push(db.prepare(`DELETE FROM ${table} WHERE user_id = ? AND ${noLink}`).bind(m, m));
    }
  }
  for (const f of affected.families) {
    out.push(db.prepare("DELETE FROM push_tokens WHERE user_id = ? AND NOT EXISTS (SELECT 1 FROM family_links WHERE family_id = ?)").bind(f, f));
  }
  return out;
}

/** Turning sharing off (design §5.2): one batch, alerts → topics → links → invites → share, consent withdrawal kept. */
async function turnSharingOff(db: D1Database, userId: string, now: number): Promise<void> {
  const { results } = await db.prepare("SELECT family_id FROM family_links WHERE user_id = ?").bind(userId).all<{ family_id: string }>();
  await db.batch([
    db
      .prepare(
        `INSERT INTO consents (user_id, item, version, agreed_at)
         SELECT user_id, 'family_sharing_withdrawn', consent_version, ? FROM family_shares WHERE user_id = ?
         ON CONFLICT(user_id, item, version) DO UPDATE SET agreed_at = excluded.agreed_at`,
      )
      .bind(now, userId),
    ...["family_alerts", "family_question_topics", "family_links", "family_invites", "family_shares"].map((t) =>
      db.prepare(`DELETE FROM ${t} WHERE user_id = ?`).bind(userId),
    ),
    ...linkRemovalStatements(db, { members: [], families: results.map((r) => r.family_id) }, now),
  ]);
}

async function removeLink(db: D1Database, link: { link_id: string; user_id: string; family_id: string }, now: number): Promise<void> {
  await db.batch([
    db.prepare("DELETE FROM family_links WHERE link_id = ?").bind(link.link_id),
    ...linkRemovalStatements(db, { members: [link.user_id], families: [link.family_id] }, now),
  ]);
}

// ---- deletion and retention (design §5.2) ------------------------------------------------------------------------

/** DELETE /v1/conversations/{turn_id}: the topic line and the alert of that turn. Returns how many rows went. */
export async function deleteFamilyRecordsForTurn(db: D1Database, userId: string, turnId: string): Promise<number> {
  const id = turnId.toLowerCase();
  const res = await db.batch([
    db.prepare("DELETE FROM family_question_topics WHERE user_id = ? AND turn_id = ?").bind(userId, id),
    db.prepare("DELETE FROM family_alerts WHERE user_id = ? AND alert_id = ?").bind(userId, id),
  ]);
  return changes(res);
}

/**
 * DELETE /v1/conversations: topic lines created up to [cutoff] and alerts detected up to it (an alert that arrived late
 * but was detected before the delete is included, review F5). No cutoff: all of them.
 */
export async function deleteFamilyRecordsUpTo(db: D1Database, userId: string, cutoff?: number): Promise<number> {
  const res =
    cutoff === undefined
      ? await db.batch([
          db.prepare("DELETE FROM family_question_topics WHERE user_id = ?").bind(userId),
          db.prepare("DELETE FROM family_alerts WHERE user_id = ?").bind(userId),
        ])
      : await db.batch([
          db.prepare("DELETE FROM family_question_topics WHERE user_id = ? AND created_at <= ?").bind(userId, cutoff),
          db.prepare("DELETE FROM family_alerts WHERE user_id = ? AND detected_at <= ?").bind(userId, cutoff),
        ]);
  return changes(res);
}

/** The daily job (AC-11): 90-day topics and alerts, expired invites, code-attempt counters older than two days. */
export async function purgeFamilyData(db: D1Database, now: number): Promise<Record<string, number>> {
  const cutoff = now - FAMILY_RETENTION_MS;
  const oldDay = utcDay(now - 2 * DAY_MS);
  const res = await db.batch([
    db.prepare("DELETE FROM family_question_topics WHERE created_at <= ?").bind(cutoff),
    db.prepare("DELETE FROM family_alerts WHERE detected_at <= ?").bind(cutoff),
    db.prepare("DELETE FROM family_invites WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM family_code_attempts WHERE day < ?").bind(oldDay),
    db.prepare("DELETE FROM family_code_global WHERE day < ?").bind(oldDay),
  ]);
  const n = (i: number) => (res[i] as { meta?: { changes?: number } }).meta?.changes ?? 0;
  return { family_topics_deleted: n(0), family_alerts_deleted: n(1), family_invites_deleted: n(2), family_code_counters_deleted: n(3) + n(4) };
}

function changes(res: unknown[]): number {
  return res.reduce<number>((sum, r) => sum + ((r as { meta?: { changes?: number } }).meta?.changes ?? 0), 0);
}

// ---- topic lines (design §2, §5.1) ---------------------------------------------------------------------------------

/** Fixed topic text per refusal type (gate or model). Unknown types fall back to the general line. */
export const REFUSAL_TOPICS: Readonly<Record<string, string>> = {
  dose_change: "약 용량·처방에 관한 질문",
  doctor_judgment: "진료·처방에 관한 질문",
  diagnosis: "증상·검사 수치에 관한 질문",
  personal_deficiency: "영양 섭취에 관한 질문",
};

function refusalTopic(type: string): string {
  return Object.hasOwn(REFUSAL_TOPICS, type) ? REFUSAL_TOPICS[type] : GENERAL_TOPIC;
}

export interface TopicCondition {
  /** rag-data.json topics.topics[*].label, e.g. "고혈압" (absent → no condition prefix). */
  readonly label?: string;
  readonly keywords: readonly string[];
}

/**
 * The topic line for one finished /v1/ask turn, or null when none is written:
 *  - emergency (an alert stands in for it), empty and out_of_scope questions → null
 *  - a refusal (gate `refused:<type>` or a model refuse line) → its fixed text
 *  - an answer with a sourced sentence → the first cited chunk's field ("약물 치료"), prefixed with a condition label
 *    only when the question itself names exactly one condition's keyword (review F10: retrieval searches every
 *    document, so the chunk's condition alone could show a disease the user never asked about)
 *  - any other answer → "그 밖의 건강 질문"
 * [lines] are the lines as streamed (the sources line still carries `section`). Nothing of the question is copied.
 */
export function topicLine(
  qa: string | undefined,
  question: string,
  lines: readonly Record<string, unknown>[],
  conditions: Readonly<Record<string, TopicCondition>>,
): string | null {
  if (qa === undefined || qa === "emergency" || qa === "empty" || qa === "out_of_scope") return null;
  if (qa.startsWith("refused:")) return refusalTopic(qa.slice("refused:".length));
  if (qa === "deidentification_failed") return GENERAL_TOPIC;
  const refuse = lines.find((l) => l.t === "refuse");
  if (refuse !== undefined) return refusalTopic(String(refuse.type));
  const sourced = lines.find((l) => l.t === "sourced" && Array.isArray(l.ids) && l.ids.length > 0);
  if (sourced === undefined) return GENERAL_TOPIC;
  const firstId = (sourced.ids as unknown[])[0];
  let field: string | null = null;
  for (const l of lines) {
    if (l.t !== "sources" || !Array.isArray(l.chunks)) continue;
    const chunk = (l.chunks as Record<string, unknown>[]).find((c) => c.id === firstId);
    if (chunk !== undefined && typeof chunk.section === "string" && chunk.section.length > 0) field = chunk.section;
  }
  const text = question.normalize("NFC"); // as the retrieval keyword stage (rag/retrieval.ts mentioned)
  const named = Object.values(conditions).filter((c) => c.keywords.some((k) => k.length > 0 && text.includes(k)));
  const label = named.length === 1 && typeof named[0].label === "string" && named[0].label.length > 0 ? named[0].label : null;
  if (field === null) return label === null ? GENERAL_TOPIC : `${label}에 관한 질문`;
  return label === null ? `${field}에 관한 질문` : `${label} · ${field}`;
}

/**
 * Writes the topic line of a stored turn when sharing is on and a family is linked (one conditional INSERT, first
 * write wins per turn). "off" when nothing was written because sharing is off or nobody is linked.
 */
export async function storeFamilyTopic(
  db: D1Database,
  key: HealthKey,
  userId: string,
  turnId: string,
  now: number,
  topic: string,
): Promise<"stored" | "duplicate" | "off"> {
  const id = turnId.toLowerCase();
  const enc = await seal(key, aad(TOPIC_PURPOSE, userId, id), JSON.stringify({ topic }));
  const active = sharingActive(userId);
  const res = await db
    .prepare(
      `INSERT INTO family_question_topics (user_id, turn_id, local_date, created_at, key_version, enc)
       SELECT ?, ?, ?, ?, ?, ? WHERE ${active.sql}
       ON CONFLICT(user_id, turn_id) DO NOTHING`,
    )
    .bind(userId, id, seoulDate(now), now, key.version, blobParam(enc), ...active.binds)
    .run();
  if ((res.meta?.changes ?? 0) > 0) return "stored";
  const existing = await db.prepare("SELECT 1 AS x FROM family_question_topics WHERE user_id = ? AND turn_id = ?").bind(userId, id).first();
  return existing === null ? "off" : "duplicate";
}

// ---- emergency alerts (design §4.4) ------------------------------------------------------------------------------

/** App notice code → alert kind. Any other code is refused (400, nothing stored). */
export const ALERT_KINDS: Readonly<Record<string, "body" | "mind">> = {
  emergency: "body",
  emergency_blood_overdose: "body",
  emergency_self_harm: "mind",
};
export const ALERT_SOURCES: ReadonlySet<string> = new Set(["checkin_morning", "checkin_night", "ask"]);
export type AlertSource = "checkin_morning" | "checkin_night" | "ask";

export interface FamilyPushTarget {
  linkId: string;
  familyId: string;
  token: string;
  apnsEnv: string;
}

/** What an alert push carries. The message text is built by the sender (family-messages.ts, T5); no user words. */
export interface FamilyAlertPush {
  kind: "body" | "mind";
  detectedAt: number;
  /** Detected more than an hour before sending: the "늦게 전해졌어요" wording. */
  late: boolean;
  /** The member's Kakao nickname (null → the sender's fallback word). */
  nickname: string | null;
  targets: FamilyPushTarget[];
}

export interface FamilyPushResult {
  /** sent: at least one family's device accepted it; failed: none did (retried); no_config: push is not set up. */
  outcome: "sent" | "failed" | "no_config";
  /** Families with at least one device that accepted the push. */
  reachedFamilies: number;
}

/** The push sender (APNs in src/push.ts once the Workers → APNs probe passes; tests inject a fake). */
export interface FamilyPush {
  sendAlert(push: FamilyAlertPush): Promise<FamilyPushResult>;
}

export const NO_PUSH: FamilyPush = {
  async sendAlert() {
    return { outcome: "no_config", reachedFamilies: 0 };
  },
};

export type AlertStatus = "notified" | "pending" | "recorded" | "sharing_off";

export interface AlertResult {
  status: AlertStatus;
  duplicate: boolean;
  /** The push column after this call (for the log line, as a code). */
  push: string;
  families: (string | null)[];
}

/** The response status for a stored push state (a duplicate answers with the first result, review F7). */
export function alertStatus(push: string): AlertStatus {
  if (push === "sent" || push === "late_sent" || push === "rate_limited") return "notified";
  if (push === "sending" || push === "failed") return "pending";
  return "recorded"; // no_token, too_late
}

/**
 * Records an emergency alert and sends it to the linked families (design §4.4). [detectedAt] is already on the
 * server clock. Used by POST /v1/family/alerts and by /v1/ask and /v1/checkin/reply when the server's own emergency
 * check stopped (same alert id = the turn id, so the app's report of the same turn is a duplicate).
 */
export async function recordAlert(
  db: D1Database,
  deps: Pick<Deps, "now" | "push">,
  input: { userId: string; alertId: string; code: string; source: AlertSource; detectedAt: number },
): Promise<AlertResult> {
  if (!Object.hasOwn(ALERT_KINDS, input.code)) throw new Error("unknown alert code");
  const kind = ALERT_KINDS[input.code];
  const alertId = input.alertId.toLowerCase();
  const now = deps.now();
  const initial = now - input.detectedAt > ALERT_TOO_LATE_MS ? "too_late" : "sending";
  const active = sharingActive(input.userId);
  const res = await db
    .prepare(
      `INSERT INTO family_alerts (user_id, alert_id, kind, source, detected_at, received_at, push, attempts, notified, local_date)
       SELECT ?, ?, ?, ?, ?, ?, ?, 0, 0, ? WHERE ${active.sql}
       ON CONFLICT(user_id, alert_id) DO NOTHING`,
    )
    .bind(input.userId, alertId, kind, input.source, input.detectedAt, now, initial, seoulDate(input.detectedAt), ...active.binds)
    .run();
  const families = await familyNicknames(db, input.userId);
  if ((res.meta?.changes ?? 0) === 0) {
    const row = await db
      .prepare("SELECT push FROM family_alerts WHERE user_id = ? AND alert_id = ?")
      .bind(input.userId, alertId)
      .first<{ push: string }>();
    if (row === null) return { status: "sharing_off", duplicate: false, push: "none", families: [] };
    return { status: alertStatus(row.push), duplicate: true, push: row.push, families };
  }
  if (initial === "too_late") return { status: "recorded", duplicate: false, push: initial, families };
  const push = await deliverAlert(db, deps, input.userId, alertId, true);
  return { status: alertStatus(push), duplicate: false, push, families };
}

/**
 * Sends one alert row that is in state `sending`: the one-hour limit first (same user and kind, detection times less
 * than an hour apart, another row already sent or an earlier row still sending — so of two simultaneous reports only
 * one is sent, review F6), then every linked family's tokens. [immediateRetry]: one more try at once when the first
 * fails (inside the request; the retry job makes one try per run). Returns the new push state.
 */
async function deliverAlert(
  db: D1Database,
  deps: Pick<Deps, "now" | "push">,
  userId: string,
  alertId: string,
  immediateRetry: boolean,
): Promise<string> {
  const row = await db
    .prepare("SELECT rowid AS rid, kind, detected_at FROM family_alerts WHERE user_id = ? AND alert_id = ? AND push = 'sending'")
    .bind(userId, alertId)
    .first<{ rid: number; kind: "body" | "mind"; detected_at: number }>();
  if (row === null) return "none"; // deleted meanwhile (sharing off, conversation deleted)
  const limited = await db
    .prepare(
      `SELECT 1 AS x FROM family_alerts WHERE user_id = ? AND kind = ? AND alert_id <> ? AND ABS(detected_at - ?) < ?
         AND (push IN ('sent', 'late_sent') OR (push = 'sending' AND rowid < ?)) LIMIT 1`,
    )
    .bind(userId, row.kind, alertId, row.detected_at, ALERT_RATE_WINDOW_MS, row.rid)
    .first();
  const update = (push: string, attempts: number, notified: number) =>
    db
      .prepare("UPDATE family_alerts SET push = ?, attempts = attempts + ?, notified = ? WHERE user_id = ? AND alert_id = ? AND push = 'sending'")
      .bind(push, attempts, notified, userId, alertId)
      .run();
  if (limited !== null) {
    await update("rate_limited", 0, 0);
    return "rate_limited";
  }
  const { results: targets } = await db
    .prepare(
      `SELECT l.link_id AS link_id, l.family_id AS family_id, t.token AS token, t.apns_env AS apns_env
       FROM family_links l JOIN push_tokens t ON t.user_id = l.family_id WHERE l.user_id = ? ORDER BY l.linked_at, t.token`,
    )
    .bind(userId)
    .all<{ link_id: string; family_id: string; token: string; apns_env: string }>();
  if (targets.length === 0) {
    await update("no_token", 0, 0);
    return "no_token";
  }
  const nickname = await db.prepare("SELECT nickname FROM users WHERE id = ?").bind(userId).first<{ nickname: string | null }>();
  const message: FamilyAlertPush = {
    kind: row.kind,
    detectedAt: row.detected_at,
    late: deps.now() - row.detected_at > ALERT_LATE_MS,
    nickname: nickname?.nickname ?? null,
    targets: targets.map((t) => ({ linkId: t.link_id, familyId: t.family_id, token: t.token, apnsEnv: t.apns_env })),
  };
  const sender = deps.push ?? NO_PUSH;
  let attempts = 1;
  let result = await sendSafely(sender, message);
  if (result.outcome === "failed" && immediateRetry) {
    attempts = 2;
    result = await sendSafely(sender, message);
  }
  // no_config: recorded only (no push set up yet, design §4.6 / §9-D1); stored as no_token so no retry runs.
  const push = result.outcome === "sent" ? (message.late ? "late_sent" : "sent") : result.outcome === "failed" ? "failed" : "no_token";
  await update(push, result.outcome === "no_config" ? 0 : attempts, result.outcome === "sent" ? result.reachedFamilies : 0);
  return push;
}

async function sendSafely(sender: FamilyPush, message: FamilyAlertPush): Promise<FamilyPushResult> {
  try {
    return await sender.sendAlert(message);
  } catch {
    return { outcome: "failed", reachedFamilies: 0 };
  }
}

async function familyNicknames(db: D1Database, userId: string): Promise<(string | null)[]> {
  const { results } = await db
    .prepare("SELECT u.nickname AS nickname FROM family_links l JOIN users u ON u.id = l.family_id WHERE l.user_id = ? ORDER BY l.linked_at")
    .bind(userId)
    .all<{ nickname: string | null }>();
  return results.map((r) => r.nickname);
}

/**
 * The 5-minute retry job (design §4.6; wired to a cron in T5): alerts that failed, or that stayed `sending` for more
 * than 3 minutes (the Worker stopped), detected less than 24 h ago and tried fewer than 6 times, get one more try per
 * run (2 tries in the request + 4 runs = 6 within about 20 minutes). The one-hour limit is decided again. One log line
 * with counts only.
 */
export async function runAlertRetry(env: Pick<Env, "DB">, deps: Pick<Deps, "now" | "push" | "log">): Promise<void> {
  const started = deps.now();
  const counts: Record<string, number> = {};
  const line = (status: number, outcome: LogEntry["outcome"]) =>
    deps.log({ status, latency_ms: deps.now() - started, outcome, credits: null, upstream_status: null, route: "cron:alert_retry", counts });
  if (!env.DB) return line(503, "misconfigured");
  const db = env.DB;
  try {
    const { results } = await db
      .prepare(
        `SELECT user_id, alert_id, push, attempts FROM family_alerts
         WHERE (push = 'failed' OR (push = 'sending' AND received_at <= ?)) AND detected_at > ? AND attempts < ?
         ORDER BY detected_at LIMIT 100`,
      )
      .bind(started - ALERT_STALE_SENDING_MS, started - ALERT_TOO_LATE_MS, ALERT_MAX_ATTEMPTS)
      .all<{ user_id: string; alert_id: string; push: string; attempts: number }>();
    counts.candidates = results.length;
    for (const r of results) {
      // Claim the row (a concurrent run sees the state or attempts changed and skips it).
      const claim = await db
        .prepare("UPDATE family_alerts SET push = 'sending' WHERE user_id = ? AND alert_id = ? AND push = ? AND attempts = ?")
        .bind(r.user_id, r.alert_id, r.push, r.attempts)
        .run();
      if ((claim.meta?.changes ?? 0) === 0) continue;
      const push = await deliverAlert(db, deps, r.user_id, r.alert_id, false);
      counts[push] = (counts[push] ?? 0) + 1;
    }
    line(200, "done");
  } catch {
    line(503, "upstream_error");
  }
}

// ---- routes ------------------------------------------------------------------------------------------------------

type Route =
  | "family_share"
  | "family_invites"
  | "family_links"
  | "family_alerts"
  | "family_link"
  | "family_members"
  | "family_feed";

export interface FamilyTarget {
  route: Route;
  role: "member" | "family";
  methods: string;
  linkId?: string;
}

/** The family route a path belongs to, or null. */
export function familyRoute(pathname: string): FamilyTarget | null {
  switch (pathname) {
    case "/v1/family/share":
      return { route: "family_share", role: "member", methods: "GET,PUT,DELETE" };
    case "/v1/family/invites":
      return { route: "family_invites", role: "member", methods: "POST" };
    case "/v1/family/alerts":
      return { route: "family_alerts", role: "member", methods: "POST" };
    case "/v1/family/link":
      return { route: "family_link", role: "family", methods: "POST" };
    case "/v1/family/members":
      return { route: "family_members", role: "family", methods: "GET" };
    case "/v1/family/feed":
      return { route: "family_feed", role: "family", methods: "GET" };
  }
  if (pathname.startsWith("/v1/family/links/")) {
    return { route: "family_links", role: "member", methods: "DELETE", linkId: pathname.slice("/v1/family/links/".length) };
  }
  if (pathname.startsWith("/v1/family/link/")) {
    return { route: "family_link", role: "family", methods: "DELETE", linkId: pathname.slice("/v1/family/link/".length) };
  }
  return null;
}

type FamilyErrorCode =
  | "bad_request"
  | "unauthorized"
  | "rate_limited"
  | "upstream_error"
  | "not_found"
  | "payload_too_large"
  | "consent_version_outdated"
  | "wrong_role"
  | "sharing_off"
  | "family_full"
  | "code_invalid"
  | "link_gone";

export async function handleFamilyRoute(request: Request, env: Env, deps: Deps, target: FamilyTarget): Promise<Response> {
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
  const fail = (status: number, code: FamilyErrorCode | "misconfigured"): Response => {
    log(status, code === "misconfigured" ? "misconfigured" : code);
    const res = json(status, { error: { code: code === "misconfigured" ? "upstream_error" : code } });
    if (status === 429) res.headers.set("retry-after", String(RETRY_AFTER_SECONDS));
    return res;
  };
  const ok = (body: unknown): Response => {
    log(200, "done");
    return json(200, body);
  };

  if (!target.methods.split(",").includes(request.method)) {
    log(405, "method_not_allowed");
    return new Response(null, { status: 405, headers: { allow: target.methods.replaceAll(",", ", ") } });
  }
  if (target.linkId !== undefined && !UUID.test(target.linkId)) return fail(404, target.role === "family" ? "link_gone" : "not_found");
  if (!env.DB || !env.DATA_RATE_LIMITER) return fail(503, "misconfigured");
  const key = await healthKey(env);
  if (key === null) return fail(503, "misconfigured");
  const db = env.DB;

  try {
    const session = await findSession(request, env, deps.now());
    if (session === null) return fail(401, "unauthorized");
    if (session.role !== target.role) return fail(403, "wrong_role");
    const userId = session.userId;
    const { success } = await env.DATA_RATE_LIMITER.limit({ key: await sha256Hex(userId) });
    if (!success) return fail(429, "rate_limited");
    if (request.method !== "DELETE") {
      const accepted = target.role === "member" ? await consentAccepted(db, env, userId) : await familyConsentAccepted(db, userId);
      if (!accepted) return fail(409, "consent_version_outdated");
    }
    const now = deps.now();
    const body = async (): Promise<Map<string, JValue> | "too_large" | null> => {
      const raw = await readJsonBody(request, MAX_BODY_BYTES);
      if (raw === "too_large") return raw;
      return raw === null ? null : strictObject(raw);
    };

    switch (target.route) {
      case "family_share": {
        if (request.method === "GET") return ok(await shareState(db, userId, now));
        if (request.method === "DELETE") {
          await turnSharingOff(db, userId, now);
          return ok(await shareState(db, userId, now));
        }
        const b = await body();
        if (b === "too_large") return fail(413, "payload_too_large");
        const put = b === null ? null : parseSharePut(b);
        if (put === null) return fail(400, "bad_request");
        if (!FAMILY_SHARING_CONSENT_VERSIONS.includes(put.consentVersion)) return fail(409, "consent_version_outdated");
        // First time: the share row and the consent row together. Already on: checkin_enabled (and a re-consent's version).
        await db.batch([
          db
            .prepare(
              `INSERT INTO family_shares (user_id, started_at, consent_version, checkin_enabled) VALUES (?, ?, ?, ?)
               ON CONFLICT(user_id) DO UPDATE SET checkin_enabled = excluded.checkin_enabled, consent_version = excluded.consent_version`,
            )
            .bind(userId, now, put.consentVersion, put.checkinEnabled ? 1 : 0),
          db
            .prepare("INSERT OR IGNORE INTO consents (user_id, item, version, agreed_at) VALUES (?, 'family_sharing', ?, ?)")
            .bind(userId, put.consentVersion, now),
        ]);
        return ok(await shareState(db, userId, now));
      }
      case "family_invites": {
        const share = await db.prepare("SELECT consent_version FROM family_shares WHERE user_id = ?").bind(userId).first<{ consent_version: string }>();
        if (share === null) return fail(409, "sharing_off");
        if (!FAMILY_SHARING_CONSENT_VERSIONS.includes(share.consent_version)) return fail(409, "consent_version_outdated");
        const linked = await db.prepare("SELECT COUNT(*) AS n FROM family_links WHERE user_id = ?").bind(userId).first<{ n: number }>();
        if (Number(linked?.n ?? 0) >= MAX_FAMILIES) return fail(403, "family_full");
        const expiresAt = now + INVITE_TTL_MS;
        for (let attempt = 0; attempt < 5; attempt++) {
          const code = randomCode();
          const codeMac = await inviteMac(key, code);
          const res = await db.batch([
            db.prepare("DELETE FROM family_invites WHERE user_id = ?").bind(userId),
            db.prepare("DELETE FROM family_invites WHERE code_mac = ? AND expires_at <= ?").bind(codeMac, now),
            db
              .prepare(
                `INSERT INTO family_invites (code_mac, user_id, created_at, expires_at) SELECT ?, ?, ?, ?
                 WHERE EXISTS (SELECT 1 FROM family_shares WHERE user_id = ?)
                 ON CONFLICT(code_mac) DO NOTHING`,
              )
              .bind(codeMac, userId, now, expiresAt, userId),
          ]);
          if (((res[2] as { meta?: { changes?: number } }).meta?.changes ?? 0) > 0) return ok({ code, expires_at: expiresAt });
          // sharing turned off in between, or a MAC collision with another member's live code: try again / give up
          if ((await db.prepare("SELECT 1 AS x FROM family_shares WHERE user_id = ?").bind(userId).first()) === null) return fail(409, "sharing_off");
        }
        return fail(503, "upstream_error");
      }
      case "family_links": {
        const link = await db
          .prepare("SELECT link_id, user_id, family_id FROM family_links WHERE link_id = ? AND user_id = ?")
          .bind(target.linkId!.toLowerCase(), userId)
          .first<{ link_id: string; user_id: string; family_id: string }>();
        if (link === null) return fail(404, "not_found");
        await removeLink(db, link, now);
        return ok(await shareState(db, userId, now));
      }
      case "family_alerts": {
        const b = await body();
        if (b === "too_large") return fail(413, "payload_too_large");
        const report = b === null ? null : parseAlertReport(b);
        if (report === null) return fail(400, "bad_request");
        // The device's detection time moved to the server clock by the device's own offset (as DELETE /v1/conversations).
        const elapsed = report.sentAt - report.detectedAt;
        if (elapsed < 0 || elapsed > ALERT_MAX_AGE_MS) return fail(400, "bad_request");
        const result = await recordAlert(db, deps, {
          userId,
          alertId: report.alertId,
          code: report.code,
          source: report.source,
          detectedAt: now - elapsed,
        });
        counts[result.push] = 1;
        if (result.duplicate) counts.duplicate = 1;
        return ok({ status: result.status, duplicate: result.duplicate, families: result.families });
      }
      case "family_link": {
        if (request.method === "DELETE") {
          const link = await db
            .prepare("SELECT link_id, user_id, family_id FROM family_links WHERE link_id = ? AND family_id = ?")
            .bind(target.linkId!.toLowerCase(), userId)
            .first<{ link_id: string; user_id: string; family_id: string }>();
          if (link === null) return fail(404, "link_gone");
          await removeLink(db, link, now);
          return ok({ deleted: true });
        }
        const b = await body();
        if (b === "too_large") return fail(413, "payload_too_large");
        const code = b === null ? null : parseLinkCode(b);
        if (code === null) return fail(400, "bad_request");
        return await linkWithCode(db, key, userId, code, now, { ok, fail, counts });
      }
      case "family_members": {
        const { results } = await db
          .prepare(
            `SELECT l.link_id AS link_id, u.nickname AS nickname, l.linked_at AS linked_at FROM family_links l
             JOIN users u ON u.id = l.user_id WHERE l.family_id = ? ORDER BY l.linked_at, l.link_id`,
          )
          .bind(userId)
          .all<{ link_id: string; nickname: string | null; linked_at: number }>();
        counts.members = results.length;
        return ok(results);
      }
      case "family_feed": {
        const params = feedParams(new URL(request.url).searchParams);
        if (params === null) return fail(400, "bad_request");
        const feed = await readFeed(db, key, userId, params.linkId, params.date, now);
        if (feed === null) return fail(404, "link_gone");
        counts.checkins = feed.checkins.filter((c) => c.state === "answered").length;
        counts.questions = feed.questions.length;
        counts.alerts = feed.alerts.length;
        if (feed.unreadable > 0) counts.unreadable = feed.unreadable;
        return ok(feed);
      }
    }
    return fail(404, "not_found");
  } catch {
    // D1 or decryption failure: nothing from the error is logged or returned (it may carry ids).
    return fail(503, "upstream_error");
  }
}

async function shareState(db: D1Database, userId: string, now: number) {
  const share = await db
    .prepare("SELECT consent_version, checkin_enabled FROM family_shares WHERE user_id = ?")
    .bind(userId)
    .first<{ consent_version: string; checkin_enabled: number }>();
  const { results: families } = await db
    .prepare(
      `SELECT l.link_id AS link_id, u.nickname AS nickname, l.linked_at AS linked_at FROM family_links l
       JOIN users u ON u.id = l.family_id WHERE l.user_id = ? ORDER BY l.linked_at, l.link_id`,
    )
    .bind(userId)
    .all<{ link_id: string; nickname: string | null; linked_at: number }>();
  const invite = await db
    .prepare("SELECT expires_at FROM family_invites WHERE user_id = ? AND expires_at > ? ORDER BY expires_at DESC LIMIT 1")
    .bind(userId, now)
    .first<{ expires_at: number }>();
  return {
    active: share !== null,
    needs_reconsent: share !== null && !FAMILY_SHARING_CONSENT_VERSIONS.includes(share.consent_version),
    checkin_enabled: share !== null && share.checkin_enabled === 1,
    families,
    invite: invite === null ? null : { expires_at: invite.expires_at },
  };
}

// ---- linking with a code -----------------------------------------------------------------------------------------

/** A uniform 6-digit code (rejection sampling over 32-bit values). */
export function randomCode(): string {
  const limit = Math.floor(0x1_0000_0000 / 1_000_000) * 1_000_000;
  for (;;) {
    const v = crypto.getRandomValues(new Uint32Array(1))[0];
    if (v < limit) return String(v % 1_000_000).padStart(6, "0");
  }
}

export function inviteMac(key: HealthKey, code: string): Promise<string> {
  return mac(key, `invite:${code}`);
}

async function linkWithCode(
  db: D1Database,
  key: HealthKey,
  familyId: string,
  code: string,
  now: number,
  r: { ok: (b: unknown) => Response; fail: (s: number, c: FamilyErrorCode) => Response; counts: Record<string, number> },
): Promise<Response> {
  const day = utcDay(now);
  const mine = await db.prepare("SELECT failures FROM family_code_attempts WHERE family_id = ? AND day = ?").bind(familyId, day).first<{ failures: number }>();
  const all = await db.prepare("SELECT failures FROM family_code_global WHERE day = ?").bind(day).first<{ failures: number }>();
  if (Number(mine?.failures ?? 0) >= CODE_FAILURES_PER_FAMILY || Number(all?.failures ?? 0) >= CODE_FAILURES_GLOBAL) {
    return r.fail(429, "rate_limited");
  }
  const codeMac = await inviteMac(key, code);
  const invite = await db
    .prepare("SELECT user_id FROM family_invites WHERE code_mac = ? AND expires_at > ?")
    .bind(codeMac, now)
    .first<{ user_id: string }>();
  const countFailure = async () => {
    await db.batch([
      db
        .prepare(
          `INSERT INTO family_code_attempts (family_id, day, failures) VALUES (?, ?, 1)
           ON CONFLICT(family_id, day) DO UPDATE SET failures = failures + 1`,
        )
        .bind(familyId, day),
      db.prepare("INSERT INTO family_code_global (day, failures) VALUES (?, 1) ON CONFLICT(day) DO UPDATE SET failures = failures + 1").bind(day),
    ]);
    r.counts.code_failures = 1;
  };
  if (invite === null) {
    // wrong and expired codes are answered the same (no hint which one)
    await countFailure();
    return r.fail(404, "code_invalid");
  }
  const memberId = invite.user_id;
  const existing = await db
    .prepare("SELECT link_id FROM family_links WHERE user_id = ? AND family_id = ?")
    .bind(memberId, familyId)
    .first<{ link_id: string }>();
  let linkId: string;
  if (existing !== null) {
    // already linked to this member: the code is used up and the existing link is returned
    await db.prepare("DELETE FROM family_invites WHERE code_mac = ?").bind(codeMac).run();
    linkId = existing.link_id;
  } else {
    linkId = crypto.randomUUID();
    // One batch: the link only while sharing is on, the code is live and fewer than two families are linked; the code
    // is deleted only when this link was created (a code works once).
    const res = await db.batch([
      db
        .prepare(
          `INSERT INTO family_links (link_id, user_id, family_id, linked_at) SELECT ?, ?, ?, ?
           WHERE EXISTS (SELECT 1 FROM family_shares WHERE user_id = ? AND consent_version IN (${placeholders(FAMILY_SHARING_CONSENT_VERSIONS.length)}))
             AND EXISTS (SELECT 1 FROM family_invites WHERE code_mac = ? AND user_id = ? AND expires_at > ?)
             AND (SELECT COUNT(*) FROM family_links WHERE user_id = ?) < ?
           ON CONFLICT DO NOTHING`,
        )
        .bind(linkId, memberId, familyId, now, memberId, ...FAMILY_SHARING_CONSENT_VERSIONS, codeMac, memberId, now, memberId, MAX_FAMILIES),
      db.prepare("DELETE FROM family_invites WHERE code_mac = ? AND EXISTS (SELECT 1 FROM family_links WHERE link_id = ?)").bind(codeMac, linkId),
    ]);
    if (((res[0] as { meta?: { changes?: number } }).meta?.changes ?? 0) === 0) {
      const linked = await db.prepare("SELECT COUNT(*) AS n FROM family_links WHERE user_id = ?").bind(memberId).first<{ n: number }>();
      if (Number(linked?.n ?? 0) >= MAX_FAMILIES) return r.fail(403, "family_full");
      await countFailure();
      return r.fail(404, "code_invalid");
    }
  }
  const member = await db.prepare("SELECT nickname FROM users WHERE id = ?").bind(memberId).first<{ nickname: string | null }>();
  return r.ok({ link_id: linkId, nickname: member?.nickname ?? null });
}

// ---- feed (design §4.5) --------------------------------------------------------------------------------------------

export interface FeedCheckin {
  slot: CheckinSlot;
  state: "answered" | "no_answer" | "alert_only";
  summary?: string;
}

export interface Feed {
  date: string;
  nickname: string | null;
  checkins: FeedCheckin[];
  checkin_enabled: boolean;
  questions: string[];
  alerts: { kind: string; at: number }[];
  unreadable: number;
  before_link?: true;
}

/**
 * One day's report for a family, assembled at read time: check-in summaries (the summary sentence only — no symptom
 * words or state code), topic lines and alerts, all after max(share start, link time) and within 90 days. Null when
 * the link does not exist or is not this family's (404 link_gone). A row that does not decrypt is skipped and counted.
 */
export async function readFeed(db: D1Database, key: HealthKey, familyId: string, linkId: string, date: string, now: number): Promise<Feed | null> {
  const link = await db
    .prepare(
      `SELECT l.user_id AS user_id, l.linked_at AS linked_at, s.started_at AS started_at, s.checkin_enabled AS checkin_enabled,
              u.nickname AS nickname
       FROM family_links l JOIN family_shares s ON s.user_id = l.user_id JOIN users u ON u.id = l.user_id
       WHERE l.link_id = ? AND l.family_id = ?`,
    )
    .bind(linkId.toLowerCase(), familyId)
    .first<{ user_id: string; linked_at: number; started_at: number; checkin_enabled: number; nickname: string | null }>();
  if (link === null) return null;
  const userId = link.user_id;
  const visibleFrom = Math.max(link.started_at, link.linked_at);
  const retention = now - FAMILY_RETENTION_MS;
  const dayStart = seoulDayStart(date)!;
  const feed: Feed = {
    date,
    nickname: link.nickname,
    checkins: [],
    checkin_enabled: link.checkin_enabled === 1,
    questions: [],
    alerts: [],
    unreadable: 0,
  };
  if (dayStart + DAY_MS <= visibleFrom || dayStart + DAY_MS <= retention) {
    feed.checkins = (["morning", "night"] as const).map((slot) => ({ slot, state: "no_answer" }));
    feed.before_link = true;
    return feed;
  }

  const { results: alerts } = await db
    .prepare(
      `SELECT kind, source, detected_at FROM family_alerts
       WHERE user_id = ? AND local_date = ? AND detected_at >= ? AND detected_at > ? ORDER BY detected_at, alert_id`,
    )
    .bind(userId, date, visibleFrom, retention)
    .all<{ kind: string; source: string; detected_at: number }>();
  feed.alerts = alerts.map((a) => ({ kind: a.kind, at: a.detected_at }));

  const { results: summaries } = await db
    .prepare(
      `SELECT slot, key_version, enc FROM checkin_summaries
       WHERE user_id = ? AND local_date = ? AND created_at >= ? AND created_at > ?`,
    )
    .bind(userId, date, visibleFrom, retention)
    .all<{ slot: CheckinSlot; key_version: number; enc: unknown }>();
  for (const slot of ["morning", "night"] as const) {
    const row = summaries.find((s) => s.slot === slot);
    let summary: string | null = null;
    if (row !== undefined) {
      try {
        const parsed = JSON.parse(await open(key, row.key_version, aad(CHECKIN_SUMMARY_PURPOSE, userId, checkinSummaryRow(date, slot)), row.enc));
        if (typeof parsed?.summary === "string") summary = parsed.summary;
        else feed.unreadable++;
      } catch {
        feed.unreadable++;
      }
    }
    if (summary !== null) feed.checkins.push({ slot, state: "answered", summary });
    else if (alerts.some((a) => a.source === `checkin_${slot}`)) feed.checkins.push({ slot, state: "alert_only" });
    else feed.checkins.push({ slot, state: "no_answer" });
  }

  const { results: topics } = await db
    .prepare(
      `SELECT turn_id, key_version, enc FROM family_question_topics
       WHERE user_id = ? AND local_date = ? AND created_at >= ? AND created_at > ? ORDER BY created_at, turn_id`,
    )
    .bind(userId, date, visibleFrom, retention)
    .all<{ turn_id: string; key_version: number; enc: unknown }>();
  for (const t of topics) {
    try {
      const parsed = JSON.parse(await open(key, t.key_version, aad(TOPIC_PURPOSE, userId, t.turn_id), t.enc));
      if (typeof parsed?.topic === "string") feed.questions.push(parsed.topic);
      else feed.unreadable++;
    } catch {
      feed.unreadable++;
    }
  }
  return feed;
}

// ---- request parsing (strict JSON, unknown keys refused) ----------------------------------------------------------

function strictObject(raw: string): Map<string, JValue> | null {
  let v: JValue;
  try {
    v = parseStrict(raw);
  } catch {
    return null;
  }
  return v.k === "obj" && !v.duplicateKey ? v.members : null;
}

function hasExactly(m: Map<string, JValue>, keys: string[]): boolean {
  return m.size === keys.length && keys.every((k) => m.has(k));
}

function str(v: JValue | undefined): string | null {
  return v?.k === "str" ? v.v : null;
}

function int(v: JValue | undefined): number | null {
  return v?.k === "num" && INT.test(v.lexeme) ? Number(v.lexeme) : null;
}

/** `{consent_version, checkin_enabled}` */
export function parseSharePut(m: Map<string, JValue>): { consentVersion: string; checkinEnabled: boolean } | null {
  if (!hasExactly(m, ["consent_version", "checkin_enabled"])) return null;
  const version = str(m.get("consent_version"));
  const enabled = m.get("checkin_enabled");
  if (version === null || !/^[A-Za-z0-9._-]{1,32}$/.test(version) || enabled?.k !== "bool") return null;
  return { consentVersion: version, checkinEnabled: enabled.v };
}

/** `{code}`: exactly six digits. */
export function parseLinkCode(m: Map<string, JValue>): string | null {
  if (!hasExactly(m, ["code"])) return null;
  const code = str(m.get("code"));
  return code !== null && /^[0-9]{6}$/.test(code) ? code : null;
}

/** `{alert_id, code, source, detected_at, sent_at}` (device clock ms). Unknown codes and sources are refused. */
export function parseAlertReport(
  m: Map<string, JValue>,
): { alertId: string; code: string; source: AlertSource; detectedAt: number; sentAt: number } | null {
  if (!hasExactly(m, ["alert_id", "code", "source", "detected_at", "sent_at"])) return null;
  const alertId = str(m.get("alert_id"));
  const code = str(m.get("code"));
  const source = str(m.get("source"));
  const detectedAt = int(m.get("detected_at"));
  const sentAt = int(m.get("sent_at"));
  if (alertId === null || !UUID.test(alertId)) return null;
  if (code === null || !Object.hasOwn(ALERT_KINDS, code)) return null;
  if (source === null || !ALERT_SOURCES.has(source)) return null;
  if (detectedAt === null || sentAt === null) return null;
  return { alertId: alertId.toLowerCase(), code, source: source as AlertSource, detectedAt, sentAt };
}

function feedParams(params: URLSearchParams): { linkId: string; date: string } | null {
  const keys = [...params.keys()];
  const linkId = params.get("link_id");
  const date = params.get("date");
  if (keys.length !== 2 || linkId === null || date === null || !UUID.test(linkId) || seoulDayStart(date) === null) return null;
  return { linkId, date };
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}
