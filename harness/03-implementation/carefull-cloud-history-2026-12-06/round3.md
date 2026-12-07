# carefull-cloud-history-2026-12-06 — Implementation round 3 (fixes after Code Review attempt 2)

```text
Task / Stage / Attempt: carefull-cloud-history-2026-12-06 / Implementation / attempt 4 (fix round after Code Review
  attempt 2 NEEDS_CHANGES, review commit b2d937c: harness/04-code-review/carefull-cloud-history-2026-12-06/review.md,
  section "Code Review — attempt 2")
Role: Claude (Opus 5.5, Remote Control session; brief from coordinator session_01WYcL1HNyu8Xty2RA9GLzhf). Opus 5.5
  because F9 changes the erase order (CLAUDE.md). No self-review: the next Code Review is a new session.
Branch / worktree: cloud-history in /Users/user/Desktop/harness/carefull-auth. Start HEAD b2d937c (clean tree).
  Code: 13826aa (committed at 현's "중단", 2026-12-07 02:42Z); this record and HANDOFF in the next commit.
  Review delta: b2d937c..<this commit>; full-branch base stays b7fb223 (voice-qa-m0).
Not done (by the brief): push, deploy, remote D1 / wrangler, Secrets.xcconfig.
Decisions: 현's standing message (2026-12-06 18:27Z, "내 결정을 필요로하는 모든 작업은 너의 추천안대로 결정하고 작업해") →
  the recommended option was taken wherever a choice came up (listed under "Choices made").
```

## Findings and what changed

| Finding | Fix | Files |
|---|---|---|
| **F9 (P2)** erase not atomic with dropping the old account's queue | A durable erase marker `cloud_state` `erase/pending`. `CloudLocalState.beginErase()` is **one SQLite transaction** that acknowledges every unsent event (outbox empty), deletes every `cloud_state` row (owner, restore, turn deletes, conditions) and inserts the marker. It is the eraser's **first** step; if it fails, nothing is erased (`DeviceEraseException(["cloud_mark"])`). The steps then run as before; their own tombstones / delete-all / conditions marker are dropped again by `forgetCloud()` (now one transaction too, keeps the marker); `eraseDone()` clears the marker **only when every step succeeded**. While the marker is set: `CloudSync.runOnce` stops before any request or binding (`CLOUD_SYNC skip=erase_unfinished`); `DeviceData.claim` (PhasedDeviceData) finishes the erase with `eraseAll()` before binding, **whichever account signs in**; App's bind refuses a half-erased store; `AuthViewModel.restore` finishes it at start before any session check (failure → consent screen, session cleared, `AuthMessage.EraseResumeDeviceDataLeft`, marker kept). The withdrawal path uses the same eraser, so it gets the marker too (its own pending-withdrawal flag is unchanged). | `sync/CloudLocalState.kt`, `data/sql/SqlCloudCodec.kt` (`ERASE`, `beginErase`, `FORGET`), `data/sql/SqlCareStore.kt` (`beginErase`, `erasePending`, `eraseDone`, `forgetCloud`, `dropOutboxWith`, `transact(always=)`), `app/DeviceDataEraser.kt`, `auth/DeviceData.kt` (`eraseUnfinished`), `app/PhasedDeviceData.kt` (`erasing`, `claim`), `app/App.kt`, `auth/AuthViewModel.kt`, `sync/CloudSync.kt` |
| **F10 (P2)** withdrawal confirm misstates server storage | `WITHDRAW_CONFIRM_TEXT` (wording below). The withdrawal result messages said "서버의 계정·동의 기록"; now "서버와 이 기기의 기록" / "서버의 기록" (same facts, no longer the wrong list). | `auth/AuthScreens.kt`, `auth/AuthViewModel.kt` (`authMessageText`) |
| F11 store not open at login | `PhasedDeviceData.claim` throws when the store did not open (was `Ours`): login fails (`LoginFailed`) and the server session is ended, as for an unreadable store. At start (`restore`) a failed check still keeps the stored session (unchanged; nothing readable, CloudSync sends nothing to an unbound account). | `app/PhasedDeviceData.kt`, `auth/DeviceData.kt` |
| F11 AES key = HKDF IKM | AES-256-GCM key is now `HKDF-SHA-256(secret, salt empty, info "carefull:v1:encryption")`; fingerprint key unchanged (`carefull:v1:fingerprint`), so no label clash; the secret is only HKDF input. `key_version` kept. Nothing deployed (HANDOFF), so no migration; a local dev D1 with rows from before must be recreated (as in round 2). | `relay/src/crypto.ts`, `relay/wrangler.toml` (comment) |
| F11 consent version on data routes | Every data route except `DELETE` answers **409 `consent_version_outdated`** unless `users.consent_version` (written at every login) is in `acceptedConsentVersions(env)` — the same list and code as login. Deletes stay allowed so a user can always remove their records. `/v1/ask` (stores turns) not changed (not a data route; listed under risks). App: 409 → `CONSENT_OUTDATED` → CloudSync retries with backoff; at the next start `restore` asks for consent again. | `relay/src/data.ts` |
| F11 refused delete comes back during restore | While the restore is pending, a turn delete the relay refuses (400/413) **stays queued**; the restore skips those turn ids and, for a refused delete-all, every turn up to its time; the items are cleared after `restoreDone`. A failed restore that runs again therefore still filters them. | `sync/CloudSync.kt` |
| F11 readable emergency flag/time | Not changed (design-approved metadata; brief: leave unless trivial). | — |
| F6, restore of unreadable rows after a forbidden key change | Not changed (P3, not in the brief). | — |

F10 wording (`WITHDRAW_CONFIRM_TEXT`):

```text
탈퇴하면 아래 기록이 모두 지워지고 되돌릴 수 없어요.
• 서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록, 등록한 질병
• 이 기기: 등록한 질병, 복약 일정·기록, 질문과 답변 기록, 복약 알림
서버 백업에서는 30일 안에 완전히 지워져요. 카카오 연결도 끊어요.
```

New message `EraseResumeDeviceDataLeft`: "지우다 멈춘 기록이 있어요. 이 휴대폰의 기록 일부를 아직 지우지 못했어요. 앱을 다시 열면 다시
지워요. 앱을 삭제해도 모두 지워져요." (same pattern as `WithdrawalResumeDeviceDataLeft`).

## Choices made (recommended option, per 현's standing message)

- Marker in the encrypted store (`cloud_state`), not NSUserDefaults: it is written in the same transaction as dropping
  the outbox and queue, which is what F9 asks for. If the store does not open, nothing can be sent or bound anyway.
- An unfinished erase is **finished**, not shown as the "다른 계정의 기록" screen: the user already chose to erase, and the
  brief says the next start/login finishes it regardless of the account.
- `DELETE` data routes are exempt from the consent check (deleting must always work).

## Tests added / changed

Relay (`relay/test/cloud-history.test.ts`, `session-fixture.ts`):
- crypto: the envelope decrypts with `HKDF(secret, "carefull:v1:encryption")` computed independently with `node:crypto`,
  and not with the raw secret nor with the fingerprint key.
- consent: for `consent_version` outdated and null, GET conversations / GET records / GET+PUT conditions / POST events →
  409 `consent_version_outdated`, nothing written; DELETE one turn and DELETE all → 204; `ACCEPTED_CONSENT_VERSIONS`
  override decides; another user is unaffected. Fixture users now carry the current consent version.

App:
- `SqlQaHistorySuite` (real encrypted SQLite, iOS): **kill test** — bound to A, schedule synced, turn + conditions;
  `beginErase` then the medication delete-all step, store closed and reopened (= kill): marker still set; a CloudSync
  signed in as A makes **no request**; A signs in through the App.kt claim wiring (`PhasedDeviceData` + real
  `DeviceDataEraser`): the erase finishes, the store is bound to A with nothing queued, and the next sync makes only
  `me, records, conversations` — no delete, no tombstone. Plus: `beginErase` is durable with an empty outbox, drops
  owner/restore; `forgetCloud` keeps the marker; `eraseDone` clears it.
- `DeviceDataEraserTest` (+3): order `begin → medication → … → forget → done`; marker write fails → nothing erased
  (`cloud_mark`); a failed step keeps the marker.
- `PhasedDeviceDataTest` (+4): claim on a store that did not open throws; claim waits for the store; an unfinished
  erase is finished (screens stopped, erase, rebuild) before the bind; a repeat failure fails the claim without binding.
- `CloudSyncTest` (+3): nothing sent or bound while the erase is unfinished (also when already bound to this account);
  a refused turn delete is kept through a failed restore and the turn is not restored; a refused delete-all keeps the
  turns up to its time off the device.
- `AuthViewModelTest` (+4, 1 changed): interrupted erase finished at start; still failing at start → message, no
  session, no `/v1/me`; old account logs in after an interrupted erase → erase first, then bound and signed in; repeat
  failure at login → `LoginFailed`, session ended. `confirmationNamesWhatIsDeletedWhere` checks the server and device
  lines separately and the backup sentence against the consent text.
- UI test `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`: new server line, device line, backup.

## Self-Check

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | 145 tests, 143 pass, 0 fail, 2 skipped (was 144/142/0/2) |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App focused run | `./gradlew :composeApp:iosX64Test --tests 'carefull.sync.*' --tests 'carefull.auth.*' --tests 'carefull.app.*' --tests '*SqlQaHistory*' --tests '*CareStore*'` | 176 tests, 0 failed, 0 skipped (kill test ran in `IosSqlQaHistoryTest`) |
| App full | `./gradlew :composeApp:iosX64Test` | BUILD SUCCESSFUL, 498 tests, 0 failed, 0 skipped (was 482) |
| Network sources | `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | exit 0 / exit 0 |
| Whitespace | `git diff --check` | clean |
| Debug simulator build | `xcodebuild build-for-testing -scheme iosApp -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| Auth UI tests (iPhone 17 simulator) | `xcodebuild test-without-building -only-testing` `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | 3/3 passed |
| Release simulator build | `xcodebuild build -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` (exit 0) |
| Release app strings | `strings` over the Release app binary for `CAREFULL_TEST_SESSION`, `CAREFULL_FAIL_ONCE`, `CAREFULL_REMOVE_KEY`, `CAREFULL_NAMESPACE`, `CAREFULL_RELAY_URL`, `CAREFULL_RELAY_TOKEN`; Info.plist keys | 0 hits for each `CAREFULL_*` launch key; the only `fakeSession` hits are the Objective-C selector name of `MainViewController(…fakeSession:)` (the fake session is gated by `Platform.isDebugBinary`). Info.plist holds `CarefullRelayHost` and `CarefullRelayToken` from Secrets.xcconfig, as designed for Release (value not recorded) |
| Android compile | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` | exit 0 |

The first Release attempt (2026-12-07 ~02:35Z) exited 137 (killed; cause not determined, no build error in the log);
the retry was stopped by 현's "중단"; the run after "다시 실행" (05:33Z, same tree 13826aa) is the row above.

## Acceptance delta (attempt-2 table, rows that change)

| AC | Status | Evidence |
|---|---|---|
| H04 manual delete | DONE (unit + SQLite) | F9 kill test: an interrupted account-switch erase never sends the old account's deletes; F11 refused delete not restored |
| W01 withdrawal | DONE | F10 text (unit + UI test) |

No AC covers the consent-version check on data routes (review F8/F11 item); relay test above.

## Remaining risks / for review

- `/v1/ask` still stores a turn for a session whose consent version is no longer accepted (not a data route; the app
  asks for consent again at the next start, and `/v1/ask` is outside this brief).
- The marker makes CloudSync stop, not wait: after a failed erase at start, nothing syncs until a later start or login
  finishes the erase (by design: nothing of a half-erased store may be sent).
- A 409 from the data routes is retried with backoff (up to every 30 min) until the next start asks for consent again;
  no new UI for it.
- `restore()` at start now waits for the store to open (to read the marker) before checking a stored session; with a
  store that never opens it waits as the withdrawal resume already did.
- Local dev D1 rows from before must be recreated (AES key derivation changed; nothing deployed).
- No device run of the interrupted erase (unit + real SQLite on the iOS x64 simulator test host only).

## Basic QA targets (in addition to attempt 2's)

Second account → "기록 지우고 계속하기" → kill the app during the erase (e.g. stop it from Xcode right after the tap)
→ relaunch: the erase finishes at start, nothing reaches the local relay; or sign in as the first account: nothing of
it is deleted on the local D1. Withdrawal confirm text on a device. With `ACCEPTED_CONSENT_VERSIONS` changed on the
local relay: data routes 409, deletes still 204, the app asks for consent at the next start.

Status: **READY_FOR_REVIEW**
