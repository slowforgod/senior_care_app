#!/usr/bin/env python3
"""Unprivileged checks of the AC-05 observer harness: verdict logic, collector lifecycle (fake capture program), audit negative control.
Run: python3 -I scripts/test_ac05_harness.py   (no sudo, no network, no Simulator)."""
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, name + ".py"))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


sess = load("ios_ac05_session")
coll = load("ios_pktap_collector")
T0 = time.mktime((2026, 10, 12, 10, 0, 0, 0, 0, -1))


def _w(path, text):
    with open(path, "w") as f:
        f.write(text)


def line(t, proc, pid, dst_port, src_port=50000, v6=False, extra=""):
    st = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(int(t))) + ".%06d" % int((t % 1) * 1e6)
    a = "::1" if v6 else "127.0.0.1"
    return f"{st} (proc {proc}:{pid}{extra}) IP {a}.{src_port} > {a}.{dst_port}: UDP, length 21"


def good_marks():
    ports = {"udp4": 41001, "udp6": 41002, "tcp4": 41003}
    c1 = {"pid": 111, "start": T0 + 10, "end": T0 + 20, "ports": ports, "sent": ["udp4", "udp6", "tcp4"]}
    c2 = {"pid": 222, "start": T0 + 30, "end": T0 + 40, "ports": ports, "sent": ["udp4", "udp6", "tcp4"]}
    c1["ok"] = c2["ok"] = True
    return {"readyEpoch": T0, "controls": [c1, c2], "clean": {"start": T0 + 50, "end": T0 + 90, "pids": [333, 444]}, "stopRequested": T0 + 92}


def good_capture():
    out = []
    for pid, base in ((111, 12), (222, 32)):
        out.append(line(T0 + base, "iosApp", pid, 41001))
        out.append(line(T0 + base + 1, "iosApp", pid, 41002, v6=True))
        out.append(line(T0 + base + 2, "iosApp", pid, 41003))
    return "\n".join(out) + "\n"


GOOD_FINAL = {"result": "STOPPED_CLEAN", "stop_reason": "stop_file", "started_epoch": T0 - 5, "ended_epoch": T0 + 93, "capture_lines": 6,
              "stats": {"captured": 6, "received_by_filter": 6, "dropped_by_kernel": 0}}
FLOW_OK = {"ok": True}


class Verdict(unittest.TestCase):
    def j(self, marks=None, cap=None, final=GOOD_FINAL, audit=0, flow=FLOW_OK, ident=True):
        """Judges a session whose capture/FINAL were really written to a session directory and retained (CR-06)."""
        cap = good_capture() if cap is None else cap
        session = tempfile.mkdtemp(prefix="ac05-sess-"); dest = os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev")
        _w(os.path.join(session, "capture.txt"), cap)
        if final is not None:
            _w(os.path.join(session, "FINAL.json"), json.dumps(final))
        ev = sess.retain_evidence(session, dest)
        return sess.judge(marks or good_marks(), cap, final, audit, flow, ident, ev)

    def test_complete_method_passes_only_with_everything(self):
        v = self.j()
        self.assertEqual(v["exit"], 0, v)

    def test_unobserved_control_is_not_a_pass(self):
        cap = "\n".join(l for l in good_capture().splitlines() if "41002" not in l) + "\n"
        v = self.j(cap=cap)
        self.assertEqual(v["exit"], 3, v)
        self.assertTrue(any("udp6" in r and "NOT observed" in r for r in v["incomplete"]))

    def test_control_from_wrong_pid_is_not_attributed(self):
        cap = good_capture().replace("iosApp:111", "python3.11:111")
        self.assertEqual(self.j(cap=cap)["exit"], 3)

    def test_app_traffic_in_clean_window_fails(self):
        cap = good_capture() + line(T0 + 60, "iosApp", 333, 443, src_port=50123) + "\n"
        v = self.j(cap=cap)
        self.assertEqual(v["exit"], 1, v)

    def test_effective_process_attribution_counts(self):
        cap = good_capture() + line(T0 + 61, "mDNSResponder", 99, 53, extra=", eproc iosApp:333") + "\n"
        self.assertEqual(self.j(cap=cap)["exit"], 1)

    def test_filter_retained_record_of_another_process_is_incomplete_not_ignored(self):
        # the collector keeps only proc/eproc = iosApp; a retained record with no exact app attribution means the filter is not proven exact
        cap = good_capture() + line(T0 + 61, "mDNSResponder", 55, 5353) + "\n"
        v = self.j(cap=cap); self.assertEqual(v["exit"], 3, v)
        self.assertTrue(any("not attributed to the exact app" in r for r in v["incomplete"]))

    def test_flow_failure_is_exit_1(self):
        self.assertEqual(self.j(flow={"ok": False, "why": "x"})["exit"], 1)

    def test_kernel_drops_missing_final_and_unattributed_are_incomplete(self):
        f = dict(GOOD_FINAL, stats={"dropped_by_kernel": 2})
        self.assertEqual(self.j(final=f)["exit"], 3)
        self.assertEqual(self.j(final=None)["exit"], 3)
        self.assertEqual(self.j(final=dict(GOOD_FINAL, stats={}))["exit"], 3)
        self.assertEqual(self.j(cap=good_capture() + "2026-10-12 10:01:00.000001 IP 1.2.3.4 > 5.6.7.8: UDP\n")["exit"], 3)
        self.assertEqual(self.j(final=dict(GOOD_FINAL, result="STOPPED_UNCLEAN"))["exit"], 3)

    def test_deadline_stop_or_stop_before_flow_end_is_not_coverage(self):
        self.assertEqual(self.j(final=dict(GOOD_FINAL, stop_reason="deadline"))["exit"], 3)
        self.assertEqual(self.j(final=dict(GOOD_FINAL, ended_epoch=T0 + 70))["exit"], 3)  # collector ended before the clean flow ended
        self.assertEqual(self.j(final=dict(GOOD_FINAL, started_epoch=T0 + 20))["exit"], 3)  # armed after the first action

    def test_failed_or_unconfirmed_control_run_is_incomplete(self):
        m = good_marks(); m["controls"][0]["ok"] = False; m["controls"][0]["rc"] = 65
        v = self.j(marks=m); self.assertEqual(v["exit"], 3, v)

    def test_app_named_record_with_unknown_pid_is_not_attributed_to_this_run(self):
        cap = good_capture() + line(T0 + 60, "iosApp", 9999, 443) + "\n"
        v = self.j(cap=cap); self.assertEqual(v["exit"], 3, v)
        self.assertTrue(any("9999" in r or "target identity" in r for r in v["incomplete"]))

    def test_prefix_named_runner_is_reported_and_makes_the_run_incomplete(self):
        cap = good_capture() + line(T0 + 60, "iosAppUITests-Ru", 7777, 443) + "\n"
        v = self.j(cap=cap); self.assertEqual(v["exit"], 3, v)
        self.assertTrue(any("iosAppUITests-Ru" in n for n in v["notes"]))
        self.assertTrue(any("not attributed to the exact app" in r for r in v["incomplete"]))

    def test_lifecycle_needs_two_distinct_pids_and_separate_clean_pids(self):
        m = good_marks(); m["clean"]["pids"] = [333]
        self.assertEqual(self.j(marks=m)["exit"], 3)
        m = good_marks(); m["controls"][1]["pid"] = 111
        cap = good_capture().replace("iosApp:222", "iosApp:111")
        self.assertEqual(self.j(marks=m, cap=cap)["exit"], 3)
        m = good_marks(); m["clean"]["pids"] = [111, 444]
        self.assertEqual(self.j(marks=m)["exit"], 3)

    def test_action_before_ready_audit_and_identity(self):
        m = good_marks(); m["readyEpoch"] = T0 + 15
        self.assertEqual(self.j(marks=m)["exit"], 3)
        self.assertEqual(self.j(audit=3)["exit"], 3)
        self.assertEqual(self.j(audit=1)["exit"], 1)
        self.assertEqual(self.j(ident=False)["exit"], 3)

    # ---- CR-06: the decisive raw inputs are retained, hash-bound, and only ever target-filtered

    def test_complete_run_binds_capture_and_final_hashes_into_the_verdict(self):
        import hashlib
        v = self.j()
        self.assertEqual(v["exit"], 0, v)
        self.assertTrue(any("capture retained: sha256 " + hashlib.sha256(good_capture().encode()).hexdigest() in n for n in v["notes"]), v["notes"])
        self.assertTrue(any("collector FINAL retained" in n for n in v["notes"]))

    def test_retention_writes_hash_checked_copies_and_a_sums_file(self):
        import hashlib
        session = tempfile.mkdtemp(prefix="ac05-sess-"); dest = os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev")
        _w(os.path.join(session, "capture.txt"), good_capture()); _w(os.path.join(session, "FINAL.json"), json.dumps(GOOD_FINAL))
        ev = sess.retain_evidence(session, dest)
        self.assertEqual(ev["problems"], [])
        self.assertEqual(ev["capture"]["sha256"], hashlib.sha256(good_capture().encode()).hexdigest())
        self.assertEqual(open(ev["capture"]["copy"]).read(), good_capture())
        sums = open(os.path.join(dest, "SHA256SUMS")).read()
        self.assertIn(ev["capture"]["sha256"] + "  ac05-capture.txt", sums)
        self.assertIn(ev["final"]["sha256"] + "  ac05-collector-FINAL.json", sums)
        again = sess.retain_evidence(session, dest)  # replaying the same session is idempotent
        self.assertEqual(again["problems"], [])

    def test_missing_capture_or_final_makes_the_run_incomplete(self):
        for gone in ("capture.txt", "FINAL.json"):
            session = tempfile.mkdtemp(prefix="ac05-sess-"); dest = os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev")
            _w(os.path.join(session, "capture.txt"), good_capture()); _w(os.path.join(session, "FINAL.json"), json.dumps(GOOD_FINAL))
            os.remove(os.path.join(session, gone))
            ev = sess.retain_evidence(session, dest)
            final = None if gone == "FINAL.json" else GOOD_FINAL
            v = sess.judge(good_marks(), "" if gone == "capture.txt" else good_capture(), final, 0, FLOW_OK, True, ev)
            self.assertEqual(v["exit"], 3, (gone, v))
            self.assertTrue(any(gone in r for r in v["incomplete"]), (gone, v["incomplete"]))

    def test_no_retained_evidence_at_all_is_incomplete(self):
        v = sess.judge(good_marks(), good_capture(), GOOD_FINAL, 0, FLOW_OK, True, None)
        self.assertEqual(v["exit"], 3)
        self.assertTrue(any("not retained" in r for r in v["incomplete"]))

    def test_existing_different_copy_or_hash_mismatch_is_incomplete(self):
        session = tempfile.mkdtemp(prefix="ac05-sess-"); dest = os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev")
        _w(os.path.join(session, "capture.txt"), good_capture()); _w(os.path.join(session, "FINAL.json"), json.dumps(GOOD_FINAL))
        os.makedirs(dest); _w(os.path.join(dest, "ac05-capture.txt"), "a different earlier capture\n")
        ev = sess.retain_evidence(session, dest)
        self.assertTrue(any("different hash" in p for p in ev["problems"]), ev)
        self.assertEqual(sess.judge(good_marks(), good_capture(), GOOD_FINAL, 0, FLOW_OK, True, ev)["exit"], 3)
        # the judged capture is not the retained one
        ok = self.j()
        self.assertEqual(ok["exit"], 0)
        good_ev = sess.retain_evidence(session, os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev2"))
        self.assertEqual(sess.judge(good_marks(), good_capture(), GOOD_FINAL, 0, FLOW_OK, True, good_ev)["exit"], 0)  # same bytes judged and retained
        changed = good_capture().replace("length 21", "length 22", 1)  # judged bytes differ from the retained bytes
        v = sess.judge(good_marks(), changed, GOOD_FINAL, 0, FLOW_OK, True, good_ev)
        self.assertEqual(v["exit"], 3)
        self.assertTrue(any("retained capture hash differs" in r for r in v["incomplete"]))

    def test_capture_must_account_for_the_collectors_own_counters(self):
        self.assertEqual(self.j(final=dict(GOOD_FINAL, capture_lines=5))["exit"], 3)
        self.assertEqual(self.j(final=dict(GOOD_FINAL, stats=dict(GOOD_FINAL["stats"], captured=7)))["exit"], 3)
        v = self.j(final={k: v for k, v in GOOD_FINAL.items() if k != "capture_lines"})
        self.assertEqual(v["exit"], 3)

    def test_unrelated_traffic_or_payload_is_never_copied_to_durable_evidence(self):
        for extra, needle in (("2026-10-12 10:01:00.000001 (proc curl:5) IP 1.2.3.4.1 > 5.6.7.8.2: UDP, length 5\n", "not attributed to the exact target"),
                              ("\t0x0000:  4500 003c 1c46 4000 4006\n", "payload hexdump")):
            session = tempfile.mkdtemp(prefix="ac05-sess-"); dest = os.path.join(tempfile.mkdtemp(prefix="ac05-dur-"), "ev")
            _w(os.path.join(session, "capture.txt"), good_capture() + extra); _w(os.path.join(session, "FINAL.json"), json.dumps(GOOD_FINAL))
            ev = sess.retain_evidence(session, dest)
            self.assertIsNone(ev["capture"])
            self.assertTrue(any(needle in p for p in ev["problems"]), ev)
            self.assertFalse(os.path.exists(os.path.join(dest, "ac05-capture.txt")), "unrelated content must not reach the durable directory")

    def test_parser_reads_the_real_positive_control_format_with_date(self):
        recs, st = sess.parse_capture("2026-10-12 09:32:08.838308 (proc python3.11:13386) IP 127.0.0.1.51199 > 127.0.0.1.54329: UDP, length 24\n")
        self.assertEqual(st["unattributed"], 0)
        self.assertEqual(recs[0]["procs"], [("proc", "python3.11", 13386)])


FAKE = r'''#!/usr/bin/env python3
import signal, sys, time
mode = sys.argv[1]
if mode == "noarm":
    time.sleep(30); sys.exit(0)
if mode == "dies":
    sys.stderr.write("tcpdump: listening on pktap,all, link-type PKTAP\n"); sys.stderr.flush(); sys.exit(2)
sys.stderr.write("tcpdump: listening on pktap,all, link-type PKTAP (Apple DLT_PKTAP), snapshot length 524288 bytes\n"); sys.stderr.flush()
def stop(*a):
    if mode == "deaf": return
    sys.stderr.write("6 packets captured\n6 packets received by filter\n0 packets dropped by kernel\n"); sys.stderr.flush(); sys.exit(0)
signal.signal(signal.SIGINT, stop)
n = 0
while True:
    n += 1
    sys.stdout.write("2026-10-12 10:00:%02d.000001 (proc iosApp:1) IP 127.0.0.1.1 > 127.0.0.1.2: UDP, length 1\n" % (n % 60)); sys.stdout.flush()
    time.sleep(0.1)
'''


class Collector(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp(prefix="ac05-coll-")
        self.sd = os.path.join(self.d, "s"); os.mkdir(self.sd, 0o700)
        self.fake = os.path.join(self.d, "fake.py"); _w(self.fake, FAKE)
        self.uid, self.gid = os.getuid(), os.getgid()

    def run_c(self, mode, deadline=30, arm=3, stop_after=None):
        import threading
        argv = [sys.executable, self.fake, mode]
        if stop_after is not None:
            threading.Timer(stop_after, lambda: _w(os.path.join(self.sd, "STOP"), "x")).start()
        return coll.run_collector(self.sd, self.uid, self.gid, argv, deadline, arm_timeout=arm, install_signals=False)

    def test_stop_file_stops_cleanly_with_counters_and_ready_before_stop(self):
        final, rc = self.run_c("ok", stop_after=1.5)
        self.assertEqual(rc, 0, final)
        self.assertEqual(final["result"], "STOPPED_CLEAN"); self.assertEqual(final["stop_reason"], "stop_file")
        self.assertEqual(final["stats"]["dropped_by_kernel"], 0)
        self.assertTrue(os.path.exists(os.path.join(self.sd, "READY.json")))
        self.assertGreater(final["capture_lines"], 5)
        self.assertEqual(oct(os.stat(os.path.join(self.sd, "capture.txt")).st_mode & 0o777), "0o600")

    def test_deadline_stops_without_any_human_or_stop_file(self):
        t = time.time(); final, rc = self.run_c("ok", deadline=2)
        self.assertEqual(final["stop_reason"], "deadline"); self.assertEqual(rc, 0); self.assertLess(time.time() - t, 10)

    def test_not_listening_is_arm_failed_and_no_ready(self):
        final, rc = self.run_c("noarm", arm=1)
        self.assertEqual((final["result"], rc), ("ARM_FAILED", 3))
        self.assertFalse(os.path.exists(os.path.join(self.sd, "READY.json")))

    def test_capture_program_dying_is_unclean_not_pass(self):
        final, rc = self.run_c("dies")
        self.assertEqual(rc, 3); self.assertEqual(final["result"], "STOPPED_UNCLEAN"); self.assertEqual(final["stop_reason"], "capture_program_exited")

    def test_unstoppable_capture_is_killed_and_reported_unclean(self):
        coll.STOP_GRACE_SECONDS = 1
        final, rc = self.run_c("deaf", stop_after=1)
        self.assertEqual(rc, 3); self.assertTrue(final.get("killed_after_grace"))

    def test_second_session_cannot_overwrite_existing_outputs(self):
        self.run_c("ok", deadline=1)
        with self.assertRaises(FileExistsError):
            self.run_c("ok", deadline=1)

    def test_main_refuses_arguments_and_non_root(self):
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_pktap_collector.py"), "--evil"], capture_output=True, text=True)
        self.assertEqual(r.returncode, 2)
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_pktap_collector.py")], capture_output=True, text=True)
        self.assertEqual(r.returncode, 2); self.assertIn("sudo", r.stderr)

    def test_fixed_privileged_invocation(self):
        self.assertEqual(coll.TCPDUMP_ARGV[0], "/usr/sbin/tcpdump")
        self.assertIn("pktap,all", coll.TCPDUMP_ARGV); self.assertEqual(coll.TCPDUMP_ARGV[coll.TCPDUMP_ARGV.index("-Q") + 1], "proc = iosApp or eproc = iosApp")
        self.assertEqual(coll.DEADLINE_SECONDS, 900)
        self.assertNotIn("-w", coll.TCPDUMP_ARGV)  # no raw pcap file, only the filtered text

    def test_real_tcpdump_parses_the_metadata_filter_before_needing_privilege(self):
        base = ["/usr/sbin/tcpdump"] + [a for a in coll.TCPDUMP_ARGV[1:] if a != coll.TARGET_FILTER]
        ok = subprocess.run(coll.TCPDUMP_ARGV, capture_output=True, text=True, timeout=30)
        self.assertNotIn("invalid expression", ok.stderr); self.assertNotIn("cannot parse", ok.stderr)  # fails later at interface creation (not root)
        bad = subprocess.run(base + ["bogus = x"], capture_output=True, text=True, timeout=30)
        self.assertIn("invalid expression", bad.stderr)  # negative control: the check can fail

    def test_stats_parser(self):
        self.assertEqual(coll.parse_stats("4 packets captured\n9 packets received by filter\n1 packets dropped by kernel\n"),
                         {"captured": 4, "received_by_filter": 9, "dropped_by_kernel": 1})


class Audit(unittest.TestCase):
    def mk(self, src):
        d = tempfile.mkdtemp(prefix="ac05-audit-"); app = os.path.join(d, "fake.app"); os.mkdir(app)
        open(os.path.join(d, "c.c"), "w").write(src)
        subprocess.run(["clang", "-arch", "x86_64", "-o", os.path.join(app, "fakeApp"), os.path.join(d, "c.c")], check=True, capture_output=True)
        import plistlib
        plistlib.dump({"CFBundleExecutable": "fakeApp", "CFBundleIdentifier": "x"}, open(os.path.join(app, "Info.plist"), "wb"))
        subprocess.run(["codesign", "--force", "-s", "-", app], check=True, capture_output=True)  # the audit needs a readable signature
        return app, os.path.join(d, "out.json")

    def run_a(self, src):
        app, out = self.mk(src)
        return subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_network_audit.py"), "--app", app, "--json", out], capture_output=True, text=True), out

    def test_socket_importing_app_fails_the_audit(self):
        r, out = self.run_a('#include <sys/socket.h>\n#include <netdb.h>\nint main(void){int s=socket(2,1,0);getaddrinfo(0,0,0,0);return s;}\n')
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertEqual(json.load(open(out))["classes"]["network_symbol_imports"]["status"], "FAIL")

    def test_dynamic_lookup_without_enumerated_call_sites_is_unknown_not_a_pass(self):
        r, out = self.run_a('#include <dlfcn.h>\nint main(void){return dlopen("/usr/lib/libz.dylib",1)==0;}\n')
        self.assertEqual(r.returncode, 3, r.stdout)
        self.assertEqual(json.load(open(out))["classes"]["dynamic_lookup"]["status"], "UNKNOWN")

    def test_program_without_any_network_or_dynamic_use_is_complete(self):
        r, out = self.run_a('int main(void){return 0;}\n')
        self.assertEqual(r.returncode, 0, r.stdout)

    def test_url_loading_selector_literal_is_unknown_not_silent(self):
        r, out = self.run_a('const char *s = "dataTaskWithURL:completionHandler:";\nint main(void){return s[0];}\n')
        self.assertEqual(r.returncode, 3, r.stdout)
        self.assertEqual(json.load(open(out))["classes"]["invoking_selector_and_function_literals"]["status"], "UNKNOWN")


class AuditInspectionFailures(unittest.TestCase):
    """CR-04: a failing, silent or garbled inspection tool on ONE target image is UNKNOWN (exit 3), never absence/pass.
    The tool wrapper breaks only calls that mention the target; every other call (and the whole control run) uses the real tool."""
    @classmethod
    def setUpClass(cls):
        d = tempfile.mkdtemp(prefix="ac05-auditfail-")
        cls.d = d
        cls.app = os.path.join(d, "fake.app")
        os.makedirs(os.path.join(cls.app, "Frameworks"))
        open(os.path.join(d, "a.c"), "w").write('#include <stdio.h>\nint main(void){puts("first-image-literal");return 0;}\n')
        open(os.path.join(d, "b.c"), "w").write('#include <stdio.h>\nint two(void){return puts("second-image-literal");}\n')
        subprocess.run(["clang", "-arch", "x86_64", "-o", os.path.join(cls.app, "fakeApp"), os.path.join(d, "a.c")], check=True, capture_output=True)
        subprocess.run(["clang", "-arch", "x86_64", "-dynamiclib", "-o", os.path.join(cls.app, "Frameworks", "Two.dylib"), os.path.join(d, "b.c")], check=True, capture_output=True)
        import plistlib
        plistlib.dump({"CFBundleExecutable": "fakeApp", "CFBundleIdentifier": "x"}, open(os.path.join(cls.app, "Info.plist"), "wb"))
        subprocess.run(["codesign", "--force", "--deep", "-s", "-", cls.app], check=True, capture_output=True)

    @classmethod
    def tearDownClass(cls):
        import shutil
        shutil.rmtree(cls.d, ignore_errors=True)

    def audit(self, tool=None, mode=None, target="Two.dylib", only_arg=None):
        env = dict(os.environ)
        if tool:
            wrap = tempfile.mkdtemp(prefix="wrap-", dir=self.d)
            real = subprocess.run(["xcrun", "-f", tool], capture_output=True, text=True).stdout.strip() or f"/usr/bin/{tool}"
            script = os.path.join(wrap, tool)
            open(script, "w").write(f'''#!/bin/bash
hit=0; need={(only_arg or '')!r}
for a in "$@"; do case "$a" in *{target}*) hit=1;; esac; done
if [ -n "$need" ]; then f=0; for a in "$@"; do [ "$a" = "$need" ] && f=1; done; [ $f -eq 1 ] || hit=0; fi
if [ $hit -eq 1 ]; then
  case {mode!r} in
    rc) echo "injected failure" >&2; exit 1;;
    empty) exit 0;;
    garbage) echo "garbage output that is not the expected structure"; exit 0;;
  esac
fi
exec {real} "$@"
''')
            os.chmod(script, 0o755)
            env["PATH"] = wrap + os.pathsep + env["PATH"]
        out = os.path.join(self.d, f"out-{tool}-{mode}-{only_arg}.json")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_network_audit.py"), "--app", self.app, "--json", out],
                           capture_output=True, text=True, env=env)
        return r, (json.load(open(out)) if os.path.exists(out) else None)

    def test_control_run_with_real_tools_is_complete_and_the_no_entitlement_signature_is_a_distinct_pass(self):
        r, res = self.audit()
        self.assertEqual(r.returncode, 0, r.stdout)
        self.assertEqual(res["classes"]["inspection_tools"]["status"], "NONE")
        self.assertEqual(res["classes"]["entitlements"]["status"], "NONE")
        self.assertIn("no entitlements blob", res["classes"]["entitlements"]["detail"])

    def test_every_per_image_tool_failure_mode_on_the_target_image_is_unknown(self):
        for tool in ("nm", "otool", "strings", "lipo"):
            for mode in ("rc", "empty", "garbage"):
                with self.subTest(tool=tool, mode=mode):
                    r, res = self.audit(tool, mode)
                    self.assertEqual(r.returncode, 3, f"{tool}/{mode}\n{r.stdout}")
                    detail = res["classes"]["inspection_tools"]
                    self.assertEqual(detail["status"], "UNKNOWN")
                    self.assertIn("Frameworks/Two.dylib", detail["detail"])
                    self.assertNotIn("fakeApp:", detail["detail"], "only the broken image is reported")
                    # nothing derived from the images may still claim absence
                    for cls in ("network_symbol_imports", "linked_network_libraries", "dynamic_lookup"):
                        self.assertNotEqual(res["classes"][cls]["status"], "NONE", cls)

    def test_a_failure_on_the_main_executable_is_caught_too(self):
        r, res = self.audit("nm", "rc", target="fakeApp")
        self.assertEqual(r.returncode, 3, r.stdout)
        self.assertIn("fakeApp", res["classes"]["inspection_tools"]["detail"])

    def test_codesign_failures_are_unknown_not_absence_of_entitlements(self):
        for mode in ("rc", "empty", "garbage"):
            with self.subTest(mode=mode):
                r, res = self.audit("codesign", mode, target="fake.app")
                self.assertEqual(r.returncode, 3, f"{mode}\n{r.stdout}")
                self.assertEqual(res["classes"]["entitlements"]["status"], "UNKNOWN")
        for mode in ("rc", "garbage"):
            with self.subTest(entitlement_call_only=mode):
                r, res = self.audit("codesign", mode, target="fake.app", only_arg="--entitlements")
                self.assertEqual(r.returncode, 3, r.stdout)
                self.assertEqual(res["classes"]["entitlements"]["status"], "UNKNOWN")

    def test_unsigned_app_cannot_be_called_free_of_entitlements(self):
        import shutil
        copy = os.path.join(self.d, "unsigned.app")
        shutil.copytree(self.app, copy, dirs_exist_ok=True)
        shutil.rmtree(os.path.join(copy, "_CodeSignature"), ignore_errors=True)
        subprocess.run(["codesign", "--remove-signature", os.path.join(copy, "fakeApp")], capture_output=True)
        subprocess.run(["codesign", "--remove-signature", os.path.join(copy, "Frameworks", "Two.dylib")], capture_output=True)
        out = os.path.join(self.d, "unsigned.json")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_network_audit.py"), "--app", copy, "--json", out], capture_output=True, text=True)
        self.assertEqual(r.returncode, 3, r.stdout)
        self.assertEqual(json.load(open(out))["classes"]["entitlements"]["status"], "UNKNOWN")


class NetworkCapabilityScript(unittest.TestCase):
    """CR-04 for scripts/check-network-capability.sh: Gradle and per-image inspection failures exit 3 (UNKNOWN), not 0.
    Wrappers break only the calls that mention the target; the compiled positive control inside the script keeps using the real tools."""
    SCRIPT = os.path.join(HERE, "check-network-capability.sh")

    @classmethod
    def setUpClass(cls):
        d = tempfile.mkdtemp(prefix="netcap-")
        cls.d = d
        cls.app = os.path.join(d, "iosApp.app")
        os.makedirs(os.path.join(cls.app, "Frameworks", "SQLCipher.framework"))
        open(os.path.join(d, "a.c"), "w").write('#include <stdio.h>\nint main(void){puts("launcher");return 0;}\n')
        open(os.path.join(d, "b.c"), "w").write('#include <stdio.h>\nint dbg(void){return puts("debug-dylib");}\n')
        open(os.path.join(d, "c.c"), "w").write('#include <stdio.h>\nint cip(void){return puts("SQLCipher 4.10.0 community");}\n')
        for src, out, extra in (("a.c", "iosApp", []), ("b.c", "iosApp.debug.dylib", ["-dynamiclib"]),
                                ("c.c", "Frameworks/SQLCipher.framework/SQLCipher", ["-dynamiclib"])):
            subprocess.run(["clang", "-arch", "x86_64", *extra, "-o", os.path.join(cls.app, out), os.path.join(d, src)], check=True, capture_output=True)
        # APKs: a zip whose classes.dex carries the app's package; the debug one also carries an injection string
        import zipfile
        cls.dbg_apk, cls.rel_apk = os.path.join(d, "debug.apk"), os.path.join(d, "release.apk")
        for apk, extra in ((cls.dbg_apk, b"carefull.fail_once OneShotFault"), (cls.rel_apk, b"")):
            with zipfile.ZipFile(apk, "w") as z:
                z.writestr("classes.dex", b"dex\n035\0 carefull/MainActivity " + extra + b" \0")

    @classmethod
    def tearDownClass(cls):
        import shutil
        shutil.rmtree(cls.d, ignore_errors=True)

    def run_script(self, mode, tool=None, failure=None, target="", gradle=None, app=None):
        env = dict(os.environ, CAREFULL_IOS_APP=app or self.app, CAREFULL_DEBUG_APK=self.dbg_apk, CAREFULL_RELEASE_APK=self.rel_apk)
        wrap = tempfile.mkdtemp(prefix="wrap-", dir=self.d)
        if tool:
            real = subprocess.run(["xcrun", "-f", tool], capture_output=True, text=True).stdout.strip() or shutil_which(tool)
            script = os.path.join(wrap, tool)
            open(script, "w").write(f'''#!/bin/bash
hit=0; for a in "$@"; do case "$a" in *{target}*) hit=1;; esac; done
if [ $hit -eq 1 ]; then
  case {failure!r} in
    rc) echo "injected failure" >&2; exit 1;;
    empty) exit 0;;
    garbage) echo "this is not the expected structure ((("; exit 0;;
  esac
fi
exec {real} "$@"
''')
            os.chmod(script, 0o755)
            env["PATH"] = wrap + os.pathsep + env["PATH"]
        if gradle is not None:
            g = os.path.join(wrap, "fake-gradlew")
            open(g, "w").write("#!/bin/bash\n" + gradle + "\n")
            os.chmod(g, 0o755)
            env["CAREFULL_GRADLEW"] = g
        return subprocess.run(["bash", self.SCRIPT, mode], capture_output=True, text=True, env=env, cwd=os.path.dirname(HERE))

    def test_ios_symbols_control_is_clean(self):
        r = self.run_script("ios-symbols")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def test_ios_symbols_nm_failure_on_each_target_image_is_unknown(self):
        for image in ("iosApp.debug.dylib", "SQLCipher.framework/SQLCipher", "iosApp.app/iosApp"):
            for failure in ("rc", "empty", "garbage"):
                with self.subTest(image=image, failure=failure):
                    r = self.run_script("ios-symbols", "nm", failure, target=image)
                    self.assertEqual(r.returncode, 3, r.stdout + r.stderr)
                    self.assertIn("UNKNOWN", r.stderr)

    def test_missing_target_image_is_unknown_not_skipped(self):
        import shutil
        copy = os.path.join(self.d, "partial.app")
        shutil.copytree(self.app, copy, dirs_exist_ok=True)
        os.remove(os.path.join(copy, "iosApp.debug.dylib"))
        r = self.run_script("ios-symbols", app=copy)
        self.assertEqual(r.returncode, 3, r.stdout + r.stderr)

    def test_a_network_import_is_still_a_fail_not_unknown(self):
        import shutil
        copy = os.path.join(self.d, "net.app")
        shutil.copytree(self.app, copy, dirs_exist_ok=True)
        open(os.path.join(self.d, "n.c"), "w").write('#include <sys/socket.h>\nint main(void){return socket(2,1,0);}\n')
        subprocess.run(["clang", "-arch", "x86_64", "-o", os.path.join(copy, "iosApp"), os.path.join(self.d, "n.c")], check=True, capture_output=True)
        self.assertEqual(self.run_script("ios-symbols", app=copy).returncode, 1)

    def test_gradle_failure_silence_or_wrong_output_is_unknown(self):
        ok = 'echo "debugRuntimeClasspath - Runtime classpath"; echo "+--- org.jetbrains.kotlin:kotlin-stdlib:2.3.10"'
        self.assertEqual(self.run_script("sources", gradle=ok).returncode, 0)
        for name, body in (("nonzero", "echo boom >&2; exit 1"), ("silent", "exit 0"), ("garbage", 'echo "BUILD FAILED"; exit 0')):
            with self.subTest(gradle=name):
                r = self.run_script("sources", gradle=body)
                self.assertEqual(r.returncode, 3, r.stdout + r.stderr)
        self.assertEqual(self.run_script("sources", gradle=ok + '; echo "+--- com.squareup.okhttp3:okhttp:4"').returncode, 1)

    def test_sources_allow_list_only_admits_the_ktor_client(self):
        ok = 'echo "debugRuntimeClasspath - Runtime classpath"; echo "+--- org.jetbrains.kotlin:kotlin-stdlib:2.3.10"'
        ktor = ok + '; echo "+--- io.ktor:ktor-client-core:3.4.3"; echo "+--- io.ktor:ktor-client-okhttp:3.4.3"; echo "|    +--- com.squareup.okhttp3:okhttp:4.12.0"'
        self.assertEqual(self.run_script("sources", gradle=ktor).returncode, 0)
        for extra in ("com.squareup.retrofit2:retrofit:2", "com.squareup.okhttp3:logging-interceptor:4", "org.chromium.net:cronet-api:1",
                      "io.grpc:grpc-okhttp:1"):
            with self.subTest(extra=extra):
                self.assertEqual(self.run_script("sources", gradle=ktor + f'; echo "+--- {extra}"').returncode, 1)

    def test_release_apk_read_failure_is_unknown_even_when_the_debug_positive_control_reads(self):
        self.assertEqual(self.run_script("release-apk").returncode, 0)
        for tool in ("unzip", "strings"):
            for failure in ("rc", "empty", "garbage"):
                with self.subTest(tool=tool, failure=failure):
                    r = self.run_script("release-apk", tool, failure, target="release.apk" if tool == "unzip" else "")
                    # strings reads a pipe, so the whole tool is broken; unzip is broken only for the release APK
                    self.assertEqual(r.returncode, 3, r.stdout + r.stderr)


def shutil_which(name):
    import shutil
    return shutil.which(name) or name


class CollectorCheckpoint(unittest.TestCase):
    """The bounded fresh-collector checkpoint of the single integrated verifier run (no sudo, no real collector: READY directories are written by the test)."""
    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="ac05-ckpt-")
        self.saved = (sess.SESSION_ROOT, sess.OUT)
        sess.SESSION_ROOT = os.path.join(self.root, "sessions"); sess.OUT = os.path.join(self.root, "out")
        os.makedirs(sess.SESSION_ROOT)
        self.clock = [1000.0]

    def tearDown(self):
        sess.SESSION_ROOT, sess.OUT = self.saved

    def now(self):
        return self.clock[0]

    def sleep(self, s):
        self.clock[0] += s

    def arm(self, name, *, mtime=None, remaining=900, pid=None, final=False, stop=False):
        d = os.path.join(sess.SESSION_ROOT, name); os.makedirs(d)
        rp = os.path.join(d, "READY.json")
        _w(rp, json.dumps({"collector_pid": pid or os.getpid(), "deadline_epoch": time.time() + remaining, "script_sha256": "x"}))
        if mtime is not None:
            os.utime(rp, (mtime, mtime))
        if final:
            _w(os.path.join(d, "FINAL.json"), "{}")
        if stop:
            _w(os.path.join(d, "STOP"), "stop\n")
        return d

    def wait(self, timeout=120, notify=None, finder=None):
        return sess.wait_for_fresh_ready(timeout, now=self.now, sleep=self.sleep, finder=finder or sess.find_ready, notify=notify, out=lambda *_: None)

    def test_times_out_when_no_collector_is_ever_armed_and_notifies_exactly_once(self):
        calls = []
        self.assertIsNone(self.wait(120, notify=calls.append))
        self.assertEqual(len(calls), 1)
        self.assertEqual(calls[0]["timeout_seconds"], 120)
        self.assertGreaterEqual(self.clock[0], 1120.0)  # the wait is bounded by the timeout on the (fake) clock

    def test_a_session_that_predates_the_checkpoint_is_never_accepted(self):
        self.arm("20261012T000000-old", mtime=time.time() - 3600)
        self.clock[0] = time.time()  # real-time clock so the file times are comparable
        self.assertIsNone(sess.wait_for_fresh_ready(3, poll_s=1, now=time.time, sleep=time.sleep, notify=None, out=lambda *_: None))

    def test_ended_stopped_dead_or_nearly_expired_sessions_are_not_ready(self):
        future = time.time() + 5
        self.arm("a-final", mtime=future, final=True)
        self.arm("b-stop", mtime=future, stop=True)
        self.arm("c-dead", mtime=future, pid=2 ** 22 + 12345)
        self.arm("d-short", mtime=future, remaining=60)
        self.assertIsNone(sess.find_ready(since=time.time()))
        self.assertIsNone(sess.find_ready(since=None))

    def test_a_collector_armed_during_the_wait_is_accepted_and_the_run_proceeds(self):
        started = []

        def finder(since=None):
            started.append(since)
            if self.clock[0] >= 1030:  # the human started it 30 s into the wait
                return ("/sessions/new", {"collector_pid": 1, "deadline_epoch": 1900, "script_sha256": "x"})
            return None
        got = self.wait(300, finder=finder)
        self.assertEqual(got[0], "/sessions/new")
        self.assertEqual(started[0], 1000.0, "freshness is anchored at the start of the checkpoint")
        self.assertLess(self.clock[0], 1100.0, "returns promptly after the session appears, without waiting for the full timeout")

    def test_real_finder_accepts_a_session_armed_after_the_checkpoint_started(self):
        since = time.time()
        self.arm("new-session", mtime=since + 2)
        hit = sess.find_ready(since=since)
        self.assertIsNotNone(hit)
        self.assertTrue(hit[0].endswith("new-session"))

    def test_announcement_writes_marker_prints_command_and_runs_the_optional_notifier(self):
        note = os.path.join(self.root, "notified.txt")
        os.environ["CAREFULL_AC05_NOTIFY_CMD"] = f'echo "$AC05_COLLECTOR_HUMAN_COMMAND" > {note}'
        try:
            import io, contextlib
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                info = sess.announce_wait(1800, "abc123")
        finally:
            del os.environ["CAREFULL_AC05_NOTIFY_CMD"]
        out = buf.getvalue()
        self.assertIn("AC05_AWAITING_COLLECTOR", out)
        self.assertIn("sudo /usr/bin/python3 -I -B", out)
        self.assertIn("AC05_NOTIFY rc=0", out)
        self.assertIn("shasum -a 256 -c -", open(note).read())
        marker = json.load(open(os.path.join(sess.OUT, "AWAITING_COLLECTOR.json")))
        self.assertEqual(marker["timeout_seconds"], 1800)
        self.assertEqual(marker["collector_sha256"], "abc123")
        self.assertEqual(info["min_remaining_seconds"], 600)

    def test_a_failing_notifier_never_aborts_the_checkpoint(self):
        os.environ["CAREFULL_AC05_NOTIFY_CMD"] = "exit 7"
        try:
            import io, contextlib
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                sess.announce_wait(10, "abc")
        finally:
            del os.environ["CAREFULL_AC05_NOTIFY_CMD"]
        self.assertIn("AC05_NOTIFY rc=7", buf.getvalue())


class RunBindsAuditedBytes(unittest.TestCase):
    """`cmd_run` end to end with every external effect stubbed (no xcodebuild, simctl, sudo or Simulator): RR-01 (the audited bytes are the
    measured bytes after the collector wait) and RR-02 (an empty / partial / malformed collector FINAL is INCOMPLETE, never a crash)."""
    PREPARED = {"iosApp": "a" * 64, "iosApp.debug.dylib": "b" * 64, "Frameworks/SQLCipher.framework/SQLCipher": "c" * 64, "xctestrun": "d" * 64}

    def setUp(self):
        import argparse
        import contextlib
        import io
        import threading
        from unittest import mock
        self.root = tempfile.mkdtemp(prefix="ac05-run-")
        self.out = os.path.join(self.root, "out"); os.makedirs(self.out)
        self.sdir = os.path.join(self.root, "sessions", "20261013T000000-test"); os.makedirs(self.sdir)
        self.evidence = os.path.join(self.root, "evidence")
        _w(os.path.join(self.out, "built-identity.json"), json.dumps({"hashes": self.PREPARED, "audit_sha256": "e" * 64}))
        _w(os.path.join(self.sdir, "READY.json"), "{}")
        self.built = dict(self.PREPARED)
        self.calls = {"xcodebuild": [], "identity": []}
        self.final_text = json.dumps(dict(GOOD_FINAL, capture_lines=0, stats={"captured": 0, "dropped_by_kernel": 0}))
        self.rebuild_during_wait = False
        real_sleep = time.sleep
        ready = (self.sdir, {"collector_pid": os.getpid(), "deadline_epoch": time.time() + 900, "script_sha256": sess.sha256_file(sess.COLLECTOR)})

        def wait_ready(_timeout, **_kw):
            if self.rebuild_during_wait:  # an IDE / second build replaces the products while the human starts the collector
                self.built = dict(self.PREPARED, iosApp="f" * 64)
            return ready

        def sh(*argv, **_kw):
            if "--json" in argv:  # the re-run capability audit writes its report
                _w(argv[argv.index("--json") + 1], '{"result": "AUDITED"}')
            return subprocess.CompletedProcess(argv, 0, "AUDIT_RESULT exit=0\n", "")

        def xcodebuild(_udid, only, log, env_extra=None):
            self.calls["xcodebuild"].append(only)
            if only == sess.CONTROL_TEST:
                return 0, "AC05_CONTROL begin pid=111\nAC05_CONTROL sent kind=udp4 pid=111\nExecuted 1 test, with 0 failures\n"
            if self.final_text is not None:  # the verifier STOP after the flow makes the (fake) collector write FINAL.json; the test chooses its bytes
                _w(os.path.join(self.sdir, "FINAL.json"), self.final_text)
            return 0, "Test Case '-[iosAppUITests.CarefullFlowUITests testRestartKeepsMealTimesAlarmTodayAndTheChosenResult]' passed\n** TEST SUCCEEDED **"

        def installed_identity(udid, prepared=None):
            self.calls["identity"].append(prepared)
            return {"ok": True, "container": "x", "images": {}}

        self._real_identity = sess.installed_identity

        self.patches = [
            mock.patch.object(sess, "OUT", self.out),
            mock.patch.object(sess, "sh", sh),
            mock.patch.object(sess, "built_hashes", lambda: dict(self.built)),
            mock.patch.object(sess, "announce_wait", lambda *a, **k: {}),
            mock.patch.object(sess, "wait_for_fresh_ready", wait_ready),
            mock.patch.object(sess, "app_pids", lambda udid: set()),
            mock.patch.object(sess, "listeners", lambda: ({"udp4": 1, "udp6": 2, "tcp4": 3}, (None, None, None, threading.Event()))),
            mock.patch.object(sess, "xcodebuild", xcodebuild),
            mock.patch.object(sess, "xcode_run_succeeded", lambda log: True),
            mock.patch.object(sess, "installed_identity", installed_identity),
            mock.patch.object(sess.time, "sleep", lambda s: real_sleep(min(s, 0.005))),
        ]
        for p in self.patches:
            p.start()
        if hasattr(sess, "FINAL_WAIT_S"):
            self._final_wait = mock.patch.object(sess, "FINAL_WAIT_S", 0.3)
            self._final_wait.start()
        self.args = argparse.Namespace(sim="SIM", app="APP", wait_ready=5, pid_preflight=False, evidence_dir=self.evidence)
        self.contextlib, self.io = contextlib, io

        _w(os.path.join(self.sdir, "capture.txt"), "")

    def tearDown(self):
        for p in reversed(self.patches):
            p.stop()
        if hasattr(self, "_final_wait"):
            self._final_wait.stop()

    def run_cmd(self):
        buf = self.io.StringIO()
        with self.contextlib.redirect_stdout(buf):
            rc = sess.cmd_run(self.args)
        return rc, buf.getvalue()

    # RR-01
    def test_built_products_changed_during_the_collector_wait_are_never_measured(self):
        self.rebuild_during_wait = True
        rc, out = self.run_cmd()
        self.assertEqual(rc, 3, out)
        self.assertEqual(self.calls["xcodebuild"], [], "no control or flow may run on bytes the audit did not inspect")
        self.assertIn("changed", out)
        self.assertFalse(os.path.exists(os.path.join(self.out, "verdict.json")), "nothing was judged")

    def test_unchanged_products_are_compared_with_the_prepared_hashes_and_bound_into_the_verdict(self):
        rc, out = self.run_cmd()
        self.assertEqual(len(self.calls["xcodebuild"]), 3, out)
        self.assertEqual(self.calls["identity"], [self.PREPARED, self.PREPARED], "installed images are compared with the audited hashes, not live files")
        v = json.load(open(os.path.join(self.out, "verdict.json")))
        self.assertEqual(v["built_identity"]["prepared_hashes"], self.PREPARED)
        self.assertEqual(v["built_identity"]["prepared_audit_sha256"], "e" * 64)
        self.assertEqual(v["built_identity"]["audit_exit"], 0)

    def test_installed_identity_compares_with_the_prepared_hashes_not_with_the_live_app_files(self):
        from unittest import mock
        live, installed = os.path.join(self.root, "live.app"), os.path.join(self.root, "installed.app")
        for d, tag in ((live, b"rebuilt"), (installed, b"audited")):
            os.makedirs(os.path.join(d, "Frameworks/SQLCipher.framework"))
            for n in ("iosApp", "iosApp.debug.dylib", "Frameworks/SQLCipher.framework/SQLCipher"):
                _w(os.path.join(d, n), (tag + n.encode()).decode())
        prepared = {n: sess.sha256_file(os.path.join(installed, n)) for n in ("iosApp", "iosApp.debug.dylib", "Frameworks/SQLCipher.framework/SQLCipher")}

        def sh(*argv, **_kw):
            return subprocess.CompletedProcess(argv, 0, installed + "\n" if "get_app_container" in argv else "", "")
        with mock.patch.object(sess, "sh", sh), mock.patch.object(sess, "APP", live), mock.patch.object(sess, "installed_identity", self._real_identity):
            self.assertTrue(sess.installed_identity("SIM", prepared)["ok"], "installed == audited, although the live files were rebuilt")
            self.assertFalse(sess.installed_identity("SIM", dict(prepared, iosApp="0" * 64))["ok"])
            self.assertFalse(sess.installed_identity("SIM", {k: v for k, v in prepared.items() if k != "iosApp"})["ok"], "missing audited hash is not a pass")

    # RR-02
    def assert_incomplete_with_retained_evidence(self):
        rc, out = self.run_cmd()
        self.assertEqual(rc, 3, out)
        self.assertTrue(os.path.exists(os.path.join(self.evidence, "ac05-capture.txt")), "capture is retained")
        self.assertTrue(os.path.exists(os.path.join(self.evidence, "ac05-marks.json")), "marks are retained")
        self.assertTrue(os.path.exists(os.path.join(self.out, "marks.json")))
        v = json.load(open(os.path.join(self.out, "verdict.json")))
        self.assertEqual(v["exit"], 3)
        self.assertTrue(any("FINAL" in r for r in v["incomplete"]), v["incomplete"])
        return out

    def test_empty_final_json_is_incomplete_with_retained_capture_and_marks(self):
        self.final_text = ""
        self.assert_incomplete_with_retained_evidence()

    def test_malformed_final_json_is_incomplete_with_retained_capture_and_marks(self):
        self.final_text = "{"
        self.assert_incomplete_with_retained_evidence()

    def test_final_that_is_not_an_object_is_incomplete(self):
        self.final_text = "[1, 2]"
        self.assert_incomplete_with_retained_evidence()

    def test_final_completed_while_polling_is_used(self):
        sess_final = os.path.join(self.sdir, "FINAL.json")
        self.final_text = None
        _w(sess_final, "")
        parsed = json.dumps(dict(GOOD_FINAL, capture_lines=0, stats={"captured": 0, "dropped_by_kernel": 0}))
        state = {"n": 0}
        real_sleep = sess.time.sleep

        def sleeper(s):
            state["n"] += 1
            if state["n"] > 3:  # the collector finishes its write a little later
                _w(sess_final, parsed)
            real_sleep(0.001)
        from unittest import mock
        with mock.patch.object(sess.time, "sleep", sleeper):
            rc, out = self.run_cmd()
        v = json.load(open(os.path.join(self.out, "verdict.json")))
        self.assertFalse(any("FINAL" in r and "valid" in r for r in v["incomplete"]), v["incomplete"])
        self.assertNotIn("no FINAL.json from the collector", " ".join(v["incomplete"]))

    def test_evaluate_with_empty_or_malformed_final_is_incomplete_not_a_crash(self):
        for text in ("", "{", "null"):
            with self.subTest(final=text):
                session = os.path.join(self.root, "ev-" + str(abs(hash(text)))); os.makedirs(session)
                _w(os.path.join(session, "FINAL.json"), text)
                _w(os.path.join(session, "capture.txt"), "")
                marks = os.path.join(session, "marks.json"); _w(marks, json.dumps(good_marks()))
                ns = type("A", (), dict(marks=marks, session=session, flow=None, evidence_dir=os.path.join(session, "retained"), audit_exit=0, identity_bad=False))()
                buf = self.io.StringIO()
                with self.contextlib.redirect_stdout(buf):
                    rc = sess.cmd_evaluate(ns)
                self.assertEqual(rc, 3, buf.getvalue())
                self.assertTrue(os.path.exists(os.path.join(session, "retained", "ac05-capture.txt")))


class AppPidParsing(unittest.TestCase):
    U = "CEB78CCC-1804-44BB-83EB-3436F44A5E8A"
    B = "/Users/u/Library/Developer/CoreSimulator/Devices/%s/data/Containers/Bundle/Application/481A1DD9-8958-48D3-868B-CF405E8D6DE0/" % U

    def test_actual_command_formats(self):
        self.assertEqual(sess.parse_app_pid("11123 " + self.B + "iosApp.app/iosApp -- -AC05probe", self.U), 11123)
        self.assertEqual(sess.parse_app_pid("  42 " + self.B + "iosApp.app/iosApp", self.U), 42)

    def test_other_simulator_executable_or_lookalike_never_matches(self):
        other = self.B.replace(self.U, "00000000-0000-0000-0000-000000000000")
        self.assertIsNone(sess.parse_app_pid("7 " + other + "iosApp.app/iosApp", self.U))
        self.assertIsNone(sess.parse_app_pid("7 " + self.B + "iosApp.app/iosApp.debug.dylib", self.U))
        self.assertIsNone(sess.parse_app_pid("7 " + self.B + "iosAppUITests-Runner.app/iosAppUITests-Runner", self.U))
        self.assertIsNone(sess.parse_app_pid("7 " + self.B + "iosApp.app/iosAppX -x", self.U))
        self.assertIsNone(sess.parse_app_pid("7 /bin/sh -c " + self.B + "iosApp.app/iosApp", self.U))
        self.assertIsNone(sess.parse_app_pid("7 /usr/bin/grep " + self.B + "iosApp.app/iosApp", self.U))
        self.assertIsNone(sess.parse_app_pid("not a ps line", self.U))


class XcodeSuccess(unittest.TestCase):
    def test_test_without_building_banner_is_success_and_failures_are_not(self):
        self.assertTrue(sess.xcode_run_succeeded("Executed 1 test, with 0 failures\n\n** TEST EXECUTE SUCCEEDED **\n"))
        self.assertTrue(sess.xcode_run_succeeded("** TEST SUCCEEDED **"))
        self.assertFalse(sess.xcode_run_succeeded("Executed 1 test, with 0 failures\n"))
        self.assertFalse(sess.xcode_run_succeeded("** TEST EXECUTE SUCCEEDED **\n** TEST FAILED **"))
        self.assertFalse(sess.xcode_run_succeeded("** TEST EXECUTE FAILED **"))


class DynCallers(unittest.TestCase):
    """scripts/ios_dyn_callers.py: bounded call-site enumeration with positive control (zero output is never absence evidence)."""
    def build(self, src, thin=True):
        d = tempfile.mkdtemp(prefix="ac05-dyn-")
        open(os.path.join(d, "c.c"), "w").write(src)
        exe = os.path.join(d, "bin")
        subprocess.run(["clang", "-arch", "x86_64", "-O0", "-o", exe, os.path.join(d, "c.c")], check=True, capture_output=True)
        return exe, os.path.join(d, "out.txt")

    def scan(self, exe, out, *extra):
        return subprocess.run([sys.executable, "-I", os.path.join(HERE, "ios_dyn_callers.py"), exe, out, *extra], capture_output=True, text=True, timeout=60)

    SRC = '#include <dlfcn.h>\nvoid *loader_fn(const char *p){return dlopen(p,1);}\nint main(int c,char **v){return loader_fn(v[0])==0;}\n'

    def test_enumerates_enclosing_symbol_and_binds_image_hash(self):
        exe, out = self.build(self.SRC)
        r = self.scan(exe, out, "--expect", "_loader_fn")
        self.assertEqual(r.returncode, 0, r.stderr)
        txt = open(out).read()
        self.assertIn("_loader_fn:\t_dlopen", txt)
        import hashlib
        self.assertIn("# image sha256 " + hashlib.sha256(open(exe, "rb").read()).hexdigest(), txt)

    def test_missing_positive_control_fails(self):
        exe, out = self.build(self.SRC)
        r = self.scan(exe, out, "--expect", "_no_such_caller")
        self.assertEqual(r.returncode, 3)
        self.assertFalse(os.path.exists(out))

    def test_image_without_lookup_imports_has_nothing_to_enumerate(self):
        # the compiler drops the unused dlopen reference: no lookup import exists
        exe, out = self.build('#include <dlfcn.h>\nint main(void){return 0;}\n')
        r = self.scan(exe, out)
        self.assertEqual(r.returncode, 0, r.stderr)  # no lookup import at all -> nothing to enumerate
        self.assertNotIn("\t_dl", open(out).read())


if __name__ == "__main__":
    unittest.main(verbosity=2)
