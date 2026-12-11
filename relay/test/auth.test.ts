// Kakao login, sessions, /v1/me and withdrawal against a fake Kakao API and a node:sqlite-backed D1. No real network.

import { test } from "node:test";
import assert from "node:assert/strict";
import { FakeD1 } from "./fake-d1.ts";
import { ACCEPTED_CONSENT_VERSIONS, FAMILY_CONSENT_VERSIONS, FAMILY_REQUIRED_CONSENTS, parseLoginRequest, REQUIRED_CONSENTS, SESSION_TTL_MS } from "../src/auth.ts";
import { authenticate, handle, sha256Hex, type Deps, type Env, type LogEntry } from "../src/worker.ts";

const APP_ID = "123456";
const KAKAO_TOKEN = "kakao-access-token-AbC123xyz";
const KAKAO_ID = 4012345678;
const NICK = "김순자할머니";
const ADMIN_KEY = "kakao-admin-key-secret";
const INSTALL_TOKEN = "install-token-for-tests-0123456789";

interface Call {
  url: string;
  init: RequestInit;
}

function harness(opts: { appId?: number; tokenInfoStatus?: number; meId?: number; authLimited?: boolean; env?: Partial<Env> } = {}) {
  const db = new FakeD1();
  const calls: Call[] = [];
  const logs: LogEntry[] = [];
  const rateKeys: string[] = [];
  const authKeys: string[] = [];
  let t = 1_800_000_000_000;
  const env: Env = {
    DB: db.asD1(),
    KAKAO_APP_ID: APP_ID,
    KAKAO_ADMIN_KEY: ADMIN_KEY,
    UPSTREAM_API_KEY: "ck-test-upstream-key",
    UPSTREAM_BASE_URL: "https://upstream.example/",
    MODEL_ID: "gpt-6-luna",
    RATE_LIMITER: { async limit({ key }) { rateKeys.push(key); return { success: true }; } },
    AUTH_RATE_LIMITER: { async limit({ key }) { authKeys.push(key); return { success: !(opts.authLimited ?? false) }; } },
    ...opts.env,
  };
  const deps: Deps = {
    fetch: async (url, init) => {
      calls.push({ url, init });
      if (url === "https://kapi.kakao.com/v1/user/access_token_info") {
        if (opts.tokenInfoStatus) return new Response(`{"msg":"${KAKAO_TOKEN}"}`, { status: opts.tokenInfoStatus });
        return Response.json({ id: KAKAO_ID, expires_in: 7199, app_id: opts.appId ?? Number(APP_ID) });
      }
      if (url === "https://kapi.kakao.com/v2/user/me") {
        return Response.json({ id: opts.meId ?? KAKAO_ID, properties: { nickname: NICK }, kakao_account: { profile: { nickname: NICK } } });
      }
      if (url === "https://kapi.kakao.com/v1/user/unlink") return Response.json({ id: KAKAO_ID });
      if (url.startsWith("https://upstream.example/")) {
        return new Response('data: {"choices":[{"delta":{"content":"ok"}}]}\n\ndata: [DONE]\n\n', { status: 200 });
      }
      throw new Error(`unexpected fetch ${url}`);
    },
    now: () => t,
    log: (e) => logs.push(e),
    upstreamTimeoutMs: 30_000,
  };
  return { db, env, deps, calls, logs, rateKeys, authKeys, advance: (ms: number) => (t += ms), now: () => t };
}

function loginBody(items: string[] = [...REQUIRED_CONSENTS], extra: Record<string, unknown> = {}): string {
  return JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version: "2026-12-08-draft", items }, ...extra });
}

function req(path: string, method: string, opts: { token?: string; body?: string } = {}): Request {
  const headers: Record<string, string> = {};
  if (opts.token) headers.authorization = `Bearer ${opts.token}`;
  if (opts.body !== undefined) headers["content-type"] = "application/json";
  return new Request(`https://relay.example${path}`, { method, headers, body: opts.body });
}

async function login(h: ReturnType<typeof harness>, body = loginBody()) {
  const res = await handle(req("/v1/auth/kakao", "POST", { body }), h.env, h.deps);
  return { res, json: (await res.json()) as any };
}

function chatBody(): string {
  return JSON.stringify({
    request_id: "3f2b8a4e-6c1d-4e2f-9a7b-1c2d3e4f5a6b",
    messages: [{ role: "user", content: "혈압 목표는?" }],
    stream: true,
  });
}

test("login: verifies the Kakao token on the server, stores only member number + nickname, returns a session", async () => {
  const h = harness();
  const { res, json } = await login(h);
  assert.equal(res.status, 200);
  assert.match(json.session_token, /^[A-Za-z0-9_-]{43}$/);
  assert.equal(json.expires_at, h.now() + SESSION_TTL_MS);
  assert.deepEqual(json.user, { nickname: NICK });
  assert.deepEqual(Object.keys(json).sort(), ["account_ref", "expires_at", "role", "session_token", "user"]);
  assert.equal(json.role, "member", "no role in the body is a member login (older apps)");

  assert.deepEqual(h.calls.map((c) => c.url), ["https://kapi.kakao.com/v1/user/access_token_info", "https://kapi.kakao.com/v2/user/me"]);
  for (const c of h.calls) assert.equal((c.init.headers as Record<string, string>).authorization, `Bearer ${KAKAO_TOKEN}`);

  const user = h.db.raw.prepare("SELECT * FROM users").get() as Record<string, unknown>;
  assert.deepEqual(Object.keys(user).sort(), ["consent_version", "consented_at", "created_at", "id", "kakao_id", "nickname", "role"]);
  assert.match(String(user.id), /^[0-9a-f-]{36}$/);
  assert.equal(user.kakao_id, String(KAKAO_ID));
  assert.equal(user.nickname, NICK);
  assert.equal(user.consent_version, "2026-12-08-draft");
  assert.equal(h.db.count("consents"), 3);

  const session = h.db.raw.prepare("SELECT * FROM sessions").get() as Record<string, unknown>;
  assert.equal(session.token_sha256, await sha256Hex(json.session_token), "only the hash is stored");
  const dump = JSON.stringify(h.db.raw.prepare("SELECT * FROM sessions").all());
  assert.ok(!dump.includes(json.session_token));
  assert.ok(!JSON.stringify(h.db.raw.prepare("SELECT * FROM users").all()).includes(KAKAO_TOKEN));

  // logging in again keeps the same user id and adds a second session
  const again = await login(h);
  assert.equal(again.res.status, 200);
  assert.equal(h.db.count("users"), 1);
  assert.equal(h.db.count("sessions"), 2);
});

test("login: wrong app_id, mismatched user, rejected Kakao token -> 401 and nothing stored", async () => {
  for (const opts of [{ appId: 999 }, { meId: 1 }, { tokenInfoStatus: 401 }]) {
    const h = harness(opts);
    const { res, json } = await login(h);
    assert.equal(res.status, 401, JSON.stringify(opts));
    assert.deepEqual(json, { error: { code: "unauthorized" } });
    assert.equal(h.db.count("users"), 0);
  // the 2026-12-04 text (without the 30-day backup sentence) is no longer accepted at login (cloud-history Q6)
  const previous = JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version: "2026-12-04-draft", items: [...REQUIRED_CONSENTS] } });
  assert.equal((await login(harness(), previous)).res.status, 409);
    assert.equal(h.db.count("sessions"), 0);
  }
  const h = harness({ tokenInfoStatus: 500 });
  assert.equal((await login(h)).res.status, 502);
});

test("login: any missing required consent -> 403 consent_required before calling Kakao", async () => {
  for (const missing of REQUIRED_CONSENTS) {
    const h = harness();
    const { res, json } = await login(h, loginBody(REQUIRED_CONSENTS.filter((i) => i !== missing)));
    assert.equal(res.status, 403, missing);
    assert.deepEqual(json, { error: { code: "consent_required" } });
    assert.equal(h.calls.length, 0);
    assert.equal(h.db.count("users"), 0);
  }
});

test("login is one transaction: a D1 failure at any point of the batch stores nothing and answers 503", async () => {
  // 1 users upsert + 3 consents + expired-session cleanup + session insert = 6 statements
  for (const failAfter of [0, 1, 3, 4, 5]) {
    const h = harness();
    h.db.failBatchAfter = failAfter;
    const { res, json } = await login(h);
    assert.equal(res.status, 503, `failAfter ${failAfter}`);
    assert.deepEqual(json, { error: { code: "upstream_error" } });
    assert.deepEqual(
      [h.db.count("users"), h.db.count("consents"), h.db.count("sessions")],
      [0, 0, 0],
      `failAfter ${failAfter}: no users row without its consents and session`,
    );
  }
  // an existing user keeps exactly their old rows when a re-login fails
  const h = harness();
  await login(h);
  h.db.failBatchAfter = 5;
  assert.equal((await login(h)).res.status, 503);
  assert.deepEqual([h.db.count("users"), h.db.count("consents"), h.db.count("sessions")], [1, 3, 1]);
});

test("login: consent version must be one the server accepts (default list or ACCEPTED_CONSENT_VERSIONS)", async () => {
  const old = JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version: "2025-01-01", items: [...REQUIRED_CONSENTS] } });
  let h = harness();
  const { res, json } = await login(h, old);
  assert.equal(res.status, 409, "an outdated consent text is not a missing item: the app asks for an update");
  assert.deepEqual(json, { error: { code: "consent_version_outdated" } });
  assert.equal(h.calls.length, 0, "rejected before calling Kakao");
  assert.equal(h.db.count("users"), 0);

  h = harness({ env: { ACCEPTED_CONSENT_VERSIONS: "2025-01-01, 2026-12-20" } });
  assert.equal((await login(h, old)).res.status, 200);
  assert.equal((await login(h)).res.status, 409, "the env list replaces the default");

  // a missing item is still consent_required, whatever the version
  const oldAndMissing = JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version: "2024-01-01", items: ["account"] } });
  assert.deepEqual((await login(harness(), oldAndMissing)).json, { error: { code: "consent_required" } });
});

test("login: a declared body over 4 KB is rejected before the body is read", async () => {
  const h = harness();
  const r = new Request("https://relay.example/v1/auth/kakao", {
    method: "POST",
    headers: { "content-type": "application/json", "content-length": "4097" },
    body: loginBody(),
  });
  let read = false;
  const text = r.text.bind(r);
  r.text = async () => { read = true; return text(); };
  const res = await handle(r, h.env, h.deps);
  assert.equal(res.status, 400);
  assert.equal(read, false);
  assert.equal(h.calls.length, 0);
});

test("auth routes answer 503 (not 500) when D1 fails, so the app keeps the session", async () => {
  const h = harness();
  const { json } = await login(h);
  h.db.failing = true;
  for (const [path, method] of [["/v1/me", "GET"], ["/v1/me", "DELETE"], ["/v1/auth/logout", "POST"]] as const) {
    const res = await handle(req(path, method, { token: json.session_token }), h.env, h.deps);
    assert.equal(res.status, 503, `${method} ${path}`);
  }
});

test("login: rate-limited per client IP (hashed) before calling Kakao; missing limiter fails closed", async () => {
  let h = harness();
  const res = await handle(
    new Request("https://relay.example/v1/auth/kakao", {
      method: "POST",
      headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.7" },
      body: loginBody(),
    }),
    h.env,
    h.deps,
  );
  assert.equal(res.status, 200);
  assert.deepEqual(h.authKeys, [await sha256Hex("ip:203.0.113.7")]);
  assert.deepEqual(h.rateKeys, [], "login does not use the per-user chat limiter");
  assert.ok(!JSON.stringify(h.logs).includes("203.0.113.7"));

  h = harness({ authLimited: true });
  const limited = await login(h);
  assert.equal(limited.res.status, 429);
  assert.deepEqual(limited.json, { error: { code: "rate_limited" } });
  assert.equal(h.calls.length, 0);
  assert.equal(h.db.count("users"), 0);

  h = harness({ env: { AUTH_RATE_LIMITER: undefined } });
  assert.equal((await login(h)).res.status, 503);
});

test("login: body is strict; missing app id or DB fails closed", async () => {
  assert.ok(parseLoginRequest(loginBody()));
  assert.equal(parseLoginRequest(loginBody(undefined, { user_id: "x" })), null);
  assert.equal(parseLoginRequest(loginBody([...REQUIRED_CONSENTS, "marketing"])), null);
  assert.equal(parseLoginRequest(JSON.stringify({ kakao_access_token: KAKAO_TOKEN })), null);
  let h = harness();
  assert.equal((await login(h, loginBody(undefined, { extra: 1 }))).res.status, 400);
  h = harness({ env: { KAKAO_APP_ID: "" } });
  assert.equal((await login(h)).res.status, 503);
  h = harness({ env: { DB: undefined } });
  assert.equal((await login(h)).res.status, 503);
  h = harness();
  assert.equal((await handle(req("/v1/auth/kakao", "GET"), h.env, h.deps)).status, 405);
});

test("authenticate: live session -> user id and sha256(user id) rate key; expired session -> null", async () => {
  const h = harness();
  const { json } = await login(h);
  const userId = String((h.db.raw.prepare("SELECT id FROM users").get() as { id: string }).id);
  const r = req("/v1/chat", "POST", { token: json.session_token });
  assert.deepEqual(await authenticate(r, h.env, h.now()), { userId, rateKey: await sha256Hex(userId), role: "member" });
  assert.equal(await authenticate(req("/v1/chat", "POST", { token: "A".repeat(43) }), h.env, h.now()), null);

  h.advance(SESSION_TTL_MS);
  assert.equal(await authenticate(r, h.env, h.now()), null, "expired exactly at expires_at");
  const me = await handle(req("/v1/me", "GET", { token: json.session_token }), h.env, h.deps);
  assert.equal(me.status, 401);
});

test("/v1/chat: accepts a session token, rate-limits per user; install token only with ALLOW_INSTALL_TOKEN=1", async () => {
  const h = harness({ env: { APP_TOKEN_SHA256: await sha256Hex(INSTALL_TOKEN) } });
  const { json } = await login(h);
  const userId = String((h.db.raw.prepare("SELECT id FROM users").get() as { id: string }).id);
  const chat = (token: string) => new Request("https://relay.example/v1/chat", {
    method: "POST",
    headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
    body: chatBody(),
  });

  let res = await handle(chat(json.session_token), h.env, h.deps);
  assert.equal(res.status, 200);
  await res.text();
  assert.deepEqual(h.rateKeys, [await sha256Hex(userId)]);
  const upstream = h.calls.find((c) => c.url.startsWith("https://upstream.example/"))!;
  const sent = String(upstream.init.body) + JSON.stringify(upstream.init.headers);
  for (const s of [json.session_token, userId, String(KAKAO_ID), NICK]) assert.ok(!sent.includes(s), "nothing identifying goes upstream");

  res = await handle(chat(INSTALL_TOKEN), h.env, h.deps);
  assert.equal(res.status, 401, "install token is off by default");
  res = await handle(chat(INSTALL_TOKEN), { ...h.env, ALLOW_INSTALL_TOKEN: "1" }, h.deps);
  assert.equal(res.status, 200);
  await res.text();
  assert.equal(h.rateKeys.at(-1), await sha256Hex(INSTALL_TOKEN));

  // a DB outage fails closed (503), it does not look like a logout (401)
  h.db.failing = true;
  res = await handle(chat(json.session_token), h.env, h.deps);
  assert.equal(res.status, 503);
});

test("/v1/speech: accepts a session token", async () => {
  const h = harness({ env: { TTS_MODEL_ID: "gpt-4o-mini-tts", TTS_VOICE: "coral", TTS_RATE_LIMITER: { async limit() { return { success: true }; } } } });
  const { json } = await login(h);
  h.deps.fetch = async () => new Response(new Uint8Array([0x49, 0x44, 0x33]), { status: 200 });
  const res = await handle(
    new Request("https://relay.example/v1/speech", {
      method: "POST",
      headers: { authorization: `Bearer ${json.session_token}`, "content-type": "application/json" },
      body: JSON.stringify({ text: "안녕하세요." }),
    }),
    h.env,
    h.deps,
  );
  assert.equal(res.status, 200);
});

test("GET /v1/me returns nickname and consents; logout deletes only the current session", async () => {
  const h = harness();
  const a = (await login(h)).json.session_token;
  const b = (await login(h)).json.session_token;
  const me = await handle(req("/v1/me", "GET", { token: a }), h.env, h.deps);
  assert.equal(me.status, 200);
  const body = (await me.json()) as any;
  assert.equal(body.nickname, NICK);
  assert.deepEqual(body.consents.map((c: any) => c.item).sort(), [...REQUIRED_CONSENTS].sort());
  assert.ok(body.consents.every((c: any) => c.version === "2026-12-08-draft" && typeof c.agreed_at === "number"));
  assert.deepEqual(Object.keys(body).sort(), ["account_ref", "consents", "nickname", "role"]);
  const userId = String((h.db.raw.prepare("SELECT id FROM users").get() as { id: string }).id);
  assert.match(body.account_ref, /^[0-9a-f]{64}$/);
  assert.notEqual(body.account_ref, await sha256Hex(userId), "domain-separated: not the rate-limit key");
  const again = (await (await handle(req("/v1/me", "GET", { token: b }), h.env, h.deps)).json()) as any;
  assert.equal(again.account_ref, body.account_ref, "stable across sessions of the same account");
  assert.equal((await login(h)).json.account_ref, body.account_ref, "login returns the same reference as GET /v1/me");

  const out = await handle(req("/v1/auth/logout", "POST", { token: a }), h.env, h.deps);
  assert.equal(out.status, 200);
  assert.equal((await handle(req("/v1/me", "GET", { token: a }), h.env, h.deps)).status, 401);
  assert.equal((await handle(req("/v1/me", "GET", { token: b }), h.env, h.deps)).status, 200);
  assert.equal((await handle(req("/v1/auth/logout", "POST"), h.env, h.deps)).status, 401);
});

test("DELETE /v1/me deletes every row of the user and unlinks Kakao with the admin key", async () => {
  const h = harness();
  const token = (await login(h)).json.session_token;
  await login(h);
  // another user's data must survive
  h.db.raw.prepare("INSERT INTO users (id, kakao_id, nickname, created_at) VALUES ('other', '1', 'x', 0)").run();
  h.db.raw.prepare("INSERT INTO sessions (token_sha256, user_id, created_at, expires_at) VALUES ('h', 'other', 0, 9e15)").run();

  const res = await handle(req("/v1/me", "DELETE", { token }), h.env, h.deps);
  assert.equal(res.status, 200);
  assert.deepEqual(await res.json(), { deleted: true, kakao_unlinked: true });
  assert.equal(h.db.count("users"), 1);
  assert.equal(h.db.count("consents"), 0);
  assert.equal(h.db.count("sessions"), 1);
  assert.equal((h.db.raw.prepare("SELECT id FROM users").get() as { id: string }).id, "other");

  const unlink = h.calls.at(-1)!;
  assert.equal(unlink.url, "https://kapi.kakao.com/v1/user/unlink");
  assert.equal(unlink.init.method, "POST");
  const headers = unlink.init.headers as Record<string, string>;
  assert.equal(headers.authorization, `KakaoAK ${ADMIN_KEY}`);
  assert.match(headers["content-type"], /^application\/x-www-form-urlencoded/);
  assert.equal(String(unlink.init.body), `target_id_type=user_id&target_id=${KAKAO_ID}`);

  assert.equal((await handle(req("/v1/me", "GET", { token }), h.env, h.deps)).status, 401);
});

test("DELETE /v1/me without the admin key still deletes data and reports kakao_unlinked:false", async () => {
  const h = harness({ env: { KAKAO_ADMIN_KEY: undefined } });
  const token = (await login(h)).json.session_token;
  const before = h.calls.length;
  const res = await handle(req("/v1/me", "DELETE", { token }), h.env, h.deps);
  assert.deepEqual(await res.json(), { deleted: true, kakao_unlinked: false });
  assert.equal(h.calls.length, before, "no unlink call without the key");
  assert.equal(h.db.count("users") + h.db.count("sessions") + h.db.count("consents"), 0);
});

test("logs never carry the Kakao token, session token, admin key, kakao_id, user id or nickname", async () => {
  const h = harness();
  const token = (await login(h)).json.session_token;
  await handle(req("/v1/me", "GET", { token }), h.env, h.deps);
  const userId = String((h.db.raw.prepare("SELECT id FROM users").get() as { id: string }).id);
  await handle(req("/v1/me", "DELETE", { token }), h.env, h.deps);
  await login(harness({ appId: 1 }));
  assert.ok(h.logs.length >= 3);
  for (const e of h.logs) assert.deepEqual(Object.keys(e).sort(), ["credits", "latency_ms", "outcome", "status", "upstream_status"]);
  const dumped = JSON.stringify(h.logs);
  for (const s of [KAKAO_TOKEN, token, ADMIN_KEY, String(KAKAO_ID), userId, NICK, await sha256Hex(token)]) {
    assert.ok(!dumped.includes(s), s);
  }
});

// ---- family sharing: roles (harness/02-architecture/family-sharing-2026-12-11/design.md §4.2, AC-03) -----------------

function familyLoginBody(items: string[] = [...FAMILY_REQUIRED_CONSENTS], version = FAMILY_CONSENT_VERSIONS[0]): string {
  return JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version, items }, role: "family" });
}

test("family login: role family with the family_account consent and a family version; /v1/me says the role", async () => {
  const h = harness();
  const { res, json } = await login(h, familyLoginBody());
  assert.equal(res.status, 200);
  assert.equal(json.role, "family");
  const user = h.db.raw.prepare("SELECT role, consent_version FROM users").get() as { role: string; consent_version: string };
  assert.deepEqual({ ...user }, { role: "family", consent_version: FAMILY_CONSENT_VERSIONS[0] });
  assert.deepEqual(
    (h.db.raw.prepare("SELECT item, version FROM consents").all() as { item: string; version: string }[]).map((r) => ({ ...r })),
    [{ item: "family_account", version: FAMILY_CONSENT_VERSIONS[0] }],
  );
  const me = await handle(req("/v1/me", "GET", { token: json.session_token }), h.env, h.deps);
  assert.equal(((await me.json()) as { role: string }).role, "family");
  assert.deepEqual(await authenticate(req("/v1/chat", "POST", { token: json.session_token }), h.env, h.now()), "wrong_role");
});

test("family login: member items, a member version, a missing item or an unknown role are refused before Kakao", async () => {
  const cases: [string, number][] = [
    [familyLoginBody([...REQUIRED_CONSENTS]), 400], // member items are unknown for a family account
    [familyLoginBody([...FAMILY_REQUIRED_CONSENTS, "account"]), 400],
    [familyLoginBody([]), 403],
    [familyLoginBody(undefined, "2026-12-08-draft"), 409], // a member text is not a family text
    [loginBody(["family_account"]), 400], // a member login cannot agree to the family item
    [loginBody(undefined, { role: "guardian" }), 400],
    [loginBody(undefined, { role: null }), 400],
  ];
  for (const [body, status] of cases) {
    const h = harness();
    const { res } = await login(h, body);
    assert.equal(res.status, status, body);
    assert.equal(h.calls.length, 0, "Kakao not called");
    assert.equal(h.db.count("users"), 0);
  }
  // a family version is never accepted for a member, even through the env override list being unrelated
  assert.ok(FAMILY_CONSENT_VERSIONS.every((v) => !ACCEPTED_CONSENT_VERSIONS.includes(v)));
  const m = harness();
  assert.equal((await login(m, JSON.stringify({ kakao_access_token: KAKAO_TOKEN, consents: { version: FAMILY_CONSENT_VERSIONS[0], items: [...REQUIRED_CONSENTS] } }))).res.status, 409);
  assert.equal(m.db.count("users"), 0);
});

test("role conflict: a Kakao account signed up as one role is 409 role_conflict as the other, and nothing changes", async () => {
  // member first, then family
  let h = harness();
  const first = await login(h);
  assert.equal(first.res.status, 200);
  const before = JSON.stringify([h.db.raw.prepare("SELECT * FROM users").all(), h.db.raw.prepare("SELECT * FROM consents").all()]);
  const sessions = h.db.count("sessions");
  const conflict = await login(h, familyLoginBody());
  assert.equal(conflict.res.status, 409);
  assert.deepEqual(conflict.json, { error: { code: "role_conflict" } });
  assert.equal(JSON.stringify([h.db.raw.prepare("SELECT * FROM users").all(), h.db.raw.prepare("SELECT * FROM consents").all()]), before);
  assert.equal(h.db.count("sessions"), sessions, "no session for the other role");
  assert.equal(h.logs.at(-1)!.outcome, "role_conflict");
  // family first, then member
  h = harness();
  assert.equal((await login(h, familyLoginBody())).res.status, 200);
  const back = await login(h);
  assert.equal(back.res.status, 409);
  assert.equal((h.db.raw.prepare("SELECT role FROM users").get() as { role: string }).role, "family");
  assert.equal(h.db.count("sessions"), 1);
});
