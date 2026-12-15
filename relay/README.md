# carefull-relay (M3b)

Cloudflare Worker between the app and the OpenAI Chat Completions API (spec `docs/voice-qa-pipeline-spec.md` §7.4, §7.5).
Deployed with 현's approval on 2026-11-29: `https://carefull-relay.carefull-relay.workers.dev` (Cloudflare free tier).

## Contract (app side)
`POST /v1/chat`, `Authorization: Bearer <session token>` (see Accounts below; legacy install token while allowed), JSON `{"request_id","messages","stream":true}` and no other key.

- Rejected before any upstream call, as HTTP status + `{"error":{"code"}}`: 401 `unauthorized`, 429 `rate_limited`
  (per user, `[[ratelimits]]`), 400 `bad_request`, 503 when a secret or the limiter binding is missing.
- Otherwise 200 `text/event-stream`: `data: {"delta":…}` … then exactly one `{"done":true,"usage":{"credits":…}}` or
  `{"error":{"code":"upstream_timeout|rate_limited|bad_request|upstream_error"}}`. Upstream HTTP errors also arrive this way.
  `credits` is always null with OpenAI; the field is kept so the app contract does not change.

## Accounts: Kakao login (2026-12-04, MVP §6.1, §7.1; spec §0a)
Server accounts in D1 (binding `DB`, schema `migrations/0001_users.sql`): `users` (random UUID id, Kakao member number,
nickname, consent version), `consents` (per item and version), `sessions` (sha256 of the token only, 90-day expiry).
Only the Kakao member number and nickname are stored. All app routes authenticate through one function,
`authenticate(request, env)` in `src/worker.ts`; the rate-limit key is `sha256(user id)`.

- `POST /v1/auth/kakao` `{"kakao_access_token","consents":{"version","items":[...]}}` and no other key. `items` must hold
  all of `account`, `health_data_server_storage`, `external_ai_overseas_transfer` (else 403 `consent_required`, checked
  before calling Kakao; unknown items are 400). The server calls Kakao `GET /v1/user/access_token_info` (requires
  `app_id == KAKAO_APP_ID`) and `GET /v2/user/me` (same `id`), upserts the user and returns
  `{"session_token","expires_at" (epoch ms),"user":{"nickname"}}`. Bad Kakao token or wrong app → 401 `unauthorized`;
  Kakao down → 502 `upstream_error`; no `DB`/`KAKAO_APP_ID` → 503. The user upsert, consents and session are written in
  one D1 batch (one transaction), so a failed login stores nothing. Bodies over 4 KB are 400 (a declared
  `Content-Length` over 4 KB is refused before the body is read).
- `consents.version` must be one the server accepts: `ACCEPTED_CONSENT_VERSIONS` var (comma-separated) or, when unset,
  the list in `src/auth.ts` (now `2026-12-04-draft`). Any other version → 409 `consent_version_outdated` (the app
  says "앱을 업데이트해 주세요" instead of asking for consent again), so an outdated app cannot record consent to an old text. Add the approved version there when the final wording ships.
- App routes then use `Authorization: Bearer <session_token>`. Expired or unknown → 401. A D1 failure → 503 (not 401,
  so the app does not treat an outage as a logout). The same holds on `/v1/auth/*` and `/v1/me`: a D1 failure → 503.
  A 401 on chat/speech for a session token makes the app drop that local session.
- `GET /v1/me` → `{"nickname","consents":[{"item","version","agreed_at"}]}`.
- `POST /v1/auth/logout` deletes the current session only.
- `DELETE /v1/me` (withdrawal) deletes the user's rows from every table in `USER_DATA_TABLES` (`src/auth.ts`; add new
  per-user tables there), then the `users` row, then calls Kakao `POST /v1/user/unlink` with
  `Authorization: KakaoAK ${KAKAO_ADMIN_KEY}`. Returns `{"deleted":true,"kakao_unlinked":true|false}`; without the admin
  key the data is still deleted and `kakao_unlinked` is false.
- Legacy: while `ALLOW_INSTALL_TOKEN = "1"` the shared install token (`APP_TOKEN_SHA256`) is still accepted on
  `/v1/chat` and `/v1/speech` (rate key = token hash) so the current app keeps working until it ships login. Set it to
  `"0"` afterwards. It never opens `/v1/me` or logout.
- Login is limited per client IP (`AUTH_RATE_LIMITER`, 10/min, key = sha256 of `CF-Connecting-IP`; 429 `rate_limited`
  before any Kakao call; no binding → 503). The IP is never stored or logged.
- Proposed `wrangler.toml` change (D1 binding, `KAKAO_APP_ID`, `ALLOW_INSTALL_TOKEN`, `AUTH_RATE_LIMITER` 1004):
  `PROPOSED-wrangler.diff`, not applied yet. Setup after review: `npx wrangler d1 create carefull`, paste the id,
  `npx wrangler d1 migrations apply carefull --remote`, `npx wrangler secret put KAKAO_ADMIN_KEY`.
- **Deploy the worker and the `wrangler.toml` change together, never this worker alone.** With the current
  `wrangler.toml` (no `DB` binding, no `ALLOW_INSTALL_TOKEN`) no way to authenticate is configured, so every `/v1/chat`
  and `/v1/speech` answers 503 for the shipped app. Order: create D1 and apply the migration, put the secret, apply
  `PROPOSED-wrangler.diff` (with the real database id and `ALLOW_INSTALL_TOKEN = "1"`), then one `npx wrangler deploy`.
- **Deploy risk, crisis notices (2026-12-08, 현 to choose before deploying the checkin branch).** `/v1/ask` now stops
  self-harm words with `notice.code` `emergency_self_harm` (a warm fixed reply, no phone number) and vomiting blood,
  coughing blood, bloody stool, pesticide/bleach swallowed and overdose with `emergency_blood_overdose` (119). An installed app built before this change does not know these codes and shows
  `check_failed` ("잠시 뒤에 다시 말씀해 주세요") instead, and its own device detector does not know the new words. Pick one:
  (1) ship the app first and deploy the relay only once participants run it; or (2) until then, have `/v1/ask` send
  `code:"emergency"` with the new self-harm / 119 `text` (old apps show the relay's text for `emergency`). `/v1/checkin/reply`
  is not affected (old apps show the relay's text). Details: docs/checkin-plan.md §11.
- After any qa-rules change, `src/rag/data/rag-data.json` `rules_version` must equal the bundled rules version
  (test `server bundle: exemplar vectors belong to the current qa-rules`, never skipped); otherwise the refusal
  classifier fails closed and every unpatterned question answers `check_failed`.

## Speech (answer read-aloud, 2026-12-03)
`POST /v1/speech`, same bearer token (session token), JSON `{"text": "<one answer sentence, 1-600 chars>"}` and no other key → `200 audio/mpeg`
or `{"error":{"code"}}`. Upstream OpenAI `/v1/audio/speech` with `TTS_MODEL_ID`, `TTS_VOICE`, `TTS_INSTRUCTIONS`
(wrangler.toml vars). Own per-token limit `TTS_RATE_LIMITER` (60/min). Same no-body-logging rule.

## Speech recognition (2026-12-04, replaces on-device Whisper)
`POST /v1/transcribe`, same bearer token, `Content-Type: audio/wav`, body = WAV (16 kHz, mono, PCM16, at most 30 s and
1.2 MB) → `200 {"text": "..."}` or `{"error":{"code"}}`: 401, 429 (`STT_RATE_LIMITER`, 10/min per caller), 413 (body over
1.2 MB or audio over 30 s by the WAV header), 415 (not `audio/wav`, or a WAV in another format), 400 (not a WAV), 503
(config missing), 502 (upstream failure; only the code, never the upstream body). Forwarded once to OpenAI
`POST https://api.openai.com/v1/audio/transcriptions` as multipart (`file=audio.wav`, `model=STT_MODEL_ID`,
`language=ko`, `response_format=json`). The audio is not stored and is zeroed after the request; the transcript is not
logged; no caller identifier goes upstream. Tests: `test/transcribe.test.ts`.

All routes authenticate through `authenticate(request, env)` in `src/worker.ts` (today the shared install token; the
Kakao session-token work replaces only its body).

## Speech recognition config
`wrangler.toml` sets `STT_MODEL_ID = "gpt-4o-mini-transcribe"` in `[vars]` and the `STT_RATE_LIMITER` ratelimit
(namespace `1003`, 10 per 60 s per caller), approved by 현 2026-12-04. No new secret: it uses `UPSTREAM_API_KEY`.
Not deployed from the `cloud-stt` branch.

## Upstream
- `UPSTREAM_BASE_URL` (`https://api.openai.com`) + `/v1/chat/completions`, `MODEL_ID` (`gpt-6-luna`), `REASONING_EFFORT`
  (`low`) are `[vars]` in `wrangler.toml`.
- Secrets (never in git): `UPSTREAM_API_KEY` (OpenAI key, `.env` `carefull_OPEN_API`) and `APP_TOKEN_SHA256`
  (sha256 hex of the install token, `.env` `carefull_RELAY_TOKEN`). Set with `npx wrangler secret put <NAME>`.

## Privacy
One log line per request (`LogEntry`: status, latency, outcome, credits, upstream HTTP status). No bodies, keys, tokens,
request ids, user ids, Kakao member numbers or nicknames; the upstream error body is discarded unread; `request_id`/token are not forwarded. Checked by
`test/relay.test.ts` and `test/auth.test.ts`. Kakao access tokens are used for the two verification calls only and are
never stored; session tokens are stored only as sha256. User ids never go to OpenAI or ElevenLabs.

## Commands
```
npm install         # dev deps only: typescript, workers types, node types, wrangler
npm test            # node:test with a fake upstream, fake Kakao and node:sqlite-backed D1 (Node >= 23.6)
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

## Ask: server pipeline `POST /v1/ask` (branch cloud-rag, 2026-12-04, not deployed)
MVP §6.9.1-4…9: text rules, de-identification, RAG and output checks run on the server. Same bearer token and
`RATE_LIMITER` as `/v1/chat` (one ask = one upstream chat call). Credentials go through `authenticate(request, env)`
in worker.ts (all routes), which Kakao sessions replace later.

Request (JSON, no other key): `{"request_id": uuid, "question": "<1-1000 chars>", "history"?: [{"question", "answer":
[sentences]}] (≤4, last 2 used), "conditions"?: [≤10 strings] (older builds only: shape-checked and ignored; "내 질환" removed 2026-12-14),
"symptom_follow_up"?: bool}`.

Response: the `/v1/chat` SSE framing; every `delta` is one complete, already checked NDJSON line + `\n`, then
`{"done":true,…}`; Workers AI or upstream failures end with `{"error":{"code"}}`. Lines:

| line | when |
|---|---|
| `{"t":"stop","reason":"empty\|emergency\|refused\|out_of_scope","notice":{"code","text","ids"}\|null}` | gate stop (S4–S7, S9); no Workers AI call for empty/emergency/pattern refusals, no upstream call at all |
| `{"t":"sources","chunks":[{"id","publisher","title","section","updated","url","license"}]}` | the 3 retrieved chunks, before any sentence (KOGL source label) |
| `{"t":"sourced","ids":[…],"text"}` / `{"t":"general","text"}` | a sentence that passed S12 (unchanged from today) |
| `{"t":"refuse","type"}` | the model refused (unchanged) |
| `{"t":"notice","code":"answer_blocked\|answer_incomplete"}` | S12 stopped the answer / the model's stream had no `end` |
| `{"t":"end"}` | last line of every answer stream |

The app reads these lines with `AskLineParser` (commonMain qa/llm) in `RelayQaPipeline`, its default Q&A path since
2026-12-04; the model's own stream is still parsed by `SegmentParser`, where `stop`/`sources`/`notice` stay malformed.
The device still ends empty and emergency questions itself (emergency notice and 119 work offline).

Pipeline (src/ask.ts): gate (src/qa) with the bge-m3 nearest-neighbour refusal classifier (threshold 0.84,
**provisional** until a reviewed refusal set exists — `eval/bge-m3/calibrate.ts`: lowest value with no allowed/golden
question blocked, refusal recall on the team's own draft sets (patterns + classifier, 2026-12-08; on fresh free-form phrasings the patterns alone catch only about half, so rule 3 of the system prompt remains the last line) with the patterns, draft sets only) → retrieval (src/rag: all six topics are searchable, no
user-condition filter; a question naming a topic searches that topic's documents, otherwise every document; then `RETRIEVAL_MODE`: unset/`hybrid` = BM25 + bge-m3 RRF top 3 (default, 96/107), `dense` =
bge-m3 top 3 (103/107); any other value → 503. Not set in wrangler.toml while 현 decides; to try dense,
`RETRIEVAL_MODE = "dense"` under `[vars]`) → PromptBuilder (port of the app's, system prompt from qa-rules/system-prompt.ko.txt) → OpenAI → SegmentParser
+ OutputChecker (1 sentence; 3 sentences / 400 chars for a symptom follow-up, as the app).

Data: `node scripts/build-rag-data.ts` (wrangler login) writes `src/rag/data/rag-data.json` (chunks, BM25 index,
topics from `build/app-assets/rag`, sha256-checked against its manifest) and `rag-vectors.bin` (bge-m3 vectors of the
324 chunk passages and the 36 refusal exemplars) and `SHA256SUMS`. Both files are committed so the deployed data is
the tested data (Workers AI re-embedding drifts slightly); `test/rag-bundle-golden.test.ts` checks them against
`SHA256SUMS` and that the Worker imports them. A rebuild changes the sums and must pass that test again. Rebuild after
any qa-rules change: exemplar vectors from other rules make the classifier fail closed
(`check_failed`). Bundle size 2.99 MB / gzip 1.50 MB (`wrangler deploy --dry-run`).

Workers AI embeddings vary slightly between calls (min cosine 0.99997 across runs); top-3 hits stayed 96/107 across
three embeddings. CPU (Node on this Mac): warm request ≈ 2-3 ms, the first request in an isolate ≈ 30 ms (rule
compilation, JIT); the free plan's 10 ms CPU limit should be checked after a deploy.
`wrangler dev --local` has no AI binding (every allowed question fails closed); plain `wrangler dev` proxies AI.

## Check-in reply `POST /v1/checkin/reply` (branch checkin, 2026-12-07, not deployed)
The answer to the morning/evening "몸은 어떠세요?" check-in (docs/checkin-plan.md §3-§6; src/checkin.ts). Needs a Kakao
session (the legacy install token is 401) whose account agreed to a consent version in `CHECKIN_CONSENT_VERSIONS`
(`2026-12-08-draft`); any older version is 409 `consent_version_outdated` (it still works for the other routes).
Shares `RATE_LIMITER` (at most one upstream call). Other errors as `/v1/ask`: 400 `bad_request`, 405, 429, 503.

Request (JSON, every key required, no other key): `{"request_id": uuid, "turn_id": uuid, "slot": "morning"|"night",
"local_date": "YYYY-MM-DD" (Asia/Seoul day the app counts the slot for), "prompt": "<the check-in question shown, 1-200>",
"reply": "<the user's answer, 1-1000>"}`. `prompt` must be exactly one of the app's two check-in questions
(`좋은 아침이에요. 오늘 몸은 어떠세요?`, `오늘 하루 몸은 어떠셨어요?`; `CHECKIN_PROMPTS`, composeApp `CheckinSlot.prompt`), else 400.

Response: the `/v1/ask` SSE framing (one NDJSON line per `delta`, then `{"done":true,"usage":{"credits":null}}`; no
`error` event, a model failure gives the fixed sentence). Lines:

| lines | when |
|---|---|
| `{"t":"stop","reason":"emergency","notice":{"code","text","ids"}}` | S5 emergency words, checked first (same line as `/v1/ask`); `code` is the matched entry's notice: `emergency`, `emergency_self_harm` (fixed caring reply, no number) or `emergency_blood_overdose` (119) |
| `{"t":"stop","reason":"empty","notice":null}` | nothing left after S4 |
| `{"t":"route","to":"ask"}`, `{"t":"end"}` | the reply has a question (rules, or the model says so): the app sends the same text to `/v1/ask` |
| `{"t":"general","text"}`, [`{"t":"general","text":"궁금한 점은 건강 질문에서 물어보세요."}`], `{"t":"end"}` | everyday reply; the second line when the reply could not be classified, the model failed, or the user's reply mentions a symptom, disease or medicine word |

Pipeline: S4 → S5 → question rules (`QUESTION_RULES`: only unambiguous forms, a `?` or a sentence-final question
ending such as ~까요/~나요/~ㄴ가요/~어도 돼요; "몸살인가 봐요", "넘어질까 봐", "가야 하나 싶어요" stay statements) → one
JSON-object Chat Completions call (`response_format: json_object`, no `temperature`: some GPT models reject it; system
prompt `src/qa/checkin-reply.ko.txt`, bundled by `scripts/gen-qa-rules.ts`; only the slot word and the S9 de-identified
reply are sent) → the reply must pass `checkEverydayReply` (≤2 sentences, ≤120 chars, no question, no disease, cause,
medicine, treatment, hospital, advice such as 쉬세요/주무세요/~하세요/~시면 좋겠어요, prognosis such as 나으실/내리길, or
digits) or `말씀해 주셔서 고마워요. 기록해 둘게요.` is shown. When the rules and the model cannot tell (ambiguous, or the
model failed), the reply is treated as NOT a question: no medical answer, plus the pointer line.

Storage (only with `HEALTH_DATA_KEY`): the exchange is a conversation turn (`outcome` `checkin`, or `emergency`;
`GET /v1/conversations` returns it with `"checkin":{"slot","prompt"}`), 7 days. A non-question also stores one
encrypted summary in `checkin_summaries` (**migration `migrations/0003_checkin_summaries.sql`, apply only on 현's go**),
first write per (user, local_date, slot) wins, 90 days (same daily cron), deleted by withdrawal and by
`DELETE /v1/conversations` (same cutoff). A question is stored by `/v1/ask`; no summary. No read API yet.

### Check-in deploy order (do these in this order; nothing here is done by the branch)
Once this Worker is deployed, withdrawal, `DELETE /v1/conversations` and the daily cron all touch `checkin_summaries`;
without the table they fail (withdrawal and delete-all return errors, the cron purge fails). So:
1. On 현's go, apply the migration to the remote D1 first:
   `npx wrangler d1 migrations apply carefull --remote` (adds `migrations/0003_checkin_summaries.sql`).
2. Check the table exists (`npx wrangler d1 execute carefull --remote --command "SELECT count(*) FROM checkin_summaries"`).
3. Only then `npx wrangler deploy` this Worker.
4. Then ship the app build that sends `/v1/checkin/reply` and the consent version `2026-12-08-draft`.
Rollback: redeploy the previous Worker; the extra table is harmless to it.

### "내 질환" removal (현 2026-12-14; nothing here is done by the branch)
The Worker no longer reads or writes `user_conditions`: `GET /v1/sync/records` always answers `"conditions": []` and
`PUT /v1/me/conditions` answers 204 without reading the body (older installed builds still send it and read the field;
`GET /v1/me/conditions` is gone). `migrations/0005_drop_user_conditions.sql` drops the table (0004 belongs to the pending
family-sharing branch; wrangler applies every unapplied file by name, so the migrations can be applied in either order).
The code merge is not test-clean on its own: after merging the family-sharing branch (`claude/loving-hopper-38528b`),
`test/family.test.ts` (AC-03, "a family session is 403 wrong_role on every member route") fails until you
- drop `["GET", "/v1/me/conditions"]` from `memberRoutes` (the route is gone, so it answers 405, not 403);
- drop `"user_conditions"` from the "nothing was written" table list (0005 drops the table);
- keep `["PUT", "/v1/me/conditions", ...]`: the role check runs first, so a family session still gets 403 `wrong_role`.
With those edits the merged relay passes (`npm test` 207 pass / 0 fail / 8 skipped, `tsc --noEmit` clean; checked
on a throwaway merge tree, 2026-12-14). The previous Worker reads
the table on restore and deletes from it on withdrawal, so:
1. On 현's go, `npx wrangler deploy` this Worker first.
2. Then `npx wrangler d1 migrations apply carefull --remote` (drops `user_conditions`).
Rollback after step 2: the previous Worker fails restore and withdrawal without the table; redeploy this Worker or
recreate the empty table (`0002_cloud_history.sql` definition).
