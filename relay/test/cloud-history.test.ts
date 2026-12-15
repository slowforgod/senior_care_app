// cloud-history (harness/02-architecture/carefull-cloud-history-2026-12-06/design.md): encryption, conversation routes,
// the daily purge, sync-event apply rules over the contract fixtures, restore, the ignored conditions route, withdrawal,
// limits and logs.
// FakeD1 applies the real migrations (0001 + 0002).

import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { createDecipheriv, createHash, createHmac, hkdfSync } from "node:crypto";
import { aad, ENCRYPTION_INFO, FINGERPRINT_INFO, healthKey, open, seal } from "../src/crypto.ts";
import { purgeExpiredTurns, runDailyPurge, storeCheckinSummary, storeTurn, TURN_RETENTION_MS } from "../src/history.ts";
import { canonicalBody, encodeEvent, parseSyncBody, validateEvent } from "../src/sync.ts";
import { deleteCutoff } from "../src/data.ts";
import { parseStrict } from "../src/strict-json.ts";
import { ACCEPTED_CONSENT_VERSIONS, USER_DATA_TABLES, deleteUserData } from "../src/auth.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";
import { FakeD1 } from "./fake-d1.ts";
import { SESSION_TOKEN, SESSION_USER_ID, sessionDb } from "./session-fixture.ts";

const KEY_B64 = Buffer.alloc(32, 3).toString("base64");
const KEY_ENV = { HEALTH_DATA_KEY: KEY_B64, HEALTH_DATA_KEY_VERSION: "1" };
const OTHER_USER = "0b1c2d3e-4f50-4617-8293-a4b5c6d7e8f9";
const OTHER_TOKEN = "OtherSessionTokenForRouteTests_0123456789ab";
const TURN_A = "aaaaaaaa-1111-4111-8111-111111111111";
const TURN_B = "bbbbbbbb-2222-4222-8222-222222222222";
const DAY = 24 * 60 * 60 * 1000;
const NOW = 1_800_000_000_000;

async function key() {
  return (await healthKey(KEY_ENV))!;
}

async function setup(opts: { env?: Partial<Env>; allow?: boolean } = {}) {
  const db = await sessionDb();
  db.raw
    .prepare("INSERT INTO users (id, kakao_id, nickname, created_at, consent_version) VALUES (?, ?, ?, ?, ?)")
    .run(OTHER_USER, "4099999999", "이영수", 0, ACCEPTED_CONSENT_VERSIONS[0]);
  db.raw
    .prepare("INSERT INTO sessions (token_sha256, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)")
    .run(await sha256Hex(OTHER_TOKEN), OTHER_USER, 0, 4_000_000_000_000);
  const logs: LogEntry[] = [];
  const limiterKeys: string[] = [];
  let t = NOW;
  const env: Env = {
    DB: db.asD1(),
    ...KEY_ENV,
    DATA_RATE_LIMITER: {
      async limit({ key }) {
        limiterKeys.push(key);
        return { success: opts.allow ?? true };
      },
    },
    ...opts.env,
  };
  const deps: Deps = {
    fetch: async () => {
      throw new Error("no outbound calls from data routes");
    },
    now: () => t,
    log: (e) => logs.push(e),
    upstreamTimeoutMs: 1000,
  };
  const call = async (method: string, path: string, body?: unknown, token = SESSION_TOKEN, headers: Record<string, string> = {}) => {
    const init: RequestInit = { method, headers: { authorization: `Bearer ${token}`, ...headers } };
    if (body !== undefined) {
      init.body = typeof body === "string" ? body : JSON.stringify(body);
      (init.headers as Record<string, string>)["content-type"] = "application/json";
    }
    const res = await handle(new Request(`https://relay.example${path}`, init), env, deps);
    const text = await res.text();
    return { status: res.status, body: text.length > 0 ? JSON.parse(text) : null, headers: res.headers };
  };
  return { db, env, deps, logs, limiterKeys, call, setNow: (v: number) => (t = v) };
}

// ---- crypto ------------------------------------------------------------------------------------------------------

test("crypto: AES-GCM envelope round-trips; AAD, version and tampering are bound; a missing or bad key is null", async () => {
  const k = await key();
  const blob = await seal(k, aad("care_record", "u1", "r1:1"), "복용함");
  assert.equal(blob[0], 1);
  assert.equal(await open(k, 1, aad("care_record", "u1", "r1:1"), blob), "복용함");
  await assert.rejects(open(k, 1, aad("care_record", "u2", "r1:1"), blob));
  await assert.rejects(open(k, 1, aad("care_record", "u1", "r1:2"), blob));
  await assert.rejects(open(k, 2, aad("care_record", "u1", "r1:1"), blob));
  const tampered = blob.slice();
  tampered[20] ^= 1;
  await assert.rejects(open(k, 1, aad("care_record", "u1", "r1:1"), tampered));
  // D1 may hand a BLOB back as an ArrayBuffer or an array of numbers
  assert.equal(await open(k, 1, aad("care_record", "u1", "r1:1"), blob.buffer), "복용함");
  assert.equal(await open(k, 1, aad("care_record", "u1", "r1:1"), Array.from(blob)), "복용함");
  const other = await seal(k, aad("care_record", "u1", "r1:1"), "복용함");
  assert.ok(!Buffer.from(other).equals(Buffer.from(blob)), "random IV per write");

  // review F11: the AES key is HKDF(secret, ENCRYPTION_INFO), not the secret itself, and not the fingerprint key
  assert.notEqual(ENCRYPTION_INFO, FINGERPRINT_INFO);
  const secret = Buffer.from(KEY_B64, "base64");
  const iv = Buffer.from(blob.slice(1, 13));
  const body = Buffer.from(blob.slice(13, blob.length - 16));
  const tag = Buffer.from(blob.slice(blob.length - 16));
  const decryptWith = (k: Buffer) => {
    const d = createDecipheriv("aes-256-gcm", k, iv);
    d.setAAD(aad("care_record", "u1", "r1:1"));
    d.setAuthTag(tag);
    return Buffer.concat([d.update(body), d.final()]).toString("utf8");
  };
  assert.equal(decryptWith(Buffer.from(hkdfSync("sha256", secret, Buffer.alloc(0), ENCRYPTION_INFO, 32))), "복용함", "HKDF(secret, encryption label)");
  assert.throws(() => decryptWith(secret), "the raw secret is not the AES key");
  assert.throws(() => decryptWith(Buffer.from(hkdfSync("sha256", secret, Buffer.alloc(0), FINGERPRINT_INFO, 32))), "nor the fingerprint key");

  assert.equal(await healthKey({}), null);
  assert.equal(await healthKey({ HEALTH_DATA_KEY: KEY_B64 }), null, "version required");
  assert.equal(await healthKey({ HEALTH_DATA_KEY: KEY_B64, HEALTH_DATA_KEY_VERSION: "0" }), null);
  assert.equal(await healthKey({ HEALTH_DATA_KEY: Buffer.alloc(16, 1).toString("base64"), HEALTH_DATA_KEY_VERSION: "1" }), null, "AES-256 only");
  assert.equal(await healthKey({ HEALTH_DATA_KEY: "not base64!!", HEALTH_DATA_KEY_VERSION: "1" }), null);
});

// ---- conversations (AC-H03, H04, H05) ----------------------------------------------------------------------------

test("conversations: list is the caller's last 7 days newest first, decrypted; deletes touch only the caller's rows", async () => {
  const s = await setup();
  const k = await key();
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_A, NOW - 2 * DAY, "answered", { question: "혈압약 언제?", lines: [{ t: "general", text: "아침에요." }] });
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_B, NOW - DAY, "refused", { question: "반만 먹어도?", lines: [] });
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, "cccccccc-3333-4333-8333-333333333333", NOW - TURN_RETENTION_MS, "answered", { question: "오래된", lines: [] });
  await storeTurn(s.db.asD1(), k, OTHER_USER, TURN_A, NOW - DAY, "answered", { question: "남의 질문", lines: [] });

  let r = await s.call("GET", "/v1/conversations");
  assert.equal(r.status, 200);
  assert.deepEqual(
    r.body.turns.map((t: { turn_id: string; question: string; outcome: string }) => [t.turn_id, t.question, t.outcome]),
    [[TURN_B, "반만 먹어도?", "refused"], [TURN_A, "혈압약 언제?", "answered"]],
    "newest first; the 7-day-old turn is not returned even before the job runs; another user's turn never",
  );
  assert.deepEqual(r.body.turns[1].lines, [{ t: "general", text: "아침에요." }]);

  // another user's turn id → 404, nothing deleted
  r = await s.call("DELETE", `/v1/conversations/${TURN_A}`, undefined, OTHER_TOKEN);
  assert.equal(r.status, 204, "the other user deletes their own turn with the same id");
  r = await s.call("DELETE", `/v1/conversations/${TURN_B}`, undefined, OTHER_TOKEN);
  assert.equal(r.status, 404);
  assert.equal(s.db.count("conversation_turns"), 3);

  r = await s.call("DELETE", `/v1/conversations/${TURN_A.toUpperCase()}`);
  assert.equal(r.status, 204);
  r = await s.call("DELETE", `/v1/conversations/${TURN_A}`);
  assert.equal(r.status, 404, "already gone");
  r = await s.call("DELETE", "/v1/conversations/not-a-uuid");
  assert.equal(r.status, 404);
  await storeTurn(s.db.asD1(), k, OTHER_USER, TURN_A, NOW, "answered", { question: "남의 질문", lines: [] });
  r = await s.call("DELETE", "/v1/conversations");
  assert.equal(r.status, 204);
  assert.deepEqual(s.db.raw.prepare("SELECT user_id FROM conversation_turns").all().map((x) => (x as { user_id: string }).user_id), [OTHER_USER]);
  r = await s.call("GET", "/v1/conversations");
  assert.deepEqual(r.body.turns, []);
});

test("conversations: a queued delete-all removes only turns up to the device's delete time, clock offset corrected", async () => {
  const s = await setup();
  const k = await key();
  // server times: one turn before the device's delete, one asked after it (online, before the queued delete was sent)
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_A, NOW - 60_000, "answered", { question: "이전", lines: [] });
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_B, NOW - 10_000, "answered", { question: "이후", lines: [] });
  // the device clock is 5 minutes behind the server: it deleted at (server) NOW - 30 s and sends now
  const skew = -5 * 60_000;
  const before = NOW - 30_000 + skew;
  const sentAt = NOW + skew;
  let r = await s.call("DELETE", `/v1/conversations?before=${before}&sent_at=${sentAt}`);
  assert.equal(r.status, 204);
  assert.deepEqual((await s.call("GET", "/v1/conversations")).body.turns.map((t: { turn_id: string }) => t.turn_id), [TURN_B]);
  assert.deepEqual(s.logs.at(-2)!.counts, { deleted: 1, checkin_deleted: 0, family_deleted: 0 });
  for (const q of ["?before=1", "?before=x&sent_at=1", "?before=5&sent_at=4", "?before=1&sent_at=2&x=1", "?all=1", "?before=-1&sent_at=2"]) {
    r = await s.call("DELETE", `/v1/conversations${q}`);
    assert.equal(r.status, 400, q);
  }
  assert.equal(deleteCutoff(new URLSearchParams(""), NOW), undefined, "no query: every turn (older apps)");
  assert.equal(deleteCutoff(new URLSearchParams(`before=100&sent_at=200`), 1_000), 900);
});

test("purge: the daily job deletes turns at or past 7 days in pages and logs only the count", async () => {
  const db = await sessionDb();
  const k = await key();
  const d1 = db.asD1();
  const stmt = db.raw.prepare("INSERT INTO conversation_turns (user_id, turn_id, created_at, outcome, key_version, enc) VALUES (?, ?, ?, 'answered', 1, x'00')");
  for (let i = 0; i < 2500; i++) stmt.run(SESSION_USER_ID, `old-${i}`, NOW - TURN_RETENTION_MS - i);
  await storeTurn(d1, k, SESSION_USER_ID, TURN_A, NOW - TURN_RETENTION_MS + 1, "answered", { question: "q", lines: [] });
  await storeTurn(d1, k, SESSION_USER_ID, TURN_B, NOW, "answered", { question: "q", lines: [] });
  assert.equal(await purgeExpiredTurns(d1, NOW), 2500);
  assert.deepEqual(db.raw.prepare("SELECT turn_id FROM conversation_turns ORDER BY created_at").all().map((x) => (x as { turn_id: string }).turn_id), [TURN_A, TURN_B]);

  const logs: LogEntry[] = [];
  await runDailyPurge({ DB: d1 }, () => NOW + 2, (e) => logs.push(e));
  assert.deepEqual(logs, [{ status: 200, latency_ms: 0, outcome: "done", credits: null, upstream_status: null, route: "cron:purge", counts: { deleted: 1, checkin_deleted: 0, family_alerts_deleted: 0, family_invites_deleted: 0, family_code_counters_deleted: 0 } }]);
  db.failing = true;
  await runDailyPurge({ DB: d1 }, () => NOW, (e) => logs.push(e));
  assert.equal(logs.at(-1)!.outcome, "upstream_error");
});

// ---- sync events (AC-S01 … S04, S06) -----------------------------------------------------------------------------

const FIXTURES = new URL("../../contracts/mvp-v1/fixtures/", import.meta.url);
const fixtureFiles = (kind: "valid" | "invalid") => readdirSync(new URL(`${kind}/`, FIXTURES)).filter((f) => f.endsWith(".json")).sort();
const fixture = (kind: "valid" | "invalid", f: string) => readFileSync(new URL(`${kind}/${f}`, FIXTURES), "utf8");

test("sync contract: every valid fixture validates, every invalid one is rejected (as the app's codec)", () => {
  assert.equal(fixtureFiles("valid").length, 22);
  for (const f of fixtureFiles("valid")) assert.notEqual(validateEvent(parseStrict(fixture("valid", f))), null, f);
  assert.equal(fixtureFiles("invalid").length, 61);
  for (const f of fixtureFiles("invalid")) {
    const text = fixture("invalid", f);
    let tree;
    try {
      tree = parseStrict(text);
    } catch {
      assert.equal(f, "45-not-json.json", `${f} must parse as JSON`);
      continue;
    }
    assert.equal(validateEvent(tree), null, f);
  }
});

test("sync contract: canonical body matches the app's SyncEventCanonical shape (offset, fraction, sorted keys)", () => {
  const e = validateEvent(parseStrict(fixture("valid", "13-timestamp-offset-fraction.json")))!;
  assert.equal(
    canonicalBody(e),
    '{"occurred_at":"1791327600.500000000","operation":"upsert","payload":{"scheduled_at":"1791325800.123456789",' +
      '"system_status":"scheduled","type":"medication_result"},"record_id":"22222222-2222-4222-8222-222222222222","revision":1,"schema_version":"1.0"}',
  );
  const p = validateEvent(parseStrict(fixture("valid", "15-medication-period.json")))!;
  assert.ok(canonicalBody(p).includes('"payload":{"end_date":"2026-12-15","start_date":"2026-12-02","time_zone":"Asia/Seoul","type":"medication_period"}'));
  // same instant written with another offset → same body (the app compares instants)
  const a = validateEvent(parseStrict(fixture("valid", "07-medication-responded-taken.json")))!;
  const b = { ...a, occurredAt: "2026-10-07T17:00:00+09:00" };
  assert.equal(canonicalBody(a), canonicalBody(b));
});

const EV = (n: number) => `${String(n).padStart(8, "0")}-0000-4000-8000-000000000000`;
const REC = (n: number) => `${String(n).padStart(8, "0")}-1111-4111-8111-111111111111`;
function event(n: number, record: number, revision: number, payload: Record<string, unknown> | null, operation = payload === null ? "delete_tombstone" : "upsert") {
  return { schema_version: "1.0", event_id: EV(n), record_id: REC(record), revision, operation, occurred_at: "2026-12-06T09:00:00+09:00", payload };
}
const TAKEN = { type: "medication_result", scheduled_at: "2026-12-06T08:30:00+09:00", system_status: "responded", user_result: "taken" };
const SKIPPED = { ...TAKEN, user_result: "skipped" };
const MEAL = { type: "meal_time", meal_slot: "breakfast", local_time: "08:00", time_zone: "Asia/Seoul" };

// multi-schedule (2026-12-11): schedule_id / schedule_no are optional additive v1.0 fields (design §3, C2–C4)
test("sync contract: schedule fields — canonical vectors equal the app's SyncEventCanonical (C2)", () => {
  // the same strings ContractFixtureTest pins (computed independently with Python json sort_keys)
  const goldens: Record<string, string> = {
    "17-medication-period-schedule.json":
      '{"occurred_at":"1791360000.000000000","operation":"upsert","payload":{"end_date":"2026-12-15","schedule_id":"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10",' +
      '"schedule_no":2,"start_date":"2026-12-11","time_zone":"Asia/Seoul","type":"medication_period"},"record_id":"22222222-2222-4222-8222-222222222222","revision":1,"schema_version":"1.0"}',
    "18-alarm-fixed-schedule.json":
      '{"occurred_at":"1791360000.000000000","operation":"upsert","payload":{"alarm_type":"fixed_time","local_time":"08:00","schedule_id":"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10",' +
      '"time_zone":"Asia/Seoul","type":"alarm_setting"},"record_id":"22222222-2222-4222-8222-222222222222","revision":1,"schema_version":"1.0"}',
    "19-medication-responded-schedule.json":
      '{"occurred_at":"1791360000.000000000","operation":"upsert","payload":{"schedule_id":"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10","scheduled_at":"1797030000.000000000",' +
      '"system_status":"responded","type":"medication_result","user_result":"taken"},"record_id":"22222222-2222-4222-8222-222222222222","revision":2,"schema_version":"1.0"}',
  };
  for (const [f, body] of Object.entries(goldens)) assert.equal(canonicalBody(validateEvent(parseStrict(fixture("valid", f)))!), body, f);
});

test("sync contract: events without schedule fields keep their canonical body byte for byte (C3)", () => {
  // pinned before multi-schedule (same strings as ContractFixtureTest.canonicalBodyAndFingerprintMatchIndependentGoldens)
  const before: Record<string, string> = {
    "01-meal-time-breakfast.json":
      '{"occurred_at":"1791360000.000000000","operation":"upsert","payload":{"local_time":"08:00","meal_slot":"breakfast","time_zone":"Asia/Seoul","type":"meal_time"},' +
      '"record_id":"22222222-2222-4222-8222-222222222222","revision":1,"schema_version":"1.0"}',
    "07-medication-responded-taken.json":
      '{"occurred_at":"1791360000.000000000","operation":"upsert","payload":{"scheduled_at":"1791325800.000000000","system_status":"responded","type":"medication_result",' +
      '"user_result":"taken"},"record_id":"22222222-2222-4222-8222-222222222222","revision":2,"schema_version":"1.0"}',
    "12-delete-tombstone.json":
      '{"occurred_at":"1791360000.000000000","operation":"delete_tombstone","payload":null,"record_id":"22222222-2222-4222-8222-222222222222","revision":3,"schema_version":"1.0"}',
  };
  for (const [f, body] of Object.entries(before)) assert.equal(canonicalBody(validateEvent(parseStrict(fixture("valid", f)))!), body, f);
  // the same period without its schedule fields is exactly the old period body
  const withSchedule = validateEvent(parseStrict(fixture("valid", "17-medication-period-schedule.json")))!;
  const { schedule_id: _id, schedule_no: _no, ...plain } = withSchedule.payload as Record<string, unknown>;
  const old = validateEvent(parseStrict(JSON.stringify({ ...JSON.parse(fixture("valid", "17-medication-period-schedule.json")), payload: plain })))!;
  assert.ok(canonicalBody(old).includes('"payload":{"end_date":"2026-12-15","start_date":"2026-12-11","time_zone":"Asia/Seoul","type":"medication_period"}'));
  assert.ok(!encodeEvent(old).includes("schedule"));
});

test("sync contract: encodeEvent(validateEvent(x)) keeps every field of every valid fixture, schedule_id included (C4)", () => {
  for (const f of fixtureFiles("valid")) {
    const original = JSON.parse(fixture("valid", f));
    const stored = JSON.parse(encodeEvent(validateEvent(parseStrict(fixture("valid", f)))!));
    assert.deepEqual(stored, original, f);
  }
});

test("sync apply: schedule fields survive encryption and come back unchanged on restore (C4, design F2)", async () => {
  const s = await setup();
  const SID = "5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10";
  const period = { type: "medication_period", start_date: "2026-12-11", time_zone: "Asia/Seoul", schedule_id: SID, schedule_no: 2 };
  const alarm = { type: "alarm_setting", alarm_type: "fixed_time", local_time: "08:00", time_zone: "Asia/Seoul", schedule_id: SID };
  const dose = { ...TAKEN, schedule_id: SID };
  const legacyAlarm = { type: "alarm_setting", alarm_type: "fixed_time", local_time: "08:00", time_zone: "Asia/Seoul" };
  const sent = [event(1, 1, 1, period), event(2, 2, 1, alarm), event(3, 3, 1, dose), event(4, 4, 1, legacyAlarm)];
  const r = await s.call("POST", "/v1/sync/events", { events: sent });
  assert.deepEqual(r.body.results.map((x: { status: string }) => x.status), ["applied", "applied", "applied", "applied"]);
  for (const row of s.db.raw.prepare("SELECT enc FROM care_records").all() as { enc: Uint8Array }[]) {
    assert.ok(!Buffer.from(row.enc).includes(Buffer.from(SID)), "the schedule id is inside the encrypted body only");
  }
  const restored = await s.call("GET", "/v1/sync/records");
  assert.deepEqual(restored.body.records, sent, "same records, schedule fields included; the legacy alarm still has none");
  // an invalid schedule field is refused per event, nothing stored
  const bad = await s.call("POST", "/v1/sync/events", {
    events: [event(5, 5, 1, { ...alarm, schedule_id: SID.toUpperCase() }), event(6, 6, 1, { ...period, schedule_no: undefined }), event(7, 7, 1, { ...MEAL, schedule_id: SID })],
  });
  assert.deepEqual(bad.body.results.map((x: { status: string }) => x.status), ["invalid", "invalid", "invalid"]);
});

test("sync apply: statuses follow CareEngine.applyRemote (duplicate, conflict, stale, gap, kind change, tombstone fence)", async () => {
  const s = await setup();
  const post = async (...events: unknown[]) => {
    const r = await s.call("POST", "/v1/sync/events", { events });
    assert.equal(r.status, 200);
    return r.body.results.map((x: { status: string }) => x.status);
  };
  assert.deepEqual(await post(event(1, 1, 1, TAKEN), event(2, 1, 2, SKIPPED)), ["applied", "applied"], "in order within one request");
  assert.deepEqual(await post(event(1, 1, 1, TAKEN)), ["duplicate"], "same event, same body");
  assert.deepEqual(await post(event(1, 1, 1, SKIPPED)), ["conflict"], "same event id, other body");
  assert.deepEqual(await post(event(3, 1, 2, TAKEN)), ["rejected_stale"]);
  assert.deepEqual(await post(event(4, 1, 4, TAKEN)), ["rejected_gap"]);
  assert.deepEqual(await post(event(5, 1, 3, MEAL)), ["invalid"], "a record cannot change kind");
  assert.deepEqual(await post(event(6, 2, 2, MEAL)), ["rejected_gap"], "a new record starts at 1");
  assert.deepEqual(
    await post(event(7, 3, 1, { type: "alarm_setting", alarm_type: "before_meal", meal_slot: "lunch", offset_minutes: 1441, time_zone: "Asia/Seoul" })),
    ["invalid"],
    "offset beyond the app's domain limit",
  );
  assert.equal(s.db.count("care_event_receipts"), 2, "rejections write no receipt");
  assert.equal(s.db.count("care_record_history"), 1, "revision 1 kept as history");

  // tombstone: content rows deleted, fence kept; later upserts are refused; a replayed tombstone is a duplicate
  assert.deepEqual(await post(event(8, 1, 3, null)), ["applied"]);
  assert.equal(s.db.count("care_records"), 0);
  assert.equal(s.db.count("care_record_history"), 0);
  assert.deepEqual(s.db.raw.prepare("SELECT record_id, last_revision FROM care_tombstones").all().map((x) => ({ ...x })), [{ record_id: REC(1), last_revision: 3 }]);
  assert.deepEqual(await post(event(9, 1, 4, TAKEN)), ["rejected_tombstone"]);
  assert.deepEqual(await post(event(1, 1, 1, TAKEN)), ["rejected_tombstone"], "an upsert against a fence is refused before the receipt check");
  assert.deepEqual(await post(event(8, 1, 3, null)), ["duplicate"]);
  assert.deepEqual(await post(event(10, 1, 3, null)), ["rejected_stale"]);
  assert.deepEqual(await post(event(11, 1, 4, null)), ["rejected_tombstone"]);
  assert.deepEqual(await post(event(12, 1, 6, null)), ["rejected_gap"]);

  // record ids are case-insensitive (lowercased), like the app's canonical body
  assert.deepEqual(await post({ ...event(13, 5, 1, MEAL), record_id: REC(5).toUpperCase() }), ["applied"]);
  assert.deepEqual(await post(event(14, 5, 2, { ...MEAL, local_time: "08:30" })), ["applied"]);

  // the other user is untouched and has their own namespace for the same ids
  const other = await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] }, OTHER_TOKEN);
  assert.deepEqual(other.body.results, [{ event_id: EV(1), status: "applied" }]);
});

test("sync apply: content is encrypted per record revision; restore returns current records and fences (conditions always [])", async () => {
  const s = await setup();
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), event(2, 1, 2, SKIPPED), event(3, 2, 1, MEAL), event(4, 3, 1, MEAL), event(5, 3, 2, null)] });
  for (const table of ["care_records", "care_record_history"]) {
    for (const row of s.db.raw.prepare(`SELECT * FROM ${table}`).all() as Record<string, unknown>[]) {
      const raw = Buffer.from(row.enc as Uint8Array);
      for (const plain of ["taken", "skipped", "breakfast", "08:00", "scheduled_at", EV(1)]) assert.ok(!raw.includes(Buffer.from(plain)), `${table} ${plain}`);
    }
  }
  // an older build's conditions push is accepted and dropped; restore still carries the empty field it reads
  await s.call("PUT", "/v1/me/conditions", { codes: ["hypertension"] });
  const r = await s.call("GET", "/v1/sync/records");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.records, [event(2, 1, 2, SKIPPED), event(3, 2, 1, MEAL)], "current revisions only, as the app encodes them");
  assert.deepEqual(r.body.tombstones, [{ record_id: REC(3), last_revision: 2 }]);
  assert.deepEqual(r.body.conditions, []);
  const other = await s.call("GET", "/v1/sync/records", undefined, OTHER_TOKEN);
  assert.deepEqual(other.body, { records: [], tombstones: [], conditions: [] });

  // a row copied to another user does not decrypt (AAD binds the user): it is skipped and counted, not a 503
  s.db.raw.exec(`UPDATE care_records SET user_id = '${OTHER_USER}' WHERE record_id = '${REC(2)}'`);
  const copied = await s.call("GET", "/v1/sync/records", undefined, OTHER_TOKEN);
  assert.equal(copied.status, 200);
  assert.deepEqual(copied.body.records, []);
  assert.deepEqual(s.logs.at(-1)!.counts, { records: 0, tombstones: 0, unreadable: 1 });
});

test("sync apply: the receipt fingerprint is an HMAC under a key derived from the secret, per user (review F1)", async () => {
  const s = await setup();
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] });
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] }, OTHER_TOKEN);
  const rows = s.db.raw.prepare("SELECT user_id, fingerprint FROM care_event_receipts ORDER BY user_id").all() as { user_id: string; fingerprint: string }[];
  assert.equal(rows.length, 2);
  const body = canonicalBody(validateEvent(parseStrict(JSON.stringify(event(1, 1, 1, TAKEN))))!);
  const sha = (t: string) => createHash("sha256").update(t).digest("hex");
  const fpKey = Buffer.from(hkdfSync("sha256", Buffer.from(KEY_B64, "base64"), Buffer.alloc(0), "carefull:v1:fingerprint", 32));
  for (const r of rows) {
    assert.match(r.fingerprint, /^[0-9a-f]{64}$/);
    assert.notEqual(r.fingerprint, sha(body), "not the plain hash a guess can be checked against");
    assert.notEqual(r.fingerprint, sha(`${r.user_id}\n${body}`));
    assert.equal(r.fingerprint, createHmac("sha256", fpKey).update(`${r.user_id}\n${body}`).digest("hex"), "HMAC(HKDF(secret), user ‖ body)");
    assert.notEqual(r.fingerprint, createHmac("sha256", Buffer.from(KEY_B64, "base64")).update(`${r.user_id}\n${body}`).digest("hex"), "not the AES key itself");
  }
  assert.notEqual(rows[0].fingerprint, rows[1].fingerprint, "the same event of two users gives two values");
  // another secret gives another value: a resend after a (forbidden) key change would read as a conflict
  const other = await setup({ env: { HEALTH_DATA_KEY: Buffer.alloc(32, 9).toString("base64") } });
  await other.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] });
  const fpOther = (other.db.raw.prepare("SELECT fingerprint FROM care_event_receipts").get() as { fingerprint: string }).fingerprint;
  assert.notEqual(fpOther, rows.find((r) => r.user_id === SESSION_USER_ID)!.fingerprint);
});

test("sync apply: no plaintext event time is stored; received_at is only the server day (review F7)", async () => {
  const s = await setup();
  s.setNow(NOW + 12_345_678);
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), event(2, 1, 2, SKIPPED)] });
  for (const table of ["care_records", "care_record_history", "care_event_receipts", "care_tombstones"]) {
    const cols = (s.db.raw.prepare(`PRAGMA table_info(${table})`).all() as { name: string }[]).map((c) => c.name);
    assert.ok(!cols.includes("occurred_at"), table);
    for (const row of s.db.raw.prepare(`SELECT * FROM ${table}`).all() as Record<string, unknown>[]) {
      const text = JSON.stringify(row, (_k, v) => (v instanceof Uint8Array ? null : v));
      for (const t of ["09:00", "08:30", "2026-12-06T"]) assert.ok(!text.includes(t), `${table} ${t}`);
    }
  }
  const days = s.db.raw.prepare("SELECT received_at FROM care_records UNION ALL SELECT received_at FROM care_record_history").all() as { received_at: number }[];
  assert.deepEqual(days.map((d) => d.received_at), [NOW - (NOW % DAY), NOW - (NOW % DAY)].map(() => Math.floor((NOW + 12_345_678) / DAY) * DAY));
  // restore still returns the event's own time (from the encrypted body)
  assert.equal((await s.call("GET", "/v1/sync/records")).body.records[0].occurred_at, "2026-12-06T09:00:00+09:00");
});

test("key version: rows under another version are skipped and counted; lists and restore still answer (review F4)", async () => {
  const s = await setup();
  const k = await key();
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_A, NOW - DAY, "answered", { question: "q", lines: [] });
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), event(2, 2, 1, MEAL)] });
  // one damaged turn next to a good one
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_B, NOW, "answered", { question: "좋은 질문", lines: [] });
  s.db.raw.exec(`UPDATE conversation_turns SET enc = x'01000000000000000000000000000000000000000000000000000000' WHERE turn_id = '${TURN_A}'`);
  let r = await s.call("GET", "/v1/conversations");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.turns.map((t: { turn_id: string }) => t.turn_id), [TURN_B]);
  assert.deepEqual(s.logs.at(-1)!.counts, { turns: 1, unreadable: 1 });

  // the version is bumped without a re-encryption: nothing decrypts, nothing fails
  s.env.HEALTH_DATA_KEY_VERSION = "2";
  r = await s.call("GET", "/v1/sync/records");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { records: [], tombstones: [], conditions: [] });
  assert.deepEqual(s.logs.at(-1)!.counts, { records: 0, tombstones: 0, unreadable: 2 });
  assert.equal((await s.call("GET", "/v1/conversations")).body.turns.length, 0);
});

test("sync apply: a write that lost a race leaves nothing behind and the request is 503 (the app resends)", async () => {
  const s = await setup();
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] });
  // simulate another writer moving the record to revision 2 between the read and the batch
  const original = s.db.batch.bind(s.db);
  s.db.batch = async (stmts) => {
    s.db.raw.exec(`UPDATE care_records SET revision = 2 WHERE record_id = '${REC(1)}'`);
    s.db.batch = original;
    return original(stmts);
  };
  const r = await s.call("POST", "/v1/sync/events", { events: [event(2, 1, 2, SKIPPED)] });
  assert.equal(r.status, 503);
  assert.equal(s.db.count("care_event_receipts"), 1, "no receipt for the lost write");
  assert.equal(s.db.count("care_record_history"), 0);
  // a partially applied request is safe to resend: the first event answers duplicate
  s.db.raw.exec(`UPDATE care_records SET revision = 1 WHERE record_id = '${REC(1)}'`);
  s.db.failBatchAfter = null;
  const resend = await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), event(2, 1, 2, SKIPPED)] });
  assert.deepEqual(resend.body.results.map((x: { status: string }) => x.status), ["duplicate", "applied"]);
});

test("sync apply: a tombstone that lost a race against an upsert of the same record is refused whole (503)", async () => {
  const s = await setup();
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] });
  const original = s.db.batch.bind(s.db);
  s.db.batch = async (stmts) => {
    s.db.raw.exec(`UPDATE care_records SET revision = 2 WHERE record_id = '${REC(1)}'`);
    s.db.batch = original;
    return original(stmts);
  };
  const r = await s.call("POST", "/v1/sync/events", { events: [event(2, 1, 2, null)] });
  assert.equal(r.status, 503);
  assert.equal(s.db.count("care_tombstones"), 0);
  assert.equal(s.db.count("care_records"), 1, "the concurrent upsert stays");
  assert.equal(s.db.count("care_event_receipts"), 1);
});

test("sync request: body shape, size and count limits; invalid events are answered per event", async () => {
  const s = await setup();
  const valid = fixture("valid", "01-meal-time-breakfast.json");
  // each invalid fixture inside an otherwise valid batch → that event is `invalid`, the valid one applied
  for (const f of fixtureFiles("invalid")) {
    if (f === "45-not-json.json") continue;
    const r = await s.call("POST", "/v1/sync/events", `{"events":[${fixture("invalid", f)}]}`);
    assert.equal(r.status, 200, f);
    assert.deepEqual(r.body.results.map((x: { status: string }) => x.status), ["invalid"], f);
  }
  assert.equal(s.db.count("care_event_receipts"), 0);
  let r = await s.call("POST", "/v1/sync/events", `{"events":[${valid}, ${fixture("invalid", "45-not-json.json")}]}`);
  assert.equal(r.status, 400, "a body that is not JSON is refused whole");
  assert.equal((await s.call("POST", "/v1/sync/events", { events: [] })).status, 400);
  assert.equal((await s.call("POST", "/v1/sync/events", { events: [], extra: 1 })).status, 400);
  assert.equal((await s.call("POST", "/v1/sync/events", `{"events":[${valid}],"events":[${valid}]}`)).status, 400);
  const many = Array.from({ length: 51 }, (_, i) => event(i + 1, i + 1, 1, MEAL));
  assert.equal((await s.call("POST", "/v1/sync/events", { events: many })).status, 400, "more than 50 events");
  assert.equal((await s.call("POST", "/v1/sync/events", { events: many.slice(0, 50) })).status, 200);
  const big = JSON.stringify({ events: [event(99, 99, 1, MEAL)], pad: "x".repeat(64 * 1024) });
  r = await s.call("POST", "/v1/sync/events", big);
  assert.equal(r.status, 413);
  r = await s.call("POST", "/v1/sync/events", valid, SESSION_TOKEN, {});
  assert.equal(r.status, 400, "not wrapped in {events}");
  const plain = await handle(
    new Request("https://relay.example/v1/sync/events", { method: "POST", headers: { authorization: `Bearer ${SESSION_TOKEN}`, "content-type": "text/plain" }, body: "{}" }),
    s.env,
    s.deps,
  );
  assert.equal(plain.status, 400);
  const declared = await handle(
    new Request("https://relay.example/v1/sync/events", {
      method: "POST",
      headers: { authorization: `Bearer ${SESSION_TOKEN}`, "content-type": "application/json", "content-length": String(70 * 1024) },
      body: "{}",
    }),
    s.env,
    s.deps,
  );
  assert.equal(declared.status, 413, "declared length past the cap is refused before reading");

  // no content-length (chunked): reading stops at the cap instead of taking the whole body
  let pulled = 0;
  const endless = new ReadableStream<Uint8Array>({
    pull(c) {
      pulled++;
      c.enqueue(new Uint8Array(16 * 1024).fill(0x20));
    },
  });
  const chunked = await handle(
    new Request("https://relay.example/v1/sync/events", {
      method: "POST",
      headers: { authorization: `Bearer ${SESSION_TOKEN}`, "content-type": "application/json" },
      body: endless,
      duplex: "half",
    } as RequestInit),
    s.env,
    s.deps,
  );
  assert.equal(chunked.status, 413);
  assert.ok(pulled <= 8, `read ${pulled} chunks`);
});

// ---- conditions: removed (현 2026-12-14) ---------------------------------------------------------------------------

test("conditions: the table is gone; PUT from an older build is answered 204 and stores nothing; GET is not a route", async () => {
  const s = await setup();
  const tables = (s.db.raw.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all() as { name: string }[]).map((t) => t.name);
  assert.ok(!tables.includes("user_conditions"), "migrations/0005 drops user_conditions");
  for (const body of [{ codes: ["hypertension", "diabetes"] }, { codes: [] }, { codes: ["고혈압"] }, { codes: "x", x: 1 }, JSON.stringify({ codes: ["a".repeat(2000)] })]) {
    const r = await s.call("PUT", "/v1/me/conditions", body);
    assert.equal(r.status, 204, JSON.stringify(body).slice(0, 40));
    assert.equal(r.body, null, "no body");
  }
  assert.equal((await s.call("GET", "/v1/me/conditions")).status, 405);
  // /v1/me itself is still the auth route
  assert.equal((await s.call("GET", "/v1/me")).status, 200);
});

// ---- access, limits, fail closed, logs (AC-P01, P02, L01) ---------------------------------------------------------

const ROUTES: [string, string, unknown?][] = [
  ["GET", "/v1/conversations"],
  ["DELETE", "/v1/conversations"],
  ["DELETE", `/v1/conversations/${TURN_A}`],
  ["POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN)] }],
  ["GET", "/v1/sync/records"],
  ["PUT", "/v1/me/conditions", { codes: ["hypertension"] }],
];

test("data routes: install token and no token are 401; no key, no limiter or no DB is 503; 429 when limited; 405 otherwise", async () => {
  const install = "install-token-for-tests-0123456789";
  for (const [method, path, body] of ROUTES) {
    const s = await setup({ env: { ALLOW_INSTALL_TOKEN: "1", APP_TOKEN_SHA256: await sha256Hex(install) } });
    assert.equal((await s.call(method, path, body, install)).status, 401, `${method} ${path} install token`);
    assert.equal((await s.call(method, path, body, "")).status, 401, `${method} ${path} no token`);
    for (const env of [{ HEALTH_DATA_KEY: undefined }, { HEALTH_DATA_KEY_VERSION: "x" }, { DATA_RATE_LIMITER: undefined }, { DB: undefined }]) {
      const n = await setup({ env });
      assert.equal((await n.call(method, path, body)).status, 503, `${method} ${path} ${JSON.stringify(env)}`);
      assert.equal(n.db.count("care_records"), 0);
    }
    const limited = await setup({ allow: false });
    const r = await limited.call(method, path, body);
    assert.equal(r.status, 429, `${method} ${path}`);
    assert.equal(r.headers.get("retry-after"), "60", "AC-L01");
    assert.deepEqual(limited.limiterKeys, [await sha256Hex(SESSION_USER_ID)], "per-user key");
    const failing = await setup();
    failing.db.failing = true;
    assert.equal((await failing.call(method, path, body)).status, 503, `${method} ${path} D1 down`);
  }
  const s = await setup();
  assert.equal((await s.call("POST", "/v1/conversations", {})).status, 405);
  assert.equal((await s.call("GET", `/v1/conversations/${TURN_A}`)).status, 405);
  assert.equal((await s.call("GET", "/v1/sync/events")).status, 405);
  assert.equal((await s.call("DELETE", "/v1/me/conditions")).status, 405);
});

test("data routes: log lines carry route, status and counts only — no content and no ids", async () => {
  const s = await setup();
  const k = await key();
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_A, NOW, "answered", { question: "혈압약 비밀 질문", lines: [{ t: "general", text: "비밀 답" }] });
  for (const [method, path, body] of ROUTES) await s.call(method, path, body);
  await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), { bad: true }] });
  const logged = JSON.stringify(s.logs);
  for (const piece of ["혈압약", "비밀", "taken", "hypertension", "breakfast", SESSION_USER_ID, TURN_A, EV(1), REC(1), SESSION_TOKEN]) {
    assert.ok(!logged.includes(piece), piece);
  }
  for (const entry of s.logs) {
    for (const k2 of Object.keys(entry)) assert.ok(["status", "latency_ms", "outcome", "credits", "upstream_status", "route", "counts"].includes(k2), k2);
  }
  assert.deepEqual(s.logs.at(-1)!.counts, { events: 2, duplicate: 1, invalid: 1 });
  assert.equal(s.logs.at(-1)!.route, "sync_events");
});

// ---- withdrawal (AC-W01) -----------------------------------------------------------------------------------------

test("consent: data routes read or write health data only at an accepted consent version; deletes stay allowed (review F11)", async () => {
  const s = await setup();
  const k = await key();
  await storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_A, NOW - DAY, "answered", { question: "혈압약 언제?", lines: [] });
  for (const version of ["2025-01-01-old", null]) {
    s.db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run(version, SESSION_USER_ID);
    for (const [method, path, body] of [
      ["GET", "/v1/conversations"],
      ["GET", "/v1/sync/records"],
      ["PUT", "/v1/me/conditions", { codes: ["hypertension"] }],
      ["POST", "/v1/sync/events", { events: [] }],
    ] as [string, string, unknown?][]) {
      const r = await s.call(method, path, body);
      assert.equal(r.status, 409, `${method} ${path} at ${version}`);
      assert.equal(r.body.error.code, "consent_version_outdated");
    }
  }
  // deletes still work for an outdated consent
  assert.equal((await s.call("DELETE", `/v1/conversations/${TURN_A}`)).status, 204);
  assert.equal((await s.call("DELETE", "/v1/conversations")).status, 204);
  // the server's list decides (ACCEPTED_CONSENT_VERSIONS overrides the default)
  s.db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run("2025-01-01-old", SESSION_USER_ID);
  s.env.ACCEPTED_CONSENT_VERSIONS = "2025-01-01-old";
  assert.equal((await s.call("GET", "/v1/sync/records")).status, 200);
  // the other user (current version) is unaffected by the caller's state
  s.env.ACCEPTED_CONSENT_VERSIONS = undefined;
  assert.equal((await s.call("GET", "/v1/sync/records", undefined, OTHER_TOKEN)).status, 200);
});

test("withdrawal: every (table, column) referencing users is in USER_DATA_TABLES and DELETE /v1/me empties it for that user only", async () => {
  const s = await setup();
  const k = await key();
  // schema check (family-sharing design §4.1, review P3): every foreign key to users(id) must be listed with its column,
  // so a table with two user columns (family_links: member and family) is listed twice
  const tables = (s.db.raw.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all() as { name: string }[]).map((t) => t.name);
  const refs = tables.flatMap((t) =>
    (s.db.raw.prepare(`PRAGMA foreign_key_list(${t})`).all() as { table: string; from: string; to: string }[])
      .filter((fk) => fk.table === "users")
      .map((fk) => {
        assert.equal(fk.to, "id", `${t}.${fk.from} references users(id)`);
        return `${t}.${fk.from}`;
      }),
  );
  assert.deepEqual(refs.sort(), USER_DATA_TABLES.map((t) => `${t.table}.${t.column}`).sort());
  // and no table holds a user_id column without a foreign key (it would escape the check above)
  for (const t of tables) {
    const hasUserId = (s.db.raw.prepare(`PRAGMA table_info(${t})`).all() as { name: string }[]).some((c) => c.name === "user_id");
    if (hasUserId) assert.ok(refs.includes(`${t}.user_id`), `${t}.user_id has a foreign key`);
  }
  // a third account receives from both users (family_links has two user columns), with family rows for each user
  const FAMILY = "f0f0f0f0-0000-4000-8000-000000000001";
  s.db.raw.prepare("INSERT INTO users (id, kakao_id, nickname, created_at, role) VALUES (?, '4000000001', '딸', 0, 'family')").run(FAMILY);

  for (const [token, userId] of [[SESSION_TOKEN, SESSION_USER_ID], [OTHER_TOKEN, OTHER_USER]] as const) {
    await storeTurn(s.db.asD1(), k, userId, TURN_A, NOW, "answered", { question: "q", lines: [] });
    await s.call("POST", "/v1/sync/events", { events: [event(1, 1, 1, TAKEN), event(2, 1, 2, SKIPPED), event(3, 2, 1, null)] }, token);
    s.db.raw.prepare("INSERT INTO consents (user_id, item, version, agreed_at) VALUES (?, 'account', 'v', 0)").run(userId);
    await storeCheckinSummary(s.db.asD1(), k, userId, { localDate: "2027-01-15", slot: "morning", turnId: TURN_A, createdAt: NOW, state: "good" }, { summary: "s", symptoms: [] });
    const raw = (sql: string, ...p: (string | number | Uint8Array)[]) => s.db.raw.prepare(sql).run(...p);
    raw("INSERT INTO family_shares (user_id, started_at, consent_version) VALUES (?, 0, '2026-12-11-draft')", userId);
    raw("INSERT INTO family_invites (code_mac, user_id, created_at, expires_at) VALUES (?, ?, 0, 1)", `mac-${userId}`, userId);
    raw("INSERT INTO family_links (link_id, user_id, family_id, linked_at) VALUES (?, ?, ?, 0)", `link-a-${userId}`, userId, FAMILY);
    // the same table with the user in its second user column (as if the user also received from the family account)
    raw("INSERT INTO family_links (link_id, user_id, family_id, linked_at) VALUES (?, ?, ?, 0)", `link-b-${userId}`, FAMILY, userId);
    raw("INSERT INTO family_alerts (user_id, alert_id, kind, source, detected_at, received_at, push, local_date) VALUES (?, ?, 'body', 'ask', 0, 0, 'sent', '2027-01-15')", userId, TURN_A);
    raw("INSERT INTO push_tokens (user_id, token, apns_env, updated_at) VALUES (?, ?, 'sandbox', 0)", userId, `tok-${userId}`);
    raw("INSERT INTO family_code_attempts (family_id, day, failures) VALUES (?, '2027-01-15', 1)", userId);
  }
  const n = (table: string, column: string, u: string) =>
    Number((s.db.raw.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${column} = ?`).get(u) as { n: number }).n);
  for (const { table, column } of USER_DATA_TABLES) {
    for (const u of [SESSION_USER_ID, OTHER_USER]) assert.ok(n(table, column, u) >= 1, `${table}.${column} has rows for both users`);
  }
  const r = await s.call("DELETE", "/v1/me");
  assert.equal(r.status, 200);
  for (const { table, column } of USER_DATA_TABLES) {
    assert.equal(n(table, column, SESSION_USER_ID), 0, `${table}.${column} emptied for the user`);
    assert.ok(n(table, column, OTHER_USER) >= 1, `${table}.${column} untouched for another user`);
  }
  // a turn write that lands after the withdrawal (an /v1/ask still in flight) is refused by the foreign key, so no
  // orphan row can outlive the account; FakeD1 runs with foreign keys on, as D1 does
  assert.equal(Number((s.db.raw.prepare("PRAGMA foreign_keys").get() as { foreign_keys: number }).foreign_keys), 1);
  await assert.rejects(storeTurn(s.db.asD1(), k, SESSION_USER_ID, TURN_B, NOW, "answered", { question: "늦은 질문", lines: [] }), /FOREIGN KEY/);
  assert.equal((s.db.raw.prepare("SELECT COUNT(*) AS n FROM conversation_turns WHERE user_id = ?").get(SESSION_USER_ID) as { n: number }).n, 0);

  // one batch: a failure mid-way deletes nothing
  const db = await sessionDb();
  await storeTurn(db.asD1(), k, SESSION_USER_ID, TURN_A, NOW, "answered", { question: "q", lines: [] });
  db.failBatchAfter = USER_DATA_TABLES.length;
  await assert.rejects(deleteUserData(db.asD1(), SESSION_USER_ID, NOW));
  assert.equal(db.count("conversation_turns"), 1);
  assert.equal(db.count("users"), 1);
});

test("sync body parser: the whole request is refused for a non-object, unknown keys or a non-array", () => {
  for (const raw of ["[]", "{}", '{"events":{}}', '{"events":[],"x":1}', "null", '{"events":[1]} x']) assert.equal(parseSyncBody(raw), null, raw);
  assert.deepEqual(parseSyncBody('{"events":[1]}'), [null]);
  void FakeD1;
});
