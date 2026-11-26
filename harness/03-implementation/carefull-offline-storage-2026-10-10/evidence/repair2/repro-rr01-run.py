"""RR-01 repro: cmd_run with every external effect stubbed (no xcodebuild/simctl/sudo, scratch output); the products change during the collector wait.
usage: python3 -I repro-rr01-run.py <ios_ac05_session.py>   expected after the fix: rc 3, no xcodebuild call."""
import importlib.util, json, os, subprocess, sys, tempfile, threading, time, argparse
spec = importlib.util.spec_from_file_location("s", sys.argv[1]); s = importlib.util.module_from_spec(spec); spec.loader.exec_module(s)
root = tempfile.mkdtemp(); out = os.path.join(root, "out"); sd = os.path.join(root, "sess"); os.makedirs(out); os.makedirs(sd)
P = {"iosApp": "a"*64, "iosApp.debug.dylib": "b"*64, "Frameworks/SQLCipher.framework/SQLCipher": "c"*64, "xctestrun": "d"*64}
json.dump({"hashes": P, "audit_sha256": "e"*64}, open(os.path.join(out, "built-identity.json"), "w"))
open(os.path.join(sd, "READY.json"), "w").write("{}"); open(os.path.join(sd, "capture.txt"), "w").close()
built = dict(P); calls = []
def wait(_t, **k):
    built["iosApp"] = "f"*64; print("-- during the wait the products under build/ios-derived are rebuilt --")
    return sd, {"collector_pid": os.getpid(), "deadline_epoch": time.time()+900, "script_sha256": s.sha256_file(s.COLLECTOR)}
def sh(*a, **k):
    if "--json" in a: open(a[a.index("--json")+1], "w").write("{}")
    return subprocess.CompletedProcess(a, 0, "AUDIT_RESULT exit=0\n", "")
def xb(u, only, log, env=None):
    calls.append(only); print("XCODEBUILD would run on the changed bytes:", only.split("/")[-1]); return 0, "Executed 1 test, with 0 failures\nAC05_CONTROL begin pid=1\n** TEST SUCCEEDED **"
def ident(u, prepared=None):
    print("installed_identity compares with:", "prepared audited hashes" if prepared else "live APP files"); return {"ok": True}
s.OUT = out; s.sh = sh; s.built_hashes = lambda: dict(built); s.announce_wait = lambda *a, **k: {}; s.wait_for_fresh_ready = wait
s.app_pids = lambda u: set(); s.listeners = lambda: ({"udp4": 1, "udp6": 2, "tcp4": 3}, (0, 0, 0, threading.Event())); s.xcodebuild = xb
s.xcode_run_succeeded = lambda l: True; s.installed_identity = ident; s.time.sleep = lambda x: None; s.FINAL_WAIT_S = 0.2
rc = s.cmd_run(argparse.Namespace(sim="SIM", app="APP", wait_ready=5, pid_preflight=False, evidence_dir=os.path.join(root, "ev")))
print(f"rc={rc} xcodebuild_calls={len(calls)}")
