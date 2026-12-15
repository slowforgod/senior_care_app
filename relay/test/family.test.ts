// Family sharing (harness/02-architecture/family-sharing-2026-12-11/design.md §4-§5, §7) over FakeD1 with the real
// migrations: sharing and consent, invite codes and linking, role boundaries, emergency alerts with a fake push sender,
// the feed, deletion paths, 90-day retention and log contents. No network.

import { test } from "node:test";
import assert from "node:assert/strict";
import { healthKey } from "../src/crypto.ts";
import { runDailyPurge, storeCheckinSummary, storeTurn } from "../src/history.ts";
import {
  ALERT_MAX_ATTEMPTS,
  FAMILY_RETENTION_MS,
  purgeFamilyData,
  recordAlert,
  runAlertRetry,
  seoulDate,
  seoulDayStart,
  type FamilyAlertPush,
  type FamilyPushResult,
} from "../src/family.ts";
import { handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";
import { FakeD1 } from "./fake-d1.ts";

const KEY_ENV = { HEALTH_DATA_KEY: Buffer.alloc(32, 9).toString("base64"), HEALTH_DATA_KEY_VERSION: "1" };
const MEMBER_VERSION = "2026-12-08-draft";
const FAMILY_VERSION = "family-2026-12-11-draft";
const SHARE_VERSION = "2026-12-11-draft";
const MIN = 60 * 1000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;
// 2027-01-15 10:00 KST
const NOW = Date.parse("2027-01-15T01:00:00Z");
const TODAY = "2027-01-15";

const ACCOUNTS = {
  m1: { id: "11111111-0000-4000-8000-000000000001", role: "member", nick: "김순자", version: MEMBER_VERSION },
  m2: { id: "11111111-0000-4000-8000-000000000002", role: "member", nick: "이영수", version: MEMBER_VERSION },
  f1: { id: "22222222-0000-4000-8000-000000000001", role: "family", nick: "큰딸", version: FAMILY_VERSION },
  f2: { id: "22222222-0000-4000-8000-000000000002", role: "family", nick: "작은아들", version: FAMILY_VERSION },
  f3: { id: "22222222-0000-4000-8000-000000000003", role: "family", nick: "손녀", version: FAMILY_VERSION },
} as const;
type Who = keyof typeof ACCOUNTS;
const token = (who: Who) => `TokenFor_${who}_`.padEnd(43, "x");
const TURN_A = "aaaaaaaa-1111-4111-8111-111111111111";
const TURN_B = "bbbbbbbb-2222-4222-8222-222222222222";
const TURN_C = "cccccccc-3333-4333-8333-333333333333";

const key = async () => (await healthKey(KEY_ENV))!;

interface PushFake {
  calls: FamilyAlertPush[];
  outcomes: FamilyPushResult["outcome"][];
}

async function setup(opts: { push?: boolean } = {}) {
  const db = new FakeD1();
  for (const [who, a] of Object.entries(ACCOUNTS)) {
    db.raw
      .prepare("INSERT INTO users (id, kakao_id, nickname, created_at, consent_version, role) VALUES (?, ?, ?, 0, ?, ?)")
      .run(a.id, `40000000${a.id.slice(-2)}${a.role === "family" ? "9" : "1"}`, a.nick, a.version, a.role);
    db.raw
      .prepare("INSERT INTO sessions (token_sha256, user_id, created_at, expires_at) VALUES (?, ?, 0, 4000000000000)")
      .run(await sha256Hex(token(who as Who)), a.id);
  }
  const logs: LogEntry[] = [];
  const pushFake: PushFake = { calls: [], outcomes: [] };
  let t = NOW;
  const env: Env = {
    DB: db.asD1(),
    ...KEY_ENV,
    DATA_RATE_LIMITER: { limit: async () => ({ success: true }) },
  };
  const deps: Deps = {
    fetch: async () => {
      throw new Error("no outbound calls");
    },
    now: () => t,
    log: (e) => logs.push(e),
    upstreamTimeoutMs: 1000,
    ...(opts.push === false
      ? {}
      : {
          push: {
            async sendAlert(p: FamilyAlertPush): Promise<FamilyPushResult> {
              pushFake.calls.push(p);
              const outcome = pushFake.outcomes.shift() ?? "sent";
              if (outcome !== "sent") return { outcome, reachedFamilyIds: [] };
              return { outcome, reachedFamilyIds: [...new Set(p.targets.map((x) => x.familyId))] };
            },
          },
        }),
  };
  const call = async (method: string, path: string, body?: unknown, who: Who = "m1") => {
    const init: RequestInit = { method, headers: { authorization: `Bearer ${token(who)}` } };
    if (body !== undefined) {
      init.body = typeof body === "string" ? body : JSON.stringify(body);
      (init.headers as Record<string, string>)["content-type"] = "application/json";
    }
    const res = await handle(new Request(`https://relay.example${path}`, init), env, deps);
    const text = await res.text();
    return { status: res.status, body: text.length > 0 ? JSON.parse(text) : null };
  };
  const shareOn = async (who: Who = "m1", checkin = true) => {
    const r = await call("PUT", "/v1/family/share", { consent_version: SHARE_VERSION, checkin_enabled: checkin }, who);
    assert.equal(r.status, 200);
    return r.body;
  };
  const invite = async (who: Who = "m1"): Promise<string> => {
    const r = await call("POST", "/v1/family/invites", undefined, who);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    return r.body.code;
  };
  const link = async (family: Who, member: Who = "m1"): Promise<string> => {
    const code = await invite(member);
    const r = await call("POST", "/v1/family/link", { code }, family);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    return r.body.link_id;
  };
  const addToken = (family: Who, tok = `tok-${family}`) =>
    db.raw.prepare("INSERT INTO push_tokens (user_id, token, apns_env, updated_at) VALUES (?, ?, 'sandbox', 0)").run(ACCOUNTS[family].id, tok);
  const rows = (table: string, where = "1 = 1", ...p: string[]) =>
    Number((db.raw.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${where}`).get(...p) as { n: number }).n);
  const alertReport = (o: Partial<Record<string, unknown>> = {}) => ({
    alert_id: TURN_A,
    code: "emergency",
    source: "ask",
    detected_at: t - MIN,
    sent_at: t,
    ...o,
  });
  return {
    db,
    env,
    deps,
    logs,
    pushFake,
    call,
    shareOn,
    invite,
    link,
    addToken,
    rows,
    alertReport,
    now: () => t,
    setNow: (v: number) => (t = v),
    advance: (ms: number) => (t += ms),
  };
}

const feedPath = (linkId: string, date = TODAY) => `/v1/family/feed?link_id=${linkId}&date=${date}`;

// ---- AC-01: consent before any code ------------------------------------------------------------------------------

test("AC-01: no invite code without sharing consent; outdated or malformed consent stores nothing", async () => {
  const s = await setup();
  let r = await s.call("POST", "/v1/family/invites");
  assert.equal(r.status, 409);
  assert.deepEqual(r.body, { error: { code: "sharing_off" } });
  assert.equal(s.rows("family_invites"), 0);

  r = await s.call("GET", "/v1/family/share");
  assert.deepEqual(r.body, { active: false, needs_reconsent: false, checkin_enabled: false, families: [], invite: null });

  // declined / outdated consent text: 409, nothing stored
  r = await s.call("PUT", "/v1/family/share", { consent_version: "2026-01-01-old", checkin_enabled: true });
  assert.equal(r.status, 409);
  assert.deepEqual(r.body, { error: { code: "consent_version_outdated" } });
  for (const bad of [{}, { consent_version: SHARE_VERSION }, { consent_version: SHARE_VERSION, checkin_enabled: "yes" }, { consent_version: SHARE_VERSION, checkin_enabled: true, x: 1 }]) {
    assert.equal((await s.call("PUT", "/v1/family/share", bad)).status, 400, JSON.stringify(bad));
  }
  assert.equal((await s.call("PUT", "/v1/family/share", `{"consent_version":"${SHARE_VERSION}","checkin_enabled":true,"checkin_enabled":false}`)).status, 400, "duplicate key");
  assert.equal(s.rows("family_shares") + s.rows("consents"), 0);
  // a member whose base consent is outdated cannot turn sharing on
  s.db.raw.prepare("UPDATE users SET consent_version = '2025-01-01-old' WHERE id = ?").run(ACCOUNTS.m1.id);
  assert.equal((await s.call("PUT", "/v1/family/share", { consent_version: SHARE_VERSION, checkin_enabled: true })).status, 409);
  s.db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run(MEMBER_VERSION, ACCOUNTS.m1.id);

  // consent → share row + consent row in one batch
  const state = await s.shareOn("m1", false);
  assert.deepEqual(state, { active: true, needs_reconsent: false, checkin_enabled: false, families: [], invite: null });
  assert.deepEqual({ ...(s.db.raw.prepare("SELECT item, version, agreed_at FROM consents").get() as object) }, { item: "family_sharing", version: SHARE_VERSION, agreed_at: NOW });
  assert.deepEqual({ ...(s.db.raw.prepare("SELECT started_at, checkin_enabled FROM family_shares").get() as object) }, { started_at: NOW, checkin_enabled: 0 });
  // updating checkin_enabled later keeps the start time
  s.advance(HOUR);
  assert.equal((await s.shareOn("m1", true)).checkin_enabled, true);
  assert.equal((s.db.raw.prepare("SELECT started_at FROM family_shares").get() as { started_at: number }).started_at, NOW);

  // the code: six digits, shown once, stored only as a MAC; a new code replaces the old one
  const code = await s.invite();
  assert.match(code, /^[0-9]{6}$/);
  const dump = JSON.stringify(s.db.raw.prepare("SELECT * FROM family_invites").all());
  assert.ok(!dump.includes(code), "the code itself is never stored");
  assert.deepEqual((await s.call("GET", "/v1/family/share")).body.invite, { expires_at: s.now() + DAY });
  const second = await s.invite();
  assert.equal(s.rows("family_invites"), 1, "one live code per member");
  if (second !== code) assert.equal((await s.call("POST", "/v1/family/link", { code }, "f1")).status, 404, "the replaced code no longer works");
  // a share on an outdated consent text needs re-consent: GET says so, no new code
  s.db.raw.prepare("UPDATE family_shares SET consent_version = 'old'").run();
  assert.equal((await s.call("GET", "/v1/family/share")).body.needs_reconsent, true);
  assert.equal((await s.call("POST", "/v1/family/invites")).status, 409);
  assert.equal((await s.shareOn()).needs_reconsent, false, "re-consent continues the share");
});

// ---- AC-02: linking ----------------------------------------------------------------------------------------------

test("AC-02: a valid code links once; used, expired and wrong codes are the same 404; a third family is refused", async () => {
  const s = await setup();
  await s.shareOn();
  const code = await s.invite();
  let r = await s.call("POST", "/v1/family/link", { code }, "f1");
  assert.equal(r.status, 200);
  assert.match(r.body.link_id, /^[0-9a-f-]{36}$/);
  assert.equal(r.body.nickname, ACCOUNTS.m1.nick);
  assert.deepEqual(Object.keys(r.body).sort(), ["link_id", "nickname"], "the member's user id never leaves the server");
  const linkId = r.body.link_id;
  // the member sees the family's nickname, the family sees the member
  const share = (await s.call("GET", "/v1/family/share")).body;
  assert.deepEqual(share.families, [{ link_id: linkId, nickname: ACCOUNTS.f1.nick, linked_at: NOW }]);
  assert.equal(share.invite, null, "the code was used up");
  assert.deepEqual((await s.call("GET", "/v1/family/members", undefined, "f1")).body, [{ link_id: linkId, nickname: ACCOUNTS.m1.nick, linked_at: NOW }]);

  // used code
  r = await s.call("POST", "/v1/family/link", { code }, "f2");
  assert.deepEqual([r.status, r.body], [404, { error: { code: "code_invalid" } }]);
  // expired code (24 h) is answered exactly like a wrong one
  const late = await s.invite();
  s.advance(DAY);
  const expired = await s.call("POST", "/v1/family/link", { code: late }, "f2");
  const wrong = await s.call("POST", "/v1/family/link", { code: late === "000000" ? "000001" : "000000" }, "f2");
  assert.deepEqual(expired, wrong);
  assert.deepEqual(expired, { status: 404, body: { error: { code: "code_invalid" } } });
  // malformed bodies are 400 and not counted as guesses
  for (const bad of [{ code: "12345" }, { code: 123456 }, { code: "123456", x: 1 }, {}]) {
    assert.equal((await s.call("POST", "/v1/family/link", bad, "f2")).status, 400);
  }
  assert.equal((s.db.raw.prepare("SELECT SUM(failures) AS n FROM family_code_attempts WHERE family_id = ?").get(ACCOUNTS.f2.id) as { n: number }).n, 3, "used, expired, wrong");

  // a second family, then the third is refused (code creation and linking both)
  await s.link("f2");
  r = await s.call("POST", "/v1/family/invites");
  assert.deepEqual([r.status, r.body], [403, { error: { code: "family_full" } }]);
  s.db.raw.prepare("INSERT INTO family_invites (code_mac, user_id, created_at, expires_at) SELECT ?, ?, ?, ?").run(
    await (await import("../src/family.ts")).inviteMac(await key(), "424242"),
    ACCOUNTS.m1.id,
    s.now(),
    s.now() + DAY,
  );
  r = await s.call("POST", "/v1/family/link", { code: "424242" }, "f3");
  assert.deepEqual([r.status, r.body], [403, { error: { code: "family_full" } }]);
  assert.equal(s.rows("family_links", "user_id = ?", ACCOUNTS.m1.id), 2);
  // a family linking again to the same member gets its existing link back
  await s.call("DELETE", `/v1/family/links/${linkId}`); // f1 leaves …
  const again = await s.link("f2"); // … and f2 (still linked) uses a new code
  assert.equal(s.rows("family_links", "user_id = ?", ACCOUNTS.m1.id), 1);
  assert.equal(again, (s.db.raw.prepare("SELECT link_id FROM family_links WHERE family_id = ?").get(ACCOUNTS.f2.id) as { link_id: string }).link_id);
});

test("AC-02: code guessing is capped at 10 failures per family account and 200 overall per day (429)", async () => {
  const s = await setup();
  await s.shareOn();
  const code = await s.invite();
  const wrong = code === "999999" ? "999998" : "999999";
  for (let i = 0; i < 10; i++) assert.equal((await s.call("POST", "/v1/family/link", { code: wrong }, "f1")).status, 404);
  let r = await s.call("POST", "/v1/family/link", { code }, "f1");
  assert.equal(r.status, 429, "even the right code after 10 failures");
  assert.deepEqual(r.body, { error: { code: "rate_limited" } });
  assert.equal(s.rows("family_links"), 0);
  // the global cap: other accounts are blocked too once 200 failures are counted today
  s.db.raw.prepare("UPDATE family_code_global SET failures = 200").run();
  assert.equal((await s.call("POST", "/v1/family/link", { code }, "f2")).status, 429);
  // a new UTC day starts over
  s.advance(DAY);
  const fresh = await s.invite();
  r = await s.call("POST", "/v1/family/link", { code: fresh }, "f1");
  assert.equal(r.status, 200);
});

test("AC-02/review F2: concurrent wrong codes never exceed the per-family cap of 10 or the global cap of 200", async () => {
  const s = await setup();
  await s.shareOn();
  const code = await s.invite();
  const wrong = code === "999999" ? "999998" : "999999";
  const rs = await Promise.all(Array.from({ length: 30 }, () => s.call("POST", "/v1/family/link", { code: wrong }, "f1")));
  assert.equal(rs.filter((r) => r.status === 404).length, 10, "exactly the cap is answered as a wrong code");
  assert.equal(rs.filter((r) => r.status === 429).length, 20);
  // a right code still works in the same day for another family account, and a success is not counted as a failure
  const before = Number((s.db.raw.prepare("SELECT failures FROM family_code_global").get() as { failures: number }).failures);
  assert.equal((await s.call("POST", "/v1/family/link", { code }, "f2")).status, 200);
  assert.equal(Number((s.db.raw.prepare("SELECT failures FROM family_code_global").get() as { failures: number }).failures), before, "success leaves the counters as they were");
  assert.equal(Number((s.db.raw.prepare("SELECT failures FROM family_code_attempts WHERE family_id = ?").get(ACCOUNTS.f2.id) as { failures: number } | undefined)?.failures ?? 0), 0);
  // global cap under concurrency
  const g = await setup();
  await g.shareOn();
  g.db.raw.prepare("INSERT INTO family_code_global (day, failures) VALUES (?, 195)").run(new Date(g.now()).toISOString().slice(0, 10));
  const gr = await Promise.all((["f1", "f2", "f3"] as const).flatMap((w) => Array.from({ length: 4 }, () => g.call("POST", "/v1/family/link", { code: "123456" }, w))));
  assert.equal(gr.filter((r) => r.status === 404).length, 5, "195 + 5 = 200, never above");
  assert.ok(Number((g.db.raw.prepare("SELECT failures FROM family_code_global").get() as { failures: number }).failures) >= 200);
});

// ---- AC-03: role boundaries ----------------------------------------------------------------------------------------

test("AC-03: a family session is 403 wrong_role on every member route; a member session on every family route", async () => {
  const s = await setup();
  Object.assign(s.env, {
    UPSTREAM_API_KEY: "ck-test",
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    RATE_LIMITER: { limit: async () => ({ success: true }) },
    TTS_RATE_LIMITER: { limit: async () => ({ success: true }) },
    TTS_PROVIDER: "openai",
    TTS_MODEL_ID: "gpt-4o-mini-tts",
    TTS_VOICE: "coral",
    STT_MODEL_ID: "gpt-4o-mini-transcribe",
    STT_RATE_LIMITER: { limit: async () => ({ success: true }) },
    AI: { run: async () => ({ shape: [0, 0], data: [] }) },
  } satisfies Partial<Env>);
  s.deps.rag = () => ({}) as never; // only checked for presence before authentication
  const linkId = "33333333-0000-4000-8000-000000000001";
  const memberRoutes: [string, string, unknown?][] = [
    ["POST", "/v1/chat", { request_id: TURN_A, messages: [{ role: "user", content: "x" }], stream: true }],
    ["POST", "/v1/ask", { request_id: TURN_A, question: "혈압약은 언제 먹어요?" }],
    ["POST", "/v1/checkin/reply", { request_id: TURN_A, turn_id: TURN_A, slot: "morning", local_date: TODAY, prompt: "p", reply: "r" }],
    ["POST", "/v1/speech", { text: "안녕하세요" }],
    ["POST", "/v1/transcribe", "x"],
    ["GET", "/v1/conversations"],
    ["DELETE", "/v1/conversations"],
    ["DELETE", `/v1/conversations/${TURN_A}`],
    ["POST", "/v1/sync/events", { events: [] }],
    ["GET", "/v1/sync/records"],
    ["GET", "/v1/me/conditions"],
    ["PUT", "/v1/me/conditions", { codes: [] }],
    ["GET", "/v1/family/share"],
    ["PUT", "/v1/family/share", { consent_version: SHARE_VERSION, checkin_enabled: true }],
    ["DELETE", "/v1/family/share"],
    ["POST", "/v1/family/invites"],
    ["DELETE", `/v1/family/links/${linkId}`],
    ["POST", "/v1/family/alerts", s.alertReport()],
  ];
  for (const [method, path, body] of memberRoutes) {
    const r = await s.call(method, path, body, "f1");
    assert.equal(r.status, 403, `${method} ${path}`);
    assert.deepEqual(r.body, { error: { code: "wrong_role" } }, `${method} ${path}`);
  }
  const familyRoutes: [string, string, unknown?][] = [
    ["POST", "/v1/family/link", { code: "123456" }],
    ["DELETE", `/v1/family/link/${linkId}`],
    ["GET", "/v1/family/members"],
    ["GET", feedPath(linkId)],
  ];
  for (const [method, path, body] of familyRoutes) {
    const r = await s.call(method, path, body, "m1");
    assert.equal(r.status, 403, `${method} ${path}`);
    assert.deepEqual(r.body, { error: { code: "wrong_role" } });
  }
  // nothing was written by any refused call
  for (const t of ["family_shares", "family_invites", "family_links", "family_alerts", "family_code_attempts", "conversation_turns", "user_conditions"]) {
    assert.equal(s.rows(t), 0, t);
  }
  // common routes stay open to both
  assert.equal((await s.call("GET", "/v1/me", undefined, "f1")).body.role, "family");
  assert.equal((await s.call("GET", "/v1/me", undefined, "m1")).body.role, "member");
  // a family account on an outdated family consent text: 409 on its routes (deletes still allowed)
  s.db.raw.prepare("UPDATE users SET consent_version = ? WHERE id = ?").run(MEMBER_VERSION, ACCOUNTS.f1.id);
  assert.equal((await s.call("GET", "/v1/family/members", undefined, "f1")).status, 409);
  assert.equal((await s.call("DELETE", `/v1/family/link/${linkId}`, undefined, "f1")).status, 404);
});

// ---- AC-05: the feed -----------------------------------------------------------------------------------------------

test("AC-05: the feed shows summaries and alerts in the §4.5 shape (no question topics), never symptom words or state codes", async () => {
  const s = await setup();
  const k = await key();
  const db = s.db.asD1();
  await s.shareOn("m1", true);
  // before the link: a summary exists but are not shown (scope 5.4)
  await storeCheckinSummary(db, k, ACCOUNTS.m1.id, { localDate: TODAY, slot: "morning", turnId: TURN_A, createdAt: s.now(), state: "bad" }, { summary: "연결 전 요약", symptoms: ["어지럼"] });
  s.advance(MIN);
  const linkId = await s.link("f1");
  s.advance(MIN);
  await storeCheckinSummary(db, k, ACCOUNTS.m1.id, { localDate: TODAY, slot: "night", turnId: TURN_B, createdAt: s.now(), state: "bad" }, { summary: "저녁에 머리가 조금 아프다고 하셨어요", symptoms: ["두통"] });
  s.advance(MIN);
  let r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, {
    date: TODAY,
    nickname: ACCOUNTS.m1.nick,
    // the morning summary predates the link: shown as no answer
    checkins: [
      { slot: "morning", state: "no_answer" },
      { slot: "night", state: "answered", summary: "저녁에 머리가 조금 아프다고 하셨어요" },
    ],
    checkin_enabled: true,
    alerts: [],
    unreadable: 0,
  });
  assert.deepEqual(Object.keys(r.body).sort(), ["alerts", "checkin_enabled", "checkins", "date", "nickname", "unreadable"], "no questions key");
  const text = JSON.stringify(r.body);
  for (const hidden of ["두통", "bad", "symptoms", "state\":\"bad", "연결 전", TURN_B, ACCOUNTS.m1.id]) assert.ok(!text.includes(hidden), hidden);

  // an emergency that ended the morning check-in: that slot is alert_only, and the alert is listed with its time
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A, code: "emergency_self_harm", source: "checkin_morning" }));
  r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.deepEqual(r.body.checkins[0], { slot: "morning", state: "alert_only" });
  assert.deepEqual(r.body.alerts, [{ kind: "mind", at: s.now() - MIN }]);

  // check-in turned off is reported; a day with nothing is a normal empty feed
  await s.shareOn("m1", false);
  r = await s.call("GET", feedPath(linkId, "2027-01-16"), undefined, "f1");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, {
    date: "2027-01-16",
    nickname: ACCOUNTS.m1.nick,
    checkins: [{ slot: "morning", state: "no_answer" }, { slot: "night", state: "no_answer" }],
    checkin_enabled: false,
    alerts: [],
    unreadable: 0,
  });
  // a day before the link: empty with before_link
  r = await s.call("GET", feedPath(linkId, "2027-01-14"), undefined, "f1");
  assert.equal(r.body.before_link, true);
  assert.deepEqual(r.body.alerts, []);
  // a summary that does not decrypt is skipped and counted
  s.db.raw.prepare("UPDATE checkin_summaries SET enc = ? WHERE slot = 'night'").run(new Uint8Array(40));
  r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.deepEqual([r.body.checkins[1], r.body.unreadable], [{ slot: "night", state: "no_answer" }, 1]);
  // another family's link, an unknown link and bad parameters
  await s.shareOn("m2");
  const other = await s.link("f2", "m2");
  assert.deepEqual(await s.call("GET", feedPath(other), undefined, "f1"), { status: 404, body: { error: { code: "link_gone" } } });
  assert.equal((await s.call("GET", feedPath("44444444-0000-4000-8000-000000000001"), undefined, "f1")).status, 404);
  for (const q of [`link_id=${linkId}`, `link_id=${linkId}&date=2027-02-30`, `link_id=x&date=${TODAY}`, `link_id=${linkId}&date=${TODAY}&x=1`]) {
    assert.equal((await s.call("GET", `/v1/family/feed?${q}`, undefined, "f1")).status, 400, q);
  }
});

test("AC-05/review F1: a share on an outdated consent text exposes nothing in the feed (summaries, alerts)", async () => {
  const s = await setup();
  const k = await key();
  const db = s.db.asD1();
  await s.shareOn("m1", true);
  const linkId = await s.link("f1");
  s.addToken("f1");
  s.advance(MIN);
  await storeCheckinSummary(db, k, ACCOUNTS.m1.id, { localDate: TODAY, slot: "night", turnId: TURN_B, createdAt: s.now(), state: "good" }, { summary: "저녁에 산책하셨다고 하셨어요", symptoms: [] });
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A, source: "checkin_morning" }));
  let r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.equal(r.body.checkins[1].summary, "저녁에 산책하셨다고 하셨어요", "consent valid: shown");
  // the consent text is no longer accepted: needs_reconsent, and the family sees nothing
  s.db.raw.prepare("UPDATE family_shares SET consent_version = 'old'").run();
  assert.equal((await s.call("GET", "/v1/family/share")).body.needs_reconsent, true);
  r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.alerts, []);
  assert.ok(r.body.checkins.every((c: { state: string; summary?: string }) => c.state === "no_answer" && c.summary === undefined));
  const text = JSON.stringify(r.body);
  for (const leak of ["산책", "mind", "body"]) assert.ok(!text.includes(leak), leak);
  // a link that does not exist is still link_gone
  assert.equal((await s.call("GET", feedPath("44444444-0000-4000-8000-000000000001"), undefined, "f1")).status, 404);
  // re-consent shows it again
  await s.shareOn();
  r = await s.call("GET", feedPath(linkId), undefined, "f1");
  assert.equal(r.body.checkins[1].summary, "저녁에 산책하셨다고 하셨어요");
});

test("AC-05: a second family linked later does not see what came before its own link", async () => {
  const s = await setup();
  await s.shareOn();
  const first = await s.link("f1");
  s.advance(MIN);
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A, detected_at: s.now() - 1 }));
  s.advance(MIN);
  const second = await s.link("f2");
  s.advance(MIN);
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_B, code: "emergency_self_harm", detected_at: s.now() - 1 }));
  assert.equal((await s.call("GET", feedPath(first), undefined, "f1")).body.alerts.length, 2);
  assert.equal((await s.call("GET", feedPath(second), undefined, "f2")).body.alerts.length, 1);
});

// ---- AC-06 / AC-07: alerts -------------------------------------------------------------------------------------------

test("AC-07: the device time is moved to the server clock; 30 min sent, 5 h late, 25 h recorded only", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  s.addToken("f1");
  // the device clock runs 2 h fast: only the difference sent_at - detected_at counts
  const skew = 2 * HOUR;
  const cases: [string, number, string, string, boolean | null][] = [
    [TURN_A, 30 * MIN, "notified", "sent", false],
    [TURN_B, 5 * HOUR, "notified", "late_sent", true],
    [TURN_C, 25 * HOUR, "recorded", "too_late", null],
  ];
  for (const [id, ago, status, push, late] of cases) {
    const before = s.pushFake.calls.length;
    const r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: id, code: id === TURN_B ? "emergency_self_harm" : "emergency", detected_at: s.now() + skew - ago, sent_at: s.now() + skew }));
    assert.equal(r.status, 200);
    assert.deepEqual(r.body, { status, duplicate: false, families: push === "too_late" ? [] : [ACCOUNTS.f1.nick] }, "too late: nobody was notified");
    const row = s.db.raw.prepare("SELECT detected_at, push, local_date FROM family_alerts WHERE alert_id = ?").get(id) as Record<string, unknown>;
    assert.deepEqual({ ...row }, { detected_at: s.now() - ago, push, local_date: seoulDate(s.now() - ago) });
    if (late === null) assert.equal(s.pushFake.calls.length, before, "no push after 24 h");
    else {
      assert.equal(s.pushFake.calls.length, before + 1);
      assert.equal(s.pushFake.calls.at(-1)!.late, late);
      assert.equal(s.pushFake.calls.at(-1)!.detectedAt, s.now() - ago, "the original time is carried");
    }
  }
  // invalid reports store nothing
  const bad = [
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000001", detected_at: s.now(), sent_at: s.now() - 1 }),
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000002", detected_at: s.now() - 31 * DAY }),
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000003", code: "check_failed" }),
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000004", code: "toString" }),
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000005", source: "chat" }),
    s.alertReport({ alert_id: "not-a-uuid" }),
    { ...s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000006" }), text: "죽고 싶어" },
    s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000007", detected_at: 1.5 }),
  ];
  for (const b of bad) assert.equal((await s.call("POST", "/v1/family/alerts", b)).status, 400, JSON.stringify(b));
  assert.equal(s.rows("family_alerts"), 3);
});

test("AC-06: one push per kind per hour (concurrent reports included), duplicates answer the first result", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  await s.link("f2");
  s.addToken("f1");
  s.addToken("f1", "tok-f1-ipad");
  s.addToken("f2");
  let r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body, { status: "notified", duplicate: false, families: [ACCOUNTS.f1.nick, ACCOUNTS.f2.nick] });
  assert.equal(s.pushFake.calls.length, 1);
  assert.equal(s.pushFake.calls[0].targets.length, 3, "every device of every linked family");
  assert.deepEqual({ ...(s.db.raw.prepare("SELECT push, attempts, notified FROM family_alerts").get() as object) }, { push: "sent", attempts: 1, notified: 2 });
  // the same alert again (resend, or server detection + app report of the same turn)
  r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body, { status: "notified", duplicate: true, families: [ACCOUNTS.f1.nick, ACCOUNTS.f2.nick] });
  assert.equal(s.pushFake.calls.length, 1);
  // same kind within an hour: recorded as rate_limited, answered notified, not pushed
  s.advance(30 * MIN);
  r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_B, code: "emergency_blood_overdose" }));
  assert.equal(r.body.status, "notified");
  assert.equal((s.db.raw.prepare("SELECT push FROM family_alerts WHERE alert_id = ?").get(TURN_B) as { push: string }).push, "rate_limited");
  assert.equal(s.pushFake.calls.length, 1);
  // the other kind is pushed
  r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_C, code: "emergency_self_harm" }));
  assert.equal(s.pushFake.calls.length, 2);
  assert.equal(s.pushFake.calls[1].kind, "mind");
  // more than an hour after the first detection: pushed again
  s.advance(40 * MIN);
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000001" }));
  assert.equal(s.pushFake.calls.length, 3);
  // a late-arriving report detected within an hour of a sent one is limited too (detection time decides)
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000002", detected_at: s.now() - 80 * MIN }));
  assert.equal(s.pushFake.calls.length, 3);

  // two reports at the same moment: an earlier row still `sending` wins, the later one is limited (review F6)
  const t = await setup();
  await t.shareOn();
  await t.link("f1");
  t.addToken("f1");
  t.db.raw
    .prepare("INSERT INTO family_alerts (user_id, alert_id, kind, source, detected_at, received_at, push, local_date) VALUES (?, ?, 'body', 'ask', ?, ?, 'sending', ?)")
    .run(ACCOUNTS.m1.id, TURN_A, t.now() - MIN, t.now(), TODAY);
  r = await t.call("POST", "/v1/family/alerts", t.alertReport({ alert_id: TURN_B }));
  assert.equal(r.body.status, "notified");
  assert.equal((t.db.raw.prepare("SELECT push FROM family_alerts WHERE alert_id = ?").get(TURN_B) as { push: string }).push, "rate_limited");
  assert.equal(t.pushFake.calls.length, 0);
});

test("AC-06: a failed push is retried once at once, then by the retry job (≤ 6 attempts, stale sending too, 1 h decided again)", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  s.addToken("f1");
  s.pushFake.outcomes.push("failed", "failed");
  let r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body.status, "pending");
  assert.equal(s.pushFake.calls.length, 2, "one immediate retry inside the request");
  assert.deepEqual({ ...(s.db.raw.prepare("SELECT push, attempts FROM family_alerts").get() as object) }, { push: "failed", attempts: 2 });
  // a duplicate while failed answers pending (the first result), nothing is sent from the request
  r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual([r.body.status, r.body.duplicate, s.pushFake.calls.length], ["pending", true, 2]);

  // the retry job: one try per run; still failing → attempts grow, capped at 6
  for (let i = 0; i < 4; i++) {
    s.pushFake.outcomes.push("failed");
    s.advance(5 * MIN);
    await runAlertRetry(s.env, s.deps);
    assert.equal(s.pushFake.calls.length, 3 + i);
  }
  assert.deepEqual({ ...(s.db.raw.prepare("SELECT push, attempts FROM family_alerts").get() as object) }, { push: "failed", attempts: ALERT_MAX_ATTEMPTS });
  const calls = s.pushFake.calls.length;
  s.advance(5 * MIN);
  await runAlertRetry(s.env, s.deps);
  assert.equal(s.pushFake.calls.length, calls, `no attempt past ${ALERT_MAX_ATTEMPTS}`);
  assert.equal(s.logs.at(-1)!.route, "cron:alert_retry");

  // success on retry, and a stale `sending` (Worker stopped) is picked up; a fresh one is not
  const t = await setup();
  await t.shareOn();
  await t.link("f1");
  t.addToken("f1");
  t.pushFake.outcomes.push("failed", "failed");
  await t.call("POST", "/v1/family/alerts", t.alertReport({ alert_id: TURN_A }));
  t.db.raw
    .prepare("INSERT INTO family_alerts (user_id, alert_id, kind, source, detected_at, received_at, push, local_date) VALUES (?, ?, 'mind', 'ask', ?, ?, 'sending', ?)")
    .run(ACCOUNTS.m1.id, TURN_B, t.now(), t.now(), TODAY);
  t.advance(MIN);
  await runAlertRetry(t.env, t.deps);
  const state = () => (t.db.raw.prepare("SELECT alert_id, push FROM family_alerts ORDER BY alert_id").all() as { alert_id: string; push: string }[]).map((x) => x.push);
  assert.deepEqual(state(), ["sent", "sending"], "fresh sending left alone");
  t.advance(3 * MIN);
  await runAlertRetry(t.env, t.deps);
  assert.deepEqual(state(), ["sent", "sent"]);

  // the hour is decided again on retry: a failed report whose kind was sent meanwhile is limited, not sent
  const u = await setup();
  await u.shareOn();
  await u.link("f1");
  u.addToken("f1");
  u.pushFake.outcomes.push("failed", "failed");
  await u.call("POST", "/v1/family/alerts", u.alertReport({ alert_id: TURN_A }));
  await u.call("POST", "/v1/family/alerts", u.alertReport({ alert_id: TURN_B })); // sent (the first is only failed)
  const before = u.pushFake.calls.length;
  u.advance(5 * MIN);
  await runAlertRetry(u.env, u.deps);
  assert.equal(u.pushFake.calls.length, before);
  assert.equal((u.db.raw.prepare("SELECT push FROM family_alerts WHERE alert_id = ?").get(TURN_A) as { push: string }).push, "rate_limited");
  // older than 24 h: never retried
  const v = await setup();
  await v.shareOn();
  await v.link("f1");
  v.addToken("f1");
  v.pushFake.outcomes.push("failed", "failed");
  await v.call("POST", "/v1/family/alerts", v.alertReport({ alert_id: TURN_A }));
  v.advance(DAY);
  await runAlertRetry(v.env, v.deps);
  assert.equal(v.pushFake.calls.length, 2);
});

test("AC-06/08: no linked family or sharing off → sharing_off and nothing stored; no token or no push set up → recorded", async () => {
  const s = await setup();
  let r = await s.call("POST", "/v1/family/alerts", s.alertReport());
  assert.deepEqual(r.body, { status: "sharing_off", duplicate: false, families: [] });
  await s.shareOn();
  r = await s.call("POST", "/v1/family/alerts", s.alertReport());
  assert.deepEqual(r.body.status, "sharing_off", "sharing on but nobody linked yet");
  assert.equal(s.rows("family_alerts"), 0);
  await s.link("f1");
  r = await s.call("POST", "/v1/family/alerts", s.alertReport());
  assert.deepEqual(r.body, { status: "recorded", duplicate: false, families: [] }, "the family has no device token: nobody was notified (review F4)");
  assert.equal(s.pushFake.calls.length, 0);
  // without a push sender (APNs not set up yet, T0): recorded, never "notified"
  const n = await setup({ push: false });
  await n.shareOn();
  await n.link("f1");
  n.addToken("f1");
  r = await n.call("POST", "/v1/family/alerts", n.alertReport());
  assert.equal(r.body.status, "recorded");
  assert.equal((n.db.raw.prepare("SELECT push FROM family_alerts").get() as { push: string }).push, "no_token");
  await runAlertRetry(n.env, n.deps);
  assert.equal(n.logs.at(-1)!.counts?.candidates, 0, "nothing to retry");
  // a sender that throws counts as a failed send (pending), never as notified
  const e = await setup();
  e.deps.push = { sendAlert: async () => { throw new Error("apns down"); } };
  await e.shareOn();
  await e.link("f1");
  e.addToken("f1");
  assert.equal((await e.call("POST", "/v1/family/alerts", e.alertReport())).body.status, "pending");
});

test("AC-08/review F4: families lists only the families that received the push; a duplicate answers the same", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  await s.link("f2");
  s.addToken("f1"); // f2 has no device token
  let r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body, { status: "notified", duplicate: false, families: [ACCOUNTS.f1.nick] });
  assert.equal((s.db.raw.prepare("SELECT notified FROM family_alerts").get() as { notified: number }).notified, 1);
  r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body, { status: "notified", duplicate: true, families: [ACCOUNTS.f1.nick] });
  // nothing was delivered: nobody is listed
  const n = await setup();
  await n.shareOn();
  await n.link("f1");
  n.addToken("f1");
  n.pushFake.outcomes.push("failed", "failed");
  r = await n.call("POST", "/v1/family/alerts", n.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body, { status: "pending", duplicate: false, families: [] });
});

test("AC-08/review F4: a duplicate keeps the first result even when another family registers a token later (notified_links)", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  await s.link("f2");
  s.addToken("f1");
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  s.addToken("f2");
  const r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.deepEqual(r.body.families, [ACCOUNTS.f1.nick]);
  assert.equal(JSON.parse((s.db.raw.prepare("SELECT notified_links FROM family_alerts").get() as { notified_links: string }).notified_links).length, 1);
});

test("AC-06/review F7: an outdated base consent never drops an emergency; other member routes still answer 409", async () => {
  const s = await setup();
  await s.shareOn();
  await s.link("f1");
  s.addToken("f1");
  s.db.raw.prepare("UPDATE users SET consent_version = '2025-01-01-old' WHERE id = ?").run(ACCOUNTS.m1.id);
  const r = await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A }));
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { status: "notified", duplicate: false, families: [ACCOUNTS.f1.nick] });
  assert.equal(s.rows("family_alerts"), 1);
  assert.equal((await s.call("GET", "/v1/family/share")).status, 409);
  assert.equal((await s.call("POST", "/v1/family/invites")).status, 409);
  // an outdated sharing consent still records nothing (sharing_off)
  s.db.raw.prepare("UPDATE family_shares SET consent_version = 'old'").run();
  assert.equal((await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_B }))).body.status, "sharing_off");
});

// ---- AC-09: turning off and unlinking --------------------------------------------------------------------------------

async function populated() {
  const s = await setup();
  const k = await key();
  await s.shareOn();
  const l1 = await s.link("f1");
  s.addToken("f1");
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_B }));
  s.pushFake.outcomes.push("failed", "failed");
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_C, code: "emergency_self_harm" })); // waiting for retry
  await s.invite();
  return { s, k, l1 };
}

const SHARED = ["family_alerts", "family_links", "family_invites", "family_shares"];

test("AC-09: turning sharing off deletes every shared row at once; the family sees link_gone; nothing is retried", async () => {
  const { s, l1 } = await populated();
  for (const t of SHARED) assert.ok(s.rows(t) >= 1, t);
  const r = await s.call("DELETE", "/v1/family/share");
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { active: false, needs_reconsent: false, checkin_enabled: false, families: [], invite: null });
  for (const t of SHARED) assert.equal(s.rows(t), 0, t);
  assert.equal(s.rows("push_tokens"), 0, "the family receives from nobody now: its token goes");
  assert.deepEqual(
    { ...(s.db.raw.prepare("SELECT item, version, agreed_at FROM consents WHERE item = 'family_sharing_withdrawn'").get() as object) },
    { item: "family_sharing_withdrawn", version: SHARE_VERSION, agreed_at: s.now() },
  );
  assert.deepEqual(await s.call("GET", feedPath(l1), undefined, "f1"), { status: 404, body: { error: { code: "link_gone" } } });
  assert.deepEqual((await s.call("GET", "/v1/family/members", undefined, "f1")).body, []);
  const calls = s.pushFake.calls.length;
  s.advance(5 * MIN);
  await runAlertRetry(s.env, s.deps);
  assert.equal(s.pushFake.calls.length, calls, "the pending alert went with its row");
  // turning off again is fine (always 200)
  assert.equal((await s.call("DELETE", "/v1/family/share")).status, 200);
  // turning on again starts over: nothing from before is visible
  await s.shareOn();
  const l2 = await s.link("f1");
  const feed = (await s.call("GET", feedPath(l2), undefined, "f1")).body;
  assert.deepEqual(feed.alerts, []);
});

test("AC-09: the last family leaving (either side) equals turning off; one of two leaving keeps sharing", async () => {
  for (const side of ["member", "family"] as const) {
    const { s, l1 } = await populated();
    const r = side === "member" ? await s.call("DELETE", `/v1/family/links/${l1}`) : await s.call("DELETE", `/v1/family/link/${l1}`, undefined, "f1");
    assert.equal(r.status, 200, side);
    for (const t of SHARED) assert.equal(s.rows(t), 0, `${side}: ${t}`);
    assert.equal(s.rows("push_tokens"), 0);
    assert.equal(s.rows("consents", "item = 'family_sharing_withdrawn'"), 1);
    assert.equal((await s.call("GET", feedPath(l1), undefined, "f1")).status, 404);
  }
  // two families: one leaves → only its link (and its token, as it receives from nobody else) go
  const { s, l1 } = await populated();
  const l2 = await s.link("f2");
  s.addToken("f2");
  // f1 also receives from m2, so it keeps its token
  await s.shareOn("m2");
  await s.link("f1", "m2");
  assert.equal((await s.call("DELETE", `/v1/family/links/${l2}`)).status, 200);
  assert.equal(s.rows("family_links", "user_id = ?", ACCOUNTS.m1.id), 1);
  assert.equal(s.rows("push_tokens", "user_id = ?", ACCOUNTS.f2.id), 0);
  assert.equal((await s.call("GET", feedPath(l2), undefined, "f2")).status, 404);
  assert.equal(s.rows("family_shares", "user_id = ?", ACCOUNTS.m1.id), 1, "sharing stays on");
  assert.ok(s.rows("family_alerts") > 0);
  await s.call("DELETE", `/v1/family/links/${l1}`);
  assert.equal(s.rows("push_tokens", "user_id = ?", ACCOUNTS.f1.id), 1, "f1 still receives from m2");
  // someone else's link is not found, and a family cannot remove another family's link
  await s.shareOn("m1");
  const l3 = await s.link("f3");
  assert.equal((await s.call("DELETE", `/v1/family/links/${l3}`, undefined, "m2")).status, 404);
  assert.equal((await s.call("DELETE", `/v1/family/link/${l3}`, undefined, "f1")).status, 404);
  assert.equal(s.rows("family_links", "link_id = ?", l3), 1);
});

test("AC-09: writes racing with turning off leave no row (both orders)", async () => {
  // off first, then the in-flight writes: every write is conditional on sharing inside its own INSERT
  {
    const { s, k } = await populated();
    const code = await s.invite();
    await s.call("DELETE", "/v1/family/share");
    const alert = await recordAlert(s.db.asD1(), s.deps, { userId: ACCOUNTS.m1.id, alertId: "44444444-0000-4000-8000-000000000002", code: "emergency", source: "ask", detectedAt: s.now() });
    assert.equal(alert.status, "sharing_off");
    assert.equal((await s.call("POST", "/v1/family/link", { code }, "f2")).status, 404, "the invite went with the share");
    for (const t of SHARED) assert.equal(s.rows(t), 0, t);
  }
  // the writes first, then off: off deletes them
  {
    const { s } = await populated();
    await s.call("DELETE", "/v1/family/share");
    for (const t of SHARED) assert.equal(s.rows(t), 0, t);
  }
  // a link that lands between "sharing still on" and the INSERT: the INSERT itself re-checks the share
  {
    const s = await setup();
    await s.shareOn();
    const code = await s.invite();
    s.db.raw.prepare("DELETE FROM family_shares").run(); // as if turned off right before the INSERT ran
    assert.equal((await s.call("POST", "/v1/family/link", { code }, "f1")).status, 404);
    assert.equal(s.rows("family_links"), 0);
  }
});

// ---- AC-10 / AC-13: deletion and withdrawal --------------------------------------------------------------------------

test("AC-10: deleting one conversation removes its alert even without a turn row; delete-all uses the cutoff", async () => {
  const { s } = await populated();
  // TURN_B is an alert from a device detection (no turn row)
  assert.equal((await s.call("DELETE", `/v1/conversations/${TURN_B}`)).status, 204);
  assert.equal(s.rows("family_alerts", "alert_id = ?", TURN_B), 0);
  assert.equal((await s.call("DELETE", `/v1/conversations/${TURN_B}`)).status, 404, "nothing left: 404 as before");

  // delete-all queued on the device at T: alerts detected after T stay; an alert detected before T that reached the
  // server after T goes (review F5)
  const t = await setup();
  await t.shareOn();
  await t.link("f1");
  const T = t.now();
  await t.call("POST", "/v1/family/alerts", t.alertReport({ alert_id: TURN_A, detected_at: T - MIN, sent_at: T }));
  t.advance(10 * MIN);
  // TURN_B: detected 2 min before T, arriving only now (late); TURN_C: detected 9 min after T
  await t.call("POST", "/v1/family/alerts", t.alertReport({ alert_id: TURN_B, code: "emergency_self_harm", detected_at: 1000, sent_at: 1000 + 12 * MIN }));
  await t.call("POST", "/v1/family/alerts", t.alertReport({ alert_id: TURN_C, code: "emergency_self_harm", detected_at: 1000, sent_at: 1000 + MIN }));
  // device clock: delete pressed at device 5_000 (= server T), sent now (device 5_000 + 10 min)
  const r = await t.call("DELETE", `/v1/conversations?before=5000&sent_at=${5000 + 10 * MIN}`);
  assert.equal(r.status, 204);
  const left = (table: string, col: string) => (t.db.raw.prepare(`SELECT ${col} AS id FROM ${table} ORDER BY ${col}`).all() as { id: string }[]).map((x) => x.id);
  assert.deepEqual(left("family_alerts", "alert_id"), [TURN_C]);
  assert.equal(t.logs.at(-1)!.counts?.family_deleted, 2);
  // without a cutoff: everything
  await t.call("DELETE", "/v1/conversations");
  assert.equal(t.rows("family_alerts"), 0);
});

test("AC-10: member withdrawal deletes every shared row; the family app gets link_gone and loses its token", async () => {
  const { s, l1 } = await populated();
  const r = await s.call("DELETE", "/v1/me");
  assert.equal(r.status, 200);
  for (const t of [...SHARED, "push_tokens"]) assert.equal(s.rows(t), 0, t);
  assert.deepEqual(await s.call("GET", feedPath(l1), undefined, "f1"), { status: 404, body: { error: { code: "link_gone" } } });
});

test("AC-13: family withdrawal deletes its links, tokens and attempts; a member left with no family is turned off", async () => {
  const { s } = await populated();
  s.db.raw.prepare("INSERT INTO family_code_attempts (family_id, day, failures) VALUES (?, ?, 1)").run(ACCOUNTS.f1.id, TODAY);
  // m2 shares with f1 and f2: it keeps sharing after f1 leaves
  await s.shareOn("m2");
  await s.link("f1", "m2");
  await s.link("f2", "m2");
  const r = await s.call("DELETE", "/v1/me", undefined, "f1");
  assert.equal(r.status, 200);
  assert.equal(s.rows("family_links", "family_id = ?", ACCOUNTS.f1.id), 0);
  assert.equal(s.rows("push_tokens", "user_id = ?", ACCOUNTS.f1.id), 0);
  assert.equal(s.rows("family_code_attempts", "family_id = ?", ACCOUNTS.f1.id), 0);
  assert.equal(s.rows("users", "id = ?", ACCOUNTS.f1.id), 0);
  // m1 had only f1: off (no shared rows, withdrawal recorded); the family is gone from m1's list
  for (const t of SHARED) assert.equal(s.rows(t, "user_id = ?", ACCOUNTS.m1.id), 0, t);
  assert.equal(s.rows("consents", "user_id = ? AND item = 'family_sharing_withdrawn'", ACCOUNTS.m1.id), 1);
  assert.deepEqual((await s.call("GET", "/v1/family/share")).body.families, []);
  // m2 keeps sharing with f2
  const m2 = (await s.call("GET", "/v1/family/share", undefined, "m2")).body;
  assert.equal(m2.active, true);
  assert.deepEqual(m2.families.map((f: { nickname: string }) => f.nickname), [ACCOUNTS.f2.nick]);
});

// ---- AC-11: 90 days --------------------------------------------------------------------------------------------------

test("AC-11: nothing older than 90 days is returned, and the daily job deletes it with expired invites and old counters", async () => {
  const s = await setup();
  const k = await key();
  const start = s.now();
  await s.shareOn();
  const l1 = await s.link("f1");
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_A, detected_at: start }));
  s.db.raw.prepare("INSERT INTO family_code_attempts (family_id, day, failures) VALUES (?, '2026-01-01', 3)").run(ACCOUNTS.f2.id);
  s.db.raw.prepare("INSERT INTO family_code_global (day, failures) VALUES ('2026-01-01', 3)").run();
  await s.invite();
  // day 89: still there
  s.setNow(start + 89 * DAY);
  assert.equal((await s.call("GET", feedPath(l1), undefined, "f1")).body.alerts.length, 1);
  // day 90: no longer returned even before the job runs
  s.setNow(start + FAMILY_RETENTION_MS);
  let feed = (await s.call("GET", feedPath(l1), undefined, "f1")).body;
  assert.deepEqual(feed.alerts, []);
  // a day wholly past 90 days is out of range
  assert.equal((await s.call("GET", feedPath(l1, seoulDate(start - DAY)), undefined, "f1")).body.before_link, true);
  // the job deletes alerts at or past 90 days, expired invites and counters older than two days
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_B, code: "emergency_self_harm", detected_at: s.now() - MIN }));
  await runDailyPurge(s.env, s.now, s.deps.log);
  const line = s.logs.at(-1)!;
  assert.equal(line.route, "cron:purge");
  assert.deepEqual(
    { b: line.counts!.family_alerts_deleted, c: line.counts!.family_invites_deleted, d: line.counts!.family_code_counters_deleted },
    { b: 1, c: 1, d: 2 },
  );
  assert.equal(s.rows("family_alerts"), 1, "the recent alert stays");
  assert.deepEqual(await purgeFamilyData(s.db.asD1(), s.now()), { family_alerts_deleted: 0, family_invites_deleted: 0, family_code_counters_deleted: 0 });
  feed = (await s.call("GET", feedPath(l1, seoulDate(s.now())), undefined, "f1")).body;
  assert.equal(feed.alerts.length, 1);
});

test("time: Asia/Seoul dates and day starts", () => {
  assert.equal(seoulDate(Date.parse("2027-01-14T14:59:59Z")), "2027-01-14");
  assert.equal(seoulDate(Date.parse("2027-01-14T15:00:00Z")), "2027-01-15");
  assert.equal(seoulDayStart("2027-01-15"), Date.parse("2027-01-14T15:00:00Z"));
  for (const bad of ["2027-02-30", "2027-1-15", "x", "2027-01-15T00"]) assert.equal(seoulDayStart(bad), null, bad);
});

// ---- AC-12: logs -----------------------------------------------------------------------------------------------------

test("AC-12: family route and job logs carry route, status and counts only — no codes, ids, nicknames or summaries", async () => {
  const s = await setup();
  const k = await key();
  await s.shareOn();
  const code = await s.invite();
  const linkResp = await s.call("POST", "/v1/family/link", { code }, "f1");
  const linkId = linkResp.body.link_id;
  s.addToken("f1", "apns-device-token-abcdef");
  await storeCheckinSummary(s.db.asD1(), k, ACCOUNTS.m1.id, { localDate: TODAY, slot: "morning", turnId: TURN_A, createdAt: s.now(), state: "good" }, { summary: "잘 주무셨다고 하셨어요", symptoms: ["불면"] });
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: TURN_C }));
  await s.call("GET", feedPath(linkId), undefined, "f1");
  await s.call("GET", "/v1/family/members", undefined, "f1");
  await s.call("GET", "/v1/family/share");
  await s.call("POST", "/v1/family/link", { code: "000000" }, "f2");
  s.pushFake.outcomes.push("failed", "failed");
  await s.call("POST", "/v1/family/alerts", s.alertReport({ alert_id: "44444444-0000-4000-8000-000000000001", code: "emergency_self_harm" }));
  s.advance(5 * MIN);
  await runAlertRetry(s.env, s.deps);
  await runDailyPurge(s.env, s.now, s.deps.log);
  await s.call("DELETE", `/v1/family/link/${linkId}`, undefined, "f1");
  await s.call("DELETE", "/v1/family/share");
  const logged = JSON.stringify(s.logs);
  const secrets = [
    code,
    linkId,
    TURN_A,
    TURN_B,
    TURN_C,
    "apns-device-token-abcdef",
    "잘 주무셨다고",
    "불면",
    "고혈압",
    "약물 치료",
    ...Object.values(ACCOUNTS).flatMap((a) => [a.id, a.nick]),
  ];
  for (const secret of secrets) assert.ok(!logged.includes(secret), `log has no ${secret}`);
  const routes = new Set(s.logs.map((l) => l.route));
  for (const r of ["family_share", "family_invites", "family_link", "family_alerts", "family_feed", "family_members", "cron:alert_retry", "cron:purge"]) {
    assert.ok(routes.has(r), r);
  }
  for (const l of s.logs) {
    assert.deepEqual(
      Object.keys(l).filter((x) => !["status", "latency_ms", "outcome", "credits", "upstream_status", "route", "counts"].includes(x)),
      [],
    );
  }
});
