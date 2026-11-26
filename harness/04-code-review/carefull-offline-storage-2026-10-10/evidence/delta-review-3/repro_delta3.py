"""Delta review 3 independent repros (read-only for the product; all writes go under --scratch).

usage: python3 -I repro_delta3.py --session-module <path/to/ios_ac05_session.py> --fixtures <path/to/test_ac05_harness.py> --scratch <dir>

Runs against either the frozen review-2 driver or the current one. Nothing calls xcodebuild, simctl, sudo or a Simulator:
`sh`, `xcodebuild`, `app_pids`, `listeners`, `announce_wait`, `wait_for_fresh_ready` are stubbed; `built_hashes`, `installed_identity`,
`wait_for_final`/`read_final`, `retain_evidence`, `judge` and `report` are the real code of the module under test.
"""
import argparse
import contextlib
import importlib.util
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import traceback

ap = argparse.ArgumentParser()
ap.add_argument("--session-module", required=True)
ap.add_argument("--fixtures", required=True)
ap.add_argument("--scratch", required=True)
A = ap.parse_args()


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


sess = load("ios_ac05_session_under_test", A.session_module)
fx = load("ac05_fixtures", A.fixtures)  # only GOOD_FINAL / good_marks / good_capture are used
print(f"# module {A.session_module} sha256 {sess.sha256_file(A.session_module)}")
REAL_SLEEP = time.sleep
NAMES = ("iosApp", "iosApp.debug.dylib", "Frameworks/SQLCipher.framework/SQLCipher")


def w(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write(data)


def rr01_case(label, rebuild_at):
    """rebuild_at: None | 'wait' (during the collector checkpoint) | 'control1' (after the post-READY re-check, during the first control)."""
    root = tempfile.mkdtemp(prefix="rr01-", dir=A.scratch)
    app, container, out = os.path.join(root, "derived/iosApp.app"), os.path.join(root, "sim/installed.app"), os.path.join(root, "out")
    xctestrun = os.path.join(root, "derived/x.xctestrun")
    sdir = os.path.join(root, "sessions/S1")
    for n in NAMES:
        w(os.path.join(app, n), "AUDITED " + n)
    w(xctestrun, "xctestrun v1")
    w(os.path.join(sdir, "READY.json"), "{}")
    w(os.path.join(sdir, "capture.txt"), "")
    saved = {k: getattr(sess, k) for k in ("APP", "OUT", "sh", "xctestrun_path", "xcodebuild", "app_pids", "listeners", "announce_wait",
                                           "wait_for_fresh_ready", "xcode_run_succeeded")}
    calls = {"xcodebuild": 0, "identity_built_side": []}

    def rebuild():
        for n in NAMES[:1]:
            w(os.path.join(app, n), "REBUILT_UNAUDITED " + n)

    def sh(*argv, **_kw):
        if "--json" in argv:
            w(argv[argv.index("--json") + 1], '{"audit":"ok"}')
            return subprocess.CompletedProcess(argv, 0, "AUDIT_RESULT exit=0\n", "")
        if "get_app_container" in argv:
            return subprocess.CompletedProcess(argv, 0, container + "\n", "")
        return subprocess.CompletedProcess(argv, 0, "", "")

    def install():
        for n in NAMES:
            os.makedirs(os.path.dirname(os.path.join(container, n)), exist_ok=True)
            shutil.copyfile(os.path.join(app, n), os.path.join(container, n))

    def xcodebuild(_udid, only, log, env_extra=None):
        calls["xcodebuild"] += 1
        if rebuild_at == "control1" and calls["xcodebuild"] == 1:
            rebuild()
        install()  # test-without-building installs whatever products are on disk
        if only == sess.CONTROL_TEST:
            return 0, "AC05_CONTROL begin pid=%d\nExecuted 1 test, with 0 failures\n** TEST EXECUTE SUCCEEDED **" % (100 + calls["xcodebuild"])
        w(os.path.join(sdir, "FINAL.json"), json.dumps(fx.GOOD_FINAL))
        return 0, "Test Case '-[iosAppUITests.CarefullFlowUITests testRestartKeepsMealTimesAlarmTodayAndTheChosenResult]' passed\n** TEST EXECUTE SUCCEEDED **"

    def wait_ready(_t, **_kw):
        if rebuild_at == "wait":
            rebuild()
        return (sdir, {"collector_pid": os.getpid(), "deadline_epoch": time.time() + 900, "script_sha256": sess.sha256_file(sess.COLLECTOR)})

    sess.APP, sess.OUT, sess.sh, sess.xctestrun_path = app, out, sh, (lambda: xctestrun)
    sess.xcodebuild, sess.app_pids = xcodebuild, (lambda udid: set())
    sess.listeners = lambda: ({"udp4": 1, "udp6": 2, "tcp4": 3}, (None, None, None, threading.Event()))
    sess.announce_wait = lambda *a, **k: {}
    sess.wait_for_fresh_ready = wait_ready
    sess.time.sleep = lambda s: REAL_SLEEP(min(s, 0.002))
    try:
        # prepare's identity record, computed by the module's own built_hashes() on the audited bytes
        os.makedirs(out, exist_ok=True)
        w(os.path.join(out, "audit.json"), '{"audit":"ok"}')
        json.dump({"hashes": sess.built_hashes(), "audit_sha256": sess.sha256_file(os.path.join(out, "audit.json"))}, open(os.path.join(out, "built-identity.json"), "w"))
        ns = argparse.Namespace(sim="SIM", app=app, wait_ready=5, pid_preflight=False, evidence_dir=os.path.join(root, "retained"))
        buf = io.StringIO()
        try:
            with contextlib.redirect_stdout(buf):
                rc = sess.cmd_run(ns)
        except SystemExit as e:
            rc = e.code
        except BaseException:  # noqa: BLE001
            rc = "EXC " + traceback.format_exc().strip().splitlines()[-1]
        vp = os.path.join(out, "verdict.json")
        v = json.load(open(vp)) if os.path.exists(vp) else None
        idp = os.path.join(out, "identity.json")
        ident = json.load(open(idp)) if os.path.exists(idp) else None
        lines = [l for l in buf.getvalue().splitlines() if l.startswith(("BLOCKED", "INCOMPLETE installed", "AC05_IOS_RUNTIME"))]
        print(f"[RR-01 {label}] rc={rc} xcodebuild_calls={calls['xcodebuild']} identity_ok={None if ident is None else ident['ok']} "
              f"identity_pre_ok={None if ident is None else ident.get('pre_flow_ok')} verdict={'none' if v is None else v['exit']} "
              f"built_identity_bound={None if v is None else bool(v.get('built_identity'))}")
        if v and v.get("built_identity"):
            b = v["built_identity"]
            print(f"    binding: prepared_hashes==audited:{b['prepared_hashes'] == json.load(open(os.path.join(out, 'built-identity.json')))['hashes']} "
                  f"prepared_audit_sha256={b['prepared_audit_sha256'][:12]} rerun_audit_sha256={b['rerun_audit_sha256'][:12]} audit_exit={b['audit_exit']}")
        for l in lines:
            print("    " + l[:220])
    finally:
        for k, val in saved.items():
            setattr(sess, k, val)
        sess.time.sleep = REAL_SLEEP


def rr02_evaluate(label, final_bytes):
    root = tempfile.mkdtemp(prefix="rr02-", dir=A.scratch)
    session = os.path.join(root, "session")
    os.makedirs(session)
    w(os.path.join(session, "capture.txt"), fx.good_capture())
    if final_bytes is not None:
        with open(os.path.join(session, "FINAL.json"), "wb") as f:
            f.write(final_bytes)
    marks = os.path.join(root, "marks.json")
    w(marks, json.dumps(fx.good_marks()))
    saved_out = sess.OUT
    sess.OUT = os.path.join(root, "out"); os.makedirs(sess.OUT)
    ns = argparse.Namespace(marks=marks, session=session, flow=None, evidence_dir=os.path.join(root, "retained"), audit_exit=0, identity_bad=False)
    t0 = time.time()
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf):
            rc = sess.cmd_evaluate(ns)
    except BaseException:  # noqa: BLE001
        rc = "EXC(would exit 1) " + traceback.format_exc().strip().splitlines()[-1][:120]
    finally:
        sess.OUT = saved_out
    kept = sorted(os.listdir(ns.evidence_dir)) if os.path.isdir(ns.evidence_dir) else []
    print(f"[RR-02 evaluate {label}] rc={rc} elapsed={time.time() - t0:.1f}s retained={kept}")


print("## RR-01: cmd_run with real built_hashes/installed_identity/judge; stubbed externals")
rr01_case("no rebuild", None)
rr01_case("rebuild during collector wait", "wait")
rr01_case("rebuild during control 1 (after the post-READY re-check)", "control1")

print("## RR-02: evaluate with good capture/marks and the FINAL variants")
rr02_evaluate("FINAL good (control)", json.dumps(fx.GOOD_FINAL).encode())
rr02_evaluate("FINAL '{'", b"{")
rr02_evaluate("FINAL zero bytes", b"")
rr02_evaluate("FINAL truncated half", json.dumps(fx.GOOD_FINAL).encode()[:40])
rr02_evaluate("FINAL 'null'", b"null")
rr02_evaluate("FINAL invalid utf-8", b"\xff\xfe{")
rr02_evaluate("FINAL missing", None)
print("## schema-malformed (valid JSON object, wrong field types; not producible by the collector, only by tampering/bug)")
rr02_evaluate("FINAL stats=[]", json.dumps(dict(fx.GOOD_FINAL, stats=[])).encode())
rr02_evaluate("FINAL started_epoch='x'", json.dumps(dict(fx.GOOD_FINAL, started_epoch="x")).encode())
rr02_evaluate("FINAL deeply nested", b"[" * 200000 + b"]" * 200000)

if hasattr(sess, "wait_for_final"):
    print("## wait_for_final: zero-byte FINAL completed by a writer 0.6 s later (the real O_EXCL-then-write window)")
    d = tempfile.mkdtemp(prefix="wff-", dir=A.scratch)
    p = os.path.join(d, "FINAL.json")
    open(p, "wb").close()
    seen = []
    real_read = sess.read_final

    def counting(path):
        r = real_read(path)
        seen.append(r is not None)
        return r
    sess.read_final = counting
    threading.Timer(0.6, lambda: w(p, json.dumps(fx.GOOD_FINAL))).start()
    t0 = time.time()
    got = sess.wait_for_final(d, timeout=5, poll_s=0.1)
    print(f"    returned_dict={isinstance(got, dict)} elapsed={time.time() - t0:.2f}s unparsed_polls_before_success={seen.count(False)}")
    sess.read_final = real_read
    print("## wait_for_final bound with a persistently empty FINAL (timeout=2 s, real sleep)")
    d2 = tempfile.mkdtemp(prefix="wff2-", dir=A.scratch)
    open(os.path.join(d2, "FINAL.json"), "wb").close()
    t0 = time.time()
    got = sess.wait_for_final(d2, timeout=2, poll_s=0.5)
    print(f"    returned={got} elapsed={time.time() - t0:.2f}s (default FINAL_WAIT_S={sess.FINAL_WAIT_S})")
