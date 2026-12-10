#!/usr/bin/env bash
# M4 test fixture: one synthetic Korean question (macOS "Yuna" voice, not a person's recording) as raw 16 kHz mono
# little-endian Float32 in the git-ignored build/test-fixtures/whisper/. Used only by WhisperSpeechToTextTest.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/build/test-fixtures/whisper"
TEXT="혈압약은 아침에 먹어야 하나요, 저녁에 먹어야 하나요?"
mkdir -p "$OUT"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
say -v Yuna -o "$WORK/q.aiff" "$TEXT"
afconvert -f WAVE -d LEF32@16000 -c 1 "$WORK/q.aiff" "$WORK/q.wav"
python3 -I - "$WORK/q.wav" "$OUT/question.f32" <<'PY'
import sys
d = open(sys.argv[1], "rb").read(); i = 12
while i < len(d):
    cid, n = d[i:i + 4], int.from_bytes(d[i + 4:i + 8], "little")
    if cid == b"data":
        open(sys.argv[2], "wb").write(d[i + 8:i + 8 + n]); sys.exit(0)
    i += 8 + n + (n & 1)
sys.exit("no data chunk")
PY
printf '%s\n' "$TEXT" > "$OUT/question.txt"
echo "$OUT/question.f32"
