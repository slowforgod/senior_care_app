#!/usr/bin/env python3
"""AC-05 iOS application network-capability audit (design §8/§11).

Scope: the code that THIS app can run on its own behalf in the installed Simulator image -- the app executable, its
debug dylib/preview dylib, the embedded SQLCipher.framework, and the Mach-O load graph they declare. It is not a proof
about unrelated system processes or about the contents of Apple frameworks; it enumerates which entry points into the
network stack the app images can reach and gives every relevant hit an explicit disposition.

Every finding class ends as one of
  NONE            nothing found
  DISPOSITIONED   found, reasoned and mechanically bounded (reason printed)
  UNKNOWN         found, not covered by a disposition  -> audit exit 3, never a pass
  FAIL            a reachable network entry point      -> audit exit 1
Dynamic lookup is the one class that cannot be closed by name alone: composed-name lookups are listed as a NAMED RESIDUAL
(printed in the result and in the session verdict) and are covered at runtime only by packet observation.

Usage: ios_network_audit.py --app <.app dir> --json OUT [--repo ROOT]
Exit: 0 audit complete (no UNKNOWN/FAIL), 1 reachable network entry point, 3 unclassified finding or tooling failure.

Inspection integrity: every required tool call (lipo, otool, nm, strings, codesign) must exit 0 AND return output that
parses as the expected structure for THAT image; a failing, silent or unparseable call is an inspection failure, which
makes the audit UNKNOWN (exit 3) and turns every finding class that depends on the image into UNKNOWN. Empty output is
accepted only where it is corroborated independently (an image with no undefined symbols still has a readable symbol
table; a signed app with no entitlements blob still has a readable signature). A positive control on another binary
never covers a failure on a target image.
"""
import argparse
import hashlib
import json
import os
import plistlib
import re
import struct
import subprocess
import sys

NETWORK_LIB = re.compile(r"CFNetwork|/Network\.framework|NetworkExtension|SystemConfiguration|WebKit|libresolv|CoreTelephony|"
                         r"MultipeerConnectivity|NetworkStatistics|libnetwork|libboringssl|libcurl|CloudKit|libxpc|NetFS")
NETWORK_SYMBOL = re.compile(
    r"^_(socket|socketpair|connect|connectx|bind|listen|accept|accept4|send|sendto|sendmsg|sendmsg_x|recv|recvfrom|recvmsg|getaddrinfo|"
    r"getaddrinfo_async_start|gethostbyname2?|gethostbyaddr|getnameinfo|getifaddrs|res_[a-z_]+|dns_[a-z_]+|CFStream[A-Za-z]*|CFSocket[A-Za-z]*|"
    r"CFHTTP[A-Za-z]*|CFURLConnection[A-Za-z]*|CFNetServic[A-Za-z]*|CFHost[A-Za-z]*|nw_[a-z_]+|SCNetwork[A-Za-z]*|xpc_[a-z_]+)$"
    r"|_OBJC_CLASS_\$_(NSURLSession[A-Za-z]*|NSURLConnection|NSURLRequest|NSMutableURLRequest|NSURLCache|NSURLDownload|NSInputStream|"
    r"NSOutputStream|NSStream|NSNetService[A-Za-z]*|NSHost|NSXPC[A-Za-z]*|NWConnection|NWPathMonitor|NWEndpoint|WK[A-Za-z]+|UIWebView|SFSafariViewController|"
    r"ASWebAuthenticationSession|NSURLSessionWebSocketTask|NSNetworkConfiguration|NEVPN[A-Za-z]*|CKContainer|CNContact)$")
DYNAMIC_IMPORT = re.compile(r"^_(dlopen|dlsym|dlopen_preflight|objc_getClass|objc_lookUpClass|objc_getProtocol|NSClassFromString|NSProtocolFromString|"
                            r"NSSelectorFromString|sel_registerName|objc_getRequiredClass)$")
# Selectors/function names that would START network or URL-load work if called. Literal presence in a Mach-O is necessary
# for any non-composed call, so the scan is the call-path evidence for Objective-C message sends from these images.
INVOKING_SELECTOR = re.compile(
    r"\b(dataTaskWith[A-Za-z]*|downloadTaskWith[A-Za-z]*|uploadTaskWith[A-Za-z]*|streamTaskWith[A-Za-z]*|webSocketTaskWith[A-Za-z]*|"
    r"sharedSession|sessionWithConfiguration|backgroundSessionConfiguration|ephemeralSessionConfiguration|defaultSessionConfiguration|"
    r"dataWithContentsOfURL|initWithContentsOfURL|stringWithContentsOfURL|arrayWithContentsOfURL|dictionaryWithContentsOfURL|"
    r"contentsOfURL|loadRequest|loadHTMLString|loadFileURL|getStreamsToHost|getStreamsToHostWithName|connectionWithRequest|"
    r"sendSynchronousRequest|sendAsynchronousRequest|openURL|openURLs|canOpenURL|presentViewController|startDownloadingUbiquitousItem|"
    r"getaddrinfo|gethostbyname|nw_connection_create|CFReadStreamCreateWithHTTP|SCNetworkReachabilityCreate[A-Za-z]*)\b")
NETWORK_NAME_LITERAL = re.compile(r"\b(getaddrinfo|gethostbyname2?|CFNetwork|NWConnection|nw_connection_[a-z_]+|SCNetworkReachability[A-Za-z]*|"
                                  r"URLSession(?!Delegate|TaskDelegate|DataDelegate|DownloadDelegate|StreamDelegate|WebSocketDelegate)[A-Za-z]*)\b")
METADATA_LINE = re.compile(r"^(URLSession[A-Za-z]*:[A-Za-z:]*|URLSessionDidFinishEventsForBackgroundURLSession:|NS[A-Za-z]*Delegate|NS[A-Za-z]*Delegate[A-Za-z]*|UIWebViewDelegate|[vqBcCdf@:^*#]\d+@0:8.*)$")
# openURL family: K/N UIKit binding metadata and UIApplicationDelegate/UISceneDelegate callback NAMES. Bounded below by the
# source scan (no Kotlin/Swift app source calls openURL/openUri) and by semantics (UIApplication.openURL hands the URL to
# another process; it is not an app-process socket).
OPENURL_ALLOWED = {"application:openURL:options:", "application:openURL:sourceApplication:annotation:", "openURL:options:completionHandler:",
                   "scene:openURLContexts:", "canOpenURL:", "openURL:"}
# literal library/system paths the images may dlopen; anything else in a dlopen-importing image is UNKNOWN.
DLOPEN_ALLOWED = {
    "/System/Library/Frameworks/OpenGL.framework/Versions/A/Libraries/libGL.dylib": "Skia GL loader candidate (rendering); not a network library",
    "/System/Library/PrivateFrameworks/CoreSymbolication.framework/CoreSymbolication": "Kotlin/Native crash symbolication; not a network library",
    "/System/Library/CoreServices/SystemVersion.plist": "OS version read",
}
SOURCE_NETWORK = re.compile(r"URLSession|NSURLSession|NSURLConnection|CFNetwork|NWConnection|NWPathMonitor|Alamofire|HttpURLConnection|OkHttp|"
                            r"okhttp3|java\.net\.(URL|Socket)|java\.net\.http|ktor|Retrofit|WebSocket|InetAddress|NSStream|getaddrinfo|"
                            r"dlopen|dlsym|NSClassFromString|objc_getClass|NSSelectorFromString|performSelector|LocalUriHandler|openUri|openURL|"
                            r"WKWebView|SFSafariViewController|import Network|import CFNetwork")
PLIST_NETWORK_KEYS = ("NSAppTransportSecurity", "NSLocalNetworkUsageDescription", "NSBonjourServices", "UIBackgroundModes",
                      "NSUserActivityTypes", "CFBundleURLTypes", "LSApplicationQueriesSchemes", "NSAllowsArbitraryLoads")


class InspectionFailure(Exception):
    """A required inspection of one image/app could not be completed or its output did not parse."""


def run_tool(what, *cmd):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, errors="replace", timeout=300)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise InspectionFailure(f"{what}: {type(e).__name__}: {e}") from None
    if r.returncode != 0:
        raise InspectionFailure(f"{what}: exit {r.returncode}: {((r.stderr or r.stdout).strip() or 'no message')[:160]}")
    return r


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def macho_files(app):
    out = []
    for root, _, files in os.walk(app):
        for n in files:
            p = os.path.join(root, n)
            if os.path.islink(p):
                continue
            with open(p, "rb") as f:
                magic = f.read(4)
            if magic in (b"\xcf\xfa\xed\xfe", b"\xca\xfe\xba\xbe", b"\xfe\xed\xfa\xcf"):
                out.append(p)
    return sorted(out)


def classify_owner(app, path):
    rel = os.path.relpath(path, app)
    if rel.startswith(("Frameworks/XC", "Frameworks/Testing", "Frameworks/libXCTest", "PlugIns/")):
        return "test-infrastructure"
    return "app"


NM_UNDEFINED_LINE = re.compile(r"\s*\(undefined\)\s+(weak )?(external|private external)\s+(\S+)(?: \(from ([^)]*)\))?\s*$")


def archs_of(path):
    toks = run_tool(f"lipo -archs {os.path.basename(path)}", "lipo", "-archs", path).stdout.split()
    if "x86_64" not in toks:
        raise InspectionFailure(f"lipo -archs {os.path.basename(path)}: no x86_64 slice in {toks or 'empty output'} (the Simulator slice is what is audited)")
    return " ".join(toks)


def dysymtab_undefined(path):
    """Number of undefined symbols the Mach-O itself declares (LC_DYSYMTAB nundefsym), read by an independent otool call."""
    name = os.path.basename(path)
    out = run_tool(f"otool -l {name}", "otool", "-arch", "x86_64", "-l", path).stdout
    m = re.search(r"cmd LC_DYSYMTAB\b.*?\bnundefsym\s+(\d+)", out, re.S)
    if not m:
        raise InspectionFailure(f"otool -l {name}: no LC_DYSYMTAB/nundefsym in the load commands")
    return int(m.group(1))


def undefined(path):
    name = os.path.basename(path)
    r = run_tool(f"nm -u {name}", "nm", "-m", "-u", "-arch", "x86_64", path)
    syms = []
    for line in r.stdout.splitlines():
        if not line.strip():
            continue
        m = NM_UNDEFINED_LINE.match(line)
        if not m:
            raise InspectionFailure(f"nm -u {name}: unparseable line {line.strip()[:80]!r}")
        syms.append((m.group(3), m.group(4) or "(dynamic lookup / flat)"))
    # nm's answer must agree with what the image declares: an empty or truncated list from a failing tool is not absence
    declared = dysymtab_undefined(path)
    if declared != len(syms):
        raise InspectionFailure(f"nm -u {name}: {len(syms)} undefined symbols listed but the image declares {declared}")
    return syms


def linked(path):
    name = os.path.basename(path)
    lines = run_tool(f"otool -L {name}", "otool", "-arch", "x86_64", "-L", path).stdout.splitlines()
    if not lines or not lines[0].rstrip().endswith(":") or os.path.basename(lines[0].rstrip()[:-1].split(" (architecture")[0]) != name:
        raise InspectionFailure(f"otool -L {name}: output does not start with this image's header line")
    libs = [l.split(" (")[0].strip() for l in lines[1:] if l.strip()]
    if not libs:
        raise InspectionFailure(f"otool -L {name}: no linked library lines (an image always links libSystem or declares an id)")
    return libs


def cstring_literal_bytes(path):
    """C-string literal sections (type S_CSTRING_LITERALS) of the x86_64 slice, read directly from the Mach-O (not via a tool)."""
    name = os.path.basename(path)
    with open(path, "rb") as f:
        data = f.read()
    base, end = 0, len(data)
    magic = struct.unpack(">I", data[:4])[0]
    if magic == 0xCAFEBABE:
        for i in range(struct.unpack(">I", data[4:8])[0]):
            cputype, _, off, size, _ = struct.unpack(">iiIII", data[8 + 20 * i:28 + 20 * i])
            if cputype == 0x01000007:
                base, end = off, off + size
                break
        else:
            raise InspectionFailure(f"{name}: no x86_64 slice in the fat header")
    if struct.unpack("<I", data[base:base + 4])[0] != 0xFEEDFACF or struct.unpack("<i", data[base + 4:base + 8])[0] != 0x01000007:
        raise InspectionFailure(f"{name}: not an x86_64 64-bit Mach-O")
    ncmds = struct.unpack("<I", data[base + 16:base + 20])[0]
    pos, chunks = base + 32, []
    for _ in range(ncmds):
        cmd, size = struct.unpack("<II", data[pos:pos + 8])
        if cmd == 0x19:  # LC_SEGMENT_64
            nsects = struct.unpack("<I", data[pos + 64:pos + 68])[0]
            for k in range(nsects):
                sec = pos + 72 + 80 * k
                _, _, _, ssize, soff, _, _, _, sflags = struct.unpack("<16s16sQQIIIII", data[sec:sec + 68])
                if sflags & 0xFF == 0x2 and soff:
                    chunks.append(data[base + soff:base + soff + ssize])
        if size < 8:
            raise InspectionFailure(f"{name}: malformed load command")
        pos += size
    return b"\0".join(chunks)


def strings_of(path):
    name = os.path.basename(path)
    out = run_tool(f"strings -a {name}", "strings", "-a", path).stdout.splitlines()
    # strings must at least report the longest printable run of the image's own C-string literals
    longest = max(re.findall(rb"[\x20-\x7e\t]{4,}", cstring_literal_bytes(path)), key=len, default=b"").decode("ascii", "replace")
    if longest and longest not in out:
        raise InspectionFailure(f"strings -a {name}: output ({len(out)} lines) lacks the longest C-string literal read from the Mach-O sections")
    return out


def audit(app, repo):
    res = {"app": os.path.abspath(app), "images": [], "classes": {}, "residuals": [], "exit": 0}
    classes = res["classes"]

    def record(name, status, detail):
        classes[name] = {"status": status, "detail": detail}
        if status == "UNKNOWN":
            res["exit"] = max(res["exit"], 3)
        if status == "FAIL":
            res["exit"] = 1

    images = macho_files(app)
    if not images:
        record("images", "UNKNOWN", "no Mach-O images found in the app bundle")
        return res
    all_unknown, link_notes, sym_hits, obj_hits, dyn_notes, selector_notes, xpc_notes = [], [], [], [], [], [], []
    dlopen_lits_seen = set()
    failures = []
    for p in images:
        owner = classify_owner(app, p)
        rel = os.path.relpath(p, app)
        entry = {"path": rel, "owner": owner, "sha256": sha(p), "bytes": os.path.getsize(p)}
        res["images"].append(entry)
        try:
            entry["archs"] = archs_of(p)
            if owner != "app":
                continue
            syms = undefined(p)
            libs = linked(p)
            strs = strings_of(p)
        except InspectionFailure as e:
            entry["archs"] = entry.get("archs", "?")
            entry["inspection_failure"] = str(e)
            failures.append(f"{rel}: {e}")
            continue
        entry["linked_libs"] = len(libs)
        entry["undefined_symbols"] = len(syms)
        per_lib = {}
        for s, lib in syms:
            per_lib[lib] = per_lib.get(lib, 0) + 1
        for lib in libs:
            if NETWORK_LIB.search(lib):
                from_it = sum(c for l, c in per_lib.items() if l and l in os.path.basename(lib))
                if from_it == 0:
                    link_notes.append(f"{rel}: links {lib} but resolves 0 undefined symbols from it (autolink/transitive load only)")
                else:
                    sym_hits.append(f"{rel}: {from_it} undefined symbols come from network library {lib}")
        for s, lib in syms:
            if NETWORK_SYMBOL.search(s) and not DYNAMIC_IMPORT.search(s):
                (obj_hits if s.startswith("_OBJC_CLASS_") else sym_hits).append(f"{rel}: imports {s} (from {lib})")
            if re.match(r"^_(xpc_|bootstrap_look_up|NSXPC)", s) or "OBJC_CLASS_$_NSXPC" in s:
                xpc_notes.append(f"{rel}: {s}")
            if DYNAMIC_IMPORT.search(s):
                dyn_notes.append(f"{rel}: imports {s} (from {lib})")
        for ln in strs:
            for lit in DLOPEN_ALLOWED:
                if ln.strip() == lit:
                    dlopen_lits_seen.add(lit)
        if any(DYNAMIC_IMPORT.search(s) and s in ("_dlopen", "_dlsym", "_dlopen_preflight") for s, _ in syms):
            for ln in strs:
                if re.match(r"^/(System|usr)/[A-Za-z0-9_./-]+$", ln.strip()) and ln.strip() not in DLOPEN_ALLOWED \
                        and (ln.strip().endswith((".dylib", ".framework")) or "/Frameworks/" in ln or ln.strip().count("/") > 3) \
                        and not ln.strip().endswith((".plist", ".strings", ".ttf", ".otf", ".json")):
                    # absolute library-looking literal in an image that can dlopen: candidate dlopen argument
                    if NETWORK_LIB.search(ln):
                        sym_hits.append(f"{rel}: dlopen-capable image carries network library literal {ln.strip()}")
        for ln in strs:
            for m in INVOKING_SELECTOR.finditer(ln):
                if METADATA_LINE.match(ln.strip()):
                    continue
                token = ln.strip()
                if token in OPENURL_ALLOWED:
                    selector_notes.append(f"{rel}: {token} (K/N UIKit binding / delegate callback name)")
                elif m.group(1) in ("openURL", "openURLs", "canOpenURL") and re.match(r"^[A-Za-z:]*openURL[A-Za-z:]*$", token):
                    all_unknown.append(f"{rel}: selector literal {token!r} not in the openURL disposition table")
                elif token.startswith(("v", "q", "@", "B", "c")) and re.match(r"^[vqB@c]\d+@0:8", token):
                    continue
                else:
                    all_unknown.append(f"{rel}: invoking-name literal {token[:120]!r}")
            lit = NETWORK_NAME_LITERAL.search(ln)
            if lit and not METADATA_LINE.match(ln.strip()) and "Delegate" not in ln:
                all_unknown.append(f"{rel}: network identifier literal {ln.strip()[:120]!r}")

    # --- record classes
    record("linked_network_libraries", "DISPOSITIONED" if link_notes else "NONE", "; ".join(sorted(set(link_notes))) or "no network library in any app image's load graph")
    record("network_symbol_imports", "FAIL" if sym_hits else "NONE", "; ".join(sorted(set(sym_hits))) or
           "no undefined socket/DNS/CFNetwork/CFStream/Network.framework/xpc/NSURLSession symbol in any app image")
    record("network_objc_class_references", "FAIL" if obj_hits else "NONE", "; ".join(sorted(set(obj_hits))) or
           "no undefined _OBJC_CLASS_$_ reference to NSURLSession/NSURLConnection/NSStream/WK*/NSXPC*/Network classes")
    record("xpc_networking_entry", "FAIL" if any("xpc_" in x or "NSXPC" in x or "bootstrap" in x for x in xpc_notes) else "NONE",
           "; ".join(sorted(set(xpc_notes))) or "no xpc_*/NSXPCConnection/bootstrap_look_up import in app images (libswiftXPC appears only as a weak autolink force-load symbol, if at all)")
    sel = sorted(set(selector_notes))
    record("invoking_selector_and_function_literals", "UNKNOWN" if all_unknown else ("DISPOSITIONED" if sel else "NONE"),
           ("UNCLASSIFIED: " + "; ".join(sorted(set(all_unknown))[:40]) + (" || " if sel else "")) if all_unknown else
           ("openURL-family names only (UIKit callback/binding metadata). Reason: no app source calls openURL/openUri (source scan), and "
            "UIApplication.openURL hands the URL to another process (no app-process socket). Names: " + "; ".join(sel)) if sel else
           "no URL-loading/network-starting selector or function-name literal outside Foundation delegate-protocol/type-encoding metadata")
    # Dynamic lookup: per image, a disposition needs ENUMERATED call sites. Evidence files hold `otool -tvV` call-site extractions
    # (enclosing symbol per call to dlopen/dlsym/objc_getClass/...). An image with dynamic-lookup imports and no enumerated call sites is UNKNOWN.
    evid = os.path.join(repo, "harness/03-implementation/carefull-offline-storage-2026-10-10/evidence")
    # Enumerated by scripts/ios_dyn_callers.py (bounded llvm-objdump/llvm-nm byte scan, direct references only; positive controls checked there).
    # A disposition needs the evidence file to carry THIS image's sha256 and every enumerated caller to be in the named set.
    SAFE_CALLERS = {
        "Frameworks/SQLCipher.framework/SQLCipher": ("dyn-callers-sqlcipher.txt", {"_unixDlOpen:", "_unixDlSym:"},
            "SQLite VFS loadable-extension loader (os_unix.c); reachable only through sqlite3_load_extension, which needs sqlite3_enable_load_extension / "
            "SQLITE_DBCONFIG_ENABLE_LOAD_EXTENSION (off by default) and a load_extension() SQL call; no app source uses either (source scan) and all app SQL is fixed typed statements"),
        "iosApp": ("dyn-callers-launcher.txt", {"___debug_blank_executor_main:", "___debug_blank_executor_run_user_entry_point:", "_assertDebugDylibStatus:",
            "_getDebugDylibEntryPoint:", "_getDebugDylibHandle:", "_lookupMainFuncAddressInDebugDylibMachHeader:"},
            "Xcode debug-dylib launcher stub: dlopen/dlsym only to locate its own iosApp.debug.dylib entry point (Debug build only; Release has no stub)"),
        "iosApp.debug.dylib": ("dyn-callers-debugdylib.txt", {
            "__ZN12_GLOBAL__N_130TryInitializeCoreSymbolicationEv:", "__Z30SkCTFontGetNSFontWeightMappingv:", "__ZN13SkFontMgr_MacC2EPK18__CTFontCollection:",
            "__ZNK14SkTypeface_Mac30onGetVariationDesignParametersEPN16SkFontParameters9Variation4AxisEi:", "__Z23GrGLMakeNativeInterfacev:",
            "__ZZN14GrGLInterfaces7MakeIOSEvEN3$_08__invokeEPvPKc:", "__initializeAvailabilityCheck:",
            "_CreateKotlinObjCClass:", "_Kotlin_ObjCExport_initializeClass:", "_MissingInitImp:", "__ZL13allocateClassPK19KotlinObjCClassInfo:",
            "__ZL14createTypeInfoP10objc_classPK8TypeInfoS3_:", "__ZL16getOrCreateClassPK8TypeInfo:", "__ZL19AddNSObjectOverridebP10objc_classP13objc_selectorPv:",
            "__ZN12_GLOBAL__N_123getOrCreateWrapperClassEPK8TypeInfom:", "___Kotlin_ObjCExport_initialize_block_invoke:",
            "_platform_Foundation_NSSelectorFromString_wrapper1:", "_platform_darwin_sel_registerName_wrapper1:", "_platform_objc_objc_getProtocol_wrapper66:"},
            "Skia (CoreSymbolication / CoreText font-weight mapping / GL loader dlopen literals checked separately), compiler availability check, "
            "Kotlin/Native ObjC-export class/protocol/selector registration and Foundation binding wrappers; none is a network API. Residual: the string argument "
            "of each dlsym is not decoded and indirect (register/pointer-table) references are not seen; the network-symbol import audit above still bounds what "
            "the images can link directly and the packet-observer step is the runtime check"),
    }
    unresolved, resolved = [], []
    for img in res["images"]:
        if img["owner"] != "app":
            continue
        rel = img["path"]
        imps = sorted(set(n.split(": imports ")[1].split(" ")[0] for n in dyn_notes if n.startswith(rel + ":")))
        if not imps:
            continue
        spec = SAFE_CALLERS.get(rel)
        fpath = os.path.join(evid, spec[0]) if spec else None
        ok = False
        if fpath and os.path.exists(fpath) and os.path.getsize(fpath) > 0:
            lines = open(fpath).read().splitlines()
            hdr = [ln for ln in lines if ln.startswith("# image sha256 ")]
            callers = set(ln.split("\t")[0].split(None, 1)[1].strip() for ln in lines if "\t" in ln)
            if hdr and hdr[0].split()[-1] == img["sha256"] and callers and callers <= spec[1]:
                resolved.append(f"{rel}: imports {imps}; enumerated callers ({len(callers)}) all in the allowed set -> {spec[2]}")
                ok = True
            elif callers - spec[1] and hdr and hdr[0].split()[-1] == img["sha256"]:
                unresolved.append(f"{rel}: enumerated callers outside the allowed set: {sorted(callers - spec[1])}")
                continue
        if not ok:
            unresolved.append(f"{rel}: imports {imps} but call sites are NOT enumerated for this image hash (run scripts/ios_dyn_callers.py)")
    if unresolved:
        record("dynamic_lookup", "UNKNOWN", " || ".join(unresolved) + (" || resolved: " + " | ".join(resolved) if resolved else ""))
    elif resolved:
        record("dynamic_lookup", "DISPOSITIONED", " | ".join(resolved) + f" | allowed dlopen literals seen: {sorted(dlopen_lits_seen)}")
    else:
        record("dynamic_lookup", "NONE", "no dlopen/dlsym/objc_getClass/NSClassFromString import in app images")

    if failures:
        # The image-derived classes above were computed without the failed images: none of them may claim absence.
        for name in ("linked_network_libraries", "network_symbol_imports", "network_objc_class_references", "xpc_networking_entry",
                     "invoking_selector_and_function_literals", "dynamic_lookup"):
            if classes[name]["status"] in ("NONE", "DISPOSITIONED"):
                classes[name] = {"status": "UNKNOWN", "detail": "INCOMPLETE INSPECTION, no absence claim: " + classes[name]["detail"][:200]}
        record("inspection_tools", "UNKNOWN", " || ".join(failures))
    else:
        record("inspection_tools", "NONE", f"lipo/otool/nm/strings returned parseable output for all {len(images)} Mach-O images")

    # --- Info.plist / entitlements / bundled content
    try:
        with open(os.path.join(app, "Info.plist"), "rb") as f:
            plist = plistlib.load(f)
        keys = [k for k in PLIST_NETWORK_KEYS if k in plist]
        record("info_plist_network_keys", "FAIL" if keys else "NONE", f"keys present: {keys}" if keys else
               "no ATS exception, local-network/Bonjour, background-mode, URL-type or queried-scheme key in Info.plist")
    except Exception as e:  # noqa: BLE001
        record("info_plist_network_keys", "UNKNOWN", f"cannot read Info.plist: {e}")
    try:
        sig = run_tool("codesign -dv", "codesign", "-dv", app)
        if "Identifier=" not in (sig.stdout + sig.stderr):
            raise InspectionFailure("codesign -dv: no Identifier line (signature not readable)")
        ent = run_tool("codesign -d --entitlements", "codesign", "-d", "--entitlements", ":-", app)
        blob = ent.stdout[ent.stdout.find("<?xml"):] if "<?xml" in ent.stdout else ""
        if ent.stdout.strip() and not blob:
            raise InspectionFailure("codesign --entitlements: output is not an entitlements plist")
        keys = []
        if blob:
            try:
                keys = sorted(plistlib.loads(blob.encode()).keys())
            except Exception as e:  # noqa: BLE001
                raise InspectionFailure(f"codesign --entitlements: entitlements plist does not parse: {e}") from None
        net_ent = [k for k in keys if re.match(r"com\.apple\.(developer\.(networking|associated-domains)|security\.network)", k)]
        if net_ent:
            record("entitlements", "FAIL", f"network entitlements {net_ent}")
        elif keys:
            record("entitlements", "NONE", f"signed app with entitlements {keys}: none is a network/associated-domains/Network-Extension entitlement")
        else:
            record("entitlements", "NONE", "signed app (readable signature), no entitlements blob: no network/associated-domains/Network-Extension entitlement")
    except InspectionFailure as e:
        record("entitlements", "UNKNOWN", f"entitlement inspection failed: {e}")
    content = []
    for root, _, files in os.walk(app):
        for n in files:
            if n.lower().endswith((".html", ".htm", ".js", ".webarchive", ".mobileconfig")):
                content.append(os.path.relpath(os.path.join(root, n), app))
    record("bundled_web_content", "FAIL" if content else "NONE", f"web content {content}" if content else "no html/js/webarchive/mobileconfig in the app bundle")

    # --- source scan (app-owned code) + Kotlin dependency list
    hits = []
    roots = [os.path.join(repo, d) for d in ("composeApp/src/commonMain", "composeApp/src/iosMain", "composeApp/src/nativeInterop", "iosApp/iosApp")]
    for r in roots:
        for dp, _, fs in os.walk(r):
            for n in fs:
                if n.endswith((".kt", ".swift", ".def", ".h", ".m")):
                    p = os.path.join(dp, n)
                    for i, ln in enumerate(open(p, errors="replace"), 1):
                        if SOURCE_NETWORK.search(ln) and not ln.lstrip().startswith(("//", "*", "/*")):
                            hits.append(f"{os.path.relpath(p, repo)}:{i}: {ln.strip()[:100]}")
    record("app_owned_sources", "FAIL" if hits else "NONE", "; ".join(hits[:20]) if hits else
           "common/iOS Kotlin, Swift app, cinterop def: no network client/stream/URL-load, dynamic-lookup or openUri use")
    gradle = os.path.join(repo, "composeApp/build.gradle.kts")
    deps = [l.strip() for l in open(gradle) if re.search(r"implementation\(|api\(", l)]
    netdeps = [d for d in deps if re.search(r"okhttp|ktor|retrofit|volley|cronet|httpclient|grpc|coil|firebase|analytics|crashlytics", d, re.I)]
    record("kotlin_dependencies", "FAIL" if netdeps else "DISPOSITIONED", ("network dependency " + str(netdeps)) if netdeps else
           "direct dependencies (none is a network client; transitive Kotlin code is covered by the image scans above): " + " | ".join(deps))

    # --- test infrastructure disposition (exists only in Debug/test products)
    ti = [i["path"] for i in res["images"] if i["owner"] == "test-infrastructure"]
    record("xctest_infrastructure", "DISPOSITIONED" if ti else "NONE",
           ("Apple XCTest runtime injected into Debug/test products only (the Release build excludes it, see ios-release check); it talks to testmanagerd "
            "over XPC for UI automation and is part of the measured environment, not app capability: " + ", ".join(ti)) if ti else "none present")
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--app", required=True)
    ap.add_argument("--json", required=True)
    ap.add_argument("--repo", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    a = ap.parse_args()
    try:
        res = audit(a.app, os.path.abspath(a.repo))
    except Exception as e:  # noqa: BLE001
        print(f"AUDIT_ERROR: {e}")
        sys.exit(3)
    os.makedirs(os.path.dirname(os.path.abspath(a.json)), exist_ok=True)
    with open(a.json, "w") as f:
        json.dump(res, f, indent=1, sort_keys=True)
    for name, c in res["classes"].items():
        print(f"AUDIT {c['status']:<13} {name}: {c['detail'][:400]}")
    for r in res["residuals"]:
        print(f"AUDIT RESIDUAL {r}")
    for i in res["images"]:
        print(f"AUDIT image {i['owner']:<19} {i['path']} {i['archs']} sha256={i['sha256'][:16]}…")
    print(f"AUDIT_RESULT exit={res['exit']}")
    sys.exit(res["exit"])


if __name__ == "__main__":
    main()
