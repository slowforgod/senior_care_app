// Conversation turns kept on the server for 7 days (cloud-history design §4; MVP §7.1). Content is encrypted
// (src/crypto.ts); the row holds the user id, the app's turn id, the server time and an outcome category code.
// Reads never return a turn older than 7 days even before the daily job has deleted it. Nothing here logs.

import { aad, blobParam, open, seal, type HealthKey } from "./crypto.ts";
import type { Env, LogEntry } from "./worker.ts";

export const TURN_RETENTION_MS = 7 * 24 * 60 * 60 * 1000;
export const TURN_PURPOSE = "conversation_turns";
export const LIST_LIMIT = 50;
const PURGE_PAGE = 1000;

/** What the user saw for one question: the question as sent and the checked lines (no history, chunks or raw output). */
export interface StoredTurn {
  question: string;
  lines: Record<string, unknown>[];
}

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
    turns.push({ turn_id: r.turn_id, created_at: r.created_at, outcome: r.outcome, question: turn.question, lines: turn.lines });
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

/** The scheduled handler's body: one log line with the deleted count only; a D1 failure is logged, not thrown. */
export async function runDailyPurge(env: Pick<Env, "DB">, now: () => number, log: (entry: LogEntry) => void): Promise<void> {
  const started = now();
  const line = (status: number, outcome: LogEntry["outcome"], deleted?: number) =>
    log({
      status,
      latency_ms: now() - started,
      outcome,
      credits: null,
      upstream_status: null,
      route: "cron:purge",
      ...(deleted !== undefined ? { counts: { deleted } } : {}),
    });
  if (!env.DB) return line(503, "misconfigured");
  try {
    line(200, "done", await purgeExpiredTurns(env.DB, started));
  } catch {
    line(503, "upstream_error");
  }
}
