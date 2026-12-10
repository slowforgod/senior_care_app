#!/usr/bin/env python3
"""Bounded call-site enumeration for dynamic-lookup imports (dlopen/dlsym/objc_getClass/...) of one Mach-O (x86_64) image.

Method (AC-05 audit support): list the image's stub/GOT slots for the lookup functions (llvm-objdump --indirect-symbols), then scan the
__text bytes for rel32 call/jmp (E8/E9) that target a stub and rip-relative operands (modrm mod=00 rm=101) that target a GOT slot, and map each hit
to the nearest preceding symbol (llvm-nm -n). No full disassembly; every subprocess has a hard 30 s timeout. Limits: direct references only
(a pointer copied into a register elsewhere or a computed jump is not seen); a hit is a candidate site, not a proof of reachability.
Output: lines "<count> <symbol>:\t<import>" preceded by "# image sha256 ..." / "# method ..." comments; empty-output is a failure (exit 3).
Usage: ios_dyn_callers.py IMAGE OUT [--expect SYMBOL_SUBSTRING ...]   (--expect = positive control that must be among the callers)
"""
import bisect, hashlib, re, struct, subprocess, sys

TC = "/Applications/Xcode.app/Contents/Developer/Toolchains/XcodeDefault.xctoolchain/usr/bin/"
WANT = re.compile(r"_(dlopen|dlsym|objc_getClass|objc_lookUpClass|objc_getProtocol|sel_registerName|NSSelectorFromString|NSClassFromString)$")


def run(args):
    return subprocess.run(args, capture_output=True, text=True, timeout=30).stdout


def main():
    img, out, expect = sys.argv[1], sys.argv[2], []
    if "--expect" in sys.argv:
        expect = sys.argv[sys.argv.index("--expect") + 1:]
    orig_sha = hashlib.sha256(open(img, "rb").read()).hexdigest()
    if len(run(["lipo", "-archs", img]).split()) > 1:  # universal: scan the x86_64 Simulator slice (offsets are slice-relative)
        import tempfile, os
        thin = os.path.join(tempfile.mkdtemp(), "thin")
        subprocess.run(["lipo", img, "-thin", "x86_64", "-output", thin], check=True, timeout=30)
        img_scan = thin
    else:
        img_scan = img
    data = open(img_scan, "rb").read()
    img = img_scan
    ind = run([TC + "llvm-objdump", "--macho", "--indirect-symbols", img])
    stub, got, sec = {}, {}, None
    for ln in ind.splitlines():
        if ln.startswith("Indirect symbols for"):
            sec = "stub" if "__stubs" in ln else "got"
            continue
        m = re.match(r"(0x[0-9a-f]+)\s+\d+\s+(\S+)", ln)
        if m and WANT.search(m.group(2)):
            (stub if sec == "stub" else got)[int(m.group(1), 16)] = m.group(2)
    # __text address/offset/size from the load commands (headers only)
    lc = run(["otool", "-l", img])
    m = re.search(r"sectname __text\n\s+segname __TEXT\n\s+addr (0x[0-9a-f]+)\n\s+size (0x[0-9a-f]+)\n\s+offset (\d+)", lc)
    if not m:
        print("cannot read __text section", file=sys.stderr); sys.exit(3)
    vma, size, off = int(m.group(1), 16), int(m.group(2), 16), int(m.group(3))
    buf = data[off:off + size]
    hits = []
    for p in range(1, len(buf) - 4):
        b = buf[p - 1]
        if b in (0xE8, 0xE9) and stub:
            tgt = vma + p + 4 + struct.unpack_from("<i", buf, p)[0]
            if tgt in stub:
                hits.append((vma + p - 1, stub[tgt]))
        if (b & 0xC7) == 0x05 and got:
            tgt = vma + p + 4 + struct.unpack_from("<i", buf, p)[0]
            if tgt in got:
                hits.append((vma + p - 1, got[tgt]))
    syms = []
    for ln in run([TC + "llvm-nm", "-n", img]).splitlines():
        m = re.match(r"([0-9a-f]+) [tTsS] (.*)", ln)
        if m:
            syms.append((int(m.group(1), 16), m.group(2)))
    addrs = [a for a, _ in syms]
    cnt = {}
    for a, n in hits:
        i = bisect.bisect_right(addrs, a) - 1
        key = ((syms[i][1] if i >= 0 else "?") + ":", n)
        cnt[key] = cnt.get(key, 0) + 1
    if not syms or (stub or got) and not cnt:
        print(f"FAILED: symbols={len(syms)} lookup_slots={len(stub) + len(got)} hits=0 (zero output is not evidence of absence)", file=sys.stderr)
        sys.exit(3)
    missing = [e for e in expect if not any(e in k[0] for k in cnt)]
    if missing:
        print(f"FAILED positive control, expected callers not found: {missing}", file=sys.stderr); sys.exit(3)
    with open(out, "w") as f:
        f.write(f"# image sha256 {orig_sha}\n")
        f.write(f"# method: llvm-objdump --indirect-symbols slots {sorted(set([*stub.values(), *got.values()]))}; E8/E9 rel32 to stub and rip-relative to GOT in __text; llvm-nm -n symbolization; direct references only\n")
        for (sym, n), c in sorted(cnt.items()):
            f.write(f"{c:4d} {sym}\t{n}\n")
    print(f"ok image={img} symbols={len(syms)} hits={len(hits)} distinct_callers={len(cnt)}")


main()
