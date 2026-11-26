#!/usr/bin/env python3
"""Freeze this Architecture attempt's artifacts. Never refresh an existing pin."""
import hashlib
import json
from pathlib import Path

OUT = Path(__file__).resolve().parent
DEST = OUT / 'candidate-manifest.json'
if DEST.exists():
    raise SystemExit('Output manifest exists; preserve this attempt before a revision.')


def sha(p):
    h = hashlib.sha256()
    with p.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


rows = []
for p in sorted(OUT.rglob('*')):
    rel = p.relative_to(OUT).as_posix()
    if not p.is_file() or rel in ('candidate-manifest.json', 'final-validation.json') or '__pycache__' in p.parts:
        continue
    if p.is_symlink():
        raise SystemExit('Unexpected output symlink: ' + rel)
    rows.append({'path': rel, 'bytes': p.stat().st_size, 'sha256': sha(p)})
result = {'kind': 'M0 Architecture attempt1 documents/input snapshots/probes; NOT executable product candidate',
          'task': 'carefull-voice-qa-m0-m1-2026-11-25', 'stage': 'M0 Architecture', 'attempt': 1,
          'agent': '/root/voice_qa_m0_architecture', 'status': 'NEEDS_CONTEXT',
          'head': '1dfb70f2fa446a392947d31b2fb445b20bdd8b4a',
          'input_manifest_sha256': sha(OUT / 'input-manifest.json'),
          'excluded_self_or_derived': ['candidate-manifest.json', 'final-validation.json'],
          'files': rows}
DEST.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
print(json.dumps({'output_files': len(rows), 'bytes': sum(r['bytes'] for r in rows), 'manifest_sha256': sha(DEST), 'exit': 0}))
