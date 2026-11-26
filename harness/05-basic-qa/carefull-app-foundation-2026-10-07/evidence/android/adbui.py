import subprocess, sys, re, time, xml.etree.ElementTree as ET, os
ADB = os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")
def sh(*a): return subprocess.run([ADB, *a], capture_output=True, text=True).stdout
def dump():
    for _ in range(5):
        sh("shell", "uiautomator", "dump", "/sdcard/ui.xml"); x = sh("shell", "cat", "/sdcard/ui.xml")
        if x.strip().startswith("<?xml"): return ET.fromstring(x[x.index("<hierarchy"):])
        time.sleep(1)
    raise SystemExit("dump failed")
def nodes(): return list(dump().iter("node"))
def bounds(n): return list(map(int, re.findall(r"\d+", n.get("bounds"))))
def texts(): return [n.get("text") for n in nodes() if n.get("text")]
def find(pred):
    for n in nodes():
        if pred(n): return n
def tap_node(n): b = bounds(n); sh("shell", "input", "tap", str((b[0]+b[2])//2), str((b[1]+b[3])//2)); time.sleep(1.2)
def scroll(down=True):
    sh("shell", "input", "swipe", "540", "1700" if down else "600", "540", "600" if down else "1700", "400"); time.sleep(1)
def tap_text(t, exact=True):
    for i in range(10):
        n = find(lambda n: (n.get("text") == t) if exact else (t in (n.get("text") or "")))
        if n is not None:
            b = bounds(n)
            if b[3] < 2300: tap_node(n); return b
        scroll()
    raise SystemExit("not found: " + t)
def field_after_label(label):
    ns = nodes()
    for i, n in enumerate(ns):
        if n.get("text") == label:
            for m in ns[i+1:]:
                if m.get("class") == "android.widget.EditText": return m
def set_field(label, value):
    for i in range(10):
        f = field_after_label(label)
        if f is not None and bounds(f)[3] < 2300: break
        scroll()
    tap_node(f); sh("shell", "input", "keycombination", "113", "29"); sh("shell", "input", "keyevent", "KEYCODE_DEL")
    if value: sh("shell", "input", "text", value)
    time.sleep(.5); sh("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
def top():
    for _ in range(5): scroll(False)
def alltexts():
    top(); seen = []
    for _ in range(6):
        for t in texts():
            if t not in seen: seen.append(t)
        scroll()
    return seen
def shot(path):
    with open(path, "wb") as f: f.write(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True).stdout)
