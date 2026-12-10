// Care record sync (cloud-history design §5; pill-envelope design T1): sync-event v1.0 / v1.1 validation (contracts/mvp-v1, same rules as the app's
// SyncEventCodec), the canonical body (the app's SyncEventCanonical) and the apply rules in the same order as the app's
// CareEngine.applyRemote. Event content (occurred_at included) is stored only encrypted (src/crypto.ts); ids, revisions,
// kind and the server day of receipt stay in plaintext. The receipt fingerprint is a keyed MAC (never a plain hash of
// the content: review F1). Nothing here logs.

import { aad, blobParam, mac, open, seal, type HealthKey } from "./crypto.ts";
import { parseStrict, type JValue } from "./strict-json.ts";

export const SYNC_LIMITS = { maxEvents: 50, maxBodyBytes: 64 * 1024 } as const;
const MAX_SAFE_INTEGER = 9007199254740991;
/** domain/alarm/AlarmCalculator.kt MAX_ALARM_OFFSET_MINUTES (CareEngine.applyRemote rejects larger offsets). */
export const MAX_ALARM_OFFSET_MINUTES = 24 * 60;
/** AAD purpose of a record revision (the same blob is valid in care_records and, unchanged, in care_record_history). */
export const RECORD_PURPOSE = "care_record";

export type Kind = "meal_time" | "alarm_setting" | "medication_period" | "medication_result" | "envelope_counter";

/** "1.1" (2026-12-09): pill-envelope schedules. "1.0" stays accepted; its schedule records are the legacy envelope. */
export type SchemaVersion = "1.0" | "1.1";
export const SCHEMA_VERSIONS: readonly SchemaVersion[] = ["1.0", "1.1"];
/** The app's LEGACY_SCHEDULE_ID (contract/SyncEvent.kt): the envelope every v1.0 period/alarm/result belongs to. */
export const LEGACY_SCHEDULE_ID = "00000000-0000-4000-8000-000000000001";
export const MAX_ENVELOPE_NO = 9999;

// schedule_id / envelope_no are present only in v1.1 events (key order = the app's SyncEventCodec.encode).
export type Payload =
  | { type: "meal_time"; meal_slot: string; local_time: string; time_zone: string }
  | { type: "alarm_setting"; schedule_id?: string; alarm_type: "before_meal" | "after_meal"; meal_slot: string; offset_minutes: number; time_zone: string }
  | { type: "alarm_setting"; schedule_id?: string; alarm_type: "fixed_time"; local_time: string; time_zone: string }
  | { type: "medication_period"; schedule_id?: string; envelope_no?: number; start_date: string; end_date?: string; time_zone: string }
  | { type: "medication_result"; schedule_id?: string; scheduled_at: string; system_status: string; user_result?: string }
  | { type: "envelope_counter"; last_number: number };

export interface SyncEvent {
  schemaVersion: SchemaVersion;
  eventId: string;
  recordId: string;
  revision: number;
  operation: "upsert" | "delete_tombstone";
  occurredAt: string;
  payload: Payload | null;
}

export type SyncStatus =
  | "applied"
  | "duplicate"
  | "conflict"
  | "rejected_tombstone"
  | "rejected_stale"
  | "rejected_gap"
  | "invalid";

// ---- validation -------------------------------------------------------------------------------------------------

const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
const TIMESTAMP = /^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(\.([0-9]{1,9}))?(Z|([+-])([0-9]{2}):([0-9]{2}))$/;
const LOCAL_DATE = /^([0-9]{4})-([0-9]{2})-([0-9]{2})$/;
const LOCAL_TIME = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;
const ZONE = /^(UTC|[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z0-9_+-]+)+)$/;
const INTEGER = /^-?(0|[1-9][0-9]*)$/;
const MEAL_SLOTS = new Set(["breakfast", "lunch", "dinner"]);
const MEAL_SLOTS_V11 = new Set(["breakfast", "lunch", "dinner", "bedtime"]);
const ENVELOPE_KEYS = ["schema_version", "event_id", "record_id", "revision", "operation", "occurred_at", "payload"];

class Invalid extends Error {}
const invalid = (): never => {
  throw new Invalid();
};

function validDate(y: number, m: number, d: number): boolean {
  if (m < 1 || m > 12 || d < 1) return false;
  const days = [31, (y % 4 === 0 && y % 100 !== 0) || y % 400 === 0 ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  return d <= days[m - 1];
}

/** Seconds since the epoch and the 9-digit fraction of an RFC 3339 timestamp, or null when it is not a real instant. */
export function parseTimestamp(raw: string): { seconds: number; nanos: string } | null {
  const m = TIMESTAMP.exec(raw);
  if (m === null) return null;
  const [y, mo, d, h, mi, s] = [1, 2, 3, 4, 5, 6].map((n) => Number(m[n]));
  if (!validDate(y, mo, d) || h > 23 || mi > 59 || s > 59) return null;
  let offset = 0;
  if (m[9] !== "Z") {
    const oh = Number(m[11]);
    const om = Number(m[12]);
    if (oh > 18 || om > 59) return null;
    offset = (m[10] === "-" ? -1 : 1) * (oh * 3600 + om * 60);
  }
  const seconds = Date.UTC(y, mo - 1, d, h, mi, s) / 1000 - offset;
  if (y < 100) return null; // Date.UTC maps years 0-99 to 1900+; no real record is that old
  return { seconds, nanos: (m[8] ?? "").padEnd(9, "0") };
}

const zoneCache = new Map<string, boolean>();
function knownZone(zone: string): boolean {
  let ok = zoneCache.get(zone);
  if (ok === undefined) {
    try {
      new Intl.DateTimeFormat("en-US", { timeZone: zone });
      ok = true;
    } catch {
      ok = false;
    }
    zoneCache.set(zone, ok);
  }
  return ok;
}

function str(m: Map<string, JValue>, key: string): string {
  const v = m.get(key);
  return v !== undefined && v.k === "str" ? v.v : invalid();
}

function int(m: Map<string, JValue>, key: string): number {
  const v = m.get(key);
  if (v === undefined || v.k !== "num" || !INTEGER.test(v.lexeme)) invalid();
  const n = Number((v as { lexeme: string }).lexeme);
  return Number.isSafeInteger(n) ? n : invalid();
}

function exactKeys(m: Map<string, JValue>, required: string[], allowed: string[] = required) {
  for (const r of required) if (!m.has(r)) invalid();
  for (const k of m.keys()) if (!allowed.includes(k)) invalid();
}

function zone(m: Map<string, JValue>): string {
  const z = str(m, "time_zone");
  return ZONE.test(z) && knownZone(z) ? z : invalid();
}

function localDate(raw: string): string {
  const m = LOCAL_DATE.exec(raw);
  return m !== null && validDate(Number(m[1]), Number(m[2]), Number(m[3])) ? raw : invalid();
}

function envelopeNumber(m: Map<string, JValue>, key: string): number {
  const n = int(m, key);
  return n >= 1 && n <= MAX_ENVELOPE_NO ? n : invalid();
}

/**
 * The upsert payload of a [version] event (as SyncEventCodec.decodePayload + SyncEvent.init). v1.1: schedule_id on
 * period/alarm/result, envelope_no on the period, envelope_counter, meal_slot bedtime (before_meal only), after_meal
 * offset 0. v1.0 rejects all of these (unknown field, type or enum).
 */
function payloadOf(v: JValue, version: SchemaVersion): Payload {
  if (v.k !== "obj" || v.duplicateKey) invalid();
  const f = (v as { members: Map<string, JValue> }).members;
  const v11 = version === "1.1";
  const sidKeys = v11 ? ["schedule_id"] : [];
  const sid = (): { schedule_id: string } | Record<string, never> => {
    if (!v11) return {};
    const id = str(f, "schedule_id");
    return UUID.test(id) ? { schedule_id: id } : invalid();
  };
  const slots = v11 ? MEAL_SLOTS_V11 : MEAL_SLOTS;
  switch (str(f, "type")) {
    case "meal_time": {
      exactKeys(f, ["type", "meal_slot", "local_time", "time_zone"]);
      const slot = str(f, "meal_slot");
      const time = str(f, "local_time");
      if (!slots.has(slot) || !LOCAL_TIME.test(time)) invalid();
      return { type: "meal_time", meal_slot: slot, local_time: time, time_zone: zone(f) };
    }
    case "alarm_setting": {
      const alarmType = str(f, "alarm_type");
      if (alarmType === "fixed_time") {
        exactKeys(f, ["type", ...sidKeys, "alarm_type", "local_time", "time_zone"]);
        const id = sid();
        const time = str(f, "local_time");
        if (!LOCAL_TIME.test(time)) invalid();
        return { type: "alarm_setting", ...id, alarm_type: "fixed_time", local_time: time, time_zone: zone(f) };
      }
      if (alarmType !== "before_meal" && alarmType !== "after_meal") invalid();
      exactKeys(f, ["type", ...sidKeys, "alarm_type", "meal_slot", "offset_minutes", "time_zone"]);
      const id = sid();
      const slot = str(f, "meal_slot");
      const offset = int(f, "offset_minutes");
      if (!slots.has(slot) || offset > MAX_SAFE_INTEGER) invalid();
      // offset 0 = right after the meal (v1.1, after_meal only); bedtime only with before_meal ("취침 전")
      const minOffset = v11 && alarmType === "after_meal" ? 0 : 1;
      if (offset < minOffset || (slot === "bedtime" && alarmType !== "before_meal")) invalid();
      return {
        type: "alarm_setting",
        ...id,
        alarm_type: alarmType as "before_meal" | "after_meal",
        meal_slot: slot,
        offset_minutes: offset,
        time_zone: zone(f),
      };
    }
    case "medication_period": {
      const envKeys = v11 ? ["envelope_no"] : [];
      exactKeys(f, ["type", ...sidKeys, ...envKeys, "start_date", "time_zone"], ["type", ...sidKeys, ...envKeys, "start_date", "end_date", "time_zone"]);
      const id = sid();
      const env = v11 ? { envelope_no: envelopeNumber(f, "envelope_no") } : {};
      const start = localDate(str(f, "start_date"));
      const end = f.has("end_date") ? localDate(str(f, "end_date")) : undefined;
      if (end !== undefined && end < start) invalid();
      const tz = zone(f);
      return end === undefined
        ? { type: "medication_period", ...id, ...env, start_date: start, time_zone: tz }
        : { type: "medication_period", ...id, ...env, start_date: start, end_date: end, time_zone: tz };
    }
    case "medication_result": {
      const status = str(f, "system_status");
      if (!["scheduled", "responded", "no_response", "notification_failed"].includes(status)) invalid();
      const keys = ["type", ...sidKeys, "scheduled_at", "system_status", ...(status === "responded" ? ["user_result"] : [])];
      exactKeys(f, keys);
      const id = sid();
      const scheduledAt = str(f, "scheduled_at");
      if (parseTimestamp(scheduledAt) === null) invalid();
      if (status !== "responded") return { type: "medication_result", ...id, scheduled_at: scheduledAt, system_status: status };
      const result = str(f, "user_result");
      if (!["taken", "skipped", "unsure"].includes(result)) invalid();
      return { type: "medication_result", ...id, scheduled_at: scheduledAt, system_status: status, user_result: result };
    }
    case "envelope_counter": {
      if (!v11) invalid();
      exactKeys(f, ["type", "last_number"]);
      return { type: "envelope_counter", last_number: envelopeNumber(f, "last_number") };
    }
    default:
      return invalid();
  }
}

/** One sync-event v1.0 / v1.1 (as SyncEventCodec.fromJson), or null when it breaks the contract. */
export function validateEvent(v: JValue): SyncEvent | null {
  try {
    if (v.k !== "obj" || v.duplicateKey) invalid();
    const f = (v as { members: Map<string, JValue> }).members;
    exactKeys(f, ENVELOPE_KEYS);
    const version = str(f, "schema_version") as SchemaVersion;
    if (!SCHEMA_VERSIONS.includes(version)) invalid();
    const operation = str(f, "operation");
    if (operation !== "upsert" && operation !== "delete_tombstone") invalid();
    const payloadJson = f.get("payload")!;
    let payload: Payload | null;
    if (operation === "delete_tombstone") {
      if (payloadJson.k !== "null") invalid();
      payload = null;
    } else payload = payloadOf(payloadJson, version);
    const eventId = str(f, "event_id");
    const recordId = str(f, "record_id");
    if (!UUID.test(eventId) || !UUID.test(recordId)) invalid();
    const revision = int(f, "revision");
    if (revision < 1) invalid();
    const occurredAt = str(f, "occurred_at");
    if (parseTimestamp(occurredAt) === null) invalid();
    return { schemaVersion: version, eventId, recordId, revision, operation: operation as SyncEvent["operation"], occurredAt, payload };
  } catch (e) {
    if (e instanceof Invalid) return null;
    throw e;
  }
}

/** The event as the app's SyncEventCodec.encode writes it (key order included). */
export function encodeEvent(e: SyncEvent): string {
  return JSON.stringify({
    schema_version: e.schemaVersion,
    event_id: e.eventId,
    record_id: e.recordId,
    revision: e.revision,
    operation: e.operation,
    occurred_at: e.occurredAt,
    payload: e.payload,
  });
}

function epoch(raw: string): string {
  const t = parseTimestamp(raw)!;
  return `${t.seconds}.${t.nanos}`;
}

/**
 * SyncEventCanonical.body: event_id excluded, keys sorted, instants as epoch seconds.nanos, record id and schedule id
 * lowercased, the event's own schema_version.
 */
export function canonicalBody(e: SyncEvent): string {
  const q = (s: string) => `"${s}"`;
  const obj = (pairs: [string, string][]) =>
    "{" + pairs.sort((a, b) => (a[0] < b[0] ? -1 : 1)).map(([k, v]) => `${q(k)}:${v}`).join(",") + "}";
  const sid = (id: string | undefined): [string, string][] => (id !== undefined ? [["schedule_id", q(id.toLowerCase())]] : []);
  let payload = "null";
  const p = e.payload;
  if (p !== null) {
    switch (p.type) {
      case "medication_period":
        payload = obj([
          ...(p.end_date !== undefined ? [["end_date", q(p.end_date)] as [string, string]] : []),
          ...(p.envelope_no !== undefined ? [["envelope_no", String(p.envelope_no)] as [string, string]] : []),
          ...sid(p.schedule_id),
          ["start_date", q(p.start_date)],
          ["time_zone", q(p.time_zone)],
          ["type", q("medication_period")],
        ]);
        break;
      case "meal_time":
        payload = obj([["local_time", q(p.local_time)], ["meal_slot", q(p.meal_slot)], ["time_zone", q(p.time_zone)], ["type", q("meal_time")]]);
        break;
      case "alarm_setting":
        payload =
          p.alarm_type === "fixed_time"
            ? obj([["alarm_type", q("fixed_time")], ["local_time", q(p.local_time)], ...sid(p.schedule_id), ["time_zone", q(p.time_zone)], ["type", q("alarm_setting")]])
            : obj([
                ["alarm_type", q(p.alarm_type)],
                ["meal_slot", q(p.meal_slot)],
                ["offset_minutes", String(p.offset_minutes)],
                ...sid(p.schedule_id),
                ["time_zone", q(p.time_zone)],
                ["type", q("alarm_setting")],
              ]);
        break;
      case "medication_result":
        payload = obj([
          ["scheduled_at", q(epoch(p.scheduled_at))],
          ...sid(p.schedule_id),
          ["system_status", q(p.system_status)],
          ["type", q("medication_result")],
          ...(p.user_result !== undefined ? [["user_result", q(p.user_result)] as [string, string]] : []),
        ]);
        break;
      case "envelope_counter":
        payload = obj([["last_number", String(p.last_number)], ["type", q("envelope_counter")]]);
        break;
    }
  }
  return (
    `{"occurred_at":${q(epoch(e.occurredAt))},"operation":${q(e.operation)},"payload":${payload},` +
    `"record_id":${q(e.recordId.toLowerCase())},"revision":${e.revision},"schema_version":${q(e.schemaVersion)}}`
  );
}

/**
 * The receipt fingerprint: HMAC-SHA-256 (key derived from HEALTH_DATA_KEY, crypto.ts) of the user id and the canonical
 * body. Only compared for equality (same event id, same body → duplicate); without the secret it cannot be used to
 * test guesses of a dose result or a schedule, and the same event of two users gives two different values.
 */
export function fingerprint(key: HealthKey, userId: string, e: SyncEvent): Promise<string> {
  return mac(key, `${userId}\n${canonicalBody(e)}`);
}

const DAY_MS = 24 * 60 * 60 * 1000;
/** received_at is kept to the server day (UTC midnight): it should not show when a dose was answered (review F7). */
export function receivedDay(now: number): number {
  return Math.floor(now / DAY_MS) * DAY_MS;
}

// ---- request body -----------------------------------------------------------------------------------------------

/**
 * `{"events":[…]}` with 1..50 events. Null when the body itself is not usable (not JSON, wrong shape, too many):
 * the whole request is refused. A single event that breaks the contract is kept as null and answered `invalid`.
 */
export function parseSyncBody(raw: string): (SyncEvent | null)[] | null {
  let root: JValue;
  try {
    root = parseStrict(raw);
  } catch {
    return null;
  }
  if (root.k !== "obj" || root.duplicateKey || root.members.size !== 1) return null;
  const events = root.members.get("events");
  if (events === undefined || events.k !== "arr") return null;
  if (events.items.length < 1 || events.items.length > SYNC_LIMITS.maxEvents) return null;
  return events.items.map(validateEvent);
}

// ---- apply ------------------------------------------------------------------------------------------------------

interface RecordRow {
  revision: number;
  kind: string;
}

/**
 * Applies one validated event for [userId], in CareEngine.applyRemote order. A rejection writes nothing (no receipt).
 * An applied event is one D1 batch (receipt + record/history or tombstone), guarded so a concurrent writer of the same
 * record or event makes the batch fail instead of overwriting (the caller then answers 503 and the app resends).
 */
export async function applyEvent(db: D1Database, key: HealthKey, userId: string, e: SyncEvent, now: number): Promise<SyncStatus> {
  const recordId = e.recordId.toLowerCase();
  const p = e.payload;
  if (p !== null && p.type === "alarm_setting" && p.alarm_type !== "fixed_time" && p.offset_minutes > MAX_ALARM_OFFSET_MINUTES) return "invalid";
  const fence = await db
    .prepare("SELECT last_revision FROM care_tombstones WHERE user_id = ? AND record_id = ?")
    .bind(userId, recordId)
    .first<{ last_revision: number }>();
  if (e.operation === "upsert" && fence !== null) return "rejected_tombstone";
  const fp = await fingerprint(key, userId, e);
  const receipt = await db
    .prepare("SELECT fingerprint FROM care_event_receipts WHERE user_id = ? AND event_id = ?")
    .bind(userId, e.eventId)
    .first<{ fingerprint: string }>();
  if (receipt !== null) return receipt.fingerprint === fp ? "duplicate" : "conflict";
  if (fence !== null) {
    if (e.revision <= fence.last_revision) return "rejected_stale";
    return e.revision === fence.last_revision + 1 ? "rejected_tombstone" : "rejected_gap";
  }
  const current = await db
    .prepare("SELECT revision, kind FROM care_records WHERE user_id = ? AND record_id = ?")
    .bind(userId, recordId)
    .first<RecordRow>();
  if (current !== null && p !== null && p.type !== current.kind) return "invalid";
  const n = current?.revision ?? 0;
  if (e.revision <= n) return "rejected_stale";
  // A tombstone is final: one that skips revisions (upserts the device dropped before sending, pill-envelope design
  // T1 §4.4) is applied, with the fence at its own revision. Only an upsert has to be the next revision.
  if (e.operation === "upsert" && e.revision >= n + 2) return "rejected_gap";

  const receiptStmt = db
    .prepare("INSERT INTO care_event_receipts (user_id, event_id, fingerprint, record_id, revision) VALUES (?, ?, ?, ?, ?)")
    .bind(userId, e.eventId, fp, recordId, e.revision);
  // Every statement of a batch on an existing record is guarded by "the record is still at revision n" (read before
  // the batch); a concurrent writer that got there first leaves the guarded statements at zero changes and we throw.
  const stillAtN = "EXISTS (SELECT 1 FROM care_records WHERE user_id = ? AND record_id = ? AND revision = ?)";
  if (e.operation === "delete_tombstone") {
    const batch =
      current === null
        ? [
            receiptStmt,
            // A concurrent tombstone of the same record collides on the primary key.
            db.prepare("INSERT INTO care_tombstones (user_id, record_id, last_revision) VALUES (?, ?, ?)").bind(userId, recordId, e.revision),
          ]
        : [
            db
              .prepare(`INSERT INTO care_event_receipts (user_id, event_id, fingerprint, record_id, revision) SELECT ?, ?, ?, ?, ? WHERE ${stillAtN}`)
              .bind(userId, e.eventId, fp, recordId, e.revision, userId, recordId, n),
            db
              .prepare(`INSERT INTO care_tombstones (user_id, record_id, last_revision) SELECT ?, ?, ? WHERE ${stillAtN}`)
              .bind(userId, recordId, e.revision, userId, recordId, n),
            db.prepare(`DELETE FROM care_record_history WHERE user_id = ? AND record_id = ? AND ${stillAtN}`).bind(userId, recordId, userId, recordId, n),
            db.prepare("DELETE FROM care_records WHERE user_id = ? AND record_id = ? AND revision = ?").bind(userId, recordId, n),
          ];
    const out = (await db.batch(batch)) as { meta?: { changes?: number } }[];
    if ((out[1]?.meta?.changes ?? 0) !== 1) throw new Error("record_changed_concurrently");
    return "applied";
  }
  const enc = blobParam(await seal(key, aad(RECORD_PURPOSE, userId, `${recordId}:${e.revision}`), encodeEvent(e)));
  const day = receivedDay(now);
  const values = [userId, recordId, e.revision, p!.type, day, key.version, enc];
  if (current === null) {
    await db.batch([
      receiptStmt,
      db
        .prepare(
          "INSERT INTO care_records (user_id, record_id, revision, kind, received_at, key_version, enc) VALUES (?, ?, ?, ?, ?, ?, ?)",
        )
        .bind(...values),
    ]);
  } else {
    const out = (await db.batch([
      db
        .prepare(
          `INSERT INTO care_event_receipts (user_id, event_id, fingerprint, record_id, revision) SELECT ?, ?, ?, ?, ? WHERE ${stillAtN}`,
        )
        .bind(userId, e.eventId, fp, recordId, e.revision, userId, recordId, n),
      db
        .prepare(
          `INSERT INTO care_record_history (user_id, record_id, revision, kind, received_at, key_version, enc)
           SELECT user_id, record_id, revision, kind, received_at, key_version, enc FROM care_records
           WHERE user_id = ? AND record_id = ? AND revision = ?`,
        )
        .bind(userId, recordId, n),
      db
        .prepare(
          `UPDATE care_records SET revision = ?, kind = ?, received_at = ?, key_version = ?, enc = ?
           WHERE user_id = ? AND record_id = ? AND revision = ?`,
        )
        .bind(e.revision, p!.type, day, key.version, enc, userId, recordId, n),
    ])) as { meta?: { changes?: number } }[];
    if ((out[2]?.meta?.changes ?? 0) !== 1) throw new Error("record_changed_concurrently");
  }
  return "applied";
}

/**
 * The user's current records (decrypted events, by record id) and tombstone fences, for restore. A row that does not
 * decrypt (another key version, damage) is skipped and counted in `unreadable`, so one bad row never blocks a restore.
 */
export async function snapshot(
  db: D1Database,
  key: HealthKey,
  userId: string,
  maxSchema: SchemaVersion = "1.0",
): Promise<{ records: unknown[]; tombstones: { record_id: string; last_revision: number }[]; unreadable: number }> {
  const { results } = await db
    .prepare("SELECT record_id, revision, key_version, enc FROM care_records WHERE user_id = ? ORDER BY record_id")
    .bind(userId)
    .all<{ record_id: string; revision: number; key_version: number; enc: unknown }>();
  const records: unknown[] = [];
  let unreadable = 0;
  for (const r of results) {
    try {
      const event = JSON.parse(await open(key, r.key_version, aad(RECORD_PURPOSE, userId, `${r.record_id}:${r.revision}`), r.enc));
      // A client gets only records it can read (pill-envelope T1 §4.7): an older app restores the legacy envelope only.
      if (SCHEMA_VERSIONS.indexOf(event.schema_version) <= SCHEMA_VERSIONS.indexOf(maxSchema)) records.push(event);
    } catch {
      unreadable++;
    }
  }
  const fences = await db
    .prepare("SELECT record_id, last_revision FROM care_tombstones WHERE user_id = ? ORDER BY record_id")
    .bind(userId)
    .all<{ record_id: string; last_revision: number }>();
  return { records, tombstones: fences.results, unreadable };
}
