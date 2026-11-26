"""Does RunBindsAuditedBytes.test_final_completed_while_polling_is_used reach wait_for_final with an unparsable FINAL? (read-only probe)
usage: python3 -I probe_polling_test.py <path/to/scripts/test_ac05_harness.py>"""
import importlib.util, os, sys, unittest
spec = importlib.util.spec_from_file_location("t", sys.argv[1]); t = importlib.util.module_from_spec(spec); spec.loader.exec_module(t)
sess = t.sess
seen = []
real_read, real_wait = sess.read_final, sess.wait_for_final
def counting_read(p):
    r = real_read(p); seen.append(("read", r is not None)); return r
def tracing_wait(sdir, **kw):
    p = os.path.join(sdir, "FINAL.json")
    seen.append(("wait_entry_final_bytes", os.path.getsize(p) if os.path.exists(p) else None))
    return real_wait(sdir, **kw)
sess.read_final, sess.wait_for_final = counting_read, tracing_wait
r = unittest.TextTestRunner(verbosity=0).run(unittest.TestSuite([t.RunBindsAuditedBytes("test_final_completed_while_polling_is_used")]))
print("test ok:", r.wasSuccessful())
print("trace:", seen)
print("unparsed polls inside wait_for_final:", sum(1 for k, v in seen if k == "read" and v is False))
