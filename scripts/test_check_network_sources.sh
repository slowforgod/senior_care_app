#!/usr/bin/env bash
# Probe test for `check-network-capability.sh sources` (review W-3, 2026-12-05). Runs the checker on scratch copies of
# the app sources with one planted line each and checks the exit code: the IosNetworkMonitor exemption is an allow-list
# (nw_path_monitor_*, nw_path_get_status, nw_path_status_*, NWPathMonitor only) and Ktor imports are allowed in
# carefull/auth only in AuthApi.kt / AuthApiTest.kt. Gradle is replaced by a stub that prints a minimal dependency tree.
# Usage: scripts/test_check_network_sources.sh   (exit 0 = all probes as expected)
set -uo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cat >"$work/gradlew-stub" <<'STUB'
#!/usr/bin/env bash
printf 'debugRuntimeClasspath - Runtime classpath\n+--- org.jetbrains.kotlin:kotlin-stdlib:2.1.0\n+--- io.ktor:ktor-client-okhttp:3.0.0\n'
STUB
chmod +x "$work/gradlew-stub"

monitor=composeApp/src/iosMain/kotlin/carefull/qa/platform/IosNetworkMonitor.kt
failures=0

# probe <name> <expected exit> [<file> <line to append>]
probe() {
  local name="$1" want="$2" file="${3:-}" line="${4:-}"
  local tree="$work/$name"
  mkdir -p "$tree/scripts" "$tree/iosApp"
  cp "$root/scripts/check-network-capability.sh" "$tree/scripts/"
  mkdir -p "$tree/composeApp"
  cp -R "$root/composeApp/src" "$tree/composeApp/src"
  cp -R "$root/iosApp/iosApp" "$tree/iosApp/iosApp"
  [ -d "$root/iosApp/iosAppTests" ] && cp -R "$root/iosApp/iosAppTests" "$tree/iosApp/iosAppTests"
  if [ -n "$file" ]; then mkdir -p "$(dirname "$tree/$file")"; printf '%s\n' "$line" >>"$tree/$file"; fi
  CAREFULL_GRADLEW="$work/gradlew-stub" bash "$tree/scripts/check-network-capability.sh" sources >"$work/$name.out" 2>&1
  local rc=$?
  if [ "$rc" -eq "$want" ]; then
    echo "ok   $name (exit $rc)"
  else
    echo "FAIL $name: exit $rc, expected $want"; sed 's/^/     /' "$work/$name.out" | head -5
    failures=$((failures + 1))
  fi
  rm -rf "$tree"
}

probe baseline 0
probe monitor-path-status-allowed 0 "$monitor" '// nw_path_monitor_cancel(monitor); nw_path_status_unsatisfied; NWPathMonitor'
probe monitor-nw_browser 1 "$monitor" 'private val b = nw_browser_create(null, null)'
probe monitor-nw_connection 1 "$monitor" 'private val c = nw_connection_create(null, null)'
probe monitor-nw_ws 1 "$monitor" 'private val w = nw_ws_create_options(0)'
probe monitor-nw_resolver 1 "$monitor" 'private val r = nw_resolver_config_create_https(null)'
probe monitor-urlsession 1 "$monitor" 'private val s = NSURLSession.sharedSession'
probe monitor-path-plus-connection 1 "$monitor" 'val x = nw_path_get_status(p); nw_connection_start(c)'
probe path-monitor-elsewhere 1 composeApp/src/iosMain/kotlin/carefull/platform/Probe.kt 'val m = nw_path_monitor_create()'
probe ktor-in-auth-viewmodel 1 composeApp/src/commonMain/kotlin/carefull/auth/AuthViewModel.kt 'import io.ktor.client.HttpClient'
probe ktor-use-in-authapi 1 composeApp/src/commonMain/kotlin/carefull/auth/AuthApi.kt 'val k = io.ktor.client.HttpClient()'
probe ktor-import-in-authapi 0 composeApp/src/commonMain/kotlin/carefull/auth/AuthApi.kt 'import io.ktor.http.HttpMethod'

if [ "$failures" -ne 0 ]; then echo "$failures probe(s) failed"; exit 1; fi
echo "all probes as expected"
