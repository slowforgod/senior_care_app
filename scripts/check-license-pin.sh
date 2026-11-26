#!/usr/bin/env bash
# Dependency provenance gate (AC-15): pinned versions + hashes + complete license texts are present and consistent.
set -euo pipefail
cd "$(dirname "$0")/.."
PIN=99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98
fail() { echo "license pin check failed: $*" >&2; exit 1; }

grep -q "SHA256=$PIN" scripts/setup-sqlcipher-ios.sh || fail "setup script does not pin $PIN"
grep -q "$PIN" docs/third-party-notices.md || fail "notices do not record the archive hash"
grep -q 'sqlcipher = "4.9.0"' gradle/libs.versions.toml || fail "Android SQLCipher is not pinned to 4.9.0"
grep -q "4.9.0" docs/third-party-notices.md || fail "notices lack the Android version"
grep -q "54654692913a00047c6536845d5085ebf3bc7d29a2f9f6e351e1675b7fd5c0cc" docs/third-party-notices.md || fail "notices lack the Android AAR hash"

lic=docs/third-party/SQLCipher.swift-4.10.0-LICENSE.md
grep -q "Community Edition Open Source License" "$lic" || fail "iOS license text incomplete"
grep -q "Begin SQLite README.md" "$lic" || fail "iOS license lacks the bundled SQLite notice"
[ "$(wc -c < "$lic" | tr -d ' ')" -ge 23000 ] || fail "iOS license is shortened"
grep -q "ZETETIC LLC" docs/third-party/sqlcipher-android-4.9.0-LICENSE.txt || fail "Android license text missing"
# the extracted official archive's LICENSE.md must equal the copy kept in the repo
src=build/third-party/SQLCipher.swift-4.10.0/LICENSE.md
[ -f "$src" ] && cmp -s "$src" "$lic" || fail "repo license differs from the official archive's LICENSE.md"
# no commercial edition / SwiftPM remote / CocoaPods reference crept into the build
! grep -rnE "sqlcipher\.com|SQLCipher Commercial|pod ['\"]SQLCipher" composeApp/build.gradle.kts iosApp scripts/gen-ios-project.rb docs/build-toolchain.md 2>/dev/null | grep -v "^docs/build-toolchain.md.*Community" || fail "unexpected edition reference"
echo "license pin ok (iOS archive $PIN, Android 4.9.0)"
