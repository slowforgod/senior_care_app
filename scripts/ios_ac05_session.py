#!/usr/bin/env python3
"""AC-05 iOS runtime offline qualification driver (unprivileged). Never uses sudo; never touches host networking.

Subcommands
  prepare   audit the built app, check the collector source, print the exact human command + hash. exit 0 ready / 3 not ready
  run       needs an armed collector (scripts/ios_pktap_collector.py started by the human). Control phase (native hosted app
            process, twice => two PIDs), clean measurement window (approved installed AC03 write -> terminate -> relaunch ->
            retained-value flow), STOP, loss accounting, verdict.
  evaluate  re-judge a finished session directory from its recorded marks (used by the lifecycle tests)

Exit: 0 only for the completed approved method + successful installed flow; 1 real flow failure or app-attributed traffic;
      3 environment/qualification incomplete (no collector, unproven identity/controls/loss/audit). No PASS from access alone.
"""
import argparse
import glob
import hashlib
import json
import os
import re
import shlex
import stat
import socket
import subprocess
import sys
import threading
import tempfile
import time

REPO = os.path.realpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
SESSION_ROOT = os.path.join(REPO, "build", "evidence", "ac05-session")
OUT = os.path.join(REPO, "build", "evidence", "ac05")
APP = os.path.join(REPO, "build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app")
BUNDLE = "carefull.foundation.dev"
CONTROL_TEST = "iosAppTests/NetworkControlHostedTests/testSendsSyntheticLoopbackPacketsFromTheAppProcess"
FLOW_TEST = "iosAppUITests/CarefullFlowUITests/testRestartKeepsMealTimesAlarmTodayAndTheChosenResult"
TARGET_NAME = "iosApp"
MIN_REMAINING_SECONDS = 10 * 60
CONTROL_KINDS = ("udp4", "udp6", "tcp4")
COLLECTOR = os.path.join(REPO, "scripts", "ios_pktap_collector.py")
HUMAN_CMD = f"sudo /usr/bin/python3 -I -B {COLLECTOR}"
# Durable, hash-bound copies of the decisive inputs (CR-06). Only the collector's target-filtered packet summaries and its FINAL
# record are kept; nothing else of the host's traffic ever reaches this directory.
DURABLE_ROOT = os.environ.get("CAREFULL_AC05_EVIDENCE_ROOT") or os.path.join(
    REPO, "harness", "03-implementation", "carefull-offline-storage-2026-10-10", "evidence")
EXPLICIT_XCTESTRUN = None
HEXDUMP = re.compile(r"^\s+0x[0-9a-fA-F]{4}:")


def sha256_file(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def sh(*cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, errors="replace", **kw)


# ------------------------------------------------------------------ packet parsing / judgement (pure, unit-tested)
TS = re.compile(r"^(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) ")
PROC = re.compile(r"\b(e?proc) ([^:,()]+):(\d+)")


def parse_capture(text):
    """-> (records, stats). A record is a line that starts with a tcpdump -tttt timestamp. Lines without a timestamp are continuation
    lines (counted). A timestamped line without any proc/eproc field is `unattributed` (loss of attribution is never silent)."""
    records, cont, bad = [], 0, 0
    for ln in text.splitlines():
        if not ln.strip():
            continue
        m = TS.match(ln)
        if not m:
            cont += 1
            continue
        y, mo, d, h, mi, s, frac = m.groups()
        epoch = time.mktime((int(y), int(mo), int(d), int(h), int(mi), int(s), 0, 0, -1)) + float("0." + frac)
        procs = [(k, n.strip(), int(p)) for k, n, p in PROC.findall(ln)]
        if not procs:
            bad += 1
        records.append({"t": epoch, "procs": procs, "line": ln})
    return records, {"records": len(records), "continuation_lines": cont, "unattributed": bad}


def retain_evidence(session_dir, dest_dir):
    """Copies the session's target-filtered `capture.txt` and collector `FINAL.json` into `dest_dir` and binds their SHA-256.
    Returns {"problems": [...], "capture": {...}|None, "final": {...}|None}; a missing/unreadable input, a copy whose hash differs from the
    source, an existing different copy, or a capture that holds anything but target-attributed packet summaries (host traffic, payload
    hexdump) is a problem. Content that is not target-attributed is never copied."""
    ev = {"problems": [], "capture": None, "final": None, "dest": dest_dir}
    sources = {"capture": os.path.join(session_dir, "capture.txt"), "final": os.path.join(session_dir, "FINAL.json")}
    blobs = {}
    for key, path in sources.items():
        try:
            with open(path, "rb") as f:
                blobs[key] = f.read()
        except OSError as e:
            ev["problems"].append(f"{os.path.basename(path)} cannot be read from the collector session ({e.strerror or e})")
    if "capture" in blobs:
        text = blobs["capture"].decode("utf-8", "surrogateescape")
        recs, _ = parse_capture(text)
        if any(HEXDUMP.match(ln) for ln in text.splitlines()):
            ev["problems"].append("capture contains packet payload hexdump lines; it is not retained")
            blobs.pop("capture")
        elif any(not is_target(r) for r in recs):
            ev["problems"].append(f"capture contains {sum(1 for r in recs if not is_target(r))} records not attributed to the exact target process; unrelated traffic is not retained")
            blobs.pop("capture")
    if "final" in blobs:
        try:
            json.loads(blobs["final"])
        except ValueError:
            ev["problems"].append("FINAL.json is not valid JSON; it is not retained")
            blobs.pop("final")
    if not blobs:
        return ev
    try:
        os.makedirs(dest_dir, exist_ok=True)
    except OSError as e:
        ev["problems"].append(f"durable evidence directory cannot be created: {e.strerror or e}")
        return ev
    names = {"capture": "ac05-capture.txt", "final": "ac05-collector-FINAL.json"}
    for key, blob in blobs.items():
        digest = hashlib.sha256(blob).hexdigest()
        copy = os.path.join(dest_dir, names[key])
        try:
            if os.path.exists(copy):
                with open(copy, "rb") as f:
                    existing = hashlib.sha256(f.read()).hexdigest()
                if existing != digest:
                    ev["problems"].append(f"{names[key]} already exists in the durable directory with a different hash ({existing[:12]} != {digest[:12]})")
                    continue
            else:
                fd = os.open(copy, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o644)
                with os.fdopen(fd, "wb") as f:
                    f.write(blob); f.flush(); os.fsync(f.fileno())
            with open(copy, "rb") as f:
                back = hashlib.sha256(f.read()).hexdigest()
        except OSError as e:
            ev["problems"].append(f"{names[key]} cannot be retained: {e.strerror or e}")
            continue
        if back != digest:
            ev["problems"].append(f"{names[key]} read back with a different hash than the source ({back[:12]} != {digest[:12]})")
            continue
        ev[key] = {"copy": copy, "sha256": digest, "bytes": len(blob), "lines": len(blob.decode("utf-8", "surrogateescape").splitlines())}
    if ev["capture"] and ev["final"]:
        with open(os.path.join(dest_dir, "SHA256SUMS"), "w") as f:
            f.write(f"{ev['capture']['sha256']}  {names['capture']}\n{ev['final']['sha256']}  {names['final']}\n")
    return ev


def xcode_run_succeeded(log):
    """`xcodebuild test-without-building` ends with `** TEST EXECUTE SUCCEEDED **` (build+test ends with `** TEST SUCCEEDED **`); anything else,
    including a failed run that still printed executed counts, is not a success."""
    return ("** TEST EXECUTE SUCCEEDED **" in log or "** TEST SUCCEEDED **" in log) and "** TEST FAILED **" not in log and "** TEST EXECUTE FAILED **" not in log


def is_target(rec):
    """Exact process name only. Names that merely start with it (e.g. the XCUITest runner) are not the app; they are reported separately."""
    return any(n == TARGET_NAME for _, n, _ in rec["procs"])


def target_pids(rec):
    return [p for _, n, p in rec["procs"] if n == TARGET_NAME]


def match_control(rec, pid, kind, port):
    """The synthetic packet: attributed to the native app PID, destination is the verifier's own loopback endpoint."""
    if not any(k == "proc" and n == TARGET_NAME and p == pid for k, n, p in rec["procs"]):
        return False
    return re.search(r"> [0-9a-fA-F:.]+\.%d[: ]" % port, rec["line"]) is not None


def judge(marks, capture_text, final, audit_exit, flow, identity_ok, evidence):
    """Pure verdict. marks: {readyEpoch, controls:[{pid, start,end, ports:{kind:port}, sent:[kinds]}], clean:{start,end,pids:[...]}}.
    evidence: result of retain_evidence(); the verdict is only complete when the very capture and FINAL it judged were retained."""
    reasons_fail, reasons_incomplete, notes = [], [], []
    if evidence is None:
        reasons_incomplete.append("raw target-filtered capture and collector FINAL were not retained for independent replay")
    else:
        reasons_incomplete.extend(evidence["problems"])
        cap_bytes = capture_text.encode("utf-8", "surrogateescape")
        if evidence["capture"] is None:
            reasons_incomplete.append("no durable capture copy is bound to this verdict")
        else:
            notes.append(f"capture retained: sha256 {evidence['capture']['sha256']} ({evidence['capture']['bytes']} bytes, {evidence['capture']['lines']} lines)")
            if evidence["capture"]["sha256"] != hashlib.sha256(cap_bytes).hexdigest():
                reasons_incomplete.append("retained capture hash differs from the capture that was judged")
        if evidence["final"] is None:
            reasons_incomplete.append("no durable collector FINAL copy is bound to this verdict")
        else:
            notes.append(f"collector FINAL retained: sha256 {evidence['final']['sha256']}")
            try:
                with open(evidence["final"]["copy"], "rb") as f:
                    retained_final = json.loads(f.read())
            except (OSError, ValueError):
                retained_final = None
            if final is None or retained_final != final:
                reasons_incomplete.append("retained collector FINAL differs from the FINAL that was judged")
        if evidence["capture"] and final:
            if final.get("capture_lines") != evidence["capture"]["lines"]:
                reasons_incomplete.append(f"capture has {evidence['capture']['lines']} lines but the collector's FINAL accounts for {final.get('capture_lines')}")
            n_records = parse_capture(capture_text)[1]["records"]
            if (final.get("stats") or {}).get("captured") != n_records:
                reasons_incomplete.append(f"capture holds {n_records} packet records but the collector counted {(final.get('stats') or {}).get('captured')} captured")
    recs, pstats = parse_capture(capture_text)
    notes.append(f"capture records={pstats['records']} continuation={pstats['continuation_lines']} unattributed={pstats['unattributed']}")
    if pstats["unattributed"]:
        reasons_incomplete.append(f"{pstats['unattributed']} timestamped records carry no process attribution")
    if audit_exit != 0:
        (reasons_fail if audit_exit == 1 else reasons_incomplete).append(f"capability audit exit {audit_exit}")
    if not identity_ok:
        reasons_incomplete.append("installed application image identity is not proven equal to the audited build products")
    # collector accounting: must have run, armed before the first action, and been stopped by US after the clean window ended
    if not final:
        reasons_incomplete.append("no FINAL.json from the collector (STOP not honoured or collector gone)")
    else:
        if final.get("result") != "STOPPED_CLEAN":
            reasons_incomplete.append(f"collector result {final.get('result')}: {final.get('reason') or final.get('stop_reason')}")
        if final.get("stop_reason") != "stop_file":
            reasons_incomplete.append(f"collector stopped by '{final.get('stop_reason')}', not by the verifier STOP after the flow: coverage to the end of the flow is unproven")
        st = final.get("stats", {})
        if st.get("dropped_by_kernel") is None:
            reasons_incomplete.append("collector reported no kernel-drop counter")
        elif st["dropped_by_kernel"] != 0:
            reasons_incomplete.append(f"kernel dropped {st['dropped_by_kernel']} packets: window has gaps")
        if marks.get("readyEpoch") is None or marks["controls"][0]["start"] < marks["readyEpoch"]:
            reasons_incomplete.append("first app action started before the collector was READY")
        if final.get("started_epoch") is None or final["started_epoch"] > marks["controls"][0]["start"]:
            reasons_incomplete.append("collector start time is not before the first app action")
        if final.get("ended_epoch") is None or final["ended_epoch"] < marks["clean"]["end"] or final["ended_epoch"] < marks.get("stopRequested", 1e18):
            reasons_incomplete.append("collector end time does not cover the end of the clean flow / the STOP request")
    # controls: native app PID, both lifetimes, each kind
    pids = []
    ctl_endpoints = []
    for i, c in enumerate(marks["controls"], 1):
        pids.append(c.get("pid"))
        if not c.get("ok"):
            reasons_incomplete.append(f"control {i}: native control run did not succeed (xcodebuild rc={c.get('rc')}, test result not confirmed, pid={c.get('pid')})")
        for kind in CONTROL_KINDS:
            port = c["ports"][kind]
            ctl_endpoints.append(port)
            if kind not in c.get("sent", []):
                reasons_incomplete.append(f"control {i}: app did not report sending {kind}")
                continue
            hit = [r for r in recs if c["start"] - 1 <= r["t"] <= c["end"] + 3 and match_control(r, c["pid"], kind, port)]
            notes.append(f"control {i} {kind}: pid={c['pid']} port={port} observed_records={len(hit)}")
            if not hit:
                reasons_incomplete.append(f"control {i} {kind}: the synthetic packet from native app PID {c['pid']} was NOT observed (observer unqualified)")
    if len(set(pids)) != len(pids) or None in pids:
        reasons_incomplete.append(f"control PIDs not two distinct app lifetimes: {pids}")
    # clean window: every target-attributed record anywhere outside the verifier's own control endpoints is app traffic
    ports = set(ctl_endpoints)
    known = set(p for p in pids if p) | set(marks["clean"].get("pids", []))
    app_traffic, unknown_pid, other_names, unattributed_retained = [], [], {}, []
    for r in recs:
        for _, n, _p in r["procs"]:
            if n != TARGET_NAME and n.startswith(TARGET_NAME):
                other_names[n] = other_names.get(n, 0) + 1
        if not is_target(r):
            # The collector filter (proc/eproc = iosApp) retained this record, yet no proc/eproc field is the exact app name: the filter's
            # name matching is not proven exact, so a retained record we cannot attribute to a verified app PID is never ignored for a PASS.
            unattributed_retained.append(r["line"][:200])
            continue
        tp = target_pids(r)
        if any(p not in known for p in tp):
            unknown_pid.append(r["line"][:200])
            continue
        in_control = any(c["start"] - 1 <= r["t"] <= c["end"] + 3 for c in marks["controls"]) and any(
            re.search(r"[.:]%d\b" % p, r["line"]) for p in ports)
        if not in_control:
            app_traffic.append(r["line"][:200])
    if other_names:
        notes.append(f"retained records of other processes whose name starts with '{TARGET_NAME}': {other_names}")
    if unattributed_retained:
        reasons_incomplete.append(f"{len(unattributed_retained)} filter-retained records are not attributed to the exact app name/PID (prefix-named or other process; filter exactness unproven), first: {unattributed_retained[0]}")
    if unknown_pid:
        reasons_incomplete.append(f"{len(unknown_pid)} records named '{TARGET_NAME}' carry a PID that is not one of this run's observed app lifetimes (target identity unproven), first: {unknown_pid[0]}")
    clean = marks["clean"]
    inside = [l for l in app_traffic]
    notes.append(f"target-attributed records outside the verifier's own control endpoints: {len(inside)}")
    if inside:
        reasons_fail.append(f"app-attributed packets observed outside controls ({len(inside)}), first: {inside[0]}")
    # flow
    if not isinstance(flow, dict) or 'ok' not in flow:
        reasons_incomplete.append("installed approved flow result is missing")
    elif not flow.get("ok"):
        reasons_fail.append(f"installed approved flow did not succeed: {flow.get('why')}")
    cp = set(clean.get("pids", []))
    notes.append(f"clean window app PIDs observed: {sorted(cp)}")
    if len(cp) < 2:
        reasons_incomplete.append("fewer than two distinct app PIDs observed in the clean window (pre/post relaunch lifetimes unproven)")
    if cp & set(p for p in pids if p):
        reasons_incomplete.append("a control PID was reused by the clean window (not separate lifetimes)")
    code = 1 if reasons_fail else (3 if reasons_incomplete else 0)
    return {"exit": code, "fail": reasons_fail, "incomplete": reasons_incomplete, "notes": notes}


# ------------------------------------------------------------------ session plumbing
def find_ready(since=None):
    """The newest ARMED collector session: READY.json present, no FINAL.json/STOP, its process alive and >= MIN_REMAINING_SECONDS of watchdog left.
    `since` (epoch) additionally requires the session to have been armed at/after that moment (a fresh session, never one that predates the checkpoint)."""
    best = None
    for rp in sorted(glob.glob(os.path.join(SESSION_ROOT, "*", "READY.json"))):
        d = os.path.dirname(rp)
        if since is not None and os.stat(rp).st_mtime < since:
            continue
        if os.path.exists(os.path.join(d, "FINAL.json")) or os.path.exists(os.path.join(d, "STOP")):
            continue
        try:
            ready = json.load(open(rp))
        except Exception:  # noqa: BLE001
            continue
        try:
            os.kill(ready["collector_pid"], 0)
        except ProcessLookupError:
            continue
        except PermissionError:
            pass  # root-owned process exists
        if ready["deadline_epoch"] - time.time() >= MIN_REMAINING_SECONDS:
            best = (d, ready)
    return best


def wait_for_fresh_ready(timeout_s, *, poll_s=2.0, progress_s=60.0, now=time.time, sleep=time.sleep, finder=find_ready, notify=None, out=print):
    """Bounded collector checkpoint for the single integrated verifier run. Everything unprivileged and already qualified (build, audit, identity,
    PID preflight) happens BEFORE this call; the human-started collector is then needed once, for the measurement that follows immediately.
    Returns (session_dir, ready) of a collector armed after this call began, or None on timeout. A session that predates the call, has ended
    (FINAL/STOP), whose process is gone or that has too little watchdog time left is never returned. `notify(info)` is called once on entry."""
    started = now()
    info = {"started_epoch": started, "timeout_seconds": timeout_s, "deadline_epoch": started + timeout_s}
    if notify:
        notify(info)
    last_progress = started
    while True:
        hit = finder(since=started)
        if hit:
            return hit
        t = now()
        if t >= started + timeout_s:
            return None
        if t - last_progress >= progress_s:
            out(f"AC05_WAITING_FOR_COLLECTOR {int(started + timeout_s - t)}s left")
            last_progress = t
        sleep(poll_s)


def announce_wait(timeout_s, sha):
    """Machine-readable and human-readable notice that the integrated run is paused at the AC-05 collector point."""
    info = {"driver_pid": os.getpid(), "started_epoch": time.time(), "timeout_seconds": timeout_s, "collector_sha256": sha,
            "human_command": f"echo {shlex.quote(sha + '  ' + COLLECTOR)} | shasum -a 256 -c - && {HUMAN_CMD}",
            "min_remaining_seconds": MIN_REMAINING_SECONDS, "session_root": SESSION_ROOT}
    os.makedirs(OUT, exist_ok=True)
    marker = os.path.join(OUT, "AWAITING_COLLECTOR.json")
    with open(marker, "w") as f:
        json.dump(info, f, indent=1)
    print("AC05_AWAITING_COLLECTOR " + json.dumps({k: info[k] for k in ("driver_pid", "timeout_seconds", "collector_sha256")}), flush=True)
    print("  All unprivileged qualification (build, audit, built identity, PID preflight) is complete. HUMAN STEP, once, in your own Terminal:", flush=True)
    print("  " + info["human_command"], flush=True)
    print(f"  Waiting up to {timeout_s}s for a collector armed from now on (READY, >= {MIN_REMAINING_SECONDS // 60} min watchdog left); nothing else is started before it.", flush=True)
    cmd = os.environ.get("CAREFULL_AC05_NOTIFY_CMD")
    if cmd:
        env = dict(os.environ, AC05_COLLECTOR_HUMAN_COMMAND=info["human_command"], AC05_MARKER=marker)
        try:
            r = subprocess.run(cmd, shell=True, env=env, capture_output=True, text=True, timeout=120)
            print(f"AC05_NOTIFY rc={r.returncode}", flush=True)
        except Exception as e:  # noqa: BLE001
            print(f"AC05_NOTIFY failed: {e}", flush=True)  # notification is best effort; the wait itself is not affected
    return info


def parse_app_pid(ln, udid):
    """One `ps -axo pid=,command=` line -> the PID if and only if it is the installed app executable of THIS Simulator: the command starts with
    <...>/Devices/<udid>/data/Containers/Bundle/Application/<uuid>/iosApp.app/iosApp and is followed by end of line or a space-separated argument list
    (a process started by simctl/XCUITest carries launch arguments, e.g. `... iosApp.app/iosApp -- -AC05probe`). Other UDIDs, other executables
    (runner, iosApp.debug.dylib, another bundle) never match."""
    m = re.match(r"^\s*(\d+)\s+(/[^ ]*?/Devices/%s/data/Containers/Bundle/Application/[0-9A-Fa-f-]{36}/%s\.app/%s)(?: .*)?$" % (re.escape(udid), re.escape(TARGET_NAME), re.escape(TARGET_NAME)), ln)
    return int(m.group(1)) if m else None


def app_pids(udid):
    r = sh("ps", "-axo", "pid=,command=")
    return set(p for p in (parse_app_pid(ln, udid) for ln in r.stdout.splitlines()) if p)


class Poller(threading.Thread):
    def __init__(self, udid):
        super().__init__(daemon=True)
        self.udid, self.seen, self.stop = udid, set(), threading.Event()

    def run(self):
        while not self.stop.is_set():
            self.seen |= app_pids(self.udid)
            time.sleep(0.15)


def installed_identity(udid, prepared):
    """Installed images vs the PREPARED (audited) hashes, never vs the live files under APP: those can be rebuilt after the audit."""
    r = sh("xcrun", "simctl", "get_app_container", udid, BUNDLE, "app")
    path = r.stdout.strip()
    ident = {"container": path, "ok": False}
    if r.returncode != 0 or not path:
        ident["why"] = "app not installed: " + r.stderr.strip()
        return ident
    pairs = {}
    for name in ("iosApp", "iosApp.debug.dylib", "Frameworks/SQLCipher.framework/SQLCipher"):
        a = os.path.join(path, name)
        if os.path.exists(a) and prepared.get(name):
            pairs[name] = {"installed": sha256_file(a), "built": prepared[name]}
    ident["images"] = pairs
    ident["ok"] = bool(pairs) and all(v["installed"] == v["built"] for v in pairs.values()) and len(pairs) >= 3
    ident["arch"] = sh("lipo", "-archs", os.path.join(path, "iosApp.debug.dylib")).stdout.strip()
    ident["info"] = sh("/usr/libexec/PlistBuddy", "-c", "Print :CFBundleShortVersionString", os.path.join(path, "Info.plist")).stdout.strip()
    return ident


def listeners():
    tcp = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    tcp.bind(("127.0.0.1", 0)); tcp.listen(8)
    u4 = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); u4.bind(("127.0.0.1", 0))
    u6 = socket.socket(socket.AF_INET6, socket.SOCK_DGRAM); u6.bind(("::1", 0))
    stop = threading.Event()

    def accept():
        tcp.settimeout(0.3)
        while not stop.is_set():
            try:
                c, _ = tcp.accept(); c.close()
            except OSError:
                pass
    threading.Thread(target=accept, daemon=True).start()
    return {"udp4": u4.getsockname()[1], "udp6": u6.getsockname()[1], "tcp4": tcp.getsockname()[1]}, (tcp, u4, u6, stop)


def xctestrun_path():
    if EXPLICIT_XCTESTRUN is not None:
        return EXPLICIT_XCTESTRUN
    found = sorted(glob.glob(os.path.join(REPO, "build/ios-derived/Build/Products/*.xctestrun")))
    return found[-1] if found else None


def xcodebuild(udid, only, log, env_extra=None):
    """test-without-building against the already built and audited products (no rebuild/re-sign between audit and run)."""
    env = dict(os.environ)
    env.update({("TEST_RUNNER_" + k): v for k, v in (env_extra or {}).items()})
    xr = xctestrun_path()
    if not xr:
        open(log, "w").write("no .xctestrun: run `ios_ac05_session.py prepare` first\n")
        return 3, "no xctestrun"
    cmd = ["xcodebuild", "test-without-building", "-xctestrun", xr, "-destination", f"platform=iOS Simulator,id={udid}", f"-only-testing:{only}"]
    with open(log, "w") as f:
        rc = subprocess.run(cmd, stdout=f, stderr=subprocess.STDOUT, env=env, cwd=REPO).returncode
    return rc, open(log, errors="replace").read()


IMAGES = ("iosApp", "iosApp.debug.dylib", "__preview.dylib", "Frameworks/SQLCipher.framework/SQLCipher")


FINAL_WAIT_S = 40.0  # bounded wait for the collector's FINAL.json to exist AND parse (it is created with O_EXCL and written separately)


def read_final(path):
    # A partially written, duplicate-key, oversized or deeply nested FINAL is incomplete.
    # Isolated Python omits the script directory from sys.path.
    script_dir = os.path.dirname(os.path.abspath(__file__))
    if script_dir not in sys.path:
        sys.path.insert(0, script_dir)
    from verification.evidence import strict_json, InvalidEvidence
    try:
        with open(path, "rb") as f:
            data = f.read(4 * 1024 * 1024 + 1)
        if len(data) > 4 * 1024 * 1024:
            return None
        doc = strict_json(data.decode('utf-8'))
    except (OSError, UnicodeError, InvalidEvidence, RecursionError):
        return None
    if not isinstance(doc, dict):
        return None
    stats = doc.get('stats')
    if stats is not None and not isinstance(stats, dict):
        return None
    for key in ('started_epoch', 'ended_epoch'):
        if key in doc and type(doc[key]) not in (int, float):
            return None
    for key in ('capture_lines',):
        if key in doc and (type(doc[key]) is not int or doc[key] < 0):
            return None
    if stats is not None:
        for key in ('captured', 'received_by_filter', 'dropped_by_kernel'):
            if key in stats and (type(stats[key]) is not int or stats[key] < 0):
                return None
    return doc


def wait_for_final(sdir, *, wait_missing=True, timeout=None, poll_s=0.5):
    """FINAL.json parsed as an object, or None when it never appears / never parses within the bound (INCOMPLETE, never a crash)."""
    path = os.path.join(sdir, "FINAL.json")
    deadline = time.time() + (FINAL_WAIT_S if timeout is None else timeout)
    while True:
        if os.path.exists(path):
            final = read_final(path)
            if final is not None:
                return final
        elif not wait_missing:
            return None
        if time.time() >= deadline:
            return None
        time.sleep(poll_s)


def bundle_tree_hash(path):
    """Hash all bundle entries including modes and bounded relative links."""
    root = os.path.realpath(path)
    entries = []
    for base, dirs, files in os.walk(root, followlinks=False):
        for name in sorted(dirs + files):
            full = os.path.join(base, name)
            rel = os.path.relpath(full, root)
            mode = os.lstat(full).st_mode
            if stat.S_ISLNK(mode):
                target = os.readlink(full)
                resolved = os.path.realpath(full)
                if os.path.isabs(target) or os.path.commonpath((root, resolved)) != root:
                    raise ValueError('bundle link escapes bundle')
                item = ['link', rel, stat.S_IMODE(mode), target]
            elif stat.S_ISDIR(mode):
                item = ['dir', rel, stat.S_IMODE(mode)]
            elif stat.S_ISREG(mode):
                item = ['file', rel, stat.S_IMODE(mode), sha256_file(full)]
            else:
                raise ValueError('unsupported bundle entry')
            entries.append(item)
    payload = json.dumps(sorted(entries, key=lambda item: item[1]), separators=(',', ':'), ensure_ascii=True)
    return hashlib.sha256(payload.encode()).hexdigest()


def built_hashes():
    h = {n: sha256_file(os.path.join(APP, n)) for n in IMAGES if os.path.exists(os.path.join(APP, n))}
    if EXPLICIT_XCTESTRUN is not None:
        h['app_tree'] = bundle_tree_hash(APP)
    xr = xctestrun_path()
    h["xctestrun"] = sha256_file(xr) if xr else None
    return h


def cmd_prepare(a):
    global APP
    APP = a.app
    os.makedirs(OUT, exist_ok=True)
    ok = True
    r = sh("/usr/bin/python3", "-I", "-B", "-c", "import sys; compile(open(sys.argv[1]).read(), sys.argv[1], 'exec')", COLLECTOR)
    print(f"collector syntax: {'OK' if r.returncode == 0 else 'FAIL ' + r.stderr.strip()}")
    ok &= r.returncode == 0
    sha = sha256_file(COLLECTOR)
    print(f"collector sha256: {sha}")
    print(f"python used by the human command: /usr/bin/python3 = {sh('/usr/bin/python3', '--version').stdout.strip() or sh('/usr/bin/python3', '--version').stderr.strip()}")
    if not a.no_build:  # build once; `run` only uses test-without-building so the audited bytes are the measured bytes
        b = sh("xcodebuild", "build-for-testing", "-project", os.path.join(REPO, "iosApp/iosApp.xcodeproj"), "-scheme", "iosApp",
               "-destination", f"platform=iOS Simulator,id={a.sim}", "-derivedDataPath", os.path.join(REPO, "build/ios-derived"))
        open(os.path.join(OUT, "build-for-testing.log"), "w").write(b.stdout + b.stderr)
        print(f"build-for-testing rc={b.returncode}")
        ok &= b.returncode == 0
    ar = sh(sys.executable, "-I", os.path.join(REPO, "scripts/ios_network_audit.py"), "--app", a.app, "--json", os.path.join(OUT, "audit.json"))
    open(os.path.join(OUT, "audit.log"), "w").write(ar.stdout + ar.stderr)
    print(ar.stdout.strip().splitlines()[-1] if ar.stdout.strip() else ar.stderr.strip())
    ok &= ar.returncode == 0
    bh = built_hashes()
    ok &= bh.get("xctestrun") is not None
    if EXPLICIT_XCTESTRUN is not None:
        ok &= all(bh.get(name) for name in ('iosApp', 'iosApp.debug.dylib',
                  'Frameworks/SQLCipher.framework/SQLCipher', 'app_tree'))
    json.dump({"hashes": bh, "audit_sha256": sha256_file(os.path.join(OUT, "audit.json"))}, open(os.path.join(OUT, "built-identity.json"), "w"), indent=1)
    print("audited built identity:", json.dumps({k: (v or "MISSING")[:16] for k, v in bh.items()}))
    print("\nHUMAN STEP (own Terminal, once; type the password there):")
    print(f"  echo {shlex.quote(sha + '  ' + COLLECTOR)} | shasum -a 256 -c - && {HUMAN_CMD}")
    print("  leave it running; it prints READY when armed and exits by itself after the verifier STOP (or 15 minutes).")
    return 0 if ok else 3


def cmd_run(a):
    global APP
    APP = a.app
    os.makedirs(OUT, exist_ok=True)
    udid = a.sim
    ar = sh(sys.executable, "-I", os.path.join(REPO, "scripts/ios_network_audit.py"), "--app", a.app, "--json", os.path.join(OUT, "audit.json"))
    open(os.path.join(OUT, "audit.log"), "w").write(ar.stdout + ar.stderr)
    print(ar.stdout.strip().splitlines()[-1] if ar.stdout.strip() else ar.stderr.strip())
    if ar.returncode != 0:
        print("BLOCKED_ENV/FAIL: capability audit not complete; not starting the runtime windows")
        return 1 if ar.returncode == 1 else 3
    try:
        prepared_doc = json.load(open(os.path.join(OUT, "built-identity.json")))
        prepared = prepared_doc["hashes"]
        audit_sha_prepared = prepared_doc["audit_sha256"]
    except Exception:  # noqa: BLE001
        print("BLOCKED_ENV: run `prepare` first (no audited built identity)")
        return 3
    if built_hashes() != prepared:
        print("BLOCKED_ENV: built products changed after the audit/prepare; re-run prepare")
        return 3
    sh("xcrun", "simctl", "boot", udid)
    sh("xcrun", "simctl", "terminate", udid, BUNDLE)
    time.sleep(1.5)
    if getattr(a, "pid_preflight", False):
        ok_pid, _ = pid_preflight(udid)
        if not ok_pid:
            print("BLOCKED_ENV: PID preflight failed; exact app lifetimes cannot be observed, not starting the collector checkpoint")
            return 3
    if getattr(a, "wait_ready", 0):
        announce_wait(a.wait_ready, sha256_file(COLLECTOR))
        ready = wait_for_fresh_ready(a.wait_ready)
        marker = os.path.join(OUT, "AWAITING_COLLECTOR.json")
        try:
            with open(marker) as f:
                info = json.load(f)
            info.update(resolved=bool(ready), resolved_epoch=time.time(), session=ready[0] if ready else None)
            with open(marker, "w") as f:
                json.dump(info, f, indent=1)
        except (OSError, ValueError):
            pass
    else:
        ready = find_ready()
    if not ready:
        print("BLOCKED_ENV: no armed target-scoped collector (needs the one-time human sudo start); nothing was measured.\n  " + HUMAN_CMD)
        return 3
    sdir, rd = ready
    print(f"collector READY: {sdir} pid={rd['collector_pid']} remaining={int(rd['deadline_epoch'] - time.time())}s sha256={rd['script_sha256']}")
    if rd["script_sha256"] != sha256_file(COLLECTOR):
        print("BLOCKED_ENV: running collector does not match the reviewed source hash")
        return 3
    sh("xcrun", "simctl", "boot", udid)
    sh("xcrun", "simctl", "terminate", udid, BUNDLE)
    time.sleep(1.5)
    if app_pids(udid):
        print(f"BLOCKED_ENV: an app instance is still running before the window ({sorted(app_pids(udid))}); cannot start from a clean lifecycle")
        return 3
    if built_hashes() != prepared:  # the checkpoint wait can be long: the audited bytes must still be the bytes on disk right before they are measured
        print("BLOCKED_ENV: built products changed after the audit/prepare (during the collector wait); nothing was measured; re-run prepare")
        return 3
    binding = {"prepared_hashes": prepared, "prepared_audit_sha256": audit_sha_prepared, "rerun_audit_sha256": sha256_file(os.path.join(OUT, "audit.json")),
               "audit_exit": ar.returncode}
    ports, socks = listeners()
    marks = {"readyEpoch": os.stat(os.path.join(sdir, "READY.json")).st_mtime, "controls": [], "ports": ports, "session": sdir}
    env_ctl = {"CAREFULL_AC05_CONTROL": "1", "CAREFULL_AC05_UDP4_PORT": str(ports["udp4"]), "CAREFULL_AC05_UDP6_PORT": str(ports["udp6"]),
               "CAREFULL_AC05_TCP4_PORT": str(ports["tcp4"])}
    for i in (1, 2):
        t0 = time.time()
        rc, log = xcodebuild(udid, CONTROL_TEST, os.path.join(OUT, f"control{i}.log"), env_ctl)
        t1 = time.time()
        pids = sorted(set(int(x) for x in re.findall(r"AC05_CONTROL begin pid=(\d+)", log)))
        sent = sorted(set(re.findall(r"AC05_CONTROL sent kind=(\w+) pid=", log)))
        print(f"control {i}: xcodebuild rc={rc} pid={pids} sent={sent}")
        ok_c = rc == 0 and len(pids) == 1 and "Executed 1 test, with 0 failures" in log and xcode_run_succeeded(log)
        marks["controls"].append({"pid": pids[0] if len(pids) == 1 else None, "start": t0, "end": t1, "ports": ports, "sent": sent, "rc": rc, "ok": ok_c})
        time.sleep(2)
    ident_pre = installed_identity(udid, prepared)
    poll = Poller(udid); poll.start()
    c0 = time.time()
    frc, flog = xcodebuild(udid, FLOW_TEST, os.path.join(OUT, "flow.log"))
    c1 = time.time()
    time.sleep(1.5)
    poll.stop.set(); poll.join(2)
    ok = frc == 0 and xcode_run_succeeded(flog) and re.search(r"Test Case '-\[iosAppUITests\.CarefullFlowUITests testRestartKeepsMealTimesAlarmTodayAndTheChosenResult\]' passed", flog) is not None
    marks["clean"] = {"start": c0, "end": c1, "pids": sorted(poll.seen)}
    flow = {"ok": ok, "why": "" if ok else f"xcodebuild rc={frc}; see {OUT}/flow.log"}
    ident = installed_identity(udid, prepared)
    ident["pre_flow_ok"] = ident_pre["ok"]
    open(os.path.join(OUT, "identity.json"), "w").write(json.dumps(ident, indent=1))
    socks[3].set()
    marks["stopRequested"] = time.time()
    open(os.path.join(sdir, "STOP"), "w").write("stop\n")
    final = wait_for_final(sdir)
    json.dump(marks, open(os.path.join(OUT, "marks.json"), "w"), indent=1)
    dest = a.evidence_dir or os.path.join(DURABLE_ROOT, "ac05-session-" + os.path.basename(sdir))
    ev = retain_evidence(sdir, dest)
    cap = open(os.path.join(sdir, "capture.txt"), errors="surrogateescape").read() if os.path.exists(os.path.join(sdir, "capture.txt")) else ""
    return report(marks, cap, final, ar.returncode, flow, ident["ok"] and ident_pre["ok"], ev, binding)


def report(marks, cap, final, audit_exit, flow, identity_ok, evidence, binding=None, output_dir=None):
    v = judge(marks, cap, final, audit_exit, flow, identity_ok, evidence)
    v["built_identity"] = binding
    v["evidence"] = None if evidence is None else {k: evidence[k] for k in ("dest", "capture", "final")}
    for n in v["notes"]:
        print("NOTE", n)
    for r in v["incomplete"]:
        print("INCOMPLETE", r)
    for r in v["fail"]:
        print("FAIL", r)
    print(f"AC05_IOS_RUNTIME exit={v['exit']} ({'complete approved method, flow succeeded, zero app-attributed packets' if v['exit'] == 0 else 'NOT a pass'})")
    json.dump(v, open(os.path.join(output_dir or OUT, "verdict.json"), "w"), indent=1)
    if evidence is not None and os.path.isdir(evidence["dest"]):
        # the verdict and marks are kept next to the inputs they were derived from; their hashes complete the evidence set
        with open(os.path.join(evidence["dest"], "SHA256SUMS"), "a") as sums:
            for name, obj in (("ac05-verdict.json", v), ("ac05-marks.json", marks)):
                body = json.dumps(obj, indent=1, sort_keys=True).encode()
                with open(os.path.join(evidence["dest"], name), "wb") as f:
                    f.write(body)
                sums.write(f"{hashlib.sha256(body).hexdigest()}  {name}\n")
    return v["exit"]


def pid_preflight(udid, out=print):
    """Unprivileged live check of the exact-lifetime detection: two launches (with launch arguments) / terminations on the approved Simulator."""
    seen, ok = [], True
    if app_pids(udid):
        out("FAIL stale app process already present: " + str(sorted(app_pids(udid))))
        return False, seen
    for i in (1, 2):
        r = sh("xcrun", "simctl", "launch", udid, BUNDLE, "--", "-AC05pidprobe")
        m = re.search(r": (\d+)\s*$", r.stdout.strip())
        time.sleep(2.5)
        found = app_pids(udid)
        out(f"launch {i}: simctl pid={m.group(1) if m else None} detected={sorted(found)}")
        if not m or found != {int(m.group(1))}:
            ok = False
        seen.append(int(m.group(1)) if m else None)
        sh("xcrun", "simctl", "terminate", udid, BUNDLE); time.sleep(1.5)
        left = app_pids(udid)
        out(f"terminate {i}: remaining={sorted(left)}")
        ok = ok and not left
    ok = ok and len(set(seen)) == 2 and None not in seen
    out("PIDPROBE " + ("OK two distinct exact lifetimes" if ok else "FAIL") + " " + str(seen))
    return ok, seen


def cmd_pidprobe(a):
    return 0 if pid_preflight(a.sim)[0] else 1


def cmd_evaluate(a):
    script_dir = os.path.dirname(os.path.abspath(__file__))
    if script_dir not in sys.path:
        sys.path.insert(0, script_dir)
    from verification.evidence import strict_json, InvalidEvidence
    try:
        with open(a.marks, encoding='utf-8') as f:
            marks = strict_json(f.read(4 * 1024 * 1024 + 1))
        if not isinstance(marks, dict) or not isinstance(marks.get('controls'), list) or len(marks['controls']) != 2 or not isinstance(marks.get('clean'), dict):
            raise InvalidEvidence('invalid marks')
        for control in marks['controls']:
            if not isinstance(control, dict) or not isinstance(control.get('ports'), dict) or any(type(control['ports'].get(k)) is not int or not 0 < control['ports'][k] < 65536 for k in CONTROL_KINDS) or any(type(control.get(k)) not in (int, float) for k in ('start', 'end')) or type(control.get('pid')) is not int or not isinstance(control.get('sent'), list) or any(not isinstance(k, str) for k in control['sent']):
                raise InvalidEvidence('invalid control marks')
        if any(type(marks['clean'].get(k)) not in (int, float) for k in ('start', 'end')) or not isinstance(marks['clean'].get('pids'), list) or any(type(pid) is not int for pid in marks['clean']['pids']) or any(k in marks and type(marks[k]) not in (int, float) for k in ('readyEpoch', 'stopRequested')):
            raise InvalidEvidence('invalid clean marks')
        flow = strict_json(a.flow) if a.flow else {}
        if not isinstance(flow, dict):
            raise InvalidEvidence('invalid flow')
        cp = os.path.join(a.session, "capture.txt")
        with open(cp, errors="surrogateescape") as f:
            cap = f.read()
        final = wait_for_final(a.session, wait_missing=False, timeout=min(FINAL_WAIT_S, 5.0))
    except (OSError, UnicodeError, InvalidEvidence, RecursionError) as exc:
        print(f'BLOCKED: invalid legacy evidence: {exc}', file=sys.stderr)
        return 3
    if a.evidence_dir:
        dest = os.path.abspath(a.evidence_dir)
        try:
            os.mkdir(dest, 0o700)
        except OSError as exc:
            print(f"BLOCKED: derived evidence directory must be new: {exc}", file=sys.stderr)
            return 3
    else:
        os.makedirs(DURABLE_ROOT, exist_ok=True)
        dest = tempfile.mkdtemp(prefix="ac05-derived-", dir=DURABLE_ROOT)
    # Manual legacy input cannot prove audit and installation binding. Keep its
    # derived output separate and never promote it to a completed observation.
    rc = report(marks, cap, final, a.audit_exit, flow, False,
                retain_evidence(a.session, dest), output_dir=dest)
    print("UNVERIFIED: legacy evaluation has no trusted runtime binding")
    return 1 if rc == 1 else 3


def configure_prepare_context(a):
    """Bind a no-build preparation to explicit inputs; runtime remains gated."""
    global APP, OUT, SESSION_ROOT, COLLECTOR, HUMAN_CMD, EXPLICIT_XCTESTRUN
    if not a.no_build:
        raise ValueError('context preparation requires --no-build')
    with open(a.context, encoding='utf-8') as f:
        context = json.load(f)
    required = {'app', 'xctestrun', 'attempt_root', 'output', 'collector'}
    if not isinstance(context, dict) or set(context) != required or not all(
            isinstance(context[k], str) and os.path.isabs(context[k]) for k in required):
        raise ValueError('invalid context fields')
    paths = {k: os.path.abspath(context[k]) for k in required}
    if any(os.path.realpath(v) != v for v in paths.values()):
        raise ValueError('context paths may not contain symlinks')
    root = paths['attempt_root']
    if not os.path.isdir(root):
        raise ValueError('attempt root missing')
    for key in ('output', 'collector'):
        if os.path.commonpath((root, paths[key])) != root or paths[key] == root:
            raise ValueError(key + ' must be inside attempt root')
    collector = paths['collector']
    for directory in (root, os.path.dirname(os.path.dirname(collector)), os.path.dirname(collector)):
        details = os.stat(directory)
        if not stat.S_ISDIR(details.st_mode) or details.st_uid != os.getuid() or details.st_mode & 0o022:
            raise ValueError('context directory ownership or permissions invalid')
    if os.path.basename(collector) != 'ios_pktap_collector.py' or os.path.basename(os.path.dirname(collector)) != 'scripts':
        raise ValueError('collector must be in collector root scripts directory')
    info = os.stat(collector)
    if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o022:
        raise ValueError('collector ownership or permissions invalid')
    if sha256_file(collector) != sha256_file(os.path.join(REPO, 'scripts/ios_pktap_collector.py')):
        raise ValueError('collector bytes differ from reviewed source')
    if not os.path.isdir(paths['app']) or not os.path.isfile(paths['xctestrun']):
        raise ValueError('app or xctestrun missing')
    if os.path.exists(paths['output']) and (not os.path.isdir(paths['output']) or os.listdir(paths['output'])):
        raise ValueError('output must be empty')
    collector_root = os.path.dirname(os.path.dirname(collector))
    SESSION_ROOT = os.path.join(collector_root, 'build/evidence/ac05-session')
    if os.path.realpath(SESSION_ROOT) != SESSION_ROOT:
        raise ValueError('collector session path may not contain symlinks')
    if os.path.exists(SESSION_ROOT) and (not os.path.isdir(SESSION_ROOT) or os.listdir(SESSION_ROOT)):
        raise ValueError('collector session root must be empty')
    APP, OUT, COLLECTOR = paths['app'], paths['output'], collector
    EXPLICIT_XCTESTRUN = paths['xctestrun']
    HUMAN_CMD = 'sudo /usr/bin/python3 -I -B ' + shlex.quote(COLLECTOR)
    a.app = APP


def main():
    ap = argparse.ArgumentParser()
    sp = ap.add_subparsers(dest="cmd", required=True)
    p = sp.add_parser("prepare"); p.add_argument("--app", default=APP); p.add_argument("--sim", default="CEB78CCC-1804-44BB-83EB-3436F44A5E8A"); p.add_argument("--no-build", action="store_true"); p.add_argument("--context")
    r = sp.add_parser("run"); r.add_argument("--sim", required=True); r.add_argument("--app", default=APP)
    r.add_argument("--wait-ready", type=int, default=0, metavar="SECONDS",
                   help="bounded checkpoint: after audit/identity/PID preflight, announce and wait up to SECONDS for a collector armed from now on (0 = require one already armed)")
    r.add_argument("--pid-preflight", action="store_true", help="run the two-launch PID preflight before the collector checkpoint")
    r.add_argument("--evidence-dir", help="durable directory for the retained capture/FINAL copies (default: Implementation evidence/ac05-session-<id>)")
    q = sp.add_parser("pidprobe"); q.add_argument("--sim", required=True)
    e = sp.add_parser("evaluate"); e.add_argument("--session", required=True); e.add_argument("--marks", required=True)
    e.add_argument("--evidence-dir"); e.add_argument("--audit-exit", type=int, default=0); e.add_argument("--flow"); e.add_argument("--identity-bad", action="store_true")
    a = ap.parse_args()
    if a.cmd == 'prepare' and a.context:
        try:
            configure_prepare_context(a)
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(f'BLOCKED: invalid preparation context: {exc}', file=sys.stderr)
            sys.exit(3)
    sys.exit({"prepare": cmd_prepare, "run": cmd_run, "evaluate": cmd_evaluate, "pidprobe": cmd_pidprobe}[a.cmd](a))


if __name__ == "__main__":
    main()
