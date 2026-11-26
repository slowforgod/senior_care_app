#!/usr/bin/env python3
"""QA probe (Basic QA, REPORT_ONLY): rotate/recreate MainActivity during and after a save on the running AVD.

Reuses the read-only helpers of scripts/android_installed_flow.py (imported, not modified). Uses its own debug
storage namespace, so the real (default-namespace) data is never touched. Restores the rotation settings at the end.
Prints EXPECT/OBSERVED lines; exit 0 only if every expectation held.
"""
import os
import re
import subprocess
import sys
import time

REPO = os.path.realpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), *[".."] * 5))
sys.path.insert(0, os.path.join(REPO, "scripts"))
import android_installed_flow as f  # noqa: E402

EVID = os.path.dirname(os.path.abspath(__file__))
f.EVIDENCE = EVID
PKG = f.PKG


def pid():
    return f.shell(f"pidof {PKG}", check=False).strip()


def activity_token():
    out = f.shell("dumpsys activity activities", check=False)
    m = re.findall(r"ActivityRecord\{([0-9a-f]+) u0 " + re.escape(PKG) + r"/carefull\.MainActivity", out)
    return sorted(set(m))


def store_fds(p, ns):
    out = f.shell(f"run-as {PKG} ls -l /proc/{p}/fd", check=False)
    lines = [l for l in out.splitlines() if f"carefull-{ns}.db" in l]
    main = [l for l in lines if l.rstrip().endswith(f"carefull-{ns}.db")]
    return len(main), [l.split("-> ")[-1] for l in lines]


def rotate(user_rotation, same_cmd_prefix=""):
    f.shell(f"{same_cmd_prefix}settings put system user_rotation {user_rotation}")


def graph_markers():
    return [l for l in f.adb("logcat", "-d", "-s", "CarefullGraph:I", check=False).splitlines() if "GRAPH_MARKER" in l]


def crashes():
    out = f.adb("logcat", "-d", "-b", "crash", check=False)
    return [l for l in out.splitlines() if PKG in l or "FATAL" in l]


def main():
    failures = []

    def check(cond, msg):
        try:
            f.expect(cond, msg)
        except f.Failed as e:
            print(f"FAIL {e}")
            failures.append(str(e))

    acc0 = f.shell("settings get system accelerometer_rotation").strip()
    rot0 = f.shell("settings get system user_rotation").strip()
    f.observed(f"initial accelerometer_rotation={acc0} user_rotation={rot0}")
    f.shell("logcat -c", check=False)
    f.shell("logcat -b crash -c", check=False)
    f.shell("input keyevent 224", check=False)
    f.shell("wm dismiss-keyguard", check=False)
    f.shell("settings put system accelerometer_rotation 0")
    rotate(0)
    app = f.App()
    try:
        app.start(fresh=True)
        p0 = pid(); a0 = activity_token(); n0, fds0 = store_fds(p0, app.ns)
        f.observed(f"start: pid={p0} activity={a0} store_main_fds={n0} fds={fds0}")
        check(n0 == 1, "exactly one open handle to the namespace database after first open")

        # ---- A. rotate DURING a save: tap 저장 and rotate in the same adb shell invocation (no round trip in between)
        f.type_into("아침 식사 시간", "08:00")
        f.type_into("점심 식사 시간", "12:00")
        f.type_into("저녁 식사 시간", "18:00")
        f.tap_text("식후")
        _, save = f.scroll_to(lambda r: f.find(r, text="저장"), "'저장'")
        x, y = f.center(save)
        t0 = time.time()
        f.shell(f"input tap {x} {y}; settings put system user_rotation 1")
        f.observed(f"tap 저장 + rotate to landscape issued in one shell call ({time.time() - t0:.2f}s)")
        time.sleep(3)
        p1 = pid(); a1 = activity_token(); n1, fds1 = store_fds(p1, app.ns)
        f.observed(f"after rotate-during-save: pid={p1} activity={a1} store_main_fds={n1} fds={fds1}")
        check(p1 == p0, "same process (configuration change, not a restart)")
        check(a1 and a1 != a0, "MainActivity instance was recreated by the rotation")
        check(n1 == 1, "still exactly one open handle to the namespace database after recreate")
        f.screenshot("rot-A1-landscape-after-save")
        vals = {k: f.read_field(k) for k in ("아침 식사 시간", "점심 식사 시간", "저녁 식사 시간")}
        f.observed(f"recreated activity shows meal inputs {vals}")
        saved = vals == {"아침 식사 시간": "08:00", "점심 식사 시간": "12:00", "저녁 식사 시간": "18:00"}
        lines = {t: f.occurrence_status(t) for t in ("08:30", "12:30", "18:30")} if saved else {}
        f.observed(f"today lines in recreated activity: {lines}")
        check(saved and all("예정" in v for v in lines.values()), "the in-flight save committed and the recreated activity shows it")

        # ---- B. restart after rotate-during-save: the committed state is what the store holds
        rotate(0)
        time.sleep(2)
        app.restart()
        vals_r = {k: f.read_field(k) for k in ("아침 식사 시간", "점심 식사 시간", "저녁 식사 시간")}
        f.observed(f"after force-stop restart: {vals_r}")
        check(vals_r == vals, "force-stop restart shows exactly what the recreated activity showed")

        # ---- C. rotate DURING a result write, then write a newer result in the NEW instance; old instance must not write later
        p2 = pid(); a2 = activity_token()
        f.tap_text("알람 열기")
        _, taken = f.scroll_to(lambda r: f.find(r, text="복용함"), "'복용함'")
        x, y = f.center(taken)
        f.shell(f"input tap {x} {y}; settings put system user_rotation 1")
        time.sleep(3)
        a3 = activity_token(); n3, fds3 = store_fds(pid(), app.ns)
        f.observed(f"after rotate-during-record: pid={pid()} activity={a3} store_main_fds={n3}")
        check(a3 and a3 != a2, "MainActivity recreated during the result write")
        check(n3 == 1, "one open handle after the second recreate")
        f.scroll_to(lambda r: f.find(r, contains="응답함: 복용함"), "taken result after rotate")
        check(f.screen_has("08:30", "응답함: 복용함"), "the result written during the rotation is shown by the new instance")
        f.screenshot("rot-C1-taken-after-rotate")

        # ---- D. AFTER the save, rotate back (third instance) and record a newer value there
        rotate(0)
        time.sleep(3)
        a4 = activity_token(); n4, _ = store_fds(pid(), app.ns)
        check(a4 and a4 != a3, "MainActivity recreated again (rotate after save)")
        check(n4 == 1, "one open handle after the third recreate")
        f.open_first_alarm_and_choose("건너뜀")
        check(f.screen_has("기록했습니다."), "newer result recorded in the latest instance")
        time.sleep(3)  # give any stale writer from a disposed instance the chance to write
        app.restart()
        f.scroll_to(lambda r: f.find(r, contains="응답함:"), "result after restart")
        root = f.dump()
        latest = f.has(root, "08:30", "응답함: 건너뜀")
        stale = f.has(root, "08:30", "응답함: 복용함")
        f.observed(f"after restart: 08:30 skipped={latest} taken={stale}")
        check(latest and not stale, "no stale write: the newest result survives restart, the older value never comes back")
        f.screenshot("rot-D1-restart-latest")
        n5, fds5 = store_fds(pid(), app.ns)
        f.observed(f"after final restart: store_main_fds={n5} fds={fds5}")
        check(n5 == 1, "one open handle after restart")
        gm = graph_markers()
        f.observed("GRAPH_MARKER lines:\n" + "\n".join(gm))
        check(gm and all("mode=EncryptedDevice schema=1 cipher=4." in l for l in gm) and not any("unavailable" in l for l in gm),
              "every composition ran on the encrypted device graph (no unavailable/other graph)")
        cr = crashes()
        f.observed(f"crash buffer lines for the app: {cr}")
        check(not cr, "no crash during any recreate")
    except f.Failed as e:
        print(f"FAIL {e}")
        failures.append(str(e))
        f.screenshot("rot-FAIL")
    finally:
        f.shell(f"settings put system user_rotation {rot0 if rot0 not in ('', 'null') else 0}", check=False)
        f.shell(f"settings put system accelerometer_rotation {acc0 if acc0 not in ('', 'null') else 0}", check=False)
        f.shell(f"am force-stop {PKG}", check=False)
        f.observed(f"restored accelerometer_rotation={f.shell('settings get system accelerometer_rotation').strip()} "
                   f"user_rotation={f.shell('settings get system user_rotation').strip()}; namespace={app.ns}")
    print("RESULT", "PASS" if not failures else f"FAIL ({len(failures)}): {failures}")
    sys.exit(0 if not failures else 1)


if __name__ == "__main__":
    main()
