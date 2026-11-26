#!/usr/bin/env python3
"""Installed-app flows on a running Android emulator (AC-03/04/05/08/09/10/12/14), driven with adb + uiautomator.

The app is the real debug APK. Each scenario uses its own storage namespace (separate database file, key envelope and
Keystore alias; the real data is never touched). A "restart" is `am force-stop` followed by a fresh `am start`.
Everything printed as `OBSERVED ...` is an actual reading; the script exits non-zero on the first failed expectation.

Usage: android_installed_flow.py [--offline] [--evidence-dir DIR] [scenario ...]
Scenarios: restart failure postcommit lostkey delete   (default: all)
"""
import argparse
import hashlib
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

PKG = "carefull.foundation.dev"
ACTIVITY = f"{PKG}/carefull.MainActivity"
ADB = os.environ.get("ADB") or shutil.which("adb") or os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")
EVIDENCE = "build/evidence/android-installed"
SERIAL = None


def adb(*args, check=True, binary=False):
    p = subprocess.run([ADB, *(["-s", SERIAL] if SERIAL else []), *args], capture_output=True, text=not binary)
    if check and p.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} failed: {p.stderr}")
    return p.stdout


def shell(cmd, check=True):
    return adb("shell", cmd, check=check)


def verify_installed_apk(expected):
    """Refuse missing, split, or non-identical installed APK sets."""
    try:
        with open(expected, 'rb') as source:
            expected_hash = hashlib.sha256(source.read()).hexdigest()
        paths = [line[len('package:'):] for line in adb('shell', 'pm', 'path', PKG).splitlines()
                 if line.startswith('package:')]
        if len(paths) != 1 or not re.fullmatch(r'/data/app/[A-Za-z0-9_./+=~-]+/base\.apk', paths[0]):
            raise ValueError('expected exactly one installed base APK without splits')
        installed = adb('exec-out', 'cat', paths[0], binary=True)
        if not installed or hashlib.sha256(installed).hexdigest() != expected_hash:
            raise ValueError('installed APK does not match expected APK')
    except (OSError, ValueError, SystemExit) as exc:
        print(f'BLOCKED: installed APK identity: {exc}', file=sys.stderr)
        raise SystemExit(3)
    print(f'installed APK sha256={expected_hash}')


class Failed(Exception):
    pass


def expect(cond, message):
    if not cond:
        raise Failed(message)
    print(f"EXPECT ok: {message}")


def observed(message):
    print(f"OBSERVED {message}")


# ---- UI helpers ------------------------------------------------------------------------------------------------

def dump():
    shell("uiautomator dump /sdcard/window.xml >/dev/null 2>&1", check=False)
    xml = adb("exec-out", "cat", "/sdcard/window.xml", check=False)
    try:
        return ET.fromstring(xml)
    except ET.ParseError:
        return ET.fromstring("<hierarchy/>")


def nodes(root):
    return list(root.iter("node"))


def label(n):
    return " | ".join(x for x in (n.get("text"), n.get("content-desc")) if x)


def center(n):
    l, t, r, b = map(int, re.findall(r"\d+", n.get("bounds")))
    return (l + r) // 2, (t + b) // 2


def find(root, text=None, desc_contains=None, cls=None, contains=None):
    for n in nodes(root):
        if cls and n.get("class") != cls:
            continue
        if text is not None and (n.get("text") or "") != text:
            continue
        if desc_contains is not None and desc_contains not in (n.get("content-desc") or ""):
            continue
        if contains is not None and contains not in label(n):
            continue
        return n
    return None


def is_enabled(root, n):
    """Compose puts `enabled` on the clickable View/Button enclosing the label, not on the TextView child."""
    l, t, r, b = map(int, re.findall(r"\d+", n.get("bounds")))
    for o in nodes(root):
        if o.get("class") not in ("android.view.View", "android.widget.Button"):
            continue
        ol, ot, orr, ob = map(int, re.findall(r"\d+", o.get("bounds")))
        if ol <= l and ot <= t and orr >= r and ob >= b and (orr - ol) < 1100 and (ob - ot) < 400 and o.get("enabled") == "false":
            return False
    return n.get("enabled") != "false"


def wait(pred, timeout=60, what="element"):
    end = time.time() + timeout
    while time.time() < end:
        root = dump()
        n = pred(root)
        if n is not None:
            return root, n
        time.sleep(1.0)
    raise Failed(f"timed out waiting for {what}")


def swipe(up=True):
    w, h = 540, 1200
    if up:
        shell(f"input swipe {w} {int(h*0.75)} {w} {int(h*0.25)} 250")
    else:
        shell(f"input swipe {w} {int(h*0.25)} {w} {int(h*0.75)} 250")
    time.sleep(0.6)


def scroll_to(pred, what, tries=14):
    for i in range(tries):
        root = dump()
        n = pred(root)
        if n is not None:
            return root, n
        swipe(up=(i < tries // 2))
    raise Failed(f"could not scroll to {what}")


def tap(n):
    x, y = center(n)
    shell(f"input tap {x} {y}")
    time.sleep(0.5)


def field_view(root, desc_fragment):
    """Compose exposes a text input as an accessibility View carrying the label plus an EditText with the same bounds."""
    for n in nodes(root):
        if n.get("class") != "android.widget.EditText" and desc_fragment in (n.get("content-desc") or ""):
            return n
    return None


def field_value(root, view):
    for n in nodes(root):
        if n.get("class") == "android.widget.EditText" and n.get("bounds") == view.get("bounds"):
            return n.get("text") or ""
    return None


def type_into(desc_fragment, value):
    _, field = scroll_to(lambda r: field_view(r, desc_fragment), f"field {desc_fragment}")
    tap(field)
    shell(f"input text {value}")
    shell("input keyevent 66")  # Done -> the app dismisses the keyboard
    time.sleep(0.6)


def tap_text(text, what=None):
    _, n = scroll_to(lambda r: find(r, text=text), what or f"'{text}'")
    tap(n)
    return n


def occurrence_status(time_text):
    """Scrolls to the today-list line for [time_text] and returns its visible label (e.g. '12:30 · 예정')."""
    _, n = scroll_to(lambda r: find(r, text=None, contains=time_text + " ") or find(r, contains=time_text + " ·"), f"occurrence {time_text}")
    return label(n)


def has(root, *fragments):
    return any(all(f in label(n) for f in fragments) for n in nodes(root))


def screen_has(*fragments, timeout=30):
    end = time.time() + timeout
    while time.time() < end:
        if has(dump(), *fragments):
            return True
        time.sleep(1)
    return False


def screen_lacks(*fragments):
    return not has(dump(), *fragments)


def screenshot(name):
    os.makedirs(EVIDENCE, exist_ok=True)
    data = adb("exec-out", "screencap", "-p", binary=True)
    with open(os.path.join(EVIDENCE, name + ".png"), "wb") as f:
        f.write(data)


# ---- app lifecycle ---------------------------------------------------------------------------------------------

class App:
    def __init__(self, extras=None):
        self.ns = "and-" + uuid.uuid4().hex[:12]
        self.extras = extras or []

    def start(self, extra=None, fresh=False):
        flags = "-S" if fresh else ""
        args = " ".join(["--es carefull.namespace", self.ns] + (extra if extra is not None else self.extras))
        out = shell(f"am start {flags} -W -n {ACTIVITY} {args}")
        expect("Status: ok" in out or "Complete" in out, f"am start ({'cold' if fresh else 'warm'}) {args.replace(self.ns, '<ns>')}")
        wait(lambda r: find(r, contains="복약 시간 관리"), 90, "first screen")

    def force_stop(self):
        shell(f"am force-stop {PKG}")
        time.sleep(1)
        pid = shell(f"pidof {PKG}", check=False).strip()
        expect(pid == "", "app process is gone after force-stop")

    def restart(self, extra=None):
        self.force_stop()
        self.start(extra if extra is not None else [])

    def files(self, path):
        return shell(f"run-as {PKG} ls -la {path}", check=False)


def read_field(desc_fragment):
    root, view = scroll_to(lambda r: field_view(r, desc_fragment), f"field {desc_fragment}")
    value = field_value(root, view)
    expect(value is not None, f"EditText for '{desc_fragment}' found in the accessibility tree")
    return value


def enter_schedule_and_save():
    type_into("아침 식사 시간", "08:00")
    type_into("점심 식사 시간", "12:00")
    type_into("저녁 식사 시간", "18:00")
    tap_text("식후")
    tap_text("저장")
    expect(screen_has("저장했습니다."), "save success message shown")
    for t in ("08:30", "12:30", "18:30"):
        expect("예정" in occurrence_status(t), f"occurrence {t} scheduled")


def open_first_alarm_and_choose(result_label):
    tap_text("알람 열기")
    tap_text(result_label)


def namespace_files(app):
    return {
        "db": app.files("databases/carefull"),
        "key": app.files("no_backup/carefull/key"),
    }


# ---- scenarios -------------------------------------------------------------------------------------------------

def scenario_restart():
    app = App()
    app.start(fresh=True)
    expect(screen_has("복약 시간 관리"), "first launch renders")
    enter_schedule_and_save()
    open_first_alarm_and_choose("복용함")
    expect(screen_has("기록했습니다."), "result success message")
    expect(screen_has("08:30", "응답함: 복용함"), "08:30 shown as taken")
    screenshot("restart-01-before")
    files = namespace_files(app)
    observed("databases/carefull after writes:\n" + files["db"])
    observed("no_backup/carefull/key after writes:\n" + files["key"])
    expect(f"carefull-{app.ns}.db" in files["db"], "database file created in databases/carefull")
    expect("-journal" not in files["db"] and "-wal" not in files["db"] and "-shm" not in files["db"], "no sidecar remains after commits")
    expect(f"db-key-{app.ns}.envelope" in files["key"] and ".tmp" not in files["key"], "key envelope in no_backup, no .tmp left")

    app.restart()  # AC-03
    expect(read_field("아침 식사 시간") == "08:00", "breakfast input restored after force-stop")
    expect(read_field("점심 식사 시간") == "12:00", "lunch input restored")
    expect(read_field("저녁 식사 시간") == "18:00", "dinner input restored")
    expect(read_field("식사 몇 분") == "30", "alarm offset restored")
    _, _ = scroll_to(lambda r: find(r, contains="응답함: 복용함"), "taken result after restart")
    expect(screen_has("08:30", "응답함: 복용함"), "taken result survives restart")
    lunch = occurrence_status("12:30")
    dinner = occurrence_status("18:30")
    observed(f"today lines after restart: 12:30 -> {lunch!r}; 18:30 -> {dinner!r}")
    expect("예정" in lunch and "예정" in dinner, "unanswered occurrences stay scheduled")
    expect("응답함" not in lunch and "응답함" not in dinner, "unopened occurrences have no result")
    screenshot("restart-02-after")

    open_first_alarm_and_choose("건너뜀")  # AC-04: latest value after another restart
    expect(screen_has("기록했습니다."), "second result recorded")
    app.restart()
    scroll_to(lambda r: find(r, contains="응답함: 건너뜀"), "skipped result after second restart")
    expect(screen_has("08:30", "응답함: 건너뜀"), "latest result (skipped) wins after restart")
    screenshot("restart-03-skipped")
    return app


def scenario_failure():
    app = App()
    app.start(["--es", "carefull.fail_once", "record_result:record_history"], fresh=True)
    enter_schedule_and_save()
    open_first_alarm_and_choose("복용함")
    expect(screen_has("기록하지 못했습니다."), "failure message shown")
    expect(screen_lacks("기록했습니다."), "no success message for a failed write")
    expect(screen_lacks("응답함"), "no result shown for a failed write")
    screenshot("failure-01")
    app.force_stop()
    app.start([])
    expect(screen_has("08:30", "예정"), "previous value (scheduled) kept after restart")
    expect(screen_lacks("응답함"), "no result persisted")
    open_first_alarm_and_choose("복용함")
    expect(screen_has("기록했습니다."), "the same action works once the fault is gone")


def scenario_postcommit():
    app = App()
    app.start(["--es", "carefull.fail_once", "record_result:after_commit"], fresh=True)
    enter_schedule_and_save()
    open_first_alarm_and_choose("복용함")
    expect(screen_has("안전하게 저장할 수 없어"), "committed-but-unavailable message shown")
    expect(screen_lacks("기록했습니다."), "no success message")
    root, save = scroll_to(lambda r: find(r, text="저장"), "save button")
    expect(not is_enabled(root, save), "save is disabled after the post-commit failure")
    screenshot("postcommit-01")
    app.force_stop()
    app.start([])
    expect(screen_has("08:30", "응답함: 복용함", timeout=60), "the committed action is durable after restart")


def scenario_lostkey():
    app = App()
    app.start(fresh=True)
    enter_schedule_and_save()
    app.force_stop()
    envelope_before = shell(f"run-as {PKG} sha256sum no_backup/carefull/key/db-key-{app.ns}.envelope", check=False).strip()
    db_before = shell(f"run-as {PKG} sha256sum databases/carefull/carefull-{app.ns}.db", check=False).strip()
    shell(f"run-as {PKG} rm no_backup/carefull/key/db-key-{app.ns}.envelope")
    expect("db-key" not in app.files("no_backup/carefull/key") or f"db-key-{app.ns}" not in app.files("no_backup/carefull/key"), "key envelope removed for the test")
    app.start([])
    expect(screen_has("안전하게 저장할 수 없어"), "unavailable message shown without the key")
    root, save = scroll_to(lambda r: find(r, text="저장"), "save button")
    expect(not is_enabled(root, save), "save disabled while unavailable")
    expect(screen_lacks("저장했습니다."), "no success")
    expect(screen_lacks("오늘 예정된 알람이 없습니다."), "no empty-state claim while unavailable")
    screenshot("lostkey-01")
    keys_after = app.files("no_backup/carefull/key")
    expect(f"db-key-{app.ns}" not in keys_after, "no new key was minted")
    db_after = shell(f"run-as {PKG} sha256sum databases/carefull/carefull-{app.ns}.db", check=False).strip()
    expect(db_before.split()[0] == db_after.split()[0], "database bytes unchanged (no recreation, no plaintext)")
    app.force_stop()
    app.start([])
    expect(screen_has("안전하게 저장할 수 없어"), "still unavailable after another relaunch")
    observed(f"envelope sha before removal: {envelope_before.split()[0] if envelope_before else '-'}")


def scenario_delete():
    app = App()
    app.start(fresh=True)
    enter_schedule_and_save()
    open_first_alarm_and_choose("복용함")
    expect(screen_has("기록했습니다."), "result recorded")
    tap_text("모든 기록 삭제")
    tap_text("취소")
    app.restart()
    scroll_to(lambda r: find(r, contains="응답함: 복용함"), "taken result after cancelled delete")
    expect(read_field("아침 식사 시간") == "08:00", "cancelled delete keeps the data across restart")
    tap_text("모든 기록 삭제")
    tap_text("삭제")
    expect(screen_has("모든 기록을 삭제했습니다."), "delete confirmed")
    app.restart()
    expect(screen_has("오늘 예정된 알람이 없습니다."), "empty after delete + restart")
    expect(read_field("아침 식사 시간") == "", "meal draft empty after delete + restart")
    expect(read_field("식사 몇 분") == "30", "alarm draft back to default")
    expect(screen_lacks("응답함"), "no results after delete")
    screenshot("delete-01-empty")


def inventory_check(app):
    """Every file the installed app really generated vs the backup rules (AC-14): database:., file:carefull/, sharedpref:."""
    listing = shell(f"run-as {PKG} find . -type f", check=False).splitlines()
    observed("generated files:\n" + "\n".join(sorted(listing)))
    uncovered = []
    for path in listing:
        path = path.strip()
        if not path:
            continue
        top = path.lstrip("./").split("/")[0]
        rest = "/".join(path.lstrip("./").split("/")[1:])
        if top in ("no_backup", "cache", "code_cache"):
            continue  # excluded by the platform
        if top == "databases":
            continue  # database domain "." is excluded (lint forbids subdirectories in this domain)
        if top == "files" and (rest.startswith("carefull/") or rest == "profileInstalled"):
            continue
        if top == "shared_prefs":
            continue  # sharedpref "." is excluded
        uncovered.append(path)
    expect(not uncovered, f"every generated file is covered by an exclude rule or the no-backup directory (uncovered: {uncovered})")
    expect(not any(p.endswith(("-journal", "-wal", "-shm")) for p in listing), "no journal/WAL/SHM file left among generated files")


def raw_file_checks(app):
    """Raw bytes of the real installed files: no plaintext, no SQLite header; logcat carries no payload."""
    db = adb("exec-out", "run-as", PKG, "cat", f"databases/carefull/carefull-{app.ns}.db", binary=True)
    expect(len(db) > 0, f"database bytes read from the installed app ({len(db)} bytes)")
    expect(not db.startswith(b"SQLite format 3"), "database does not start with the plain SQLite header")
    for marker in (b"Asia/Seoul", b"meal_time", b"breakfast", b"medication_result"):
        expect(marker not in db, f"database lacks plaintext {marker!r}")
    log = adb("logcat", "-d", check=False)
    for marker in ("Asia/Seoul", "meal_time", "medication_result"):
        expect(marker not in log, f"logcat lacks {marker!r}")
    expect("GRAPH_MARKER mode=EncryptedDevice" in log, "logcat carries the EncryptedDevice graph marker")
    m = re.search(r"GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=(\S+)", log)
    observed(f"graph marker cipher={m.group(1) if m else None}")


SCENARIOS = {
    "restart": scenario_restart,
    "failure": scenario_failure,
    "postcommit": scenario_postcommit,
    "lostkey": scenario_lostkey,
    "delete": scenario_delete,
}


def set_airplane(on):
    shell(f"cmd connectivity airplane-mode {'enable' if on else 'disable'}", check=False)
    time.sleep(4)
    mode = shell("settings get global airplane_mode_on").strip()
    return mode


def connectivity_state():
    ping = shell("ping -c 1 -W 3 8.8.8.8", check=False).strip().splitlines()
    default = [l for l in shell("dumpsys connectivity", check=False).splitlines() if "Active default network" in l]
    return (ping[-1] if ping else "no output"), (default[0].strip() if default else "no 'Active default network' line")


def main():
    global EVIDENCE, SERIAL, ADB
    ap = argparse.ArgumentParser()
    ap.add_argument("--adb", help="explicit adb executable")
    ap.add_argument("--serial", help="explicit adb device serial")
    ap.add_argument("--expected-apk", help="verify installed base APK bytes against this file")
    ap.add_argument("--offline", action="store_true", help="run the scenarios in airplane mode (AC-05)")
    ap.add_argument("--evidence-dir", default=EVIDENCE)
    ap.add_argument("scenarios", nargs="*")
    a = ap.parse_args()
    EVIDENCE = a.evidence_dir
    SERIAL = a.serial
    if a.adb:
        ADB = a.adb
    if a.expected_apk:
        if not SERIAL:
            print("BLOCKED: --expected-apk requires --serial", file=sys.stderr)
            raise SystemExit(3)
        verify_installed_apk(a.expected_apk)
    names = a.scenarios or list(SCENARIOS)
    shell("logcat -c", check=False)
    shell("input keyevent 224", check=False)  # wake
    shell("wm dismiss-keyguard", check=False)
    original_airplane = None
    airplane_attempted = False
    previous_sigterm = signal.getsignal(signal.SIGTERM)
    def interrupted(_signal, _frame):
        raise SystemExit(3)
    signal.signal(signal.SIGTERM, interrupted)
    failures = []
    last_app = None
    try:
        if a.offline:
            original_airplane = shell("settings get global airplane_mode_on").strip()
            if original_airplane not in ("0", "1"):
                print("BLOCKED: unable to read original airplane mode", file=sys.stderr)
                raise SystemExit(3)
            observed(f"before: airplane_mode_on={original_airplane} connectivity={connectivity_state()}")
            airplane_attempted = True
            mode = set_airplane(True)
            observed(f"after enable: airplane_mode_on={mode} connectivity={connectivity_state()}")
            expect(mode == "1", "airplane mode is on")
        for name in names:
            print(f"== scenario {name}{' (airplane mode)' if a.offline else ''}")
            try:
                last_app = SCENARIOS[name]() or last_app
            except Failed as e:
                failures.append((name, str(e)))
                print(f"FAIL {name}: {e}")
                screenshot(f"FAIL-{name}")
        if last_app is not None and not failures:
            try:
                inventory_check(last_app)
                raw_file_checks(last_app)
            except Failed as e:
                failures.append(("raw-files", str(e)))
                print(f"FAIL raw-files: {e}")
    finally:
        try:
            if airplane_attempted:
                restored = set_airplane(original_airplane == "1")
                observed(f"restored: airplane_mode_on={restored}")
                if restored != original_airplane:
                    print("BLOCKED: failed to restore original airplane mode", file=sys.stderr)
                    raise SystemExit(3)
        finally:
            signal.signal(signal.SIGTERM, previous_sigterm)
    print("== summary")
    for n in names:
        print(("FAIL " if any(n == f[0] for f in failures) else "PASS ") + n + (" [airplane]" if a.offline else ""))
    if any(f[0] == "raw-files" for f in failures):
        print("FAIL raw-files")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
