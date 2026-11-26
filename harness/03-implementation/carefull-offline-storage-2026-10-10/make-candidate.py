#!/usr/bin/env python3
"""Freezes the Implementation candidate evidence (run from the repository root, after the final Self-Check).

Reads  : Planning baseline (source archive + 534-file workspace manifest), the working tree.
Writes : <stage>/candidate/{candidate-sha256.txt, changed-files.txt, source-diff/<path>.diff, baseline-originals/<path>,
         preservation.txt, status.txt}
Nothing outside <stage>/candidate is written; no git state is changed.

Repair round (task_a4e2ffc64dbb): the review-1 candidate/manifest/source snapshot is preserved read-only in
<stage>/review-1-frozen-candidate/ and is never touched. This script additionally writes, next to the refreshed fixed candidate,
  repair-comparison.txt   path-level comparison of the fixed candidate against the review-1 manifest,
  repair-diff/<path>.diff per-file diff review-1 snapshot -> fixed candidate (changed + added + removed paths),
  consumed-build-inputs.txt hashes of the pinned archive, every consumed SQLCipher slice file, build configuration and built products.
"""
import hashlib
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile

STAGE = "harness/03-implementation/carefull-offline-storage-2026-10-10"
PLAN = "harness/01-planning/carefull-offline-storage-2026-10-10/baseline"
ARCHIVE = f"{PLAN}/source-snapshot.tar.gz"
ARCHIVE_SHA = "dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f"
OUT = f"{STAGE}/candidate"
ROOTS = ("composeApp/", "iosApp/", "scripts/", "docs/", "contracts/", "gradle/")
ROOT_FILES = ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat", ".gitignore")


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


R1 = f"{STAGE}/review-1-frozen-candidate"
R1_MANIFEST_SHA = "159cff84cc233e266c1ea74eb43ddd336e173f4bdf072163121a9298e21e9b32"
R1_SOURCE_SHA = "4ba430f32f427b49d61235e0583e5b72b0baf1e76a602f36fe761f32324e9e9b"


def read_manifest(path):
    out = {}
    with open(path) as f:
        for line in f:
            h, _, p = line.rstrip("\n").partition("  ")
            if p:
                out[p] = h
    return out


def repair_comparison():
    """Fixed candidate vs the immutable review-1 candidate (hash-checked first)."""
    if sha(f"{R1}/candidate/candidate-sha256.txt") != R1_MANIFEST_SHA or sha(f"{R1}/review-1-source-snapshot.tar.gz") != R1_SOURCE_SHA:
        sys.exit("review-1 frozen candidate does not match its recorded identity")
    old = read_manifest(f"{R1}/candidate/candidate-sha256.txt")
    new = read_manifest(f"{OUT}/candidate-sha256.txt")
    added = sorted(set(new) - set(old))
    removed = sorted(set(old) - set(new))
    changed = sorted(p for p in set(old) & set(new) if old[p] != new[p])
    same = len(set(old) & set(new)) - len(changed)
    tmp = tempfile.mkdtemp(prefix="carefull-review1-")
    with tarfile.open(f"{R1}/review-1-source-snapshot.tar.gz") as t:
        t.extractall(tmp, filter="data")
    shutil.rmtree(f"{OUT}/repair-diff", ignore_errors=True)
    for p in changed + added + removed:
        a = f"{tmp}/{p}" if p in old else "/dev/null"
        b = p if p in new else "/dev/null"
        d = subprocess.run(["diff", "-uN", "--label", f"review-1/{p}", "--label", f"fixed/{p}", a, b], capture_output=True)
        dest = f"{OUT}/repair-diff/{p}.diff"
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as out:
            out.write(d.stdout)
    shutil.rmtree(tmp)
    with open(f"{OUT}/repair-comparison.txt", "w") as c:
        c.write(f"review-1 manifest sha256 {R1_MANIFEST_SHA} ({len(old)} paths); review-1 source snapshot sha256 {R1_SOURCE_SHA}\n")
        c.write(f"fixed candidate manifest sha256 {sha(OUT + '/candidate-sha256.txt')} ({len(new)} paths)\n")
        c.write(f"unchanged {same}, changed {len(changed)}, added {len(added)}, removed {len(removed)}\n")
        for tag, items in (("M", changed), ("A", added), ("D", removed)):
            for p in items:
                c.write(f"{tag}  {p}\n")
    return len(changed), len(added), len(removed)


def consumed_inputs():
    """Hashes of what the builds actually consume/produce: pinned archive, every SQLCipher slice file, build config, built products."""
    lines = []
    def add(label, path):
        if os.path.isfile(path):
            lines.append(f"{sha(path)}  {label}  {path}")
        else:
            lines.append(f"MISSING  {label}  {path}")
    add("sqlcipher-archive(pinned 99a41a3d...)", "build/third-party/SQLCipher.swift-4.10.0.tar.gz")
    slice_dir = "build/third-party/SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework/ios-arm64_x86_64-simulator"
    for dp, _, fs in sorted(os.walk(slice_dir)):
        for f in sorted(fs):
            add("sqlcipher-slice-input", os.path.join(dp, f))
    add("sqlcipher-license", "build/third-party/SQLCipher.swift-4.10.0/LICENSE.md")
    for p in ("composeApp/build.gradle.kts", "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties", "iosApp/iosApp.xcodeproj/project.pbxproj",
              "composeApp/src/nativeInterop/cinterop/sqlcipher.def", "composeApp/src/androidMain/AndroidManifest.xml"):
        add("build-config", p)
    app = "build/ios-derived/Build/Products/Debug-iphonesimulator/iosApp.app"
    for p in ("iosApp", "iosApp.debug.dylib", "__preview.dylib", "Frameworks/SQLCipher.framework/SQLCipher"):
        add("ios-built-image", f"{app}/{p}")
    for variant in ("debug", "release"):
        apk = f"composeApp/build/outputs/apk/{variant}"
        if os.path.isdir(apk):
            for f in sorted(os.listdir(apk)):
                if f.endswith(".apk"):
                    add(f"android-{variant}-apk", f"{apk}/{f}")
    with open(f"{OUT}/consumed-build-inputs.txt", "w") as f:
        f.write("\n".join(lines) + "\n")
    return len(lines), sum(1 for l in lines if l.startswith("MISSING"))


def main():
    actual = sha(ARCHIVE)
    if actual != ARCHIVE_SHA:
        sys.exit(f"baseline archive hash mismatch: {actual}")
    tmp = tempfile.mkdtemp(prefix="carefull-baseline-")
    with tarfile.open(ARCHIVE) as t:
        t.extractall(tmp, filter="data")
    orig = {}
    for dp, _, fs in os.walk(tmp):
        for f in fs:
            p = os.path.join(dp, f)
            orig[os.path.relpath(p, tmp)] = p
    tracked = subprocess.run(["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z"], capture_output=True, check=True).stdout.decode().split("\0")
    cur = sorted(f for f in tracked if f and os.path.isfile(f) and (f.startswith(ROOTS) or f in ROOT_FILES))
    cur_set = set(cur)

    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(f"{OUT}/source-diff")
    os.makedirs(f"{OUT}/baseline-originals")

    with open(f"{OUT}/candidate-sha256.txt", "w") as m:
        for f in sorted(cur_set | {p for p in orig if p in cur_set}):
            m.write(f"{sha(f)}  {f}\n")

    changed, added, removed = [], [], []
    for f in sorted(orig):
        if f not in cur_set and not os.path.exists(f):
            removed.append(f)
        elif os.path.exists(f) and sha(f) != sha(orig[f]):
            changed.append(f)
    for f in cur:
        if f not in orig:
            added.append(f)

    def write_diff(f, a, b):
        d = subprocess.run(["diff", "-uN", "--label", f"a/{f}", "--label", f"b/{f}", a, b], capture_output=True)
        dest = f"{OUT}/source-diff/{f}.diff"
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as out:
            out.write(d.stdout)

    for f in changed + removed:
        dest = f"{OUT}/baseline-originals/{f}"
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        shutil.copy2(orig[f], dest)
    for f in changed:
        write_diff(f, orig[f], f)
    for f in added:
        write_diff(f, "/dev/null", f)
    for f in removed:
        write_diff(f, orig[f], "/dev/null")

    with open(f"{OUT}/changed-files.txt", "w") as c:
        c.write(f"baseline archive sha256 {ARCHIVE_SHA} ({len(orig)} files)\n")
        for tag, items in (("M", changed), ("A", added), ("D", removed)):
            for f in items:
                c.write(f"{tag}  {f}\n")

    # preservation: every file of the 534-file workspace manifest that is not declared changed must be byte-identical
    declared = set(changed) | set(removed)
    bad, checked = [], 0
    with open(f"{PLAN}/workspace-sha256.txt") as mf:
        for line in mf:
            h, _, path = line.rstrip("\n").partition("  ")
            if not path or path in declared:
                continue
            checked += 1
            if not os.path.exists(path) or sha(path) != h:
                bad.append(path)
    with open(f"{OUT}/preservation.txt", "w") as p:
        p.write(f"workspace manifest entries checked (excluding {len(declared)} declared-changed): {checked}\n")
        p.write(f"mismatching/missing: {len(bad)}\n")
        for b in bad:
            p.write(f"  {b}\n")
    with open(f"{OUT}/status.txt", "w") as s:
        s.write(subprocess.run(["git", "status", "--short", "--untracked-files=all"], capture_output=True, text=True).stdout)
    shutil.rmtree(tmp)
    rc, ra, rd = repair_comparison()
    n_inputs, n_missing = consumed_inputs()
    print(f"changed={len(changed)} added={len(added)} removed={len(removed)} manifest={len(cur_set)} preservation_bad={len(bad)} checked={checked}")
    print(f"vs review-1: changed={rc} added={ra} removed={rd}; consumed inputs listed={n_inputs} missing={n_missing}")
    sys.exit(1 if bad or n_missing else 0)


if __name__ == "__main__":
    main()
