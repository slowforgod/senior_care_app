// A D1 (node:sqlite FakeD1 with the real migrations) holding one user and one live session, for route tests that
// authenticate with a session token instead of the legacy install token.

import { FakeD1 } from "./fake-d1.ts";
import { sha256Hex } from "../src/worker.ts";
import { ACCEPTED_CONSENT_VERSIONS } from "../src/auth.ts";

/** Same shape as a real session token (43 base64url characters). */
export const SESSION_TOKEN = "SessionTokenForRouteTests_0123456789-abcdef";
export const SESSION_USER_ID = "7d4f1c2a-0b3e-4c5d-8e9f-0a1b2c3d4e5f";

export async function sessionDb(opts: { expiresAt?: number } = {}): Promise<FakeD1> {
  if (!/^[A-Za-z0-9_-]{43}$/.test(SESSION_TOKEN)) throw new Error("fixture token shape");
  const db = new FakeD1();
  db.raw
    .prepare("INSERT INTO users (id, kakao_id, nickname, created_at, consent_version) VALUES (?, ?, ?, ?, ?)")
    .run(SESSION_USER_ID, "4012345678", "김순자", 0, ACCEPTED_CONSENT_VERSIONS[0]);
  db.raw
    .prepare("INSERT INTO sessions (token_sha256, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)")
    .run(await sha256Hex(SESSION_TOKEN), SESSION_USER_ID, 0, opts.expiresAt ?? 4_000_000_000_000);
  return db;
}
