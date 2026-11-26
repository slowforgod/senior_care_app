#!/usr/bin/env python3
"""Read-only SQLCipher inspection and isolated source-built Whisper link probes.

Prerequisite: the two isolated CMake builds documented in design.md. No model,
microphone, Simulator, product Gradle/Xcode output, signing identity, or HTTP call.
"""
import hashlib
import json
from pathlib import Path
import plistlib
import subprocess
import sys
import tarfile
import zipfile

OUT = Path(__file__).resolve().parent
ROOT = OUT.parents[2]
P = OUT / 'probes'


def sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def main():
    checks, tools = [], []
    def check(name, passed, detail):
        checks.append({'name': name, 'passed': bool(passed), 'detail': detail})
    def run(*cmd):
        r = subprocess.run(list(map(str, cmd)), text=True, capture_output=True)
        tools.append({'argv': list(map(str, cmd)), 'exit': r.returncode, 'stdout': r.stdout, 'stderr': r.stderr})
        return r
    archive = ROOT / 'build/third-party/SQLCipher.swift-4.10.0.tar.gz'
    check('SQLCipher pinned archive', sha(archive) == '99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98', {'bytes': archive.stat().st_size, 'sha256': sha(archive)})
    base = ROOT / 'build/third-party/SQLCipher.swift-4.10.0'
    xc = base / 'Sources/SQLCipher/SQLCipher.xcframework'
    info = plistlib.loads((xc / 'Info.plist').read_bytes())
    with tarfile.open(archive) as tar:
        for target, slice_name, arch, platform in (
                ('iosX64', 'ios-arm64_x86_64-simulator', 'x86_64', 'IOSSIMULATOR'),
                ('iosArm64', 'ios-arm64', 'arm64', 'IOS')):
            entries = [x for x in info['AvailableLibraries'] if x['LibraryIdentifier'] == slice_name]
            check('SQLCipher metadata ' + target, len(entries) == 1 and arch in entries[0]['SupportedArchitectures'], entries)
            prefix = 'SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework/' + slice_name + '/'
            members = [m for m in tar if m.isfile() and m.name.startswith(prefix)]
            diff = []
            for m in members:
                f = base / m.name.split('/', 1)[1]
                if not f.is_file() or hashlib.sha256(tar.extractfile(m).read()).hexdigest() != sha(f):
                    diff.append(m.name)
            check('SQLCipher consumed member bytes ' + target, members and not diff, {'files': len(members), 'drift': diff})
            f = xc / slice_name / 'SQLCipher.framework/SQLCipher'
            r = run('xcrun', 'vtool', '-arch', arch, '-show-build', f)
            check('SQLCipher binary platform ' + target, r.returncode == 0 and 'platform ' + platform in r.stdout, {'tool_exit': r.returncode})
    z = P / 'whisper-v1.8.2-xcframework.zip'
    check('Official Whisper prebuilt pin', sha(z) == '3ffeec1df254d908f01ee3d87bf0aedb8fbc8f29cbf50dc8702741bb85381385', {'bytes': z.stat().st_size, 'sha256': sha(z), 'selected': False, 'reason': 'min iOS 16.4 and CoreML enabled; preserve existing iOS 16.0 with source build'})
    with zipfile.ZipFile(z) as f:
        n = next(n for n in f.namelist() if n.endswith('whisper.xcframework/Info.plist'))
        (P / 'whisper-prebuilt-slices.json').write_text(json.dumps(plistlib.loads(f.read(n)), indent=2) + '\n')
    source = P / 'whisper-source/whisper.cpp-1.8.2'
    code = P / 'native-link-smoke.cpp'
    code.write_text('#include "whisper.h"\nint main(){struct whisper_context_params p = whisper_context_default_params(); return p.use_gpu ? 0 : 0;}\n')
    expected = ['src/libwhisper.a', 'ggml/src/libggml.a', 'ggml/src/libggml-base.a',
                'ggml/src/libggml-cpu.a', 'ggml/src/ggml-metal/libggml-metal.a']
    for short, arch, sdk, triple in (
            ('x64', 'x86_64', 'iphonesimulator', 'x86_64-apple-ios16.0-simulator'),
            ('arm64', 'arm64', 'iphoneos', 'arm64-apple-ios16.0')):
        build = P / ('whisper-build-' + short)
        libs = [build / n for n in expected]
        present = all(f.is_file() for f in libs)
        check('Whisper source outputs ' + short, present, {'archives': [str(f.relative_to(OUT)) for f in libs]})
        if not present:
            continue
        merged = P / ('libwhisper-' + short + '.a')
        r = run('xcrun', 'libtool', '-static', '-o', merged, *libs)
        check('Whisper merge ' + short, r.returncode == 0, {'tool_exit': r.returncode})
        sdk_r = run('xcrun', '--sdk', sdk, '--show-sdk-path')
        output = P / ('native-link-smoke-' + short)
        r = run('xcrun', '--sdk', sdk, 'clang++', '-target', triple, '-isysroot', sdk_r.stdout.strip(),
                '-I' + str(source / 'include'), '-I' + str(source / 'ggml/include'), code,
                merged, '-framework', 'Foundation', '-framework', 'Metal', '-framework', 'Accelerate', '-o', output)
        check('Whisper target link ' + short, r.returncode == 0 and output.exists(), {'tool_exit': r.returncode})
        if output.exists():
            r = run('xcrun', 'vtool', '-show-build', output)
            check('Whisper executable deployment floor ' + short, r.returncode == 0 and 'minos 16.0' in r.stdout,
                  {'tool_exit': r.returncode, 'sha256': sha(merged)})
            r = run('otool', '-L', output)
            check('Whisper no CoreML load ' + short, r.returncode == 0 and 'CoreML.framework' not in r.stdout, {'tool_exit': r.returncode})
    result = {'classification': 'ARCHITECTURE_SOURCE_BUILD_AND_LINK_PROBE_NOT_PRODUCT_VERIFICATION',
              'checks': checks, 'tools': tools, 'total': len(checks), 'passed': sum(x['passed'] for x in checks),
              'skipped': 0, 'exit': int(not all(x['passed'] for x in checks))}
    (P / 'native-probe.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({k: result[k] for k in ('classification', 'total', 'passed', 'skipped', 'exit')}))
    return result['exit']


if __name__ == '__main__':
    sys.exit(main())
