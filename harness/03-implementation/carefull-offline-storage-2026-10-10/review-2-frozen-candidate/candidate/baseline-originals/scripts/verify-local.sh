#!/usr/bin/env bash
# One-command local verification (AC-01). Exits non-zero if ANY step fails; an unavailable Xcode destination is a
# failure (BLOCKED_ENV), never a silent skip. Android emulator tests run only with --with-emulator.
set -uo pipefail
cd "$(dirname "$0")/.."

SIM_ID="${CAREFULL_SIM_ID:-CEB78CCC-1804-44BB-83EB-3436F44A5E8A}" # iPhone 17 Pro, iOS 26.5
WITH_EMULATOR=0
[ "${1:-}" = "--with-emulator" ] && WITH_EMULATOR=1
mkdir -p build/evidence
status=0
summary=()

step() { # name, command...
  local name="$1"; shift
  echo "== $name"
  "$@"; local rc=$?
  if [ $rc -eq 0 ]; then summary+=("PASS         $name"); else summary+=("FAIL($rc)     $name"); status=1; fi
}

count_tests() { # dir -> fails unless tests>0 and skipped==0 and failures==0
  python3 - "$1" <<'PY'
import glob, re, sys
tot = skip = bad = 0
for f in glob.glob(sys.argv[1] + "/*.xml"):
    m = re.search(r'tests="(\d+)" skipped="(\d+)" failures="(\d+)"(?: errors="(\d+)")?', open(f).read())
    tot += int(m[1]); skip += int(m[2]); bad += int(m[3]) + int(m[4] or 0)
print(f"{sys.argv[1]}: tests={tot} skipped={skip} failed={bad}")
sys.exit(0 if tot > 0 and skip == 0 and bad == 0 else 1)
PY
}

echo "== G0 environment"; uname -m; java -version 2>&1 | head -1; xcodebuild -version | head -1

step "sync-event schema vs golden fixtures (AC-02)" python3 scripts/verify-contracts.py
rm -rf composeApp/build/test-results/testDebugUnitTest composeApp/build/test-results/iosX64Test # never count stale results
step "host unit tests (commonTest on Android JVM)" ./gradlew --no-daemon :composeApp:testDebugUnitTest
step "host test count>0, no skips" count_tests composeApp/build/test-results/testDebugUnitTest
step "iosX64 tests (commonTest on Kotlin/Native)" ./gradlew --no-daemon :composeApp:iosX64Test
step "iosX64 test count>0, no skips" count_tests composeApp/build/test-results/iosX64Test
step "Android debug APK" ./gradlew --no-daemon :composeApp:assembleDebug
step "iOS framework link (iosX64)" ./gradlew --no-daemon :composeApp:linkDebugFrameworkIosX64

if xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -showdestinations 2>/dev/null | grep -q "platform:iOS Simulator"; then
  step "Xcode Simulator build" xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
    -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath build/ios-derived build
  # Compose Multiplatform crashes at launch (PlistSanityCheck) without this key in the built app's Info.plist.
  step "app Info.plist has CADisableMinimumFrameDurationOnPhone=true" bash -c \
    "[ \"\$(/usr/libexec/PlistBuddy -c 'Print :CADisableMinimumFrameDurationOnPhone' build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app/Info.plist)\" = true ]"
  rm -rf build/evidence/ios-uitest.xcresult
  step "Simulator XCTest: hosted Keychain/backup read-back + XCUITest (launch, flow, touch targets, large text)" xcodebuild -project iosApp/iosApp.xcodeproj \
    -scheme iosApp -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath build/ios-derived \
    -resultBundlePath build/evidence/ios-uitest.xcresult test
  step "Simulator XCTest count>0, no skips" bash -c \
    "xcrun xcresulttool get test-results summary --path build/evidence/ios-uitest.xcresult | python3 -c 'import json,sys; d=json.load(sys.stdin); print(\"xcresult: tests=%s passed=%s failed=%s skipped=%s\" % (d[\"totalTestCount\"], d[\"passedTests\"], d[\"failedTests\"], d[\"skippedTests\"])); sys.exit(0 if d[\"totalTestCount\"] > 0 and d[\"failedTests\"] == 0 and d[\"skippedTests\"] == 0 else 1)'"
else
  summary+=("BLOCKED_ENV  Xcode Simulator build (no Simulator destination for scheme iosApp; install the Xcode platform component)")
  status=1
fi

if [ $WITH_EMULATOR -eq 1 ]; then
  step "Android emulator instrumentation (SQLCipher/Keystore/contract)" ./gradlew --no-daemon :composeApp:connectedDebugAndroidTest
fi

echo "== static checks"
step "no system clock reads outside the Clock adapter (AC-06)" bash -c \
  "! grep -rnE 'Clock\\.System|System\\.currentTimeMillis|NSDate\\(|TimeZone\\.currentSystemDefault' composeApp/src/commonMain"
step "git diff --check" git diff --check

echo; echo "== summary"; printf '%s\n' "${summary[@]}"
exit $status
