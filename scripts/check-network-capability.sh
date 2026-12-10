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
    # 2026-12-08 (Android wiring, 현): the relay (voice Q&A, login) needs INTERNET and the offline notice reads
    # ACCESS_NETWORK_STATE. Nothing wider (Wi-Fi state, changing the network, nearby devices) is allowed.
    # 2026-12-09 (pill-envelope OCR, T4): CAMERA for the in-app CameraX screen (in-memory capture). Gallery photos come from
    # the permission-less system Photo Picker, so READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE stay outside the set.
    # allow-list of the reviewed set; any other merged permission (library or future) fails
    extra=$(echo "$perms" | grep -vE '^android\.permission\.(INTERNET|ACCESS_NETWORK_STATE|RECORD_AUDIO|POST_NOTIFICATIONS|RECEIVE_BOOT_COMPLETED|USE_EXACT_ALARM|SCHEDULE_EXACT_ALARM|CAMERA)$|\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$' | grep -v '^$')
    [ -z "$extra" ] || { echo "$extra"; fail "$variant requests a permission outside the reviewed set"; }
    echo "$perms" | grep -qx 'android.permission.INTERNET' || fail "$variant lacks INTERNET (the relay cannot be reached)"
  done
  echo "merged debug/release manifests: only the reviewed permissions (relay network, microphone, notifications, exact alarms, boot, camera)" ;;
sources)
  # Allow-list (spec §12.3, MVP §11-15): one approved HTTP client (Ktor) used only by the relay client code in
  # carefull/qa/llm/, at most one approved host, no other network API anywhere (recording/STT/storage included).
  # 2026-12-04 (MVP §11-15, Kakao login): the relay account routes in carefull/auth/ (AuthApi + its test) may import
  # Ktor and nothing else; they reuse the relay host from RelayConfig, so the one-host rule below is unchanged. The
  # Kakao login/API hosts are reached only by the Kakao iOS SDK (and its Alamofire) inside the SDK, never by app sources.
  # 2026-11-30 (online detection): IosNetworkMonitor.kt may use the NWPathMonitor C API to read the path status; it
  # contacts no host. Allow-list (2026-12-05, review W-3): in that file only the tokens nw_path_monitor_*,
  # nw_path_get_status, nw_path_status_* and NWPathMonitor are removed before the line is checked against $pat again,
  # so any other nw_* (nw_connection, nw_browser, nw_ws, nw_resolver, ...) or network API there still fails, and
  # nw_path_* anywhere else fails.
  pat='URLSession|NSURLSession|NSURLConnection|CFNetwork|NWConnection|NWPathMonitor|nw_[a-z_]+|Alamofire|HttpURLConnection|OkHttp|okhttp3|java\.net\.(URL|Socket)|java\.net\.http|ktor|Retrofit|WebSocket|InetAddress|NSStream'
  allowed='^composeApp/src/(commonMain|iosMain|androidMain|commonTest)/kotlin/carefull/qa/llm/'
  auth_allowed='^composeApp/src/(commonMain/kotlin/carefull/auth/AuthApi|commonTest/kotlin/carefull/auth/AuthApiTest)\.kt:[0-9]+:import io\.ktor\.[A-Za-z.]+$'
  monitor_allowed='^composeApp/src/iosMain/kotlin/carefull/qa/platform/IosNetworkMonitor\.kt:[0-9]+:'
  monitor_tokens='nw_path_monitor_[a-z_]+|nw_path_get_status|nw_path_status_[a-z]+|NWPathMonitor'
  hits=$(grep -rnE "$pat" composeApp/src iosApp/iosApp iosApp/iosAppTests 2>/dev/null | grep -v "^composeApp/src/androidInstrumentedTest" | grep -v "scripts/")
  bad=$(echo "$hits" | grep -vE "$allowed" | grep -vE "$auth_allowed" | grep -v '^$')
  # IosNetworkMonitor lines: drop the path-status tokens (and the file prefix), then the rest must not match $pat
  monitor_bad=$(echo "$bad" | grep -E "$monitor_allowed" | while IFS= read -r line; do
    rest=$(printf '%s' "$line" | sed -E "s#^[^:]+:[0-9]+:##; s#$monitor_tokens##g")
    printf '%s' "$rest" | grep -qE "$pat" && printf '%s\n' "$line"
  done)
  bad=$(echo "$bad" | grep -vE "$monitor_allowed" | grep -v '^$'; echo "$monitor_bad")
  bad=$(echo "$bad" | grep -v '^$')
  [ -z "$bad" ] || { echo "$bad"; fail "network client symbol outside the approved relay client (carefull/qa/llm, Ktor imports in carefull/auth/AuthApi(Test), path status in IosNetworkMonitor)"; }
  echo "app sources: network client symbols only in carefull/qa/llm, Ktor imports in carefull/auth/AuthApi(Test), path status in IosNetworkMonitor ($(echo "$hits" | grep -c . | tr -d ' ') allowed hits)"
  hosts=$(grep -rhoE 'https?://[A-Za-z0-9.-]+' composeApp/src/commonMain composeApp/src/iosMain composeApp/src/androidMain 2>/dev/null | grep -v 'schemas.android.com' | grep -vE '^https?://(127\.0\.0\.1|localhost)$' | sort -u)
  outside=$(grep -rlE 'https?://[A-Za-z0-9.-]+' composeApp/src/commonMain composeApp/src/iosMain composeApp/src/androidMain 2>/dev/null | grep -v 'AndroidManifest.xml' | grep -vE "$allowed")
  [ -z "$outside" ] || { echo "$outside"; fail "URL literal outside carefull/qa/llm"; }
  [ "$(echo "$hosts" | grep -c .)" -le 1 ] || { echo "$hosts"; fail "more than one approved host"; }
  echo "approved hosts in app sources: ${hosts:-<none yet>}"
  inspect "Gradle dependency resolution (debugRuntimeClasspath)" $GRADLEW --no-daemon -q :composeApp:dependencies --configuration debugRuntimeClasspath
  grep -q 'debugRuntimeClasspath' "$OUTF" && grep -q 'kotlin-stdlib' "$OUTF" || unknown "Gradle dependency output does not look like the debugRuntimeClasspath tree"
  # 2026-12-08 (Android Kakao login): the Kakao SDK (com.kakao.sdk) brings its own Retrofit/OkHttp stack, used only inside
  # the SDK (as the Kakao iOS SDK brings Alamofire). Hits inside the com.kakao.sdk subtree of the tree are allowed;
  # the same libraries anywhere else still fail.
  stray=$(awk '
    { d = index($0, "---"); }
    kd && d && d <= kd { kd = 0 }
    /com\.kakao\.sdk:/ { if (!kd) kd = d; next }
    !kd && tolower($0) ~ /retrofit|volley|cronet|httpclient|grpc|logging-interceptor|mockwebserver/ { print }
  ' "$OUTF")
  [ -z "$stray" ] || { echo "$stray"; fail "unapproved network library in Android runtime classpath"; }
  # OkHttp/Okio are allowed only as the engine of the approved Ktor client
  if grep -qiE 'okhttp' "$OUTF" && ! grep -q 'io.ktor:ktor-client-okhttp' "$OUTF"; then fail "OkHttp in the Android runtime classpath without the approved Ktor engine"; fi
  echo "Android runtime classpath: network libraries only from the approved Ktor client: $(grep -oE 'io\.ktor:[a-z0-9-]+|com\.squareup\.okhttp3:[a-z0-9-]+' "$OUTF" | sort -u | tr '\n' ' ')" ;;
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
  # Socket-level and Network.framework imports are never allowed. NSURLSession is the transport of the approved Ktor
  # Darwin engine (spec §12.3), so it is allowed in the app images (Kotlin code) but never in SQLCipher.
  pat='_(socket|connect|connectx|getaddrinfo|gethostbyname|sendto|recvfrom|CFStream[A-Za-z]*|CFSocket[A-Za-z]*|CFHTTP[A-Za-z]*|nw_[a-z_]+)$|NSURLConnection|NWConnection|NWPathMonitor|CFNetwork'
  sqlpat="$pat|NSURLSession"
  # all three target images must be inspected, each by its own successful, well-formed `nm -u`; a missing target is UNKNOWN too
  for f in "$app/iosApp" "$app/iosApp.debug.dylib" "$app/Frameworks/SQLCipher.framework/SQLCipher"; do
    [ -f "$f" ] || unknown "target image $f is missing; it cannot be reported as free of network imports"
    inspect "nm -u $(basename "$f")" nm -u -arch x86_64 "$f"
    require_symbol_lines "nm -u $(basename "$f")"
    p="$pat"; case "$f" in *SQLCipher*) p="$sqlpat";; esac
    syms=$(grep -E "$p" "$OUTF" || true)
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
