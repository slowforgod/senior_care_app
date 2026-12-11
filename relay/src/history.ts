// Conversation turns kept on the server for 7 days, and check-in summaries for 90 days (cloud-history design §4; MVP §7.1). Content is encrypted
// (src/crypto.ts); the row holds the user id, the app's turn id, the server time and an outcome category code.
// Reads never return a turn older than 7 days even before the daily job has deleted it. Nothing here logs.

import { aad, blobParam, open, seal, type HealthKey } from "./crypto.ts";
import type { Env, LogEntry } from "./worker.ts";
import { purgeFamilyData } from "./family.ts";

export const TURN_RETENTION_MS = 7 * 24 * 60 * 60 * 1000;
export const TURN_PURPOSE = "conversation_turns";
export const LIST_LIMIT = 50;
const PURGE_PAGE = 1000;

/** What the user saw for one question: the question as sent and the checked lines (no history, chunks or raw output). */
export interface StoredTurn {
  question: string;
  lines: Record<string, unknown>[];
  /**
   * Set only for a morning/evening check-in reply (POST /v1/checkin/reply; docs/checkin-plan.md §4): the slot and the
   * check-in question the app showed. `question` is then the user's reply. Older rows and /v1/ask turns have no field.
   */
  checkin?: { slot: CheckinSlot; prompt: string };
}

export type CheckinSlot = "morning" | "night";

/** The outcome code of a stored check-in reply that got the everyday answer (an emergency reply is stored as "emergency"). */
export const CHECKIN_OUTCOME = "checkin";

/** The category of a finished turn, from /v1/ask's report code (LogEntry.qa). */
export function turnOutcome(qa: string | undefined): string {
  if (qa === undefined) return "answered";
  if (qa === "completed" || qa === "truncated") return "answered";
  if (qa.startsWith("refused") || qa === "deidentification_failed") return "refused";
  if (qa === "emergency" || qa === "out_of_scope" || qa === "empty" || qa === "blocked" || qa === "incomplete") return qa;
  return "blocked";
}

/** First write wins: a retried request with the same turn id stores nothing new. Returns whether a row was added. */
export async function storeTurn(
  db: D1Database,
  key: HealthKey,
  userId: string,
  turnId: string,
  createdAt: number,
  outcome: string,
  turn: StoredTurn,
): Promise<boolean> {
  const id = turnId.toLowerCase();
  const enc = await seal(key, aad(TURN_PURPOSE, userId, id), JSON.stringify(turn));
  const res = await db
    .prepare(
      `INSERT INTO conversation_turns (user_id, turn_id, created_at, outcome, key_version, enc) VALUES (?, ?, ?, ?, ?, ?)
       ON CONFLICT(user_id, turn_id) DO NOTHING`,
    )
    .bind(userId, id, createdAt, outcome, key.version, blobParam(enc))
    .run();
  return (res.meta?.changes ?? 0) > 0;
}

export interface ListedTurn {
  turn_id: string;
  created_at: number;
  outcome: string;
  question: string;
  lines: unknown[];
  /** Only on check-in turns (an additive field: older apps ignore it). */
  checkin?: { slot: CheckinSlot; prompt: string };
}

/** The caller's turns of the last 7 days, newest first. A row that does not decrypt is skipped and counted. */
export async function listTurns(
  db: D1Database,
  key: HealthKey,
  userId: string,
  now: number,
  limit: number = LIST_LIMIT,
): Promise<{ turns: ListedTurn[]; unreadable: number }> {
  const { results } = await db
    .prepare(
      `SELECT turn_id, created_at, outcome, key_version, enc FROM conversation_turns
       WHERE user_id = ? AND created_at > ? ORDER BY created_at DESC, turn_id LIMIT ?`,
    )
    .bind(userId, now - TURN_RETENTION_MS, Math.min(Math.max(limit, 1), LIST_LIMIT))
    .all<{ turn_id: string; created_at: number; outcome: string; key_version: number; enc: unknown }>();
  const turns: ListedTurn[] = [];
  let unreadable = 0;
  for (const r of results) {
    let turn: StoredTurn;
    try {
      turn = JSON.parse(await open(key, r.key_version, aad(TURN_PURPOSE, userId, r.turn_id), r.enc)) as StoredTurn;
    } catch {
      unreadable++;
      continue;
    }
    turns.push({
      turn_id: r.turn_id,
      created_at: r.created_at,
      outcome: r.outcome,
      question: turn.question,
      lines: turn.lines,
      ...(turn.checkin !== undefined ? { checkin: { slot: turn.checkin.slot, prompt: turn.checkin.prompt } } : {}),
    });
  }
  return { turns, unreadable };
}

/** Deletes one of the caller's turns. False when the caller has no such turn (another user's id included). */
export async function deleteTurn(db: D1Database, userId: string, turnId: string): Promise<boolean> {
  const res = await db
    .prepare("DELETE FROM conversation_turns WHERE user_id = ? AND turn_id = ?")
    .bind(userId, turnId.toLowerCase())
    .run();
  return (res.meta?.changes ?? 0) > 0;
}

/**
 * Deletes the caller's turns; with [cutoff] (server time, epoch ms) only those created at or before it, so a delete-all
 * the app queued offline does not take questions asked after it (review F8).
 */
export async function deleteAllTurns(db: D1Database, userId: string, cutoff?: number): Promise<number> {
  const res =
    cutoff === undefined
      ? await db.prepare("DELETE FROM conversation_turns WHERE user_id = ?").bind(userId).run()
      : await db.prepare("DELETE FROM conversation_turns WHERE user_id = ? AND created_at <= ?").bind(userId, cutoff).run();
  return res.meta?.changes ?? 0;
}

/** The daily job: deletes every turn older than 7 days (server clock), in pages. Returns how many were deleted. */
export async function purgeExpiredTurns(db: D1Database, now: number): Promise<number> {
  const cutoff = now - TURN_RETENTION_MS;
  let total = 0;
  for (;;) {
    const res = await db
      .prepare(
        `DELETE FROM conversation_turns WHERE rowid IN
           (SELECT rowid FROM conversation_turns WHERE created_at <= ? LIMIT ${PURGE_PAGE})`,
      )
      .bind(cutoff)
      .run();
    const n = res.meta?.changes ?? 0;
    total += n;
    if (n < PURGE_PAGE) return total;
  }
}

// ---- check-in summaries (migrations/0003_checkin_summaries.sql; docs/checkin-plan.md §5) -----------------------------

export const CHECKIN_SUMMARY_PURPOSE = "checkin_summaries";
export const CHECKIN_SUMMARY_RETENTION_MS = 90 * 24 * 60 * 60 * 1000;
export const CHECKIN_STATES = ["good", "so_so", "bad", "unknown"] as const;
export type CheckinState = (typeof CHECKIN_STATES)[number];

/** The encrypted part of a summary row. */
export interface CheckinSummary {
  summary: string;
  symptoms: string[];
}

/** AAD row of a summary: the local day and slot (the primary key without the user, which the AAD carries itself). */
export function checkinSummaryRow(localDate: string, slot: CheckinSlot): string {
  return `${localDate}|${slot}`;
}

/** First write wins per (user, local day, slot): a retried or second reply the same day stores nothing new. */
export async function storeCheckinSummary(
  db: D1Database,
  key: HealthKey,
  userId: string,
  row: { localDate: string; slot: CheckinSlot; turnId: string; createdAt: number; state: CheckinState },
  content: CheckinSummary,
): Promise<boolean> {
  const enc = await seal(key, aad(CHECKIN_SUMMARY_PURPOSE, userId, checkinSummaryRow(row.localDate, row.slot)), JSON.stringify(content));
  const res = await db
    .prepare(
      `INSERT INTO checkin_summaries (user_id, local_date, slot, turn_id, created_at, state, key_version, enc)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(user_id, local_date, slot) DO NOTHING`,
    )
    .bind(userId, row.localDate, row.slot, row.turnId.toLowerCase(), row.createdAt, row.state, key.version, blobParam(enc))
    .run();
  return (res.meta?.changes ?? 0) > 0;
}

/** "Delete all conversations" also deletes the summaries (Q4), with the same server-time cutoff as deleteAllTurns. */
export async function deleteAllCheckinSummaries(db: D1Database, userId: string, cutoff?: number): Promise<number> {
  const res =
    cutoff === undefined
      ? await db.prepare("DELETE FROM checkin_summaries WHERE user_id = ?").bind(userId).run()
      : await db.prepare("DELETE FROM checkin_summaries WHERE user_id = ? AND created_at <= ?").bind(userId, cutoff).run();
  return res.meta?.changes ?? 0;
}

/** The daily job: deletes every summary older than 90 days (server clock), in pages. */
export async function purgeExpiredCheckinSummaries(db: D1Database, now: number): Promise<number> {
  const cutoff = now - CHECKIN_SUMMARY_RETENTION_MS;
  let total = 0;
  for (;;) {
    const res = await db
      .prepare(
        `DELETE FROM checkin_summaries WHERE rowid IN
           (SELECT rowid FROM checkin_summaries WHERE created_at <= ? LIMIT ${PURGE_PAGE})`,
      )
      .bind(cutoff)
      .run();
    const n = res.meta?.changes ?? 0;
    total += n;
    if (n < PURGE_PAGE) return total;
  }
}

/**
 * The scheduled handler's body: one log line with the deleted counts only (turns 7 days, check-in summaries 90 days,
 * family topic lines and alerts 90 days, expired invites and old code-attempt counters); a D1 failure is logged, not thrown.
 */
export async function runDailyPurge(env: Pick<Env, "DB">, now: () => number, log: (entry: LogEntry) => void): Promise<void> {
  const started = now();
  const line = (status: number, outcome: LogEntry["outcome"], counts?: Record<string, number>) =>
    log({
      status,
      latency_ms: now() - started,
      outcome,
      credits: null,
      upstream_status: null,
      route: "cron:purge",
      ...(counts !== undefined ? { counts } : {}),
    });
  if (!env.DB) return line(503, "misconfigured");
  try {
    const deleted = await purgeExpiredTurns(env.DB, started);
    const checkinDeleted = await purgeExpiredCheckinSummaries(env.DB, started);
    const family = await purgeFamilyData(env.DB, started);
    line(200, "done", { deleted, checkin_deleted: checkinDeleted, ...family });
  } catch {
    line(503, "upstream_error");
  }
}
