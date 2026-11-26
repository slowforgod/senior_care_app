#!/usr/bin/env python3
"""Package only the isolated two-target Whisper probe, never product output."""
import hashlib
import json
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys
import zipfile

P = Path(__file__).resolve().parent / 'probes'
checks, tool_results = [], []


def run(*cmd):
    r = subprocess.run(list(map(str, cmd)), text=True, capture_output=True)
    tool_results.append({'argv': list(map(str, cmd)), 'exit': r.returncode, 'stdout': r.stdout, 'stderr': r.stderr})
    return r


def check(name, passed, detail):
    checks.append({'name': name, 'passed': bool(passed), 'detail': detail})


with zipfile.ZipFile(P / 'whisper-v1.8.2-xcframework.zip') as z:
    for slice_name, arch in [('ios-arm64', 'arm64'), ('ios-arm64_x86_64-simulator', 'x86_64')]:
        name = 'build-apple/whisper.xcframework/' + slice_name + '/whisper.framework/whisper'
        b = P / ('prebuilt-' + arch)
        b.write_bytes(z.read(name))
        r = run('xcrun', 'vtool', '-arch', arch, '-show-build', b)
        check('Reject official prebuilt deployment floor ' + arch, r.returncode == 0 and 'minos 16.4' in r.stdout,
              {'sha256': hashlib.sha256(b.read_bytes()).hexdigest(), 'required_floor': '16.0'})
        r = run('otool', '-arch', arch, '-L', b)
        check('Official prebuilt has CoreML ' + arch, r.returncode == 0 and 'CoreML.framework' in r.stdout, {})
headers = P / 'whisper-probe-headers'
headers.mkdir(exist_ok=True)
source = P / 'whisper-source/whisper.cpp-1.8.2'
for base in (source / 'include', source / 'ggml/include'):
    for h in base.glob('*.h'):
        dest = headers / h.name
        if dest.exists() and dest.read_bytes() != h.read_bytes():
            raise SystemExit('conflicting header names')
        shutil.copyfile(h, dest)
xc = P / 'whisper-source-16.0.xcframework'
if xc.exists():
    shutil.rmtree(xc)  # this utility's own generated probe only
r = run('xcodebuild', '-create-xcframework', '-library', P / 'libwhisper-arm64.a', '-headers', headers,
        '-library', P / 'libwhisper-x64.a', '-headers', headers, '-output', xc)
check('Source-built two-slice XCFramework packaging', r.returncode == 0, {})
if r.returncode == 0:
    info = plistlib.loads((xc / 'Info.plist').read_bytes())
    libs = info['AvailableLibraries']
    device = [x for x in libs if x['SupportedPlatform'] == 'ios' and 'SupportedPlatformVariant' not in x]
    sim = [x for x in libs if x.get('SupportedPlatformVariant') == 'simulator']
    check('Exactly approved device/simulator slices', len(libs) == 2 and len(device) == len(sim) == 1 and
          device[0]['SupportedArchitectures'] == ['arm64'] and sim[0]['SupportedArchitectures'] == ['x86_64'], libs)
result = {'classification': 'ARCHITECTURE_PACKAGING_PROBE_NOT_PRODUCT_VERIFICATION', 'checks': checks,
          'tools': tool_results, 'total': len(checks), 'passed': sum(x['passed'] for x in checks), 'skipped': 0,
          'exit': int(not all(x['passed'] for x in checks))}
(P / 'whisper-packaging-probe.json').write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps({k: result[k] for k in ('classification', 'total', 'passed', 'skipped', 'exit')}))
sys.exit(result['exit'])
