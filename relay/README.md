# carefull-relay (M3b)

Cloudflare Worker between the app and the OpenAI Chat Completions API (spec `docs/voice-qa-pipeline-spec.md` §7.4, §7.5).
Deployed with 현's approval on 2026-11-29: `https://carefull-relay.carefull-relay.workers.dev` (Cloudflare free tier).

## Contract (app side)
`POST /v1/chat`, `Authorization: Bearer <install token>`, JSON `{"request_id","messages","stream":true}` and no other key.

- Rejected before any upstream call, as HTTP status + `{"error":{"code"}}`: 401 `unauthorized`, 429 `rate_limited`
  (per install token, `[[ratelimits]]`), 400 `bad_request`, 503 when a secret or the limiter binding is missing.
- Otherwise 200 `text/event-stream`: `data: {"delta":…}` … then exactly one `{"done":true,"usage":{"credits":…}}` or
  `{"error":{"code":"upstream_timeout|rate_limited|bad_request|upstream_error"}}`. Upstream HTTP errors also arrive this way.
  `credits` is always null with OpenAI; the field is kept so the app contract does not change.

## Speech (answer read-aloud, 2026-12-03)
`POST /v1/speech`, same bearer token, JSON `{"text": "<one answer sentence, 1-600 chars>"}` and no other key → `200 audio/mpeg`
or `{"error":{"code"}}`. Upstream OpenAI `/v1/audio/speech` with `TTS_MODEL_ID`, `TTS_VOICE`, `TTS_INSTRUCTIONS`
(wrangler.toml vars). Own per-token limit `TTS_RATE_LIMITER` (60/min). Same no-body-logging rule.

## Upstream
- `UPSTREAM_BASE_URL` (`https://api.openai.com`) + `/v1/chat/completions`, `MODEL_ID` (`gpt-6-luna`), `REASONING_EFFORT`
  (`low`) are `[vars]` in `wrangler.toml`.
- Secrets (never in git): `UPSTREAM_API_KEY` (OpenAI key, `.env` `carefull_OPEN_API`) and `APP_TOKEN_SHA256`
  (sha256 hex of the install token, `.env` `carefull_RELAY_TOKEN`). Set with `npx wrangler secret put <NAME>`.

## Privacy
One log line per request (`LogEntry`: status, latency, outcome, credits, upstream HTTP status). No bodies, keys, tokens
or request ids; the upstream error body is discarded unread; `request_id`/token are not forwarded. Checked by
`test/relay.test.ts`.

## Commands
```
npm install         # dev deps only: typescript, workers types, node types, wrangler
npm test            # node:test with a fake upstream (Node >= 23.6, type stripping)
npm run typecheck
npx wrangler deploy # needs `npx wrangler login` (현's Cloudflare account)
```
`npx wrangler dev --local --port 8787 --ip 127.0.0.1` runs it on this Mac with secrets from `.dev.vars` (git-ignored;
see `.dev.vars.example`). Delete `.dev.vars` afterwards.

## Real-model check (2026-11-30, `gpt-6-luna`)
`eval/real_eval.py` + `eval/cases.json`: 6 synthetic questions (definition, salt, exercise, why treat, no source,
dose refusal) with real KDCA chunks, judged by a Python mirror of the app's S12 checks. Two rounds through a local relay,
12/12 passed, 0.9–3 s per answer. Answers are kept in `eval/recorded-2026-11-30-gpt6luna/`; the app's own checker
replays them in `composeApp/src/iosTest/.../RealAnswerReplayTest.kt`.

Not caught by the mechanical checks (residual risk, needs human review): a `sourced` sentence can carry advice that is
not in the chunk; a `general` sentence may lack the "이건 AI의 일반적인 설명인데요," preface (spec §9 has the app add it).

## Text rules and output checks on the server (branch cloud-rag, 2026-12-04)
MVP §6.9.1-4/5/9 move refusal, de-identification and the S12 output checks to the server. `src/qa/` is a TypeScript
port of the app's commonMain `qa/rules` (S4 normalisation, S5 emergency words, S6 refusal patterns + classifier slot,
S7 scope, S9 de-identification, `TextRuleGate`) and `qa/llm/OutputChecker` (S12). Not wired into a route yet.

- Rule data is the app's own `composeApp/src/commonMain/resources/qa-rules/*.json`, copied as raw text into
  `src/qa/bundled-rules.ts` by `node scripts/gen-qa-rules.ts`; `test/qa-rules-files.test.ts` fails when they drift, and
  `QaRules.version` equals the app's for the same bytes.
- The patterns are Kotlin (java.util.regex) syntax. `src/qa/kotlin.ts` `javaRegex` translates them (ASCII `\s`, Java `.`
  and `$`, code-point counting via `u`) and refuses constructs it does not know. `node scripts/kotlin-regex-diff.ts`
  (needs a JDK) runs all 54 compiled patterns through real `java.util.regex` and the translation over ~6,000 texts
  (eval sets, golden questions, KDCA chunks, recorded answers, NBSP/U+3000/U+0085/emoji/line-break variants) and
  compares every match span: 0 differences on 2026-12-04.
- Tests: `test/qa-rules.test.ts`, `test/qa-output-checker.test.ts` port the Kotlin commonTest cases one for one;
  `test/qa-rules-files.test.ts` ports the iosTest golden/refusal-set checks (needs `build/app-assets`, skipped if absent).
