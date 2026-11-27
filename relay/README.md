# carefull-relay (M3b)

Cloudflare Worker between the app and ChatKHU (spec `docs/voice-qa-pipeline-spec.md` §7.4, §7.5).
**Not deployed. No real ChatKHU call has been made.** Both wait for 현's approval.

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
Deploy/dev need `wrangler` (not installed here) and the secrets listed in `wrangler.toml`.

## Open before the first real call (§7.5)
- 현 issues the key and approves; put it with `wrangler secret put CHATKHU_API_KEY` (dev: `.dev.vars`).
- Confirm the Base URL shown with the key, whether `gpt-5.6-luna` accepts `reasoning_effort` (set `REASONING_EFFORT=""` if not),
  the exact trailer field name for `credits`, and whether org PII masking alters our de-identified text.
