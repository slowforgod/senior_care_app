"""Does `evaluate` keep the RR-01 binding? A verdict written the way cmd_run writes it (report(..., binding)), then `evaluate` on the same
session with the default-equivalent shared destination. usage: python3 -I probe_evaluate_binding.py <driver.py> <test_ac05_harness.py> <scratch>"""
import argparse, contextlib, importlib.util, io, json, os, sys, tempfile
def load(n, p):
    s = importlib.util.spec_from_file_location(n, p); m = importlib.util.module_from_spec(s); s.loader.exec_module(m); return m
sess, fx = load("d", sys.argv[1]), load("f", sys.argv[2])
root = tempfile.mkdtemp(prefix="evb-", dir=sys.argv[3]); sess.OUT = os.path.join(root, "out"); os.makedirs(sess.OUT)
session, dest = os.path.join(root, "session"), os.path.join(root, "durable", "ac05-session-S")
os.makedirs(session)
open(os.path.join(session, "capture.txt"), "w").write(fx.good_capture()); open(os.path.join(session, "FINAL.json"), "w").write(json.dumps(fx.GOOD_FINAL))
marks = fx.good_marks(); mp = os.path.join(root, "marks.json"); json.dump(marks, open(mp, "w"))
binding = {"prepared_hashes": {"iosApp": "a" * 64}, "prepared_audit_sha256": "e" * 64, "rerun_audit_sha256": "e" * 64, "audit_exit": 0}
with contextlib.redirect_stdout(io.StringIO()):
    rc_run = sess.report(marks, fx.good_capture(), fx.GOOD_FINAL, 0, {"ok": True}, True, sess.retain_evidence(session, dest), binding)
v1 = json.load(open(os.path.join(dest, "ac05-verdict.json")))
print(f"run-style report: rc={rc_run} durable built_identity bound={v1.get('built_identity') is not None}")
with contextlib.redirect_stdout(io.StringIO()):
    rc_ev = sess.cmd_evaluate(argparse.Namespace(marks=mp, session=session, flow=None, evidence_dir=dest, audit_exit=0, identity_bad=False))
v2 = json.load(open(os.path.join(dest, "ac05-verdict.json")))
print(f"evaluate (default --audit-exit 0, no identity input): rc={rc_ev} durable ac05-verdict.json built_identity={v2.get('built_identity')} (overwritten in place)")
print("SHA256SUMS lines:", open(os.path.join(dest, "SHA256SUMS")).read().count("\n"))
