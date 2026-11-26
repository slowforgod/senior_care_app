#!/usr/bin/env bash
# Negative controls for scripts/setup-sqlcipher-ios.sh (CR-03): every consumed SQLCipher input is re-verified against the
# pinned archive on EVERY use, regardless of marker files, and a tampered cache never survives as linked input.
# Each scenario runs in its own temporary third-party directory seeded from the already verified archive.
# SETUP_SCRIPT (default scripts/setup-sqlcipher-ios.sh) lets the same controls be pointed at another version of the script.
set -uo pipefail
cd "$(dirname "$0")/.."
SETUP="${SETUP_SCRIPT:-scripts/setup-sqlcipher-ios.sh}"
GOOD="${SQLCIPHER_GOOD_ARCHIVE:-}"
if [ -z "$GOOD" ]; then
  bash scripts/setup-sqlcipher-ios.sh >/dev/null || { echo "BLOCKED: pinned archive unavailable" >&2; exit 3; }
  GOOD="build/third-party/SQLCipher.swift-4.10.0.tar.gz"
fi
GOOD="$(cd "$(dirname "$GOOD")" && pwd)/$(basename "$GOOD")"
SHA_PIN=99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98
[ "$(shasum -a 256 "$GOOD" | cut -d' ' -f1)" = "$SHA_PIN" ] || { echo "BLOCKED: seed archive is not the pinned archive" >&2; exit 3; }

fails=0; total=0
check() { # name, condition-rc
  total=$((total + 1))
  if [ "$2" -eq 0 ]; then echo "PASS  $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi
}
sha_of() { shasum -a 256 "$1" | cut -d' ' -f1; }

TMPS=()
cleanup() { for t in "${TMPS[@]:-}"; do [ -n "$t" ] && chmod -R u+w "$t" 2>/dev/null; rm -rf "$t"; done; }
trap cleanup EXIT

run_setup() { SQLCIPHER_THIRD_PARTY_DIR="$T" SQLCIPHER_ARCHIVE_SOURCE="${SRC_OVERRIDE:-$GOOD}" bash "$SETUP" 2>"$T.stderr"; }

fresh() { # prepares $T with a normal extraction, sets SLICE FW HDR LIC PRISTINE_*
  T="$(mktemp -d)"; TMPS+=("$T")
  SLICE="$(run_setup)" || { echo "FAIL  setup of a fresh cache"; fails=$((fails + 1)); total=$((total + 1)); return 1; }
  FW="$SLICE/SQLCipher.framework/SQLCipher"; HDR="$SLICE/SQLCipher.framework/Headers/sqlite3.h"; LIC="$T/SQLCipher.swift-4.10.0/LICENSE.md"
  P_FW="$(sha_of "$FW")"; P_HDR="$(sha_of "$HDR")"; P_LIC="$(sha_of "$LIC")"
  # what the old fast path trusted: a marker holding the archive hash
  echo "$SHA_PIN" > "$T/.sqlcipher-4.10.0.verified"
}

# 1. normal cache: succeeds, prints the slice, changes nothing
fresh && {
  out="$(run_setup)"; rc=$?
  check "normal cache: exit 0, slice printed, framework bytes unchanged" $([ $rc -eq 0 ] && [ "$out" = "$SLICE" ] && [ "$(sha_of "$FW")" = "$P_FW" ]; echo $?)
  check "normal cache: the check really read the archive (reports verified files)" $(grep -q "verified [0-9]* files against the archive" "$T.stderr"; echo $?)
}

# 2. framework executable tampered, marker and header intact: must not be consumed
fresh && {
  printf 'x' >> "$FW"
  run_setup >/dev/null; rc=$?
  check "framework executable tampered (marker+header intact): bytes restored from the verified archive or refused" $([ "$(sha_of "$FW")" = "$P_FW" ] || [ $rc -ne 0 ]; echo $?)
}

# 3. header, license, extra, missing file and executable bit
fresh && { echo '#define TAMPERED 1' >> "$HDR"; run_setup >/dev/null; rc=$?; check "header tampered: restored or refused" $([ "$(sha_of "$HDR")" = "$P_HDR" ] || [ $rc -ne 0 ]; echo $?); }
fresh && { echo 'tampered' >> "$LIC"; run_setup >/dev/null; rc=$?; check "LICENSE.md tampered: restored or refused" $([ "$(sha_of "$LIC")" = "$P_LIC" ] || [ $rc -ne 0 ]; echo $?); }
fresh && { echo x > "$SLICE/SQLCipher.framework/Headers/injected.h"; run_setup >/dev/null; rc=$?; check "extra file in the slice: removed or refused" $([ ! -e "$SLICE/SQLCipher.framework/Headers/injected.h" ] || [ $rc -ne 0 ]; echo $?); }
fresh && { rm -f "$FW"; run_setup >/dev/null; rc=$?; check "framework executable deleted: restored or refused" $([ "$(sha_of "$FW" 2>/dev/null)" = "$P_FW" ] || [ $rc -ne 0 ]; echo $?); }
fresh && { chmod a-x "$FW"; run_setup >/dev/null; rc=$?; check "framework executable bit cleared: restored or refused" $([ -x "$FW" ] || [ $rc -ne 0 ]; echo $?); }

# 4. the cached archive itself is tampered
fresh && {
  printf 'x' >> "$T/SQLCipher.swift-4.10.0.tar.gz"
  printf 'x' >> "$FW"
  run_setup >/dev/null; rc=$?
  check "cached archive tampered (good source available): archive replaced and tampered framework restored" $([ $rc -eq 0 ] && [ "$(sha_of "$T/SQLCipher.swift-4.10.0.tar.gz")" = "$SHA_PIN" ] && [ "$(sha_of "$FW")" = "$P_FW" ]; echo $?)
}
fresh && {
  printf 'x' >> "$T/SQLCipher.swift-4.10.0.tar.gz"
  bad="$(mktemp)"; TMPS+=("$bad"); echo "not the archive" > "$bad"
  SRC_OVERRIDE="$bad" run_setup >/dev/null; rc=$?
  check "cached archive tampered and no good source: refused (extracted cache is not trusted)" $([ $rc -ne 0 ]; echo $?)
}

# 5. wrong archive from scratch
T="$(mktemp -d)"; TMPS+=("$T"); echo "not the archive" > "$T.bad"; TMPS+=("$T.bad")
SRC_OVERRIDE="$T.bad" run_setup >/dev/null; check "wrong archive on an empty cache: refused" $([ $? -ne 0 ]; echo $?)

# 6. repair impossible: tampered cache and a directory that cannot be modified must fail, never pass
fresh && {
  printf 'x' >> "$FW"
  chmod a-w "$T"
  run_setup >/dev/null; rc=$?
  chmod u+w "$T"
  check "tampered cache that cannot be repaired: non-zero exit" $([ $rc -ne 0 ]; echo $?)
}

echo "sqlcipher setup negative controls: $((total - fails))/$total passed"
[ $fails -eq 0 ]
