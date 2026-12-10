#!/usr/bin/env bash
# M4 (spec §10.4): builds whisper.cpp for the two iOS targets from the pinned official source archive and fetches the
# pinned ggml-small q5_1 weights. Everything lands in the git-ignored build/ tree:
#   build/third-party/whisper/whisper.xcframework   ios-arm64 (iphoneos) + ios-x86_64-simulator, static libwhisper.a
#   build/third-party/whisper/headers/              whisper.h + ggml headers (cinterop include dir)
#   build/third-party/whisper/LICENSE               upstream MIT license (third-party notices)
#   build/app-assets/whisper/ggml-small-q5_1.bin    model bundled into the app (no download at runtime)
#
# Architecture 4.3 (carefull-voice-qa-m0-m1-2026-11-25/attempt3/prior-design.md): the source archive and the model are
# hash-verified on every use; compiled output is never trusted from a cache. Each run extracts into a fresh private
# work dir under /private/tmp (outside any .git), compiles both slices, merges the five expected static archives, checks
# arch/platform/minos 16.0, and publishes the new xcframework atomically. Metal ON (embedded library), Core ML OFF.
#
# Usage: scripts/setup-whisper-ios.sh [--skip-model]
# Offline: WHISPER_SOURCE_ARCHIVE=/path/v1.8.2.tar.gz and/or WHISPER_MODEL_SOURCE=/path/ggml-small-q5_1.bin
# (both are hash-verified exactly like a download). Non-zero on any download/hash/build/verification failure.
set -euo pipefail

VERSION=1.8.2
SOURCE_SHA256=bcee25589bb8052d9e155369f6759a05729a2022d2a8085c1aa4345108523077
SOURCE_URL="https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v${VERSION}.tar.gz"
# Hugging Face ggerganov/whisper.cpp, pinned commit (not "main"); sha256 = the LFS oid of that revision.
MODEL_NAME=ggml-small-q5_1.bin
MODEL_REVISION=5359861c739e955e79d9a303bcbc70fb988958b1
MODEL_SHA256=ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb
MODEL_BYTES=190085487
MODEL_URL="https://huggingface.co/ggerganov/whisper.cpp/resolve/${MODEL_REVISION}/${MODEL_NAME}"
MIN_IOS=16.0

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="${WHISPER_THIRD_PARTY_DIR:-$ROOT/build/third-party}/whisper"
ASSETS="${WHISPER_ASSETS_DIR:-$ROOT/build/app-assets}/whisper"
ARCHIVE="$DEST/whisper.cpp-${VERSION}.tar.gz"
SKIP_MODEL=0
[ "${1:-}" = "--skip-model" ] && SKIP_MODEL=1

sha_of() { shasum -a 256 "$1" | cut -d' ' -f1; }
die() { echo "setup-whisper-ios: $*" >&2; exit 1; }

# fetch <dest> <sha256> <url> <offline-source-or-empty>
fetch() {
  local out="$1" want="$2" url="$3" offline="$4"
  if [ -f "$out" ] && [ "$(sha_of "$out")" = "$want" ]; then return 0; fi
  rm -f "$out" "$out.part"
  if [ -n "$offline" ]; then cp "$offline" "$out.part"
  else curl --fail --silent --show-error --location --output "$out.part" "$url"; fi
  local got; got="$(sha_of "$out.part")"
  [ "$got" = "$want" ] || { rm -f "$out.part"; die "hash mismatch for $(basename "$out"): expected $want got $got"; }
  mv "$out.part" "$out"
}

mkdir -p "$DEST" "$ASSETS"
fetch "$ARCHIVE" "$SOURCE_SHA256" "$SOURCE_URL" "${WHISPER_SOURCE_ARCHIVE:-}"

WORK="$(mktemp -d /private/tmp/carefull-whisper.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT
# Safe extraction: reject absolute paths, "..", links and anything outside the single top directory.
python3 -I - "$ARCHIVE" "$WORK/src" "whisper.cpp-${VERSION}" <<'PY'
import sys, tarfile
archive, out, top = sys.argv[1:4]
with tarfile.open(archive) as tar:
    members = tar.getmembers()
    for m in members:
        parts = m.name.split("/")
        if m.name.startswith("/") or ".." in parts or parts[0] != top:
            sys.exit(f"unsafe archive member: {m.name}")
        if not (m.isfile() or m.isdir()):
            sys.exit(f"unsupported archive member type: {m.name}")
    # filter= needs Python 3.12 / patched 3.8+; Xcode build phases may run an older /usr/bin/python3. Members are
    # already limited to plain files and directories under one top directory, so plain extractall is equally safe.
    if hasattr(tarfile, "data_filter"):
        tar.extractall(out, members=members, filter="data")
    else:
        for m in members:
            m.mode &= 0o755
        tar.extractall(out, members=members)
PY
SRC="$WORK/src/whisper.cpp-${VERSION}"
[ -f "$SRC/include/whisper.h" ] && [ -f "$SRC/ggml/include/ggml.h" ] && [ -f "$SRC/LICENSE" ] || die "source layout unexpected"

build_slice() { # <sysroot> <arch> <out-dir>
  local sysroot="$1" arch="$2" out="$3"
  cmake -S "$SRC" -B "$out" -G "Unix Makefiles" \
    -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$sysroot" -DCMAKE_OSX_ARCHITECTURES="$arch" \
    -DCMAKE_OSX_DEPLOYMENT_TARGET="$MIN_IOS" -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_SERVER=OFF \
    -DWHISPER_COREML=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF \
    -DGGML_METAL=ON -DGGML_METAL_EMBED_LIBRARY=ON -DGGML_METAL_USE_BF16=OFF >"$out.configure.log" 2>&1 \
    || { tail -40 "$out.configure.log" >&2; die "cmake configure failed ($arch)"; }
  cmake --build "$out" --config Release --parallel 4 >"$out.build.log" 2>&1 \
    || { tail -40 "$out.build.log" >&2; die "cmake build failed ($arch)"; }
  local libs=("$out/src/libwhisper.a" "$out/ggml/src/libggml.a" "$out/ggml/src/libggml-base.a"
              "$out/ggml/src/libggml-cpu.a" "$out/ggml/src/ggml-metal/libggml-metal.a")
  for a in "${libs[@]}"; do [ -f "$a" ] || die "missing expected archive $a"; done
  mkdir -p "$out/merged"
  xcrun libtool -static -o "$out/merged/libwhisper.a" "${libs[@]}" 2>/dev/null || die "libtool merge failed ($arch)"
  [ "$(xcrun lipo -archs "$out/merged/libwhisper.a")" = "$arch" ] || die "merged archive arch is not $arch"
}

# platform / minos of every object member (LC_BUILD_VERSION): <archive> <IOS|IOSSIMULATOR>
check_objects() {
  local lib="$1" want_platform="$2" x
  x="$WORK/objcheck.$want_platform"; rm -rf "$x"; mkdir -p "$x"
  (cd "$x" && xcrun ar -x "$lib")
  local n=0 o
  for o in "$x"/*.o; do
    n=$((n + 1))
    local info; info="$(xcrun vtool -show-build "$o" 2>/dev/null)"
    grep -q "platform $want_platform\$" <<<"$info" || die "$(basename "$o"): platform is not $want_platform"
    grep -q "minos $MIN_IOS\$" <<<"$info" || die "$(basename "$o"): minos is not $MIN_IOS"
  done
  [ "$n" -gt 0 ] || die "no objects in $lib"
  local symbols; symbols="$(nm -g "$lib" 2>/dev/null)"  # no pipe into grep -q: SIGPIPE + pipefail
  grep -q " T _whisper_full\$" <<<"$symbols" || die "_whisper_full missing in $lib"
}

build_slice iphoneos arm64 "$WORK/device"
build_slice iphonesimulator x86_64 "$WORK/sim"
check_objects "$WORK/device/merged/libwhisper.a" IOS
check_objects "$WORK/sim/merged/libwhisper.a" IOSSIMULATOR

HEADERS="$WORK/headers"
mkdir -p "$HEADERS"
for h in "$SRC"/include/*.h "$SRC"/ggml/include/*.h; do
  [ -e "$HEADERS/$(basename "$h")" ] && die "conflicting header name $(basename "$h")"
  cp "$h" "$HEADERS/"
done
xcodebuild -create-xcframework \
  -library "$WORK/device/merged/libwhisper.a" -headers "$HEADERS" \
  -library "$WORK/sim/merged/libwhisper.a" -headers "$HEADERS" \
  -output "$WORK/whisper.xcframework" >/dev/null || die "xcframework creation failed"
python3 -I - "$WORK/whisper.xcframework/Info.plist" <<'PY' || die "xcframework slices are not exactly ios-arm64 + ios-x86_64-simulator"
import plistlib, sys
libs = plistlib.load(open(sys.argv[1], "rb"))["AvailableLibraries"]
got = sorted((l["SupportedPlatform"], l.get("SupportedPlatformVariant", ""), tuple(l["SupportedArchitectures"]),
              l["LibraryIdentifier"]) for l in libs)
want = sorted([("ios", "", ("arm64",), "ios-arm64"), ("ios", "simulator", ("x86_64",), "ios-x86_64-simulator")])
sys.exit(0 if got == want else f"unexpected slices {got}")
PY

# Atomic publish of the freshly built outputs only.
STAGE="$DEST/.stage.$$"
rm -rf "$STAGE"; mkdir -p "$STAGE"
cp -R "$WORK/whisper.xcframework" "$STAGE/whisper.xcframework"
cp -R "$HEADERS" "$STAGE/headers"
cp "$SRC/LICENSE" "$STAGE/LICENSE"
for item in whisper.xcframework headers LICENSE; do
  rm -rf "$DEST/$item"; mv "$STAGE/$item" "$DEST/$item"
done
rmdir "$STAGE"

if [ "$SKIP_MODEL" -eq 0 ]; then
  fetch "$ASSETS/$MODEL_NAME" "$MODEL_SHA256" "$MODEL_URL" "${WHISPER_MODEL_SOURCE:-}"
  [ "$(stat -f %z "$ASSETS/$MODEL_NAME")" = "$MODEL_BYTES" ] || die "model size is not $MODEL_BYTES"
  cat >"$ASSETS/manifest.json" <<JSON
{
  "format": "carefull-whisper-model/1",
  "file": "$MODEL_NAME",
  "bytes": $MODEL_BYTES,
  "sha256": "$MODEL_SHA256",
  "source": "huggingface.co/ggerganov/whisper.cpp",
  "revision": "$MODEL_REVISION",
  "license": "MIT (OpenAI Whisper weights, converted to ggml by whisper.cpp)"
}
JSON
fi

echo "$DEST/whisper.xcframework"
