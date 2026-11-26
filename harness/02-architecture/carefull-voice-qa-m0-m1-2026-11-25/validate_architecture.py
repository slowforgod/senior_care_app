#!/usr/bin/env python3
"""Input/output integrity checks only. Never builds or accepts product behavior."""
import hashlib
import json
from pathlib import Path
import sys

OUT = Path(__file__).resolve().parent
ROOT = OUT.parents[2]
PLANNING = ROOT / 'harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25'


def sha(p):
    h = hashlib.sha256()
    with p.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def verify(records, base):
    problems = []
    for r in records:
        p = base / r['path']
        if not p.is_file() or p.is_symlink() or p.stat().st_size != r['bytes'] or sha(p) != r['sha256']:
            problems.append(r['path'])
    return problems


def main():
    checks = []
    def check(name, passed, detail):
        checks.append({'name': name, 'passed': passed, 'detail': detail})
    planning = json.loads((PLANNING / 'candidate-manifest.json').read_text())
    pin = json.loads((OUT / 'input-manifest.json').read_text())
    drift = verify(planning['files'], ROOT)
    check('Planning candidate files unchanged', not drift, {'files': len(planning['files']), 'drift': drift})
    check('Planning manifest exact pin', sha(PLANNING / 'candidate-manifest.json') ==
          'e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78', {})
    drift = verify(pin['files'], ROOT)
    check('M0 source/config/resource inputs unchanged', not drift, {'files': len(pin['files']), 'drift': drift})
    snapshots = [{'path': r['snapshot'], 'bytes': r['bytes'], 'sha256': r['sha256']} for r in pin['files'] if 'snapshot' in r]
    drift = verify(snapshots, OUT)
    check('Frozen code/config copies unchanged', not drift, {'files': len(snapshots), 'drift': drift})
    baseline = json.loads((PLANNING / 'baseline-manifest.json').read_text())
    # Approved MVP/spec replacements are checked above against the final Planning candidate.
    records = [r for r in baseline['files'] if r.get('exists') and r['path'] not in
               ('docs/voice-qa-pipeline-spec.md', 'product/MVP-요구사항.md')]
    drift = verify(records, ROOT)
    check('Planning baseline read-only files unchanged', not drift, {'files': len(records), 'drift': drift})
    rag = ROOT / 'build/app-assets/rag'
    manifest = json.loads((rag / 'manifest.json').read_text())
    records = [{'path': name, 'bytes': manifest['bytes'][key], 'sha256': manifest['sha256'][key]}
               for key, name in manifest['files'].items()]
    drift = verify(records, rag)
    check('RAG six-file integrity', not drift and len(records) == 6, {'files': len(records), 'drift': drift})
    preservation_path = OUT / 'attempt1-preservation.json'
    if preservation_path.exists():
        preservation = json.loads(preservation_path.read_text())
        old_manifest_path = OUT / 'attempt1-preserved/candidate-manifest.json'
        old = json.loads(old_manifest_path.read_text())
        archived = {r['path']: r['preserved'] for r in preservation['files']}
        old_drift = []
        for r in old['files']:
            f = OUT / archived.get(r['path'], r['path'])
            if not f.is_file() or f.stat().st_size != r['bytes'] or sha(f) != r['sha256']:
                old_drift.append(r['path'])
        pinned = sha(old_manifest_path) == preservation['original_candidate_sha256']
        check('Attempt1 candidate preserved without rewriting old evidence', pinned and not old_drift,
              {'files': len(old['files']), 'drift': old_drift, 'manifest_pin_matches': pinned})
    if '--outputs' in sys.argv:
        output = json.loads((OUT / 'candidate-manifest.json').read_text())
        drift = verify(output['files'], OUT)
        excluded = {'candidate-manifest.json', 'final-validation.json'}
        names = {p.relative_to(OUT).as_posix() for p in OUT.rglob('*') if p.is_file() and
                 p.relative_to(OUT).as_posix() not in excluded and '__pycache__' not in p.parts}
        expected = {r['path'] for r in output['files']}
        check('Architecture output manifest exact set and bytes', not drift and names == expected,
              {'files': len(expected), 'drift': drift, 'extra': sorted(names-expected), 'missing': sorted(expected-names)})
    result = {'classification': 'ARCHITECTURE_INTEGRITY_ONLY_NOT_PRODUCT_ACCEPTANCE', 'checks': checks,
              'total': len(checks), 'passed': sum(x['passed'] for x in checks), 'skipped': 0,
              'exit': int(not all(x['passed'] for x in checks))}
    name = 'final-validation.json' if '--outputs' in sys.argv else 'input-validation.json'
    (OUT / name).write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({k: result[k] for k in ('classification', 'total', 'passed', 'skipped', 'exit')}))
    return result['exit']


if __name__ == '__main__':
    sys.exit(main())
