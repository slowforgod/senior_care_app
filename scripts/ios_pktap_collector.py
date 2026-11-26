#!/usr/bin/env python3
"""Privileged, target-scoped packet collector for the iOS Simulator AC-05 run. The ONLY step that needs sudo.

Human use (once, in the human's own Terminal; the password is typed to sudo there):
    sudo /usr/bin/python3 -I -B <repo>/scripts/ios_pktap_collector.py
It takes no arguments, reads no command from any file, and kills nothing but its own tcpdump child. What it does:
  1. creates a fresh session directory build/evidence/ac05-session/<id>/ owned by the invoking user (SUDO_UID),
  2. starts exactly   /usr/sbin/tcpdump -i pktap,all -p -n -l -tttt -k NP -Q "<TARGET_FILTER>"
     (all interfaces incl. loopback/tunnels/IPv4/IPv6; Apple pre-dump metadata filter: only packets whose process or effective
     process is the app are printed -- unrelated records are never written, exported or retained by this program),
  3. writes READY.json only after tcpdump reports it is listening,
  4. runs until the unprivileged verifier creates STOP in the session directory (content ignored), a 15-minute deadline, or
     SIGINT/SIGTERM/SIGHUP, then stops its tcpdump with SIGINT, records final counters in FINAL.json and exits.
Output files are created O_EXCL|O_NOFOLLOW and chowned to the invoking user. The directory is private (0700).
Transient delivery of other processes' packets into tcpdump's filter buffers is inherent to the Apple metadata filter; nothing
else is retained (see ac05 report). Nothing here changes host networking, BPF permissions, SIP or sudoers.
"""
import hashlib
import json
import os
import re
import secrets
import signal
import stat
import subprocess
import sys
import threading
import time

TCPDUMP = "/usr/sbin/tcpdump"
TARGET_FILTER = "proc = iosApp or eproc = iosApp"
TCPDUMP_ARGV = [TCPDUMP, "-i", "pktap,all", "-p", "-n", "-l", "-tttt", "-k", "NP", "-Q", TARGET_FILTER]
DEADLINE_SECONDS = 15 * 60
ARM_TIMEOUT_SECONDS = 15
STOP_GRACE_SECONDS = 10
SESSION_ROOT_REL = os.path.join("build", "evidence", "ac05-session")


def script_sha():
    with open(os.path.abspath(__file__), "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


def now():
    return time.strftime("%Y-%m-%dT%H:%M:%S%z")


def write_new(path, uid, gid, data, mode=0o600):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, mode)
    try:
        os.fchown(fd, uid, gid)
        os.write(fd, data.encode() if isinstance(data, str) else data)
    finally:
        os.close(fd)


def parse_stats(stderr_text):
    stats = {}
    for key, pat in (("captured", r"(\d+) packets? captured"), ("received_by_filter", r"(\d+) packets? received by filter"),
                     ("dropped_by_kernel", r"(\d+) packets? dropped by kernel"), ("metadata_filtered", r"(\d+) packets? (?:dropped|filtered) by (?:packet )?meta-?data")):
        m = re.search(pat, stderr_text)
        if m:
            stats[key] = int(m.group(1))
    return stats


def run_collector(session_dir, uid, gid, tcpdump_argv, deadline_seconds, arm_timeout=ARM_TIMEOUT_SECONDS, install_signals=True, listen_marker="listening on"):
    """Core lifecycle, separated from main() so the unprivileged harness test can drive it with a fake tcpdump.
    main() is the only caller that passes the real argv."""
    t0 = time.time()
    final = {"session_dir": session_dir, "script_sha256": script_sha(), "argv": tcpdump_argv, "target_filter": TARGET_FILTER,
             "started": now(), "deadline_seconds": deadline_seconds}
    capture_path = os.path.join(session_dir, "capture.txt")
    fd = os.open(capture_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    os.fchown(fd, uid, gid)
    cap = os.fdopen(fd, "w", buffering=1)
    stderr_lines, lines_written = [], [0]
    armed = threading.Event()
    stop_flag = {"reason": None}
    lock = threading.Lock()

    def request_stop(reason):
        with lock:
            if stop_flag["reason"] is None:
                stop_flag["reason"] = reason

    if install_signals:
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            signal.signal(sig, lambda s, f, n=signal.Signals(sig).name: request_stop("signal_" + n))
    try:
        proc = subprocess.Popen(tcpdump_argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, errors="replace", bufsize=1)
    except OSError as e:
        final.update(result="ARM_FAILED", reason=f"cannot start capture program: {e}")
        return final, 3

    def pump_out():
        for ln in proc.stdout:
            cap.write(ln)
            lines_written[0] += 1

    def pump_err():
        for ln in proc.stderr:
            stderr_lines.append(ln)
            if listen_marker in ln:
                armed.set()

    threads = [threading.Thread(target=pump_out, daemon=True), threading.Thread(target=pump_err, daemon=True)]
    for t in threads:
        t.start()
    arm_deadline = time.time() + arm_timeout
    while not armed.is_set() and time.time() < arm_deadline and proc.poll() is None:
        time.sleep(0.05)
    if not armed.is_set():
        proc.kill()
        proc.wait()
        for t in threads:
            t.join(2)
        cap.close()
        final.update(result="ARM_FAILED", reason="capture program did not report it was listening", capture_stderr="".join(stderr_lines)[-4000:], tcpdump_rc=proc.returncode)
        return final, 3
    ready = {"session_dir": session_dir, "collector_pid": os.getpid(), "tcpdump_pid": proc.pid, "started": final["started"], "deadline_epoch": t0 + deadline_seconds,
             "deadline_seconds": deadline_seconds, "script_sha256": final["script_sha256"], "argv": tcpdump_argv, "target_filter": TARGET_FILTER}
    write_new(os.path.join(session_dir, "READY.json"), uid, gid, json.dumps(ready, indent=1))
    print(f"READY session={session_dir} deadline_in={deadline_seconds}s -- leave this window open until the verifier finishes", flush=True)

    stop_path = os.path.join(session_dir, "STOP")
    while stop_flag["reason"] is None:
        if proc.poll() is not None:
            request_stop("capture_program_exited")
            break
        if time.time() - t0 >= deadline_seconds:
            request_stop("deadline")
            break
        try:
            st = os.lstat(stop_path)
            if stat.S_ISREG(st.st_mode) and st.st_uid == uid:
                request_stop("stop_file")
                break
        except FileNotFoundError:
            pass
        time.sleep(0.2)
    reason = stop_flag["reason"]
    stopped_by_us = False
    if proc.poll() is None:
        proc.send_signal(signal.SIGINT)  # tcpdump prints its counters on SIGINT
        stopped_by_us = True
        try:
            proc.wait(STOP_GRACE_SECONDS)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
            final["killed_after_grace"] = True
    for t in threads:
        t.join(3)
    cap.flush()
    cap.close()
    err = "".join(stderr_lines)
    final.update(started_epoch=t0, ended_epoch=time.time(), stop_reason=reason, tcpdump_rc=proc.returncode, stopped_by_collector=stopped_by_us, stats=parse_stats(err), capture_stderr=err[-4000:],
                 capture_lines=lines_written[0], ended=now(), duration_seconds=round(time.time() - t0, 2))
    ok = reason in ("stop_file", "deadline") and proc.returncode in (0, -signal.SIGINT) and "dropped by kernel" in err and not final.get("killed_after_grace")
    final["result"] = "STOPPED_CLEAN" if ok else "STOPPED_UNCLEAN"
    return final, (0 if ok else 3)


def main():
    if len(sys.argv) != 1:
        print("this program takes no arguments", file=sys.stderr)
        return 2
    if os.geteuid() != 0:
        print("run with sudo: sudo /usr/bin/python3 -I -B scripts/ios_pktap_collector.py", file=sys.stderr)
        return 2
    sudo_uid, sudo_gid = os.environ.get("SUDO_UID"), os.environ.get("SUDO_GID")
    if not (sudo_uid and sudo_uid.isdigit() and sudo_gid and sudo_gid.isdigit()) or int(sudo_uid) == 0:
        print("must be started through sudo by a normal user (SUDO_UID missing)", file=sys.stderr)
        return 2
    uid, gid = int(sudo_uid), int(sudo_gid)
    repo = os.path.realpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    st = os.lstat(os.path.join(repo, "scripts", os.path.basename(__file__)))
    if st.st_uid not in (uid, 0) or st.st_mode & (stat.S_IWGRP | stat.S_IWOTH):
        print("collector script must be owned by the invoking user or root and not group/world writable", file=sys.stderr)
        return 2
    root = os.path.join(repo, SESSION_ROOT_REL)
    os.makedirs(root, mode=0o700, exist_ok=True)
    rst = os.lstat(root)
    if not stat.S_ISDIR(rst.st_mode) or rst.st_uid not in (uid, 0):
        print("session root is not a plain directory owned by the invoking user", file=sys.stderr)
        return 2
    os.chown(root, uid, gid)
    sid = time.strftime("%Y%m%dT%H%M%S") + "-" + secrets.token_hex(4)
    session_dir = os.path.join(root, sid)
    os.mkdir(session_dir, 0o700)
    os.chown(session_dir, uid, gid)
    final, rc = run_collector(session_dir, uid, gid, TCPDUMP_ARGV, DEADLINE_SECONDS)
    write_new(os.path.join(session_dir, "FINAL.json"), uid, gid, json.dumps(final, indent=1))
    print(f"{final['result']} stop_reason={final.get('stop_reason')} stats={final.get('stats')} -> {session_dir}/FINAL.json", flush=True)
    return rc


if __name__ == "__main__":
    sys.exit(main())
