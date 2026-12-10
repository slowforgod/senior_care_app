#!/usr/bin/env bash
# AC-14 (static half): the built APK's manifest wires BOTH backup rule sets and each one excludes the database/file/sharedpref
# domains the store uses. Real generated paths are compared in android_installed_flow.py (inventory). Restore is NOT_RUN.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
AAPT="$(ls "$SDK"/build-tools/*/aapt2 | tail -1)"
for variant in debug release; do
  if [ "$variant" = debug ]; then
    apk="${CAREFULL_DEBUG_APK:-}"
  else
    apk="${CAREFULL_RELEASE_APK:-}"
  fi
  if [ -z "$apk" ]; then
    apk=$(ls composeApp/build/outputs/apk/"$variant"/*.apk | head -1)
  fi
  [ -f "$apk" ] || { echo "FAIL: missing $variant APK: $apk" >&2; exit 1; }
  manifest=$("$AAPT" dump xmltree --file AndroidManifest.xml "$apk")
  echo "$variant manifest attributes: $(echo "$manifest" | grep -oE 'allowBackup[^ ]*|fullBackupContent[^ ]*|dataExtractionRules[^ ]*' | sort -u | tr '\n' ' ')"
  echo "$manifest" | grep -q 'fullBackupContent' || { echo "FAIL: $variant manifest has no fullBackupContent (Android 11-)" >&2; exit 1; }
  echo "$manifest" | grep -q 'dataExtractionRules' || { echo "FAIL: $variant manifest has no dataExtractionRules (Android 12+)" >&2; exit 1; }
  for res in res/xml/backup_rules.xml res/xml/data_extraction_rules.xml; do
    # release builds shorten resource paths (res/Qq.xml): resolve the real file through the resource table
    name=$(basename "$res" .xml)
    real=$("$AAPT" dump resources "$apk" | grep -A1 "resource 0x[0-9a-f]* xml/$name\$" | grep -o 'res/[^ ]*\.xml' | head -1)
    [ -n "$real" ] || { echo "FAIL: $variant APK has no xml/$name resource" >&2; exit 1; }
    dump=$("$AAPT" dump xmltree --file "$real" "$apk")
    python3 -I - "$res" <<PY || exit 1
import re, sys
res = sys.argv[1]
dump = """$dump"""
sections = {"full-backup-content": ["full-backup-content"], "backup_rules": []}
# split by section when present (cloud-backup / device-transfer), otherwise the whole file is one section
parts = re.split(r"E: (cloud-backup|device-transfer) ", dump)
chunks = {"all": dump} if len(parts) == 1 else {parts[i]: parts[i + 1] for i in range(1, len(parts), 2)}
need = {("database", "."), ("file", "carefull/"), ("file", "profileInstalled"), ("sharedpref", ".")}
for name, text in chunks.items():
    got = set(re.findall(r'A: domain="([^"]+)".*\n\s+A: path="([^"]+)"', text))
    missing = need - got
    print(f"{res} [{name}] excludes: {sorted(got)}")
    if missing:
        sys.exit(f"FAIL: {res} [{name}] does not exclude {sorted(missing)}")
if "data_extraction_rules" in res and set(chunks) != {"cloud-backup", "device-transfer"}:
    sys.exit("FAIL: data_extraction_rules must declare both cloud-backup and device-transfer")
PY
  done
done
echo "backup rules: both rule sets exclude the store domains in debug and release APKs"
