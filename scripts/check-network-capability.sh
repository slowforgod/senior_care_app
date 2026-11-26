#!/usr/bin/env bash
# Static capability / packaging evidence. Usage: check-network-capability.sh <android-manifest|sources|release-apk|ios-linkage|ios-symbols|ios-release> [sim-id]
# Exit 0 = checked and clean, 1 = FAIL (capability / packaging violation found), 3 = UNKNOWN (an inspection tool or Gradle
# call failed, was silent, or returned output of the wrong shape: that is never "nothing found").
# Test seams: CAREFULL_IOS_APP (app bundle to audit), CAREFULL_GRADLEW (Gradle wrapper command), CAREFULL_DEBUG_APK / CAREFULL_RELEASE_APK.
set -uo pipefail
cd "$(dirname "$0")/.."
mode="${1:-}"
fail() { echo "FAIL: $*" >&2; exit 1; }
unknown() { echo "UNKNOWN: $*" >&2; exit 3; }
GRADLEW="${CAREFULL_GRADLEW:-./gradlew}"
IOS_APP="${CAREFULL_IOS_APP:-build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app}"
OUTF="$(mktemp)"; ERRF="$(mktemp)"
trap 'rm -f "$OUTF" "$ERRF"' EXIT

# inspect <label> <command...>: stdout -> $OUTF. The command must exit 0 and print something; otherwise UNKNOWN (exit 3).
inspect() {
  local label="$1"; shift
  "$@" >"$OUTF" 2>"$ERRF"; local rc=$?
  [ $rc -eq 0 ] || unknown "$label failed (rc=$rc): $(head -c 200 "$ERRF" | tr '\n' ' ')"
  [ -s "$OUTF" ] || unknown "$label returned no output"
}
# every non-blank line of $OUTF must be a bare symbol name (the shape of `nm -u`)
require_symbol_lines() { # label
  if grep -qvE '^[[:space:]]*([A-Za-z0-9_$.<>@]+)?[[:space:]]*$' "$OUTF"; then unknown "$1 output has unexpected lines: $(grep -vE '^[[:space:]]*([A-Za-z0-9_$.<>@]+)?[[:space:]]*$' "$OUTF" | head -2 | tr '\n' ' ')"; fi
}

case "$mode" in
android-manifest)
  for variant in debug release; do
    m=$(find composeApp/build/intermediates -name AndroidManifest.xml -path "*merged_manifest*" -path "*${variant}*" 2>/dev/null | head -1)
    [ -n "$m" ] || fail "no merged $variant manifest (build first)"
    grep -q '<manifest' "$m" || unknown "$variant merged manifest ($m) is not a manifest document"
    perms=$(grep -o 'uses-permission[^>]*android:name="[^"]*"' "$m" | sed 's/.*android:name="//; s/"//' | sort -u)
    echo "$variant merged manifest ($m) permissions: ${perms:-<none>}"
    echo "$perms" | grep -qE 'INTERNET|NETWORK_STATE|WIFI|CHANGE_NETWORK' && fail "$variant requests a network permission"
  done
  echo "no network permission in merged debug/release manifests" ;;
sources)
  pat='URLSession|NSURLSession|NSURLConnection|CFNetwork|NWConnection|NWPathMonitor|Alamofire|HttpURLConnection|OkHttp|okhttp3|java\.net\.(URL|Socket)|java\.net\.http|ktor|Retrofit|WebSocket|InetAddress|NSStream'
  hits=$(grep -rnE "$pat" composeApp/src iosApp/iosApp iosApp/iosAppTests 2>/dev/null | grep -v "^composeApp/src/androidInstrumentedTest" | grep -v "scripts/")
  [ -z "$hits" ] || { echo "$hits"; fail "network client symbol in app sources"; }
  echo "app sources: no network client symbol ($pat)"
  inspect "Gradle dependency resolution (debugRuntimeClasspath)" $GRADLEW --no-daemon -q :composeApp:dependencies --configuration debugRuntimeClasspath
  grep -q 'debugRuntimeClasspath' "$OUTF" && grep -q 'kotlin-stdlib' "$OUTF" || unknown "Gradle dependency output does not look like the debugRuntimeClasspath tree"
  grep -iE 'okhttp|ktor|retrofit|volley|cronet|httpclient|grpc' "$OUTF" && fail "network library in Android runtime classpath"
  echo "Android runtime classpath: no network library" ;;
release-apk)
  rel="${CAREFULL_RELEASE_APK:-$(ls composeApp/build/outputs/apk/release/*.apk 2>/dev/null | head -1)}"; dbg="${CAREFULL_DEBUG_APK:-$(ls composeApp/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)}"
  [ -n "$rel" ] && [ -n "$dbg" ] || fail "missing APKs (assembleDebug/assembleRelease first)"
  # each APK is inspected on its own: the debug positive control can never stand in for a failed read of the release APK
  count() { # apk, pattern -> prints the number of matching strings; UNKNOWN when the APK cannot be read
    inspect "unzip|strings of $(basename "$1")" bash -c 'set -o pipefail; unzip -p "$1" "classes*.dex" | strings -a' _ "$1"
    grep -q 'carefull' "$OUTF" || unknown "strings of $1 do not contain the app's own package: the dex was not really read"
    grep -c -E "$2" "$OUTF"
  }
  d=$(count "$dbg" 'carefull\.fail_once|OneShotFault'); [ -n "$d" ] || exit 3
  r=$(count "$rel" 'carefull\.fail_once|OneShotFault|carefull\.namespace'); [ -n "$r" ] || exit 3
  echo "debug APK injection strings: $d (positive control, must be > 0); release APK: $r (must be 0)"
  [ "$d" -gt 0 ] && [ "$r" -eq 0 ] || fail "debug-only code is not confined to the debug APK" ;;
ios-linkage)
  app="$IOS_APP"
  [ -d "$app" ] || fail "no built app"
  libs=""
  for f in "$app/iosApp" "$app/iosApp.debug.dylib"; do
    [ -f "$f" ] || { [ "$f" = "$app/iosApp.debug.dylib" ] && continue; fail "no app executable"; }
    inspect "otool -L $(basename "$f")" otool -arch x86_64 -L "$f"
    head -1 "$OUTF" | grep -q "^$f:" || unknown "otool -L $(basename "$f") output lacks its header line"
    libs="$libs
$(cat "$OUTF")"
  done
  echo "$libs" | grep -q '@rpath/SQLCipher.framework/SQLCipher' || fail "app does not link the embedded SQLCipher.framework"
  echo "$libs" | grep -q 'libsqlite3' && fail "app links the system SQLite"
  [ -f "$app/Frameworks/SQLCipher.framework/SQLCipher" ] || fail "SQLCipher.framework is not embedded"
  echo "linked non-system frameworks:"; echo "$libs" | grep -E '@rpath' | sort -u
  echo "network-related system libraries linked directly: $(echo "$libs" | grep -iE 'CFNetwork|Network.framework|NetworkExtension' | sort -u | tr '\n' ' ')"
  inspect "strings SQLCipher.framework" strings -a "$app/Frameworks/SQLCipher.framework/SQLCipher"
  ver=$(grep -o '4\.10\.0 community\|4\.10\.0' "$OUTF" | sort -u | tr '\n' ' ')
  [ -n "$ver" ] || fail "embedded SQLCipher.framework does not carry the pinned 4.10.0 version string"
  echo "embedded framework version strings: $ver" ;;
ios-symbols)
  app="$IOS_APP"
  [ -d "$app" ] || fail "no built app"
  pat='_(socket|connect|connectx|getaddrinfo|gethostbyname|sendto|recvfrom|CFStream[A-Za-z]*|CFSocket[A-Za-z]*|CFHTTP[A-Za-z]*|nw_[a-z_]+)$|NSURLSession|NSURLConnection|NWConnection|NWPathMonitor|CFNetwork'
  # all three target images must be inspected, each by its own successful, well-formed `nm -u`; a missing target is UNKNOWN too
  for f in "$app/iosApp" "$app/iosApp.debug.dylib" "$app/Frameworks/SQLCipher.framework/SQLCipher"; do
    [ -f "$f" ] || unknown "target image $f is missing; it cannot be reported as free of network imports"
    inspect "nm -u $(basename "$f")" nm -u -arch x86_64 "$f"
    require_symbol_lines "nm -u $(basename "$f")"
    syms=$(grep -E "$pat" "$OUTF" || true)
    [ -z "$syms" ] || { echo "$f: $syms"; fail "network symbol imported by $f"; }
    echo "$f: undefined network imports: none ($(grep -c . "$OUTF" | tr -d ' ') undefined symbols scanned)"
  done
  # positive control: the pattern must match a freshly compiled binary that really imports socket/connect/getaddrinfo
  tmp=$(mktemp -d)
  printf '#include <sys/socket.h>\n#include <netdb.h>\nint main(void){int s=socket(2,1,0);getaddrinfo(0,0,0,0);return s;}\n' > "$tmp/c.c"
  clang -arch x86_64 -o "$tmp/c" "$tmp/c.c" || { rm -rf "$tmp"; fail "control compile failed"; }
  nm -u -arch x86_64 "$tmp/c" | grep -qE "$pat" || { rm -rf "$tmp"; fail "symbol pattern control failed (socket program not matched)"; }
  rm -rf "$tmp"
  echo "positive control: pattern matches a compiled program importing socket/getaddrinfo" ;;
ios-release)
  sim="${2:?sim id}"
  rm -rf build/ios-derived-release
  xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Release -destination "platform=iOS Simulator,id=$sim" \
    -derivedDataPath build/ios-derived-release build > build/evidence/ios-release-build.log 2>&1 || fail "Release build failed (build/evidence/ios-release-build.log)"
  rel=build/ios-derived-release/Build/Products/Release-iphonesimulator/iosApp.app
  dbg=build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app
  pat='CAREFULL_FAIL_ONCE|CAREFULL_REMOVE_KEY|CAREFULL_NAMESPACE|DEBUG_FAULT_FIRED|DEBUG_KEY_REMOVAL'
  count() { # app dir -> number of injection strings in its executable/dylib images; UNKNOWN when any image cannot be read
    local images; images=$(find "$1" -maxdepth 1 -type f \( -name 'iosApp' -o -name '*.dylib' \)) || unknown "cannot list images of $1"
    [ -n "$images" ] || unknown "no app executable found in $1"
    local total=0 f c
    while IFS= read -r f; do
      inspect "strings $(basename "$f")" strings -a "$f"
      c=$(grep -c -E "$pat" "$OUTF"); total=$((total + c))
    done <<< "$images"
    echo "$total"
  }
  d=$(count "$dbg"); [ -n "$d" ] || exit 3
  r=$(count "$rel"); [ -n "$r" ] || exit 3
  echo "debug app injection strings: $d (positive control, must be > 0); Release app: $r (must be 0)"
  [ "$d" -gt 0 ] && [ "$r" -eq 0 ] || fail "debug-only code is not confined to the Debug build" ;;
*) fail "unknown mode '$mode'" ;;
esac
