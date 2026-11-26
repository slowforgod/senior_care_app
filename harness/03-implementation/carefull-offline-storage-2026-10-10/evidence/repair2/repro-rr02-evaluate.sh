#!/bin/bash
# RR-02 repro: `evaluate` with a malformed ('{') and a zero-byte FINAL.json. usage: repro-rr02-evaluate.sh <ios_ac05_session.py>; expected after the fix: rc 3 and retained capture
S="$1"; T=$(mktemp -d)
for v in '{' ''; do
  rm -rf "$T/session" "$T/ev"; mkdir -p "$T/session"; printf '%s' "$v" > "$T/session/FINAL.json"; : > "$T/session/capture.txt"
  python3 - "$T/marks.json" <<'PY'
import json,sys,time
t=time.time(); p={"udp4":1,"udp6":2,"tcp4":3}; c=lambda s:{"pid":1,"start":t+s,"end":t+s+5,"ports":p,"sent":["udp4","udp6","tcp4"],"ok":True}
json.dump({"readyEpoch":t,"controls":[c(10),c(20)],"clean":{"start":t+30,"end":t+60,"pids":[3,4]},"stopRequested":t+61},open(sys.argv[1],"w"))
PY
  echo "\$ evaluate with FINAL.json=$(printf '%q' "$v")"
  python3 -I "$S" evaluate --session "$T/session" --marks "$T/marks.json" --evidence-dir "$T/ev" 2>&1 | tail -4
  echo "rc=${PIPESTATUS[0]}"; echo "evidence dir contents: $(ls "$T/ev" 2>/dev/null | tr '\n' ' ')"
done
rm -rf "$T"
