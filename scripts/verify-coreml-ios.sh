#!/bin/sh
# Xcode build phase (after Sources/Resources). Checks the e5 .mlpackage against build/app-assets/coreml/
# coreml-manifest.json, then writes e5-emb16.mlmodelc.sha256 (one "sha256  relative/path" line per file of the
# compiled model) next to the compiled model in the app. The app recomputes it before loading the model and turns
# voice Q&A off on any difference (spec §4.5, §10.3; 2026-11-30).
set -eu
src="$SRCROOT/../build/app-assets/coreml"
manifest="$src/coreml-manifest.json"
[ -f "$manifest" ] || { echo "error: $manifest missing (scripts/build-coreml-e5.py)" >&2; exit 1; }
n=$(plutil -extract files raw -o - "$manifest")
i=0
while [ "$i" -lt "$n" ]; do
  rel=$(plutil -extract "files.$i.path" raw -o - "$manifest")
  want=$(plutil -extract "files.$i.sha256" raw -o - "$manifest")
  got=$(shasum -a 256 "$src/$rel" | cut -d' ' -f1)
  [ "$got" = "$want" ] || { echo "error: $rel sha256 mismatch with coreml-manifest.json" >&2; exit 1; }
  i=$((i + 1))
done
app="$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH"
model="$app/e5-emb16.mlmodelc"
[ -d "$model" ] || { echo "error: compiled $model missing" >&2; exit 1; }
out="$app/e5-emb16.mlmodelc.sha256"
( cd "$model" && find . -type f | LC_ALL=C sort | while IFS= read -r f; do
    printf '%s  %s\n' "$(shasum -a 256 "$f" | cut -d' ' -f1)" "${f#./}"
  done ) > "$out"
[ -s "$out" ] || { echo "error: empty Core ML digest" >&2; exit 1; }
