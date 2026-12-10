#!/usr/bin/env python3
"""Pill-envelope photo privacy probe (T4 §7, AC-21): app-container diff, sentinel/image-signature scan, log scan, pcap hosts.

Usage:
  envelope_privacy_probe.py snapshot ios|android --out BEFORE.json [--sim ID] [--serial SERIAL]
  envelope_privacy_probe.py diff     ios|android --before BEFORE.json [--sim ID] [--serial SERIAL] [--allow REGEX ...]
  envelope_privacy_probe.py logs     ios|android [--sim ID] [--serial SERIAL] [--minutes N]
  envelope_privacy_probe.py pcap     FILE.pcap [--start EPOCH] [--end EPOCH]
  envelope_privacy_probe.py selftest

The flow itself (main button -> confirm screen or rejection popup -> each button) is driven between `snapshot` and `diff`
by a UI test or a person. `diff` takes the after-snapshot itself and fails when
  - a new or changed file is not on the allow-list (encrypted store + WAL/SHM/journal, shared_prefs, ML Kit/Play services
    bookkeeping found in the T4-0 probe; extend with --allow), or
  - ANY file in the container (new, changed or old) holds the sentinel text (UTF-8 / UTF-16LE) or starts with a
    JPEG/PNG/HEIC signature, or
  - the device photo album count changed.
Exit codes: 0 clean, 1 violation found, 3 UNKNOWN (a device/tool call failed or returned nothing; never "clean").
Sentinel rule (T4 §7): synthetic envelope text uses the drug-name token 케어풀센티넬QX7 and 5ml/냉장보관.
"""
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys

PKG = "carefull.foundation.dev"
SENTINELS = ["케어풀센티넬QX7", "센티넬QX7"]
DEFAULT_ALLOW = [
    r"(^|/)carefull[^/]*\.db(-wal|-shm|-journal)?$",  # encrypted store (SQLCipher)
    r"(^|/)databases/",  # encrypted store and library databases (already excluded from backup)
    r"(^|/)shared_prefs/",  # permission bookkeeping, session (Android)
    r"(^|/)Library/Preferences/",  # NSUserDefaults (iOS)
    r"(^|/)Library/Caches/",  # system caches (scanned for sentinel/signatures like every file)
    r"(^|/)code_cache/",  # ART
    r"(^|/)no_backup/com\.google\.",  # Play services / ML Kit bookkeeping (T4-0)
    r"(^|/)files/(com\.google|\.com\.google|mlkit|datatransport)",  # ML Kit / datatransport bookkeeping (T4-0)
    r"(^|/)Library/SplashBoard/",  # iOS app-switcher snapshots (cover is checked by the shield UI test + manual look)
    r"(^|/)Library/Saved Application State/",
]


class Unknown(Exception):
    pass


def run(cmd, binary=False, check=True):
    try:
        p = subprocess.run(cmd, capture_output=True, timeout=600)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise Unknown(f"{cmd[0]} failed: {e}")
    if check and p.returncode != 0:
        raise Unknown(f"{' '.join(cmd[:4])} rc={p.returncode}: {p.stderr[:200]!r}")
    return p.stdout if binary else p.stdout.decode("utf-8", "replace")


def scan_bytes(data):
    """Returns the list of findings for one file's bytes."""
    found = []
    for s in SENTINELS:
        if s.encode("utf-8") in data or s.encode("utf-16-le") in data:
            found.append(f"sentinel:{s}")
    if data[:3] == b"\xff\xd8\xff":
        found.append("jpeg-signature")
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        found.append("png-signature")
    if data[4:12] in (b"ftypheic", b"ftypheix", b"ftypmif1", b"ftyphevc"):
        found.append("heic-signature")
    return found


# ---------------------------------------------------------------- iOS (Simulator: the container is on the host)
def ios_container(sim):
    path = run(["xcrun", "simctl", "get_app_container", sim, PKG, "data"]).strip()
    if not path or not os.path.isdir(path):
        raise Unknown(f"no data container for {PKG} on {sim}")
    return path


def ios_album_count(sim):
    root = run(["xcrun", "simctl", "getenv", sim, "HOME"]).strip()
    dcim = os.path.join(root, "Media", "DCIM")
    n = 0
    for _, _, files in os.walk(dcim):
        n += len(files)
    return n


def ios_snapshot(sim):
    base = ios_container(sim)
    files = {}
    findings = {}
    for d, _, names in os.walk(base):
        for name in names:
            full = os.path.join(d, name)
            if os.path.islink(full):
                continue
            rel = os.path.relpath(full, base)
            try:
                with open(full, "rb") as f:
                    data = f.read()
            except OSError as e:
                raise Unknown(f"cannot read {rel}: {e}")
            st = os.stat(full)
            files[rel] = {"size": st.st_size, "mtime": int(st.st_mtime), "sha256": hashlib.sha256(data).hexdigest()}
            hit = scan_bytes(data)
            if hit:
                findings[rel] = hit
    return {"platform": "ios", "files": files, "findings": findings, "album": ios_album_count(sim)}


# ---------------------------------------------------------------- Android (emulator / device with a debuggable build)
def adb(serial, *args, binary=False, check=True):
    return run(["adb"] + (["-s", serial] if serial else []) + list(args), binary=binary, check=check)


def android_files(serial):
    # adb shell joins its arguments into one command line, so the inner script is passed as one quoted string
    out = adb(serial, "shell",
              "run-as %s sh -c 'find /data/data/%s -type f -exec sha256sum {} + ; echo __END__ $?'" % (PKG, PKG))
    if "__END__" not in out:
        raise Unknown("run-as find returned no end marker (not debuggable or app not installed?)")
    files = {}
    lines = [l for l in out.splitlines() if l.strip()]
    for line in lines:
        m = re.match(r"^([0-9a-f]{64})\s+(/data/data/\S.*)$", line)
        if m:
            files[m.group(2)] = {"sha256": m.group(1)}
        elif not line.startswith("__END__"):
            raise Unknown(f"unexpected container listing line: {line[:120]!r}")
    # an app that has never run has an empty container: that is a valid (empty) listing, not a failure
    return files


def android_read(serial, path):
    return adb(serial, "exec-out", "run-as", PKG, "cat", path, binary=True)


def android_external(serial):
    out = adb(serial, "shell", "find /sdcard/Android/data/%s /sdcard/Android/media/%s -type f 2>/dev/null; echo __END__" % (PKG, PKG))
    if "__END__" not in out:
        raise Unknown("external listing failed")
    return sorted(l for l in out.splitlines() if l and l != "__END__")


def android_album_count(serial):
    out = adb(serial, "shell", "content", "query", "--uri", "content://media/external/images/media", "--projection", "_id")
    if "No result found" in out:
        return 0
    rows = [l for l in out.splitlines() if l.startswith("Row:")]
    if not rows and out.strip():
        raise Unknown(f"unexpected media query output: {out[:120]!r}")
    return len(rows)


def android_snapshot(serial):
    files = android_files(serial)
    findings = {}
    for path in files:
        hit = scan_bytes(android_read(serial, path))
        if hit:
            findings[path] = hit
    return {"platform": "android", "files": files, "findings": findings,
            "external": android_external(serial), "album": android_album_count(serial)}


def snapshot(args):
    return ios_snapshot(args.sim) if args.platform == "ios" else android_snapshot(args.serial)


def compare(before, after, allow):
    problems = []
    allow_re = [re.compile(a) for a in allow]
    changed = []
    for path, meta in after["files"].items():
        old = before["files"].get(path)
        if old is None or old.get("sha256") != meta.get("sha256"):
            changed.append(path)
    for path in changed:
        if not any(r.search(path) for r in allow_re):
            problems.append(f"new/changed file outside the allow-list: {path}")
    for path, hit in after["findings"].items():
        problems.append(f"{path}: {', '.join(hit)}")
    if after.get("external") != before.get("external"):
        problems.append(f"external app storage changed: {after.get('external')}")
    if after["album"] != before["album"]:
        problems.append(f"photo album count changed: {before['album']} -> {after['album']}")
    return changed, problems


# ---------------------------------------------------------------- logs, pcap
def logs(args):
    if args.platform == "ios":
        out = run(["xcrun", "simctl", "spawn", args.sim, "log", "show", "--last", f"{args.minutes}m", "--style", "compact",
                   "--predicate", 'process == "iosApp"'])
    else:
        out = adb(args.serial, "logcat", "-d")
    if not out.strip():
        raise Unknown("log output is empty")
    hits = [l for l in out.splitlines() if any(s in l for s in SENTINELS)]
    print(f"log lines scanned: {len(out.splitlines())}; sentinel lines: {len(hits)}")
    for l in hits[:5]:
        print("  " + l[:200])
    return 1 if hits else 0


TELEMETRY = re.compile(r"firebaselogging|datatransport|mlkit|clearcut|app-measurement|crashlytics", re.I)


def pcap(args):
    cmd = ["tcpdump", "-nn", "-tt", "-r", args.file, "udp port 53"]
    out = run(cmd)
    names = {}
    for line in out.splitlines():
        m = re.match(r"^(\d+\.\d+) .* (A|AAAA|HTTPS)\? (\S+)\.? ", line)
        if not m:
            continue
        t = float(m.group(1))
        if (args.start and t < args.start) or (args.end and t > args.end):
            continue
        names[m.group(3).rstrip(".")] = names.get(m.group(3).rstrip("."), 0) + 1
    total = run(["tcpdump", "-nn", "-r", args.file], check=False).count("\n")
    print(f"packets in file: {total}; DNS names queried in window: {len(names)}")
    for n, c in sorted(names.items()):
        print(f"  {c:4d} {n}{'   <- telemetry host' if TELEMETRY.search(n) else ''}")
    flagged = [n for n in names if TELEMETRY.search(n)]
    return 1 if flagged else 0


def selftest():
    """Positive and negative controls of the scanners, on synthetic bytes only."""
    assert scan_bytes("x 케어풀센티넬QX7 y".encode("utf-8")) == ["sentinel:케어풀센티넬QX7", "sentinel:센티넬QX7"]
    assert "sentinel:케어풀센티넬QX7" in scan_bytes("케어풀센티넬QX7".encode("utf-16-le"))
    assert scan_bytes(b"\xff\xd8\xff\xe0rest") == ["jpeg-signature"]
    assert scan_bytes(b"\x89PNG\r\n\x1a\nrest") == ["png-signature"]
    assert scan_bytes(b"\x00\x00\x00\x18ftypheic") == ["heic-signature"]
    assert scan_bytes(b"SQLite format 3\x00 encrypted noise \xff\xd8\xff") == []
    before = {"files": {"a.db": {"sha256": "1"}}, "findings": {}, "album": 3}
    after = {"files": {"a.db": {"sha256": "1"}, "files/x.jpg": {"sha256": "2"}}, "findings": {"files/x.jpg": ["jpeg-signature"]}, "album": 4}
    _, problems = compare(before, after, DEFAULT_ALLOW)
    assert len(problems) == 3, problems
    _, problems = compare(before, {"files": {"carefull.db-wal": {"sha256": "9"}, "a.db": {"sha256": "1"}}, "findings": {}, "album": 3}, DEFAULT_ALLOW)
    assert problems == [], problems
    print("selftest: scanners and diff rules behave (positive and negative controls)")
    return 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("snapshot", "diff", "logs"):
        p = sub.add_parser(name)
        p.add_argument("platform", choices=["ios", "android"])
        p.add_argument("--sim", default=os.environ.get("CAREFULL_SIM_ID", "booted"))
        p.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
        if name == "snapshot":
            p.add_argument("--out", required=True)
        if name == "diff":
            p.add_argument("--before", required=True)
            p.add_argument("--allow", action="append", default=[])
        if name == "logs":
            p.add_argument("--minutes", type=int, default=10)
    p = sub.add_parser("pcap")
    p.add_argument("file")
    p.add_argument("--start", type=float)
    p.add_argument("--end", type=float)
    sub.add_parser("selftest")
    args = ap.parse_args()
    try:
        if args.cmd == "selftest":
            return selftest()
        if args.cmd == "snapshot":
            snap = snapshot(args)
            with open(args.out, "w") as f:
                json.dump(snap, f, ensure_ascii=False, indent=1)
            print(f"snapshot: {len(snap['files'])} files, album {snap['album']}, findings {len(snap['findings'])} -> {args.out}")
            return 0
        if args.cmd == "diff":
            with open(args.before) as f:
                before = json.load(f)
            after = snapshot(args)
            changed, problems = compare(before, after, DEFAULT_ALLOW + args.allow)
            print(f"files before {len(before['files'])}, after {len(after['files'])}; new/changed {len(changed)}")
            for c in changed:
                print("  changed: " + c)
            for p in problems:
                print("FAIL: " + p)
            return 1 if problems else 0
        if args.cmd == "logs":
            return logs(args)
        if args.cmd == "pcap":
            return pcap(args)
    except Unknown as e:
        print(f"UNKNOWN: {e}", file=sys.stderr)
        return 3


if __name__ == "__main__":
    sys.exit(main())
