// Application-level encryption of health content at rest (MVP §7.1; cloud-history design §3).
//
// AES-256-GCM (WebCrypto). Key: derived with HKDF-SHA-256 (empty salt, info ENCRYPTION_INFO) from the Worker secret
// HEALTH_DATA_KEY (base64 of 32 bytes); HEALTH_DATA_KEY_VERSION (a positive integer) is stored next to each row as
// key_version. The secret itself is only HKDF input, never a key (cloud-history review F11: strict key separation;
// changed before anything was deployed, so no stored row needed re-encryption). Without a valid key every caller fails closed: nothing
// is written in plaintext and nothing is read.
//
// Envelope: format byte (1) | 12 random IV bytes | ciphertext + 16-byte tag. The AAD binds a blob to its purpose,
// user and row ("carefull:v1:<purpose>:<user_id>:<row>"), so a blob copied to another user or row does not decrypt.
// The key never appears in a log line, an error or a response.
//
// Receipt fingerprints (sync.ts) are a keyed MAC, never a plain hash of health content: HMAC-SHA-256 under a key derived
// from the same secret with HKDF-SHA-256 and its own label (FINGERPRINT_INFO, distinct from ENCRYPTION_INFO), so without the secret a stored
// fingerprint cannot be checked against guessed contents (cloud-history review F1).
//
// Key rotation is not implemented: only the configured HEALTH_DATA_KEY_VERSION decrypts. A row under another version is
// unreadable (callers skip and count it). Changing the key or the version needs a re-encryption migration first.

import type { Env } from "./worker.ts";

const ENVELOPE_FORMAT = 1;
const IV_BYTES = 12;
export const FINGERPRINT_INFO = "carefull:v1:fingerprint";
export const ENCRYPTION_INFO = "carefull:v1:encryption";

export interface HealthKey {
  version: number;
  /** AES-256-GCM key derived from the secret (HKDF, info ENCRYPTION_INFO). */
  key: CryptoKey;
  /** HMAC-SHA-256 key for receipt fingerprints, derived from the secret (HKDF, info FINGERPRINT_INFO). */
  fingerprintKey: CryptoKey;
}

const cache = new Map<string, Promise<HealthKey | null>>();

/** The configured key, or null when the secret is missing or malformed (callers then fail closed). */
export function healthKey(env: Pick<Env, "HEALTH_DATA_KEY" | "HEALTH_DATA_KEY_VERSION">): Promise<HealthKey | null> {
  const raw = env.HEALTH_DATA_KEY ?? "";
  const versionText = (env.HEALTH_DATA_KEY_VERSION ?? "").trim();
  const id = `${versionText}\u0000${raw}`;
  let found = cache.get(id);
  if (found === undefined) {
    found = importKey(raw, versionText);
    cache.set(id, found);
  }
  return found;
}

async function importKey(raw: string, versionText: string): Promise<HealthKey | null> {
  if (!/^[1-9][0-9]{0,8}$/.test(versionText)) return null;
  let bytes: Uint8Array;
  try {
    const bin = atob(raw.trim());
    bytes = Uint8Array.from(bin, (c) => c.charCodeAt(0));
  } catch {
    return null;
  }
  if (bytes.length !== 32) return null;
  try {
    const ikm = await crypto.subtle.importKey("raw", bytes, "HKDF", false, ["deriveKey"]);
    const hkdf = (info: string) => ({ name: "HKDF", hash: "SHA-256", salt: new Uint8Array(0), info: new TextEncoder().encode(info) });
    const key = await crypto.subtle.deriveKey(hkdf(ENCRYPTION_INFO), ikm, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
    const fingerprintKey = await crypto.subtle.deriveKey(hkdf(FINGERPRINT_INFO), ikm, { name: "HMAC", hash: "SHA-256", length: 256 }, false, ["sign"]);
    return { version: Number(versionText), key, fingerprintKey };
  } catch {
    return null;
  }
}

export function aad(purpose: string, userId: string, row: string): Uint8Array {
  return new TextEncoder().encode(`carefull:v1:${purpose}:${userId}:${row}`);
}

export async function seal(key: HealthKey, additional: Uint8Array, plaintext: string): Promise<Uint8Array> {
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const sealed = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: additional }, key.key, new TextEncoder().encode(plaintext)),
  );
  const out = new Uint8Array(1 + IV_BYTES + sealed.length);
  out[0] = ENVELOPE_FORMAT;
  out.set(iv, 1);
  out.set(sealed, 1 + IV_BYTES);
  return out;
}

/** Lowercase hex HMAC-SHA-256 of [text] under the derived fingerprint key. */
export async function mac(key: HealthKey, text: string): Promise<string> {
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key.fingerprintKey, new TextEncoder().encode(text)));
  return Array.from(sig, (b) => b.toString(16).padStart(2, "0")).join("");
}

/** D1 binds a BLOB from an ArrayBuffer. */
export function blobParam(bytes: Uint8Array): ArrayBuffer {
  return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;
}

/** D1 may return a BLOB column as an ArrayBuffer, a typed array or an array of byte numbers. */
function blobBytes(blob: unknown): Uint8Array {
  if (blob instanceof Uint8Array) return blob;
  if (blob instanceof ArrayBuffer) return new Uint8Array(blob);
  if (ArrayBuffer.isView(blob)) return new Uint8Array(blob.buffer, blob.byteOffset, blob.byteLength);
  if (Array.isArray(blob) && blob.every((b) => Number.isInteger(b) && b >= 0 && b <= 255)) return Uint8Array.from(blob as number[]);
  throw new Error("envelope_invalid");
}

/**
 * Decrypts an envelope written under [keyVersion]. Throws when the version is not the configured one (rotation is not
 * implemented), the format is unknown, or the tag/AAD does not match (another user, row or table). The error carries
 * no content.
 */
export async function open(key: HealthKey, keyVersion: number, additional: Uint8Array, blob: unknown): Promise<string> {
  if (keyVersion !== key.version) throw new Error("key_version_unknown");
  const bytes = blobBytes(blob);
  if (bytes.length < 1 + IV_BYTES + 16 || bytes[0] !== ENVELOPE_FORMAT) throw new Error("envelope_invalid");
  let plain: ArrayBuffer;
  try {
    plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: bytes.slice(1, 1 + IV_BYTES), additionalData: additional },
      key.key,
      bytes.slice(1 + IV_BYTES),
    );
  } catch {
    throw new Error("decrypt_failed");
  }
  return new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(plain);
}
