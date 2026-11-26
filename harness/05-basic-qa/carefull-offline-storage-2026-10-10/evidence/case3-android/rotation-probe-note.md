# Rotation probe — instrument correction (QA, 2026-10-13)

`qa_rotation_probe.py` rc=1 had exactly 3 FAIL lines, all of the form "MainActivity instance was recreated".
They used the `ActivityRecord{token}` from `dumpsys activity activities` as the recreate indicator. That token
is kept across a configuration-change relaunch, so it cannot detect a recreate. This is a probe defect, not an app defect.

Independent evidence of each recreate (`rotation-recreate-evidence.txt`, from `rotation-logcat.txt`):
each `ActivityTaskManager: Config changes=... land|port` is followed about 1-1.7 s later by a new
`GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.9.0 community` in the SAME pid, i.e. a new `setContent`/App composition
from a new MainActivity.onCreate. That gives 4 recreates: pid 20152 (rotate during save at 09:31:54, back at 09:32:27) and pid 20584
(rotate during record at 09:33:01, back after the save at 09:33:17). `AndroidManifest.xml` declares no `configChanges`.
Landscape screenshots are 2400x1080.

Every other expectation passed: one open main DB fd after each recreate and restart, the save and the result made
during rotation both committed and showed in the new instance, the force-stop restart matched, the newest result
(건너뜀, written in the 3rd instance) survived restart and the older 복용함 did not come back (no stale write), and no crash-buffer entries.

Limit: "during save" means the tap and the rotation were issued in one `adb shell` call, about 0.4 s apart. That the write was
still in flight at the moment of the config change is likely but not proven by timing. The atomic-or-nothing contract under
overlapping owners is covered by `AndroidStorageOwnerLifecycleTest`/`StorageOwnershipTest` (this run, GREEN).
