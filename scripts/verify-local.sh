#!/usr/bin/env bash
# One-command local verification (AC-01). Exits non-zero if ANY step fails; an unavailable Xcode destination or a
# missing/unbootable Android emulator is a failure (BLOCKED_ENV), never a silent skip. The Android emulator steps run
# only with --with-emulator (instrumentation suites, installed-app flows incl. force-stop restarts, airplane-mode run).
set -uo pipefail
cd "$(dirname "$0")/.."

SIM_ID="${CAREFULL_SIM_ID:-CEB78CCC-1804-44BB-83EB-3436F44A5E8A}" # iPhone 17 Pro, iOS 26.5
AVD="${CAREFULL_AVD:-Medium_Phone_API_36}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
export ADB
WITH_EMULATOR=0
[ "${1:-}" = "--with-emulator" ] && WITH_EMULATOR=1
mkdir -p build/evidence
status=0
blocked=0
summary=()

step() { # name, command...
  local name="$1"; shift
  echo "== $name"
  "$@"; local rc=$?
  if [ $rc -eq 0 ]; then summary+=("PASS         $name")
  elif [ $rc -eq 3 ]; then summary+=("BLOCKED_ENV  $name"); blocked=1 # environment limitation, never a pass
  else summary+=("FAIL($rc)     $name"); status=1; fi
}

count_tests() { # dir [required suite names...] -> fails unless tests>0, skipped==0, failures==0 and every named suite ran
  python3 - "$@" <<'PY'
import glob, re, sys
d, required = sys.argv[1], sys.argv[2:]
tot = skip = bad = 0
suites = {}
for f in glob.glob(d + "/*.xml"):
    t = open(f).read()
    m = re.search(r'<testsuite name="([^"]*)" tests="(\d+)" (?:skipped="(\d+)" )?failures="(\d+)"(?: errors="(\d+)")?', t)
    n, a, s, b, e = m[1], int(m[2]), int(m[3] or 0), int(m[4]), int(m[5] or 0)
    tot += a; skip += s; bad += b + e
    # the Android instrumentation report merges every class into one suite: count by test case class instead
    for c in re.findall(r'<testcase name="[^"]*" classname="([^"]*)"', t):
        suites[c.split(".")[-1]] = suites.get(c.split(".")[-1], 0) + 1
    suites.setdefault(n.split(".")[-1], a)
missing = [r for r in required if suites.get(r, 0) == 0]
print(f"{d}: tests={tot} skipped={skip} failed={bad} suites={len(suites)} missing_required={missing}")
sys.exit(0 if tot > 0 and skip == 0 and bad == 0 and not missing else 1)
PY
}

xctest_all() { # keeps the full log: it carries the hosted-test cipher_version / backup read-back lines
  xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination "platform=iOS Simulator,id=$SIM_ID" \
    -derivedDataPath build/ios-derived -resultBundlePath build/evidence/ios-uitest.xcresult \
    -skip-testing:iosAppTests/NetworkControlHostedTests test 2>&1 | tee build/evidence/ios-test.log
  return "${PIPESTATUS[0]}"
}

echo "== G0 environment"; uname -m; java -version 2>&1 | head -1; xcodebuild -version | head -1; sw_vers -productVersion
git rev-parse HEAD; git status --short | wc -l

step "sync-event schema vs golden fixtures (AC-02)" python3 scripts/verify-contracts.py
step "SQLCipher 4.10.0 Community archive: pinned hash verifies, framework slice extracted" bash scripts/setup-sqlcipher-ios.sh
step "SQLCipher pin negative control: a wrong archive is refused (non-zero)" bash -c \
  'tmp=$(mktemp -d); SQLCIPHER_THIRD_PARTY_DIR="$tmp" SQLCIPHER_ARCHIVE_SOURCE=docs/third-party-notices.md bash scripts/setup-sqlcipher-ios.sh >/dev/null 2>&1; rc=$?; rm -rf "$tmp"; [ $rc -ne 0 ]'
step "SQLCipher cache tamper negative controls: framework/header/license/extra/missing file, cached archive, unrepairable cache (CR-03)" bash scripts/test_setup_sqlcipher.sh
step "license pin: complete official license texts + notices present and unchanged" bash scripts/check-license-pin.sh

rm -rf composeApp/build/test-results/testDebugUnitTest composeApp/build/test-results/iosX64Test # never count stale results
step "host unit tests (commonTest on Android JVM)" ./gradlew --no-daemon :composeApp:testDebugUnitTest
step "host test count>0, no skips, SQL plan/engine/viewmodel suites ran" count_tests composeApp/build/test-results/testDebugUnitTest \
  SqlStateCodecPlanTest CareEngineRevisionTest MedicationFlowHydrationTest MedicationFlowStorageStateTest InMemoryCareStoreContractTest StorageOwnershipTest
step "iosX64 tests (commonTest + real SQLCipher store suites on Kotlin/Native)" ./gradlew --no-daemon :composeApp:iosX64Test
step "iosX64 test count>0, no skips, real iOS SQL suites ran" count_tests composeApp/build/test-results/iosX64Test \
  IosSqlCareStoreContractTest IosSqlNativeSuiteTest IosStoreFileSecurityTest IosBackupExclusionTest SqlStateCodecPlanTest IosStorageOwnerLifecycleTest StorageOwnershipTest
step "Android debug + release APK" ./gradlew --no-daemon :composeApp:assembleDebug :composeApp:assembleRelease
step "Android backup rules wired in both APKs and exclude the store domains (AC-14 static; restore NOT_RUN)" bash scripts/check-backup-rules.sh
step "Android lint (debug)" ./gradlew --no-daemon :composeApp:lintDebug
step "iOS framework link (iosX64)" ./gradlew --no-daemon :composeApp:linkDebugFrameworkIosX64

echo "== static checks (no network capability, debug-only sources, clock, diff)"
step "Android merged manifests (debug+release) request no network permission (AC-05/15)" bash scripts/check-network-capability.sh android-manifest
step "no network client in app sources or dependencies (AC-05/15)" bash scripts/check-network-capability.sh sources
step "debug-only fault injection/namespace is absent from the Release APK (AC-08)" bash scripts/check-network-capability.sh release-apk
step "no system clock reads outside the Clock adapter (AC-06)" bash -c \
  "! grep -rnE 'Clock\\.System|System\\.currentTimeMillis|NSDate\\(|TimeZone\\.currentSystemDefault' composeApp/src/commonMain"
step "git diff --check" git diff --check

if xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -showdestinations 2>/dev/null | grep -q "platform:iOS Simulator"; then
  step "Xcode Simulator build (Debug)" xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
    -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath build/ios-derived build
  # Compose Multiplatform crashes at launch (PlistSanityCheck) without this key in the built app's Info.plist.
  step "app Info.plist has CADisableMinimumFrameDurationOnPhone=true" bash -c \
    "[ \"\$(/usr/libexec/PlistBuddy -c 'Print :CADisableMinimumFrameDurationOnPhone' build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app/Info.plist)\" = true ]"
  step "iOS app embeds SQLCipher.framework and does not link the system SQLite (AC-01)" bash scripts/check-network-capability.sh ios-linkage
  rm -rf build/evidence/ios-uitest.xcresult
  step "Simulator XCTest: hosted Keychain/backup/encrypted-store checks + XCUITest (launch, flow, restart, failure, lost key, delete)" xctest_all
  step "Simulator XCTest count>0, no skips" bash -c \
    "xcrun xcresulttool get test-results summary --path build/evidence/ios-uitest.xcresult | python3 -c 'import json,sys; d=json.load(sys.stdin); print(\"xcresult: tests=%s passed=%s failed=%s skipped=%s\" % (d[\"totalTestCount\"], d[\"passedTests\"], d[\"failedTests\"], d[\"skippedTests\"])); sys.exit(0 if d[\"totalTestCount\"] > 0 and d[\"failedTests\"] == 0 and d[\"skippedTests\"] == 0 else 1)'"
  xcrun simctl boot "$SIM_ID" >/dev/null 2>&1; xcrun simctl bootstatus "$SIM_ID" -b >/dev/null 2>&1 # xcodebuild leaves it shut down; the app log needs a booted device
  step "iOS app + hosted XCTest both report the SQLCipher cipher_version (AC-01)" bash -c \
    "grep -q 'HOSTED_STORE cipher_version=4\\.' build/evidence/ios-test.log && xcrun simctl spawn $SIM_ID log show --last 3h --predicate 'eventMessage CONTAINS \"GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.\"' --style compact 2>/dev/null | grep -q 'GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4\\.'"
  # AC-05 iOS runtime: complete app capability audit + process-attributed packet observation (native control PIDs, clean flow window).
  # The privileged collector is started once by a human (sudo password typed in their own Terminal); without it this step is BLOCKED_ENV (3).
  step "iOS AC-05 observer harness lifecycle/verdict/audit negative controls (unprivileged)" python3 -I scripts/test_ac05_harness.py
  # One integrated run: everything unprivileged is qualified FIRST (build-for-testing, audit, built identity, PID preflight); only then the run pauses
  # at a bounded checkpoint (prints AC05_AWAITING_COLLECTOR + the one-time human command, runs $CAREFULL_AC05_NOTIFY_CMD if set) and proceeds only
  # with a collector armed AFTER the checkpoint began (the 15-minute collector watchdog therefore starts at the checkpoint, never before the builds).
  step "iOS AC-05 prepare: build-for-testing, capability audit, built identity, collector source/hash" python3 -I scripts/ios_ac05_session.py prepare --sim "$SIM_ID"
  step "iOS AC-05 runtime offline: PID preflight, then bounded fresh-collector checkpoint, then target-scoped packet observation across both PIDs (exit 3 = no fresh collector / unqualified)" \
    python3 -I scripts/ios_ac05_session.py run --sim "$SIM_ID" --pid-preflight --wait-ready "${CAREFULL_AC05_WAIT_SECONDS:-1800}"
  step "iOS AC-05 no-network-code: no socket/DNS/CFNetwork/URLSession/Network.framework imports in app, debug dylib, SQLCipher.framework" bash scripts/check-network-capability.sh ios-symbols
  step "iOS Release build excludes the debug-only injection (AC-08)" bash scripts/check-network-capability.sh ios-release "$SIM_ID"
else
  summary+=("BLOCKED_ENV  Xcode Simulator build (no Simulator destination for scheme iosApp; install the Xcode platform component)")
  status=1
fi

ensure_emulator() { # boots the AVD when no device is attached; non-zero = BLOCKED_ENV
  "$ADB" start-server >/dev/null 2>&1
  if ! "$ADB" devices | grep -q "emulator-.*device$"; then
    [ -x "$SDK/emulator/emulator" ] || { echo "no emulator binary under $SDK"; return 1; }
    nohup "$SDK/emulator/emulator" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot-save -gpu swiftshader_indirect \
      > build/evidence/emulator.log 2>&1 &
  fi
  local i=0
  until [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
    i=$((i + 1)); [ $i -gt 120 ] && { echo "emulator did not boot"; return 1; }; sleep 3
  done
  echo "emulator: $("$ADB" devices | grep emulator | head -1) android $("$ADB" shell getprop ro.build.version.release | tr -d '\r') api $("$ADB" shell getprop ro.build.version.sdk | tr -d '\r')"
}

if [ $WITH_EMULATOR -eq 1 ]; then
  step "Android emulator available (boot if needed)" ensure_emulator
  if "$ADB" devices | grep -q "emulator-.*device$"; then
    rm -rf composeApp/build/outputs/androidTest-results
    step "Android emulator instrumentation (shared SQL suites, SQLCipher/Keystore/contract, security, UI)" ./gradlew --no-daemon :composeApp:connectedDebugAndroidTest
    step "Android instrumentation count>0, no skips, required suites ran" count_tests composeApp/build/outputs/androidTest-results/connected/debug \
      AndroidSqlNativeSuiteTest SqlCareStoreContractTest PersistenceSecurityTest AccessibilityTreeTest AndroidStorageOwnerLifecycleTest
    step "install debug APK" ./gradlew --no-daemon :composeApp:installDebug
    rm -rf build/evidence/android-installed
    step "installed Android app: restart/failure/post-commit/lost-key/delete flows after force-stop + raw-file checks" \
      python3 -I scripts/android_installed_flow.py --evidence-dir build/evidence/android-installed
    step "installed Android app in airplane mode (AC-05): restart + delete flows" \
      python3 -I scripts/android_installed_flow.py --offline --evidence-dir build/evidence/android-installed-offline restart delete
  else
    summary+=("BLOCKED_ENV  Android emulator not available: instrumentation and installed-app flows not run")
    status=1
  fi
fi

echo; echo "== summary"; printf '%s\n' "${summary[@]}"
# exit 0 only when every gate passed; 1 = a gate failed; 3 = nothing failed but a gate is BLOCKED_ENV (not a pass)
if [ $status -ne 0 ]; then exit 1; elif [ $blocked -ne 0 ]; then exit 3; fi
exit 0
