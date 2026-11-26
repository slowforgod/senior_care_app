#!/usr/bin/env python3
"""Publish attempt2 manifest only after the exact attempt1 manifest was preserved."""
import hashlib
import json
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent
DEST = OUT / 'candidate-manifest.json'
PREVIOUS = '7771e4df41d8ab9bb31f5b864555e3b274da38c1417f3c4f299a86c30a92b3f2'


def sha(p):
    h = hashlib.sha256()
    with p.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


if sha(DEST) != PREVIOUS or sha(OUT / 'attempt1-preserved/candidate-manifest.json') != PREVIOUS:
    raise SystemExit('Expected unchanged/preserved attempt1 manifest before attempt2 publication')
rows = []
for p in sorted(OUT.rglob('*')):
    rel = p.relative_to(OUT).as_posix()
    if not p.is_file() or rel in ('candidate-manifest.json', 'final-validation.json') or '__pycache__' in p.parts:
        continue
    if p.is_symlink():
        raise SystemExit('Unexpected output symlink: ' + rel)
    rows.append({'path': rel, 'bytes': p.stat().st_size, 'sha256': sha(p)})
result = {'kind': 'M0 Architecture attempt2 documents/official-input probes and preserved attempt1; NOT product candidate',
          'task': 'carefull-voice-qa-m0-m1-2026-11-25', 'stage': 'M0 Architecture', 'attempt': 2,
          'agent': '/root/voice_qa_m0_architecture', 'status': 'NEEDS_CONTEXT',
          'head': '1dfb70f2fa446a392947d31b2fb445b20bdd8b4a',
          'input_manifest_sha256': sha(OUT / 'input-manifest.json'),
          'previous_manifest_sha256': PREVIOUS,
          'excluded_self_or_derived': ['candidate-manifest.json', 'final-validation.json'], 'files': rows}
DEST.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
print(json.dumps({'attempt': 2, 'output_files': len(rows), 'manifest_sha256': sha(DEST), 'exit': 0}))
