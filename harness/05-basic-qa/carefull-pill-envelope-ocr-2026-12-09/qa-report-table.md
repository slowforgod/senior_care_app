# Basic QA report: printed dosing table reading (impl-ocr-table 67c4127)

```text
Task / Mode: carefull-pill-envelope-ocr-2026-12-09, printed dosing table / REPORT_ONLY
Candidate: /Users/user/Desktop/harness/carefull-impl-table, branch impl-ocr-table, HEAD 67c4127 (base impl-ocr-cand2 d8e6b6f)
Build: Android JVM debug unit tests, iOS X64 Kotlin native tests, iOS Debug (x86_64 Simulator) via xcodebuild build-for-testing
Environment: macOS Darwin 25.6 (Intel), SE3 simulator "Carefull SE3 senior-ui" 44087A30, node 23, machine lock /private/tmp/carefull-sim.lock held for every run and released (verified absent)
Candidate untouched: git status clean (only git-ignored additions: android-secrets.properties and iosApp/iosApp/Secrets.xcconfig copied from carefull-impl-cand2, build/ios-derived). Debug scenarios and probes were run in a scratch git-archive copy (qa2/scratch), never in the candidate.
Status: PASS
Participant release: NOT_IN_SCOPE
```

Evidence in /private/tmp/claude-501/s/808950803237/scratchpad/qa2/ : logs A1r, A2r, A3, A4, B-*, T-*, P-probe.log, probe-output.txt, xcresults, shots/.

## 1. Automated

| ID | Case | Command | Expected | Actual | Result | Class |
|---|---|---|---|---|---|---|
| A1 | Android JVM unit tests (forced rerun; first run was UP-TO-DATE so I reran with `--rerun`) | `./gradlew :composeApp:testDebugUnitTest --rerun` (A1r-android-unit.log, XML in A1r-xml) | all pass | 665 tests, 0 fail, 0 skip, BUILD SUCCESSFUL | PASS | N/A |
| A2 | iOS native tests (forced rerun) | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test --rerun` (A2r-iosx64.log; 97 result XMLs) | all pass | 784 tests, 0 fail, 0 skip, BUILD SUCCESSFUL 6m09s. No `test.kexe` simulator cache left (kexe-list*.txt empty) | PASS | N/A |
| A3 | Contract verification | `python3 scripts/verify-contracts.py` | 0 failures | schemas=1 valid=29 invalid=70 failures=0 | PASS | N/A |
| A4 | Relay tests (git-archive copy, build/app-assets linked) | `node --test test/*.test.ts` (A4-relay.log) | pass | 187 tests, 185 pass, 0 fail, 2 skipped (same as previous QA) | PASS | N/A |

Test counts match the implementer's report (665 / 784) and are +9 over the previous QA (656 / 775).

## 2. iOS Simulator (SE3, Debug, derivedData build/ios-derived, build-for-testing TEST BUILD SUCCEEDED)

| ID | Case | Result | Evidence |
|---|---|---|---|
| B1 | EnvelopeFlowUITests full suite, default text size | PASS: 11 tests, 0 failures (448 s) | B-envelope.log, B-envelope.xcresult |
| B2 | testEnvelopeScreenshots, default size | PASS (11 screens, same layout as previous QA: SE3 confirm shows only the first value card plus the "아래에 더 있어요" hint) | B-shots.log, shots/se3-s01..s11 |
| B3 | testEnvelopeScreenshots, XXXL text | FAIL at step `conflict` (`minutes_conflict_note` not found, EnvelopeFlowUITests.swift:352), screens s01-s08 captured (s09-s11 missing). Reproduced on a second run. **Same failure on the base d8e6b6f** (run in carefull-impl-cand2 derived data, B-base-xxxl.log), so not caused by this change. Cause UNKNOWN (SE3 XXXL, the note is probably off-screen/not in the accessibility tree; the previous QA reported capturing 4x11 screens, perhaps with another harness state). Screens s03/s08 at XXXL look the same as the previous QA's description (title breaks, timing chooser clipped under the fade) | PRE-EXISTING, UNKNOWN | B-shots-xxxl*.log, shots/se3xxxl-*, shots/base-xxxl-* |
| B4 | No UI regression | The change touches only domain/pill (parser + fixtures + tests); no UI file in the diff (`git diff --stat d8e6b6f..67c4127`). Confirm screen for the unchanged `full` scenario still shows "하루에 먹는 횟수 3번 / 약봉투에서 읽음" (shots/se3-s03-confirm.png), blank/multi/conflict/reject screens unchanged | PASS | |
| B5 | Known pre-existing: CheckinFlowUITests.testOver1000CharsKeepsTextAndShowsMessage | FAIL "no over-limit message" (CheckinFlowUITests.swift:192), same as previous QA | PRE-EXISTING, unchanged | B-checkin.log |
| B6 | Known pre-existing: android_installed_flow.py, check-network-capability ios-symbols | NOT_RUN (no emulator in scope; script untouched by the diff: `git diff d8e6b6f..67c4127 -- scripts` is empty) | | |

## 3. Debug scenario with real-layout table lines (NOT possible in the candidate, done in a scratch copy)

The `-CAREFULL_TEST_ENVELOPE` mechanism takes only built-in scenario names (EnvelopeFixturePlatform.rowsFor: full, nominutes, blank, multi, manual, conflict, reject, denied), not custom lines. With the candidate as is, this case is **NOT_RUN**. Instead I added three scenarios (`table` = T50 layout with split header and four drug rows `[0.1g/1정] 1 2 7` etc., `tablebad` = last row `[2.5mg/ㅣ정] ㅣ ㅣ 7 식후30분`, `tableconf` = T50 + extra line `1일 3회 7일분`) and an extra XCUITest only in the scratch copy (qa2/scratch), built it and ran it on the SE3 simulator (T-table.log: 1 test, 0 failures). Labels read from the accessibility tree (QA_TABLE lines):

| ID | Scenario | Expected | Actual (screen labels) | Result |
|---|---|---|---|---|
| C1 | table (T50 layout) | 하루 횟수 2, 먹는 날 수 7 prefilled, timing blank | 횟수 "2번, 약봉투에서 읽음"; 날수 "7일, 약봉투에서 읽음"; 약 먹는 때 "빈칸, 채워야 해요, 눌러서 채우기"; 맞아요 disabled with "빈칸 1개를 채우면 누를 수 있어요" (shots/tbl-qa-table-confirm.png). The timing is blank because the lines contain no 식후/식전 phrase, so the user picks it on the next tap, not prefilled | PASS |
| C2 | tablebad (garbled last row) | both blank red cards, never a wrong number | 횟수 "빈칸 · 눌러서 채우기", 날수 "빈칸, 채워야 해요" (both red cards), 약 먹는 때 "식사 후 30분" (read from the `식후30분` text), 맞아요 disabled, "빈칸 2개를 채우면 누를 수 있어요" (shots/tbl-qa-tablebad-confirm.png) | PASS |
| C3 | tableconf (table 2 vs phrase 3, days 7 both) | conflict forces user choice | 횟수 blank "채워야 해요" (conflict shown as blank), 날수 "7일, 약봉투에서 읽음", 맞아요 disabled | PASS |

Limits: the days/timing cards sit below the fold on the SE3 confirm screen, so the screenshots show only the first card or two; days and timing values are confirmed from accessibility labels (QA_TABLE log), not from images. Conflict candidates are not shown to the user as such (blank card), consistent with the existing conflict handling.

## 4. Parser/policy probes (own design, scratch copy, `QaProbeTest`, output in probe-output.txt)

All 24 realistic OCR line lists behaved safely (no wrong Read). Header HEAD = pharmacy line, patient, date; TAIL = 약제비 17,640, 본인부담금 5,200, 사업자번호.

| ID | Input | Expected | Actual (outcome / doses / days) | Result |
|---|---|---|---|---|
| Q01 | header + `[0.5g/1정] 1 3 5` | Read 3 / Read 5 | Confirm / Read(3) / Read(5) | PASS |
| Q02 | Q01 + phrase `1일 3회 5일분` | Read 3 / 5 | Read(3) / Read(5) | PASS |
| Q03 | table 3 vs phrase `1일 2회` | Conflict | Conflict([2,3]) / Read(5) | PASS |
| Q04 | receipt side only (진료비 내역, 금액, `1 2 7`) | Reject, NotRead | Reject / NotRead / NotRead | PASS |
| Q05 | receipt columns `품목 수량 단가 금액`, `테스트정 1 2 7` | Reject | Reject / NotRead / NotRead | PASS |
| Q06 | prescription layout rows without `[..]` anchor `테스트정 1 3 7` | NotRead (decision N3) | Reject / NotRead / NotRead | PASS (note 1) |
| Q07 | two rows 2/day and 3/day | Conflict, never a single Read | Conflict([2,3]) / Read(7) | PASS |
| Q08 | half-tablet row `0.5 3 7` | NotRead | Reject / NotRead / NotRead | PASS (note 1) |
| Q09 | printed count 7 `1 7 7` | NotRead, no 5+ manual switch | Reject / NotRead / NotRead | PASS (note 1) |
| Q10 | row split one number per line | Read(2)/Read(7) or NotRead | Read(2) / Read(7) | PASS |
| Q11 | table + `식후 30분 복용` | Read 2 / 7 + timing | Read(2) / Read(7), 1 timing | PASS |
| Q12 | header OCR typo `일투여횡수` | NotRead | Reject / NotRead / NotRead | PASS (note 1) |
| Q13 | `1 3 14` | Read 3 / 14 | Read(3) / Read(14) | PASS |
| Q14 | day column dropped `1 2` | NotRead | NotRead / NotRead | PASS (note 1) |
| Q15 | dose column dropped `2 7` | NotRead | NotRead / NotRead | PASS (note 1) |
| Q16 | phrase-only `1일 3회 식후 30분 7일분` | Read 3 / 7 (regression) | Read(3) / Read(7), timing 1 | PASS |
| Q17 | phrase-only plus receipt numbers | Read 3 / 7 | Read(3) / Read(7) | PASS |
| Q18 | T50 four-drug real layout | Read 2 / 7 | Read(2) / Read(7) | PASS |
| Q19 | `[O.1g/1정] 1 2 7` (0 misread O) | Read or NotRead | Read(2) / Read(7) (values correct) | PASS |
| Q20 | `[0.1g/1정] l 2 7` (1 misread l) | NotRead | Reject / NotRead / NotRead | PASS |
| Q21 | extra bare line `7` after the row | NotRead (safe) | Reject / NotRead / NotRead | PASS |
| Q22 | Q01 + page mark `1/2` at the end | Read 2 / 7 | Read(2) / Read(7) | PASS |
| Q23 | `1 1 100` | Read | Read(1) / Read(100) | PASS |
| Q24 | table 2 + phrase 3 + 7일분 | Conflict doses | Conflict([3,2]) / Read(7) | PASS |

Note 1 (product observation, not a defect): when the table is distrusted and nothing else on the envelope has a required signal, the whole envelope ends as Reject (the "this does not look like an envelope" popup with the three fixed buttons, including manual entry). That is the safe direction, but a real envelope with a half-tablet row, an OCR-typo header, a dropped column or a printed 7/day shows the reject popup instead of blank red cards. The implementer's open question 1/F3 (T11) covers the 7/day case. Product owner may want a different message when a table header was found but not trusted. Previously-known text-only limits (single-digit OCR misread such as `1 2 14` -> `1 2 1`, whole row dropped by OCR) are not testable without bounding boxes and were not probed.

## Defects / follow-ups
- None attributable to the candidate.
- Pre-existing, unchanged: CheckinFlowUITests.testOver1000CharsKeepsTextAndShowsMessage fails; the XXXL screenshot test fails at the `conflict` step on both base and candidate (new observation, UNKNOWN cause, test harness/SE3 XXXL); android_installed_flow.py and check-network-capability ios-symbols not run (scripts untouched by the diff).
- Not tested: real photos/real OCR (the table reader is only validated against synthetic lines), real iPhone, Android emulator UI, Pro Max screens, check-network-capability gates, per-envelope save with a table-read envelope on a device (review -> save path unchanged, covered by B1).

## Cleanup
Machine lock released after every script (checked absent), simulator shut down, `test.kexe` search empty in all four checks, scratch build outputs (ios-derived, gradle build) deleted. Candidate git status clean.

## Counts
PASS: A1-A4, B1, B2, B4, C1-C3, Q01-Q24 (24). FAIL: B3 (XXXL screenshot, pre-existing on base), B5 (check-in, pre-existing). NOT_RUN: B6, candidate-native custom-lines drive (mechanism limitation; covered by scratch scenarios).
