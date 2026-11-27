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

## Real-model rounds (2026-11-27, 현: "통과할 때까지")
`eval/real_eval.py` + `eval/cases.json`: 6 synthetic questions (definition, salt, exercise, why treat, no source,
dose refusal) with real KDCA chunks chosen by hand (M1 retriever not merged yet), judged by a Python mirror of the
app's S12 checks. Answers are kept in `eval/recorded-2026-11-27/`; the app's own checker replays all of them in
`composeApp/src/iosTest/.../RealAnswerReplayTest.kt`.

| round | prompt | result | failure → fix |
|---|---|---|---|
| r0 (1 call) | spec §7.2 draft | blocked | `"id"` not `"ids"`, two sentences per line, "~입니다" → format examples, one sentence per line, "~해요" tone |
| r1 | + format examples | 6/6 | |
| r2 | same | 5/6 | dose question: `refuse` line with no newline and no `end` → refusal example (two lines) in rule 3; parser honours a complete trailing `refuse` line (a refusal only replaces text with a fixed notice) |
| r3 | same | stopped | our own 10/min limiter returned 429 (expected) |
| r4–r6 | + refusal example | 18/18 | |

Latency (relay log): 1.0–4.4 s per whole answer. `credits` was null in every call.
Not caught by the mechanical checks (residual risk, needs human review): a `sourced` sentence can carry advice that is
not in the chunk (e.g. r5 q5 "화면이 크고 조작이 쉬운 제품" labelled as KDCA); a `general` sentence sometimes lacks the
"이건 AI의 일반적인 설명인데요," preface (spec §9 has the app add it, M6).

## Still open (§7.5)
- Deploy: `wrangler secret put CHATKHU_API_KEY` / `APP_TOKEN_SHA256`, after 현 approves.
- Re-run the updated prompt against the real model; find the `credits` trailer field; check whether org PII masking alters
  our de-identified text.
