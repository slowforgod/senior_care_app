#!/usr/bin/env python3
"""Bounded public official-source retry. No TLS bypass, mirror, auth, or build."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sys
import urllib.request

OUT = Path(__file__).resolve().parent
EXPECTED = 'f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54'
pod = 'onnxruntime-c'
prefix = '/'.join(hashlib.md5(pod.encode()).hexdigest()[:3])
requests = [
    ('version-metadata.json', 'https://pypi.org/pypi/onnxruntime/1.24.2/json'),
    ('onnxruntime-c-1.24.2.podspec.json', f'https://raw.githubusercontent.com/CocoaPods/Specs/master/Specs/{prefix}/{pod}/1.24.2/{pod}.podspec.json'),
    ('pod-archive-onnxruntime-c-1.24.2.zip', 'https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip'),
    ('ort-source-v1.24.2.tar.gz', 'https://codeload.github.com/microsoft/onnxruntime/tar.gz/refs/tags/v1.24.2'),
    ('ort-spm-1.24.2-Package.swift', 'https://raw.githubusercontent.com/microsoft/onnxruntime-swift-package-manager/1.24.2/Package.swift'),
]
records = []
for name, url in requests:
    record = {'url': url, 'method': 'GET', 'tls_verification': True,
              'started_utc': datetime.now(timezone.utc).isoformat()}
    try:
        with urllib.request.urlopen(url, timeout=40) as r:
            data = r.read(128 * 1024 * 1024 + 1)
        if len(data) > 128 * 1024 * 1024:
            raise ValueError('Probe input exceeds 128MiB bound')
        (OUT / name).write_bytes(data)
        record.update(status='ACQUIRED', path=name, bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
        if name.endswith('.zip'):
            record['matches_official_checksum'] = record['sha256'] == EXPECTED
    except Exception as e:
        record.update(status='UNAVAILABLE', error_type=type(e).__name__, error=str(e))
    records.append(record)
version = next((r for r in records if r.get('path') == 'version-metadata.json'), None)
summary = {}
if version:
    j = json.loads((OUT / version['path']).read_text())
    summary = {'version': j['info']['version'], 'author': j['info'].get('author'),
               'release_uploads': sorted({r['upload_time_iso_8601'][:10] for r in j['urls']}),
               'package_types': sorted({r['packagetype'] for r in j['urls']}),
               'ios_archive_not_proven_by_python_release': True}
native = next(r for r in records if r['url'].startswith('https://download.onnxruntime.ai/'))
exit_code = 0 if native.get('matches_official_checksum') else 3
result = {'classification': 'ARCHITECTURE_OFFICIAL_INPUT_PROBE_NOT_PRODUCT_VERIFICATION',
          'task': 'carefull-voice-qa-m0-m1-2026-11-25', 'attempt': 2, 'requests': records,
          'version_existence': summary, 'native_archive_status': native['status'],
          'status': 'ARCHIVE_REQUIRES_SLICE_PROBE' if exit_code == 0 else 'BLOCKED_ENV', 'exit': exit_code}
(OUT / 'official-source-probe.json').write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps({'version_existence': summary, 'requests': len(records),
                  'acquired': sum(r['status'] == 'ACQUIRED' for r in records),
                  'status': result['status'], 'exit': exit_code}))
sys.exit(exit_code)
