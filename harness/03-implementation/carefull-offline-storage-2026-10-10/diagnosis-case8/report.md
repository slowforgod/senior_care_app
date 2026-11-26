# Case 8 진단 — 2026-11-18

작업 `carefull-offline-storage-2026-10-10`, Implementation 진단 1차 시도, agent `/root/implementation_diagnosis`. 진단만 수행했으며 수정하지 않았다. 부모가 iPhone 17 Pro Simulator `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`와 공유 Xcode/Gradle 출력을 독점 배정했다. HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`; 후보 manifest `harness/03-implementation/carefull-offline-storage-2026-10-10/candidate/candidate-sha256.txt`의 SHA-256은 `ebc4f4893b8377b33c52d09bd91116e2596995fee4ffc6a9fa4092cbd6e8f8d1`이다. probe 전후 manifest의 170개 항목이 모두 일치했다(종료 코드 0, `identity-after.txt`). 이 검사는 manifest 밖 파일의 동일성을 증명하지 않는다. 기존 작업 트리 변경은 보존했다.

## 관찰과 가설

Case 7과 8은 모두 첫 `open_` 탭 후 `result_taken missing`으로 실패했다. Case 8의 접근성 계층에는 저장 성공 메시지가 남아 있었으며, 이는 `openOccurrence`가 적용되지 않은 상황과 부합한다. 쓰기 가능한 상태에서 `openOccurrence`는 성공 메시지를 지우고 선택 항목을 설정한다. 가설은 스크롤 또는 레이아웃이 아직 움직이는 동안 첫 자동 탭이 발생해 버튼을 작동시키지 못한다는 것이다. 그렇다면 화면이 안정된 뒤 탭하면 해당 일정이 선택되어야 한다. 다른 가능성으로 첫 터치가 다른 이유로 가로채지거나 소비되었거나 일시적인 상태 때문에 핸들러가 실행되지 않았을 수 있다. 두 번째 탭만으로는 이런 가능성을 배제할 수 없다.

## Probe

`iosApp/iosAppUITests/CarefullFlowUITests.swift`를 임시로 한 곳 수정했다. 원래 첫 `open.tap()` 직후 성공 메시지와 결과 요소의 존재 여부, open 프레임과 터치 가능 여부를 출력했다. 결과가 없으면 기존 `waitForStableFrame(open)`을 호출하고 프레임과 터치 가능 여부를 출력한 뒤 다시 탭해 성공 메시지와 결과 요소의 존재 여부를 출력했다. 제품 코드는 바꾸지 않았다. 원본 파일은 `/private/tmp/carefull-case8-original.swift`에 백업했으며 SHA-256은 `965e0ec7d207922ff6b1fabab7ff22eea81fcdbfd647fb1128912465da69f281`이다. 수정된 테스트의 해시는 `edde373d52714ce17306ae7aae930b1a3e5e6beb10d30d072c2b39a02b4fe5c2`이며 시험 후 원본을 복원했다. Probe는 같은 테스트와 합성 fixture를 사용하지만 두 번째 탭과 진단 조회가 타이밍을 바꾸므로 원래 테스트의 통과로 볼 수 없다.

실행 명령, 2026-11-18 KST 약 00:29–00:32, 권한 상승 적용(샌드박스의 `simctl`은 CoreSimulator에 연결하지 못함):

```sh
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=CEB78CCC-1804-44BB-83EB-3436F44A5E8A' -derivedDataPath /private/tmp/carefull-case8-diagnosis-derived -resultBundlePath /Users/user/Desktop/harness/carefull/harness/03-implementation/carefull-offline-storage-2026-10-10/diagnosis-case8/probe.xcresult -only-testing:iosAppUITests/CarefullFlowUITests/testAfterMealFlowSavesScheduleAndRecordsResult test
```

종료 코드 0, 테스트 1건 통과, 실패 0건. 증거: `probe.log`, `probe.exit`, `probe.xcresult`. 첫 탭 직전 프레임의 y는 478, 높이는 56이었고, 탭 후에는 y=498, success=true, result=false, hittable=true였다. 프레임 안정화 확인(0.4초 간격 두 번 조회) 후 프레임은 y=498을 유지했고, 두 번째 탭 후 success=false, result=true가 됐다. 세 결과 선택지가 모두 나타났고 복용함 기록도 성공했다. 로그의 `DIAG_`와 `TOUCH_TARGET` 줄을 참고한다. 이 실행은 첫 탭이 선택으로 이어지지 않았고 이후 탭은 성공했음을 확인한다. 20포인트 프레임 변화는 이동·타이밍이 가능한 설명임을 뒷받침하지만, 이벤트 좌표나 핸들러 진입 계측이 없어 첫 터치가 실패한 정확한 이유는 입증하지 못한다. 제품 또는 XCTest 결함이라는 결론이나 안정화 후 첫 탭만으로 성공한다는 결론도 이 probe만으로는 입증하지 못한다. 원인 구분에는 추가적인 단일 탭 대조 실험 및/또는 핸들러·포인터 추적이 필요하다.

## 실행 자원과 정리

원래 XCTest 파일을 복원하고 manifest를 재검사해 170/170 일치를 확인했다. 제품 코드, 테스트 또는 설정 변경은 남기지 않았으며 probe 결과와 로그는 여기에 보존했다. 테스트 후 Simulator는 Shutdown으로 확인됐다. 명시적 shutdown은 이미 Shutdown 상태여서 코드 405를 반환했다. 프로세스 목록에서 xcodebuild 또는 UI 테스트 runner는 발견되지 않았다. Gradle daemon 프로세스는 남아 있으며 기존 VS Code 소유 daemon도 포함된다. 이 증거만으로 활성 빌드가 있거나 해당 daemon이 이 probe에서 시작됐다고 볼 수 없다. Derived data는 `/private/tmp/carefull-case8-diagnosis-derived`에 보존했고 공유 빌드 출력도 사용했다. 더 넓은 범위의 검사나 재시작 후 유지 검증은 수행하지 않았다. 원래 후보의 AC-03은 미해결이며 QA는 통과하지 않았다. 다음 담당자는 추가 진단 여부를 결정할 부모다. 수정 시 Implementation → 독립 Code Review → 영향받는 QA를 거친다.

## 첫 탭 대조 실험

두 번째 단일 테스트 실행은 같은 명령과 derived data를 사용하되 결과 경로와 로그를 `stable-first.xcresult` / `stable-first.log`로 바꿨다. 동작에 영향을 주는 유일한 probe는 원래 첫 탭 전에 `waitForStableFrame(open)`을 추가한 것이며, 진단 출력이 뒤따랐고 두 번째 탭은 없었다. 종료 코드 0, 테스트 1건 통과. 버튼 프레임은 처음 기록했을 때 y=478.67에서 안정화 확인 후 y=498.0으로 이동했다. 이후 첫 탭에서 success=false, result=true가 됐다. 이 대조 관찰은 첫 탭 전 위치가 안정될 때까지 기다렸을 때 이번 실행의 결과가 달라져 타이밍 가설을 뒷받침한다. 다만 프레임 안정성과 경과 시간의 효과를 분리하거나 실패한 탭의 물리적 기전을 증명하지는 못한다. 실제 사용자에게서의 동작을 입증하지도 않는다. 전체 로그와 결과 번들을 보존했다. 테스트 파일을 다시 복원했고 `identity-final.txt`에서 manifest 170개 모두 일치함을 확인했다(종료 코드 0). Simulator는 Shutdown이며 프로세스 조회에서 xcodebuild 또는 UI 테스트 runner는 발견되지 않았다(조회 종료 코드 1은 일치 항목이 없음을 뜻함). 수정은 하지 않았다.
