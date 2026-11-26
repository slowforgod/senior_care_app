# Planning — carefull-offline-storage-2026-10-10

작성일: 2026-10-10 · 담당: Planning (Claude Opus 5.5, `claude-opus-5-5`, Claude 구독 세션, 단독 수행) · Orca task: `task_69d4a12063f3` / dispatch `ctx_f87aa0dd4510`

## 출력

```text
Task: carefull-offline-storage-2026-10-10
Mode: HOLD_SCOPE
Goal / User: §1
In scope / Out of scope: §2 (S1~S7 / 제외 목록)
Acceptance criteria: AC-01 ~ AC-15 (§3, 전부 APPROVED · UNVERIFIED)
Constraints / Dependencies: §4
Decisions: §5 (D-01 ~ D-10)
Open questions: 없음 — 결과를 바꾸는 새 제품·보안 결정 없음 (§6). Architecture로 넘기는 구현 선택만 있음
Next: Architecture (READY) — Codex GPT-6.1 Sol
```

## 0. 기준 후보 상태 (baseline)

이 Planning은 아래 파일 외에 아무것도 수정하지 않았다. 제품 코드·문서·AGENTS.md·CLAUDE.md·이전 보고서는 읽기만 했다.

| 항목 | 값 (2026-10-10T09:41Z 기록) | 증거 |
|---|---|---|
| HEAD | `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` (문서 세트 초기 커밋, 앱 코드 없음) | `baseline/head.txt` |
| 작업 트리 | 수정 5 · 삭제 6 · 미추적 다수(앱 코드 `composeApp/`·`iosApp/`·`contracts/`·`scripts/`·Gradle 파일·`harness/` 전부 미추적). **HEAD만으로는 기준을 재현할 수 없다** | `baseline/git-status.txt` (540줄, 이 Planning 디렉터리 제외, `core.quotePath=false`) |
| status 지문 | `git status --short --untracked-files=all -z -- . ':(exclude)harness/01-planning/carefull-offline-storage-2026-10-10'` 의 SHA-256 = `140899891151833842596874ff2b20bdc88cb6310d83b77d0cf107f3df370b57` | `baseline/git-status-z.sha256` |
| 파일 내용 manifest | 존재하는 추적+미추적(ignore 제외) 파일 534개의 SHA-256. `shasum -a 256 -c baseline/workspace-sha256.txt` 로 534개 모두 OK 확인. manifest 파일 자체 SHA-256 `8f9cf40824667f92392cf8c53afa67fe0ec74b58ced63000603dd3211d767047` | `baseline/workspace-sha256.txt` |
| 이전 사이클 최종 후보와의 일치 | `harness/03-implementation/carefull-app-foundation-2026-10-07/candidate-sha256.txt` (129개) 를 현재 트리에 검사 → 129개 모두 OK, 종료 코드 0. 즉 **현재 앱 코드 = 이전 Code Review·QA를 통과한 후보** | `baseline/prior-candidate-verify.txt` |

| **원본 바이트 snapshot** | 소스 전용 archive `baseline/source-snapshot.tar.gz` (SHA-256 `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`, 129개 파일, `gzip -n`). 대상: `composeApp/`·`iosApp/`·`contracts/`·`scripts/`·`gradle/`·`docs/`·root Gradle 파일·`gradlew*`·`.gitignore` 중 ignore 아닌 파일 + 사용자가 수정한 product/research 문서 5개. 제외: `build/`·`.gradle/`·xcuserdata·`.DS_Store`·`local.properties`·`data/` 원자료(앱 입력 아님)·자격증명. 파일 목록 `baseline/source-snapshot-files.txt` (SHA-256 `1ca16781…a966d83`)은 이전 후보 129개 목록과 동일. scratchpad에 풀어 129개 모두 `workspace-sha256.txt`와 일치 확인 | `baseline/source-snapshot.sha256` |

원본 diff 재구성: `mkdir /tmp/x && tar -xzf baseline/source-snapshot.tar.gz -C /tmp/x && diff -ruN /tmp/x/composeApp composeApp` 처럼 저장소 밖에 풀어 비교한다. archive는 비교 증거이며 commit이 아니다. 저장소 안에 풀지 않는다.

재현 방법(후속 단계용): 시작 시 위 status 지문과 manifest 검사를 다시 실행한다. 지문이 다르면 `git status`의 차이를 `baseline/git-status.txt`와 비교해 누구의 변경인지 기록한 뒤 진행한다. 이후 단계의 비교 기준은 "이 manifest + 각 단계의 변경 파일 목록·diff"다. commit·reset·clean·stash는 하지 않는다(D-09). 수정 전 원본이 필요한 파일은 담당자가 자기 단계 디렉터리에 사본 또는 `diff -u` 를 남긴다.

`build/`·`.gradle/` 등 ignore 대상 산출물은 manifest에 없다. 증거로 필요하면 각 단계가 자기 디렉터리로 복사한다.

## 1. Goal / User

**요청(사용자 승인 원문):** "클라우드와 오프라인 사용을 함께 고려한 저장 구조 확정", "휴대폰 내부 DB에 저장할 수 있도록 planning단계부터 QA까지".

**현재 상태(코드·보고서 확인):**
- 두 앱 모두 `AppContainer`가 `GraphMode.InMemoryDemo` 하나만 갖고 `InMemoryCareStore`로 화면을 구성한다(`composeApp/src/commonMain/kotlin/carefull/app/AppContainer.kt`). 앱을 종료하면 식사 시간·일정·복용 결과가 사라진다.
- Android: SQLCipher(`net.zetetic:sqlcipher-android` 4.9.0) 기반 `SqlCareStore`·`EncryptedPersistence`·Keystore 감싼 키 envelope가 있고 계측 테스트로 따로 검증됐지만 **화면에 연결되지 않았다.**
- iOS: Keychain 키(`WhenUnlockedThisDeviceOnly`, 비동기화)와 백업 제외 유틸·테스트만 있다. **암호화 DB 자체가 없다.**
- 공통 `CareEngine`/`CareState`가 revision·event 멱등·tombstone fence·outbox 규칙을 갖고 있으며, 메모리·Android SQL adapter가 같은 contract test를 통과한다. 동기화 전송·서버·ack는 없다.
- Android manifest에 INTERNET 권한이 없다. 앱은 현재 네트워크를 쓰지 않는다.

**사용자와 성공 장면:**
- 직접 사용자: 1인 개발자(프로젝트 소유자)가 Simulator/Emulator에서 합성 데이터로 확인한다.
- 성공 장면: 개발자가 iPhone Simulator와 Android Emulator에서 식사 시간을 저장하고 일정을 만든 뒤 한 건에 "복용함"을 기록한다. **앱을 강제 종료하고 다시 열면** 같은 식사 시간·일정·결과가 그대로 보인다. 네트워크를 끊어도 똑같이 동작한다. 전체 삭제 후 다시 열면 비어 있고, 지연 이벤트로도 되살아나지 않는다. DB·보조 파일은 백업 대상이 아니며 키가 없거나 틀리면 평문으로 열리지 않고 오류가 보인다.
- 클라우드 관점의 성공: 서버를 붙이지 않은 상태에서도 로컬 outbox·revision·tombstone이 재시작 뒤 보존되어, 나중에 동기화 transport를 붙일 때 저장 구조를 바꾸지 않아도 된다는 seam과 계약이 문서·테스트로 고정된다.

간접 사용자(복약 중인 성인 본인)에게는 MVP §6.8 "오프라인 기록은 암호화된 로컬 저장소에 대기" 요구의 기기 쪽 절반을 제공한다. 서버 동기화가 없으므로 MVP §9 "복구 후 중복 없이 동기화"는 완료되지 않는다.

## 2. In scope / Out of scope

Mode `HOLD_SCOPE`: 사용자가 명시한 목표(저장 구조 확정 + 양 플랫폼 내부 암호화 DB를 기존 화면에 연결, Planning→QA)를 그대로 범위로 삼는다. 범위를 넓히는 기능은 넣지 않는다.

### In scope

| # | 항목 | 근거 |
|---|---|---|
| S1 | **저장 구조 확정(cloud-ready, offline-first).** 기기 DB가 진실의 원천이고, 모든 사용자 변경은 한 transaction 안에서 현재 상태·이력·outbox(`sync-event` v1.0)·receipt·tombstone fence를 함께 기록한다. 향후 동기화를 위한 seam(outbox 조회, 원격 이벤트 적용, 미래의 전송 확인 지점)을 interface·문서로 정의하되 **구현은 로컬까지**다 | 사용자 요청, MVP §6.8·§7·§8, 데이터 문서 §3.1 |
| S2 | **iOS 암호화 DB 구현.** SQLCipher(또는 Architecture가 근거와 함께 고른 동등한 무료/커뮤니티 암호화 SQLite)를 iOS 앱·테스트 바이너리에 연결하고, 기존 Keychain 키·백업 제외 유틸과 결합한다. 공통 contract test를 통과한다 | 사용자 승인(이전 보류 (c) 대체), 이전 보고서 §5 |
| S3 | **Android 기존 암호화 저장 연결.** 이미 시험된 `SqlCareStore`/`EncryptedPersistence`/Keystore envelope를 앱 실행 경로(`MainActivity` → `AppContainer`)에 연결한다 | 사용자 승인, 이전 보고서 §1·§5 |
| S4 | **기존 화면 연결과 그래프 선택.** 기존 식사 시간 → 일정 → 오늘 일정 → 결과 → 삭제 화면이 암호화 DB 그래프로 동작한다. 실행 앱의 기본 그래프는 암호화 DB다. 메모리 그래프는 테스트·명시적 데모용으로만 남고, 보안 실패가 메모리/평문으로 조용히 바뀌지 않는다 | `AppContainer` 주석("A security failure never switches the graph silently"), D-05 |
| S5 | **영속·오프라인·transaction.** 프로세스 재시작 뒤 식사 설정·알람 일정·복용 기록·outbox·tombstone 보존. 네트워크 없이 모든 흐름 동작. 액션 단위 원자 쓰기(중간 실패 시 전부 롤백, 성공 표시 없음) | MVP §6.8·§8 |
| S6 | **키·실패 처리.** 키 생성/재사용, 키 누락·불일치·unwrap 실패·DB 손상·디스크 쓰기 실패 시 fail-closed: 평문 fallback·자동 초기화·메모리 대체 없이 사용자에게 저장 불가 상태를 보이고 기록 동작을 막는다. 문구는 기존 화면 스타일 안의 오류 상태로 표시(새 화면 디자인 아님) | MVP §8, 이전 D-05 |
| S7 | **삭제·비복원·백업 제외.** 전체 삭제 후 재시작해도 비어 있음, 지연 원격 이벤트 거부(tombstone fence 영속), DB와 모든 sidecar(WAL/SHM/journal/임시 파일)·키 envelope의 백업 제외를 실제 생성 파일 기준으로 read-back | MVP §7, 이전 AC-11~13 |

### Out of scope (이번 승인 범위 밖)

- 실제 클라우드 서비스 배포, 클라우드 제공자 선택·구매·계정 생성, 서버 API·DB 구현, 네트워크 전송 코드, INTERNET 권한 추가
- 로그인·계정·UID 매핑, 앱 잠금(생체/PIN)
- 외부로의 개인정보·건강정보 전송(분석·로그 수집 포함)
- 실제 알림 예약·권한·롤링 재예약
- 연구 참여자 배포, ad-hoc/TestFlight, 실기기 서명·설치 (Simulator/Emulator까지)
- 새 UI 재설계·새 화면 흐름. 저장 실패·키 오류의 오류 상태 표시만 기존 컴포넌트 범위에서 허용
- 질병 선택·정보 전달·콘텐츠·TTS 등 MVP의 다른 기능, MVP §10 제외 항목 전체
- `sync-event` v1.0 wire schema 변경(필요하다고 판단되면 Architecture가 사용자 결정으로 올린다, D-06)
- 키 회전·장기 DB migration 시험(스키마 버전 기록과 "알 수 없는 상위 버전 거부"만 범위, AC-11)
- 실제 iCloud/iTunes·Android 백업 **복원** 시험(설정·read-back·manifest 확인까지)
- 손상·키 분실 시 사용자가 누르는 "로컬 데이터 초기화" 복구 동작(D-04, 후속 결정)
- 이전 사이클 P3 3건(§7) — 이 작업에 섞지 않는다
- git commit·reset·clean·push

## 3. Acceptance criteria

모든 AC는 합성 데이터만 쓴다. 상태 `APPROVED · UNVERIFIED`: 판정 기준은 사용자 승인 목표에서 도출해 확정했고, 검증은 Implementation·Code Review·Basic QA가 기록한다. "양 플랫폼"은 iOS Simulator(기본 iPhone 17 Pro, iOS 26.x)와 Android Emulator(Android 16)를 뜻한다. "실행 앱 흐름"은 단위 테스트가 아니라 설치된 앱 화면에서 사람 또는 UI 자동화로 수행하고 화면 증거를 남긴다.

| ID | 사전 상태 | 동작 | 관찰 결과(판정 기준) |
|---|---|---|---|
| AC-01 | baseline(§0) 위의 새 후보 | `scripts/verify-local.sh`(또는 Architecture가 정한 단일 통합 명령) 실행 | 기존 단계 전부 + iOS 암호화 DB 연결·테스트가 포함되어 통과. 한 플랫폼이라도 실패하면 0이 아닌 종료 코드. iOS 앱·XCTest 바이너리에서 SQLCipher `cipher_version`이 비어 있지 않음을 출력 |
| AC-02 | 양 플랫폼 실행 앱, 깨끗한 설치 | 첫 실행 | 암호화 DB 그래프로 기동(메모리 그래프 아님)을 테스트·로그 표지로 판별 가능. 키가 플랫폼 보안 저장소에 생성되고 DB 파일이 지정 경로에 생성됨 |
| AC-03 | AC-02 이후 | 실행 앱: 식사 시간 3개 저장 → 식후 30분 일정 저장 → 오늘 일정에서 한 건 "복용함" → **앱 강제 종료(iOS `simctl terminate`, Android `am force-stop`) → 재실행** | 식사 시간·알람 설정·오늘 일정·해당 건의 `복용함`이 재시작 전과 같게 표시됨. 결과를 고르지 않은 건은 `scheduled`, `user_result` 없음 그대로 |
| AC-04 | AC-03 상태 | 같은 건 결과를 "건너뜀"으로 바꿈 → 재시작 | 최신 값 표시, 같은 `record_id`에 revision이 1 증가, 이전 revision은 이력으로 보존. 재시작 뒤 outbox에 순서대로 두 이벤트가 남음(테스트 또는 디버그 조회로 확인, 화면에 노출하지 않음) |
| AC-05 | 네트워크 차단(iOS Simulator: 호스트 네트워크 차단 또는 Network Link Conditioner 100% loss / Android: 비행기 모드) | AC-03 흐름 전체 + 재시작 | 모든 단계 성공, 네트워크 관련 오류·대기 없음. Android 병합 manifest에 INTERNET 권한이 없고 iOS 코드에 네트워크 호출이 없음을 정적 검사로 확인 |
| AC-06 | 양 플랫폼 SQL adapter | 공통 `CareStoreContract` 전체 + 재오픈 사례 | 메모리·Android SQL·iOS SQL adapter가 같은 contract test 통과: 멱등 `event_id`, 다른 본문 충돌, revision gap/stale 거부, tombstone 거부. **각 사례를 DB 닫기→재오픈 뒤 다시 판정**해도 결과가 같다(receipt·fence 영속) |
| AC-07 | 각 테이블 쓰기 직후 실패 주입(기존 `afterTableWrite` 방식의 실제 쓰기 중 실패) | 저장·결과 기록·전체 삭제 각각 | 성공 표시 없음, 오류 표시, 재오픈 시 직전 커밋 상태와 바이트 단위가 아닌 **논리 상태**(현재값·이력·outbox·receipt·fence)가 동일. 부분 저장 없음. 양 플랫폼 |
| AC-08 | 실행 앱에서 저장 실패를 주입할 수 있는 테스트 빌드 경로 | 결과 기록 시도 | 화면에 성공 문구 없이 오류 문구, 재시작 후 이전 값 유지. (실행 중 앱의 실패 주입은 이전 사이클에서 미실행이었던 항목) |
| AC-09 | 기존 DB 존재 | (a) 같은 키 재오픈 (b) 잘못된 키 (c) 키 삭제 후 재오픈 (d) Android envelope 변조 (e) DB 파일 손상 | (a) 성공 (b)~(e) 실패로 보고되고 **평문 DB 생성·메모리 대체·자동 삭제 없음**, DB 파일이 그대로 남음. 실행 앱에서는 (c)에 대해 저장 불가 오류 상태가 보이고 기록 버튼이 성공을 내지 않음. 양 플랫폼 |
| AC-10 | 테스트용 평문 marker를 담은 기록 저장 후 | DB·모든 sidecar·임시 파일·키 envelope·앱 로그의 raw bytes 검색 | marker와 raw key 미발견. marker 부재만으로 암호화를 판정하지 않고 AC-09(b)와 `cipher_version`을 함께 요구 |
| AC-11 | DB에 기록된 스키마 버전 | (a) 같은 버전 재오픈 (b) 앱이 아는 것보다 높은 버전 DB | (a) 정상 (b) fail-closed 오류, 데이터 변경 없음. 버전 기록 방식은 Architecture 선택 |
| AC-12 | 식사·알람·복용 기록 존재 | 실행 앱: 전체 삭제 취소 → 유지 확인 / 전체 삭제 확인 → 재시작 → 테스트 경로로 같은 `record_id`의 지연 upsert 적용 → 재시작 | 취소 시 유지. 확인 후 화면·조회 모두 빈 상태, 지연 이벤트 `RejectedByTombstone`, 재시작 뒤에도 비어 있음. 삭제 후 DB 파일에 이전 marker 미발견(Architecture가 정한 secure delete/VACUUM 등 방식의 결과로 판정) |
| AC-13 | iOS Simulator, DB 사용 후 | 디렉터리·DB·실제 생성된 모든 sidecar의 `isExcludedFromBackup` read-back, 재오픈·전체 삭제 후 재생성 뒤 재확인 / Keychain 속성 조회 | 모두 true(nil·오류·false는 FAIL). Keychain `WhenUnlockedThisDeviceOnly`·비동기화. 실제 복원은 `NOT_RUN`으로 명시 |
| AC-14 | Android APK | 병합 manifest·백업 규칙 dump, 실제 생성 파일 경로 목록과 대조 / 가능하면 `bmgr` 백업 dry-run | `dataExtractionRules`(cloud·device-transfer)와 11 이하 `fullBackupContent`가 DB·sidecar·envelope 경로를 모두 제외. 규칙에 없는 새 경로가 생기면 FAIL. 실제 복원은 `NOT_RUN` |
| AC-15 | 작업 시작 baseline(§0) | 최종 후보와 비교 | 사용자 기존 수정·삭제·미추적 파일 보존(변경은 각 단계가 선언한 파일만), 금지 데이터(약명·용량·처방·혈압·혈당·이미지·OCR·음성 원문·Google 계정 정보) 미포함, 새 네트워크 의존·외부 전송 없음, 새 commit 없음, 새 dependency는 무료/커뮤니티 라이선스와 출처·버전·고지 기록 |

오프라인·클라우드 경계: 서버가 없으므로 동기화 판정은 "로컬 outbox·fence가 영속되고 원격 적용 seam이 규칙대로 거부/수용한다"(AC-04·06·12)까지다. 전송·ack·서버 tombstone은 판정하지 않는다.

## 4. Constraints / Dependencies

**제약**
- 공통 로직(`CareEngine`)·화면·repository interface는 공통 모듈, 플랫폼 DB driver·키·백업 제외만 `expect/actual` (MVP §8).
- 키는 Keychain(`...ThisDeviceOnly`)/Keystore에서만. 코드·평문 파일·로그 금지. fail-closed(이전 D-05 유지).
- `sync-event` v1.0 schema·fixture 불변(D-06). 저장 형식은 typed column 원칙 유지(Android `SqlCareStore` 주석: JSON blob·자유 텍스트 없음) — 바꾸려면 Architecture가 근거를 남긴다.
- 합성 데이터만, 외부 전송 없음, 네트워크 권한 추가 없음.
- 기존 작업 트리 보존, commit 없음, 단계별 변경 파일 목록과 diff로 인계(이전 D-12 방식 재사용).
- 라이브러리는 무료/커뮤니티 우선(SQLCipher Community Edition은 BSD 계열 라이선스, 출처·버전·고지 기록). 유료 판·구매·계정 가입 없음.

**의존성**
- 도구: Xcode 26.5·iOS 26 Simulator, Android SDK·Emulator(Android 16), JDK 21, Gradle — 이전 사이클에서 동작 확인. iOS SQLCipher의 연결 방식(소스 vendoring/SPM/CocoaPods/KMP cinterop)과 x86_64·arm64 Simulator slice 링크는 **미확인 위험**이며 Architecture의 첫 gate다.
- 코드: `CareEngine`/`CareState`/`CareStoreContract`(공통), Android `SqlCareStore`·`EncryptedPersistence`·`AndroidSecureKeyProvider`, iOS `IosSecureKeyProvider`·`IosBackupExclusion`.
- 순서: Architecture에서 저장 구조·seam·iOS driver gate 확정 → 공통 contract(재오픈 사례 포함) → iOS adapter·Android 연결 병렬 → 그래프/화면 연결 → Review → QA(실행 앱 흐름).
- 관찰된 설계 위험(Architecture 판단 대상): 현재 `SqlCareStore`는 액션마다 `CareState` 전체를 다시 쓰고 `history`·`outbox`가 계속 커진다. 장기 사용 시 쓰기 비용·트랜잭션 크기 영향. 이번 범위에서 증분 쓰기로 바꿀지는 Architecture가 정한다(제품 결정 아님).
- 관찰된 위험: Keychain `WhenUnlockedThisDeviceOnly`는 기기 잠금 중 DB를 열 수 없다. 실제 알림·백그라운드 기록은 범위 밖이므로 지금은 영향이 없지만, 후속 알림 작업에서 키 접근성·파일 보호 등급 결정을 다시 해야 한다(§6 후속 항목).

## 5. Decisions

| ID | 결정 | 근거 | 승인 여부 |
|---|---|---|---|
| D-01 | 목표 = 저장 구조 확정 + 양 플랫폼 내부 암호화 DB를 기존 화면에 연결, Planning→QA 전 단계 | 사용자 요청 원문(Orca 지시) | **승인됨**(사용자, 2026-10-10 조정자 전달) |
| D-02 | iOS 암호화 DB 작업 수행. 이전 사이클의 iOS 보류 결정 (c)는 이 요청으로 **대체** | 사용자 승인(이전 대화), Orca 지시 | **승인됨** |
| D-03 | Android는 기존 시험된 암호화 저장소를 연결(재구현 아님) | 사용자 승인(이전 대화) | **승인됨** |
| D-04 | 키 누락·손상 등 열기 실패 시 오류 상태 표시 + 기록 차단, **자동 초기화·평문/메모리 대체 없음**. 사용자가 직접 누르는 "로컬 데이터 초기화" 복구 동작은 이번 범위에 넣지 않는다 | 이전 D-05(fail-closed) 승인의 직접 적용. 데이터를 지우지 않는 가장 보수적 선택이라 새 승인이 필요 없다 | 기존 승인에서 도출. 초기화 동작 추가는 후속 결정 |
| D-05 | 실행 앱 기본 그래프 = 암호화 DB. 메모리 그래프는 테스트·명시적 데모용 | `AppContainer` 설계 원칙, 사용자 목표 | 기존 승인에서 도출 |
| D-06 | `sync-event` v1.0 wire 계약 불변. 미래 동기화 seam(전송 확인·서버 tombstone·pull)은 interface 초안과 문서로만, wire 변경이 필요하면 사용자 결정으로 올림 | 데이터 문서 §3.1, 이전 D-10 | 승인 범위 안 |
| D-07 | 클라우드 제공자·배포·계정·전송 없음. "cloud-ready"는 seam·계약·로컬 영속까지 | Orca 지시 제외 범위 | **승인됨**(제외로 명시) |
| D-08 | 실행 대상은 iOS Simulator·Android Emulator. 실기기·배포 없음 | 이전 D-11 유지, Orca 지시 | 승인됨 |
| D-09 | commit·reset·clean·push 없음. baseline은 §0 manifest+status 지문, 단계별 diff로 인계 | Orca 지시, 이전 D-12 | **승인됨** |
| D-10 | 이전 P3 3건은 별도 작업. 이 task의 Review·QA는 그 항목을 새 결함으로 재판정하지 않되, 저장 연결로 영향이 바뀌면 기록 | 이전 보고서 §5, Orca 지시 | 승인 범위 안 |

Architecture로 넘기는 구현 선택(사용자 결정 불필요): iOS 암호화 SQLite 연결 방식·버전(무료/커뮤니티 우선, 출처·라이선스·고지 기록), SQLDelight 등 공통 SQL 계층 도입 여부 또는 플랫폼별 adapter 유지, 증분 쓰기 vs 전체 재기록, 스키마 버전 기록 방식, WAL/journal 모드와 임시 저장소 설정, 삭제 후 잔여 데이터 제거 방식(secure_delete/VACUUM/파일 재생성), 실행 중 실패 주입 경로(테스트 빌드 flag 등), 그래프 표지·디버그 조회 방식, 미래 동기화 seam interface 형태, subagent 배치.

## 6. Open questions

결과를 바꾸는 미결정 사항: **없음.** 목표·iOS 작업·Android 연결·제외 범위는 승인돼 있고, 키 실패 처리는 기존 fail-closed 승인을 보수적으로 적용했다(D-04). 따라서 Orca `ask`를 사용하지 않았다.

후속 작업에서 사용자 결정이 필요한 항목(이번 범위에 영향 없음, 기록만):
- F-01 키 분실·DB 손상 시 사용자 확인 후 로컬 데이터 초기화 동작을 제공할지와 문구.
- F-02 실제 알림·백그라운드 기록 도입 시 Keychain 접근성·iOS 파일 보호 등급(잠금 중 쓰기 가능 여부).
- F-03 클라우드 동기화 착수 시 제공자·리전·보존·계정·동의(MVP §7·§11-3과 연구윤리 절차에 따른 별도 승인).

## 7. 이전 사이클과의 관계

- 이전 AC-09~13 "일부 완료"의 원인이던 iOS 저장·실행 앱 실패 주입·sidecar 백업 제외는 이 task의 AC-07~AC-13이 이어받는다. 이전 PASS를 이 task의 후보에 재사용하지 않는다.
- 분리 유지하는 P3 3건: (1) iOS 화면 가장자리 잘린 버튼의 접근성 이름 공백, (2) iPhone SE 자동 화면 시험 2건 실패, (3) Android 8~10에서 시스템 바 테스트가 검사 없이 통과로 표시될 수 있음. 이 task에서 수정하지 않는다. 회귀 여부만 Review·QA가 기존 수준과 비교한다.

## 8. 검증 기록과 미실행

실행한 검증(읽기 전용): AGENTS.md·Planning SKILL·이전 보고서·보고서 가이드·이전 scope·MVP §6.8·§7·§8·§9·§11·데이터 문서 §3 확인, 저장 관련 코드(repository·container·Android SQL/암호화·iOS 키/백업) 확인, baseline 기록과 534개 manifest 자체 검사 OK, 이전 후보 129개 manifest 검사 OK, 조정자 지시(msg_6bc0dd7f75e6 "Review baseline must include original bytes")에 따라 소스 snapshot archive 생성·추출 검증 129/129 OK, 작성 후 status 지문 재확인(`140899…70b57` 불변).

미실행: 빌드·테스트 실행(Planning 범위 아님), iOS SQLCipher 연결 가능성 probe, 웹 조사.

Subagent: 사용하지 않았다. 이유 — 범위가 사용자 승인으로 이미 고정됐고 새 데이터 수집·외부 전송·연구 전제 변경이 없어 "연구 전제 조사자"가 필요 없으며, 범위·AC 대조 대상이 이전 scope·보고서·저장 코드로 좁아 담당자 단독 대조가 비용 대비 충분하다. 잔여 위험은 iOS driver 연결 가능성(기술 위험, Architecture gate)이다.

## 9. Next

`Architecture` — **READY** (Codex GPT-6.1 Sol). 입력: 이 문서, `baseline/`, 이전 architecture·review·QA 기록. 인계 유의 사항:
- 첫 gate로 iOS 암호화 SQLite의 앱·XCTest 링크와 `cipher_version`·실제 row read smoke를 확인하고, 실패 시 평문 우회 없이 사용자에게 보고한다.
- 저장 구조(S1)의 transaction 경계, outbox·fence 영속, 미래 동기화 seam을 계약·테스트 전략으로 고정한다.
- 각 Implementation task에 파일 소유권·시작 기준(§0 재검사)·변경 파일 목록을 포함한다.
