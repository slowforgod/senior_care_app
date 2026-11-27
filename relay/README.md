# carefull-relay (M3b)

Cloudflare Worker between the app and ChatKHU (spec `docs/voice-qa-pipeline-spec.md` §7.4, §7.5).
**Not deployed** (needs 현's approval). One real ChatKHU call was made locally on 2026-11-27 with 현's approval (below).

## Contract (app side)
`POST /v1/chat`, `Authorization: Bearer <install token>`, JSON `{"request_id","messages","stream":true}` and no other key.

- Rejected before any upstream call, as HTTP status + `{"error":{"code"}}`: 401 `unauthorized`, 429 `rate_limited`
  (per install token, `[[ratelimits]]`), 400 `bad_request`, 503 when a secret or the limiter binding is missing.
- Otherwise 200 `text/event-stream`: `data: {"delta":…}` … then exactly one `{"done":true,"usage":{"credits":…}}` or
  `{"error":{"code":"upstream_timeout|rate_limited|bad_request|upstream_error"}}`. Upstream HTTP errors also arrive this way.

## Privacy
One log line per request (`LogEntry`: status, latency, outcome, credits). No bodies, keys, tokens or request ids;
the upstream error body is discarded unread; `request_id`/token are not forwarded. Checked by `test/relay.test.ts`.

## Commands
```
npm install         # dev deps only: typescript, workers types, node types
npm test            # node:test with a fake upstream (Node >= 23.6, type stripping)
npm run typecheck
```
`npx wrangler dev --local --port 8787 --ip 127.0.0.1` runs it on this Mac with secrets from `.dev.vars` (git-ignored). Deploy needs 현's approval.

## First real call (2026-11-27, local `wrangler dev`, not deployed)
One synthetic question ("고혈압 목표 혈압은 얼마예요?", no personal data) with one fixture chunk and the system prompt draft.
- HTTP 200, first byte 0.18 s, whole answer 1.6 s. `reasoning_effort: "low"` accepted by `gpt-5.6-luna` (no 400).
- Relay log had only `{"status":200,"latency_ms":1449,"outcome":"done","credits":null}`: no bodies.
- `credits` came back null: the trailer field is not top-level `credits`, or it was absent. Needs a look at the raw trailer.
- The model wrote `"id":"kdca:6765#1"` (string) instead of `"ids":[…]`, put two sentences on one line and used formal
  "~입니다". The app's parser rejects that line, so the whole answer would have shown `ANSWER_BLOCKED`. The prompt draft
  was updated (format examples, one sentence per line, "~해요" tone); it has not been re-run against the real model.
- `.dev.vars` was deleted after the call.

## Still open (§7.5)
- Deploy: `wrangler secret put CHATKHU_API_KEY` / `APP_TOKEN_SHA256`, after 현 approves.
- Re-run the updated prompt against the real model; find the `credits` trailer field; check whether org PII masking alters
  our de-identified text.
