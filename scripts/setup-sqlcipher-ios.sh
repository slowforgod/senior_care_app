#!/usr/bin/env bash
# Fetches the pinned official SQLCipher.swift Community archive into the git-ignored build/third-party/ and prints the
# simulator-slice directory (the device slice ios-arm64 sits next to it). On EVERY use the archive hash is verified and every consumed input (all files of the
# simulator slice: framework executable, headers, modules, plist, plus LICENSE.md) is compared byte for byte, by hash,
# with the archive's own members; a cache that differs is replaced by an atomic re-extraction of the verified archive.
# Nothing in the cache (marker, manifest, headers) is trusted by itself. Fails (non-zero) on any download/hash/extract/
# verification problem; there is no fallback to the system SQLite.
# Offline: set SQLCIPHER_ARCHIVE_SOURCE=/path/to/the/archive.tar.gz (it is hash-verified like a download).
set -euo pipefail
VERSION=4.10.0
SHA256=99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98
URL="https://github.com/sqlcipher/SQLCipher.swift/archive/refs/tags/${VERSION}.tar.gz"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="${SQLCIPHER_THIRD_PARTY_DIR:-$ROOT/build/third-party}"
ARCHIVE="$DEST/SQLCipher.swift-${VERSION}.tar.gz"
SRC="$DEST/SQLCipher.swift-${VERSION}"
SLICE="$SRC/Sources/SQLCipher/SQLCipher.xcframework/ios-arm64_x86_64-simulator"

sha_of() { shasum -a 256 "$1" | cut -d' ' -f1; }

mkdir -p "$DEST"
if [ ! -f "$ARCHIVE" ] || [ "$(sha_of "$ARCHIVE")" != "$SHA256" ]; then
  rm -f "$ARCHIVE"
  if [ -n "${SQLCIPHER_ARCHIVE_SOURCE:-}" ]; then
    cp "$SQLCIPHER_ARCHIVE_SOURCE" "$ARCHIVE"
  else
    curl --fail --silent --show-error --location --output "$ARCHIVE.part" "$URL"
    mv "$ARCHIVE.part" "$ARCHIVE"
  fi
fi
actual="$(sha_of "$ARCHIVE")"
if [ "$actual" != "$SHA256" ]; then
  echo "SQLCipher archive hash mismatch: expected $SHA256 got $actual" >&2
  rm -f "$ARCHIVE"
  exit 1
fi

# Exit 0 only when the extracted consumed inputs equal the archive members exactly (content, type, executable bit, no
# missing and no extra file). Any difference, and any failure of the check itself, is non-zero.
verify_consumed_inputs() {
  python3 -I - "$ARCHIVE" "$SRC" "SQLCipher.swift-${VERSION}" <<'PY'
import hashlib, os, stat, sys, tarfile

archive, src, top = sys.argv[1:4]
# Simulator slice (iosX64) and device slice (iosArm64, spec §10.2) are both consumed inputs.
slice_rels = ["Sources/SQLCipher/SQLCipher.xcframework/ios-arm64_x86_64-simulator",
              "Sources/SQLCipher/SQLCipher.xcframework/ios-arm64"]
slice_prefixes = [f"{top}/{r}" for r in slice_rels]
wanted_license = f"{top}/LICENSE.md"


def digest(fileobj):
    h = hashlib.sha256()
    for chunk in iter(lambda: fileobj.read(1 << 20), b""):
        h.update(chunk)
    return h.hexdigest()


expected = {}  # relative path -> ("file", sha256, executable) | ("link", target) | ("dir",)
with tarfile.open(archive) as tar:
    for m in tar:
        name = m.name.rstrip("/")
        if not (name == wanted_license or any(name == p or name.startswith(p + "/") for p in slice_prefixes)):
            continue
        rel = name[len(top) + 1:]
        if m.isdir():
            expected[rel] = ("dir",)
        elif m.issym():
            expected[rel] = ("link", m.linkname)
        elif m.isfile():
            expected[rel] = ("file", digest(tar.extractfile(m)), bool(m.mode & 0o111))
        else:
            sys.exit(f"unsupported archive member type: {name}")
if not any(r == "LICENSE.md" for r in expected) or any(not any(r.startswith(s + "/") and r.endswith("SQLCipher.framework/SQLCipher") for r in expected) for s in slice_rels):
    sys.exit("archive lacks the license or the framework executable")

actual = {}
for slice_rel in slice_rels:
  base = os.path.join(src, slice_rel)
  if os.path.isdir(base) and not os.path.islink(base):
    actual[slice_rel] = ("dir",)
    for dp, dns, fns in os.walk(base):
        for n in dns + fns:
            p = os.path.join(dp, n)
            rel = os.path.relpath(p, src)
            st = os.lstat(p)
            if stat.S_ISLNK(st.st_mode):
                actual[rel] = ("link", os.readlink(p))
            elif stat.S_ISDIR(st.st_mode):
                actual[rel] = ("dir",)
            elif stat.S_ISREG(st.st_mode):
                with open(p, "rb") as f:
                    actual[rel] = ("file", digest(f), bool(st.st_mode & 0o111))
            else:
                actual[rel] = ("other",)
lic = os.path.join(src, "LICENSE.md")
if os.path.lexists(lic):
    st = os.lstat(lic)
    if stat.S_ISREG(st.st_mode):
        with open(lic, "rb") as f:
            actual["LICENSE.md"] = ("file", digest(f), bool(st.st_mode & 0o111))
    else:
        actual["LICENSE.md"] = ("other",)

problems = []
for rel in sorted(set(expected) | set(actual)):
    if rel not in actual:
        problems.append(f"missing {rel}")
    elif rel not in expected:
        problems.append(f"unexpected {rel}")
    elif expected[rel] != actual[rel]:
        problems.append(f"differs {rel}")
if problems:
    sys.exit("SQLCipher cache differs from the verified archive: " + "; ".join(problems[:5]) + (f" (+{len(problems) - 5} more)" if len(problems) > 5 else ""))
print(f"verified {sum(1 for v in expected.values() if v[0] == 'file')} files against the archive", file=sys.stderr)
PY
}

check_license_copy() {
  cmp -s "$SRC/LICENSE.md" "$ROOT/docs/third-party/SQLCipher.swift-${VERSION}-LICENSE.md" || { echo "bundled license differs from docs/third-party copy" >&2; exit 1; }
}

if verify_consumed_inputs; then
  check_license_copy
  echo "$SLICE"; exit 0
fi

echo "re-extracting the verified SQLCipher archive" >&2
TMP="$(mktemp -d "$DEST/.extract.XXXXXX")"
OLD="$DEST/.replaced.$$"
trap 'rm -rf "$TMP" "$OLD"' EXIT
tar -xzf "$ARCHIVE" -C "$TMP"
[ -d "$TMP/SQLCipher.swift-${VERSION}" ] || { echo "SQLCipher archive has an unexpected layout" >&2; exit 1; }
if [ -e "$SRC" ] || [ -L "$SRC" ]; then mv "$SRC" "$OLD"; fi
mv "$TMP/SQLCipher.swift-${VERSION}" "$SRC"
verify_consumed_inputs || { echo "SQLCipher inputs still differ from the verified archive after re-extraction" >&2; exit 1; }
[ -f "$SLICE/SQLCipher.framework/Headers/sqlite3.h" ] || { echo "SQLCipher simulator slice missing after extraction" >&2; exit 1; }
check_license_copy
echo "$SLICE"
