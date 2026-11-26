#!/usr/bin/env python3
"""One official HTTPS attempt; exit 3 means environmental input unavailable."""
import datetime
import hashlib
import json
from pathlib import Path
import sys
import urllib.request

P = Path(__file__).resolve().parent / 'probes'
URL = 'https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip'
SHA = 'f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54'
result = {'classification': 'ENVIRONMENTAL_DOWNLOAD_PROBE_NOT_PRODUCT_TEST',
          'time_utc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
          'url': URL, 'expected_sha256': SHA, 'tls_verification': True,
          'checksum_source': 'https://github.com/microsoft/onnxruntime-swift-package-manager/blob/main/Package.swift',
          'checksum_evidence': 'Official primary-source content returned in web search; live GitHub fetch 404.'}
try:
    with urllib.request.urlopen(URL, timeout=45) as r:
        data = r.read()
    actual = hashlib.sha256(data).hexdigest()
    result.update(bytes=len(data), sha256=actual)
    if actual != SHA:
        result.update(status='INTEGRITY_MISMATCH', exit=1)
    else:
        (P / 'ort-ios-1.24.2.zip').write_bytes(data)
        result.update(status='ARCHIVE_ACQUIRED_REQUIRES_SLICE_PROBE', exit=0)
except Exception as e:
    result.update(status='BLOCKED_ENV', error_type=type(e).__name__, error=str(e), exit=3)
(P / 'ort-download-probe.json').write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps({k: result[k] for k in ('classification', 'status', 'exit')}))
sys.exit(result['exit'])
