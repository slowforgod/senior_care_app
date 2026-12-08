# Android 빌드·실행·카카오 설정 (2026-12-08)

## 빌드
```bash
sh scripts/write-ios-secrets.sh          # .env → iosApp/iosApp/Secrets.xcconfig (이미 있으면 생략)
sh scripts/write-android-secrets.sh      # Secrets.xcconfig → android-secrets.properties (git 제외)
ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:assembleDebug
```
`android-secrets.properties`에는 릴레이 호스트·설치 토큰·카카오 네이티브 앱 키가 들어가며 BuildConfig로 APK에 박힌다(iOS Info.plist와 같은 방식). 값이 비면 Q&A는 "지금은 답할 수 없어요", 카카오 로그인은 "사용할 수 없어요"로 동작한다.

## 에뮬레이터 실행 (실기기 없이)
```bash
~/Library/Android/sdk/emulator/emulator -avd Medium_Phone_API_36 &
~/Library/Android/sdk/platform-tools/adb install -r composeApp/build/outputs/apk/debug/composeApp-debug.apk
```

## 알림 동작 (iOS와 같은 계획을 AlarmManager로)
- 복약·체크인 알림은 `AlarmManager.setAlarmClock`(정확한 시각, 절전 모드에서도 울림, `USE_EXACT_ALARM` 권한, 자동 허용. 구글 플레이 배포 때는 알람 앱 신고가 필요)으로 예약한다. 상태 표시줄에 알람 아이콘이 보인다.
- 약 먹음 / 약 안 먹음 / 기억이 안남 버튼은 알림에서 바로 기록한다(Android 12+는 잠금 해제 필요, iOS의 authenticationRequired와 동일).
- 재부팅·앱 업데이트·시간/시간대 변경 시 저장된 계획을 다시 예약한다(`RescheduleReceiver`).
- 알림 권한(Android 13+)과 마이크 권한은 사용하는 순간 시스템 창으로 묻는다.

## 카카오 개발자 설정 (앱 ID 1680531)
내 애플리케이션 → Carefull(앱 ID 1680531):
1. **앱 > 플랫폼 > Android 플랫폼 등록**
   - 패키지명: `carefull.foundation.dev`
   - 키 해시: 디버그 `xmpaCAB/kcuL+PLa8fqmQS+FOhI=` (이 Mac의 `~/.android/debug.keystore`). 릴리스 키스토어를 만들면 그 키 해시도 추가한다.
2. **앱 > 플랫폼 > iOS 플랫폼**: 번들 ID `carefull.foundation.dev` (이미 등록됨).
3. **제품 설정 > 카카오 로그인**: 활성화 **ON**. Redirect URI는 네이티브 SDK 로그인에는 필요 없다(앱이 `kakao<네이티브 앱 키>://oauth`로 돌아온다).
4. **제품 설정 > 카카오 로그인 > 동의항목**: 닉네임(`profile_nickname`)만 켠다. 회원번호는 기본 제공이고 이메일·프로필 사진 등은 켜지 않는다(서버가 저장하는 건 회원번호와 닉네임뿐).
5. **앱 > 일반 > 앱 키**: 네이티브 앱 키가 `iosApp/iosApp/Secrets.xcconfig`의 `KAKAO_NATIVE_APP_KEY`와 같아야 한다(Android도 같은 키를 쓴다).
6. 로그인이 `KOE` 오류로 거부되면 그 카카오 계정이 **앱 설정 > 팀원**에 등록돼 있는지, 위 1~4가 저장됐는지 확인한다(개발 중 앱은 팀원 계정만 허용되는 경우가 있다).
7. 서버(relay)의 `KAKAO_APP_ID`는 `1680531`, 탈퇴 시 연결 끊기를 쓰려면 `KAKAO_ADMIN_KEY` 시크릿이 필요하다(이미 쓰는 값 그대로).
