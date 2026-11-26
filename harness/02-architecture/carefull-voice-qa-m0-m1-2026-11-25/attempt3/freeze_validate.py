"""Freeze Architecture artifacts and audit evidence, never award product PASS."""
from pathlib import Path
import hashlib
import json
import sys

ROOT = Path(__file__).resolve().parents[4]
OUT = Path(__file__).resolve().parent
TASK = OUT.parent
PLANNING = ROOT / 'harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25'


def sha(path):
    h = hashlib.sha256()
    with path.open('rb') as handle:
        for block in iter(lambda: handle.read(1 << 20), b''):
            h.update(block)
    return h.hexdigest()


def pin(path):
    return {'path': str(path.relative_to(ROOT)), 'bytes': path.stat().st_size, 'sha256': sha(path)}


def main():
    checks = []
    def check(name, value, detail=None):
        checks.append({'name': name, 'status': 'PASS' if value else 'FAIL', 'detail': detail})
    planned = json.loads((PLANNING/'candidate-manifest.json').read_text())
    check('Planning manifest pin', sha(PLANNING/'candidate-manifest.json') ==
          'd0b443916d4e052bd9dd2e42c1b26dd576daffc810c4ad266a85d9d9980d632b')
    # Planning also pinned four then-current Architecture outputs. They were
    # explicitly assigned for supersession after preserving the prior candidate.
    stage_outputs = {str((TASK/n).relative_to(ROOT)) for n in
                     ['design.md','handoff.md','candidate-manifest.json','final-validation.json']}
    drift = [r['path'] for r in planned['files'] if r['path'] not in stage_outputs and
             sha(ROOT/r['path']) != r['sha256']]
    check('Planning inputs immutable or explicitly preserved stage outputs',
          len(planned['files']) == 72 and not drift,
          {'unchanged_inputs':68,'preserved_then_superseded_outputs':4,'unapproved_drift':drift})
    preserved = []
    prior = PLANNING/'attempt3-prior/architecture'
    for name in ['design.md','handoff.md','candidate-manifest.json','final-validation.json']:
        preserved.append(sha(OUT/('prior-'+name)) == sha(prior/name))
        row = next(r for r in planned['files'] if r['path']==str((TASK/name).relative_to(ROOT)))
        preserved.append(sha(OUT/('prior-'+name)) == row['sha256'])
    check('Prior attempt2 originals preserved', all(preserved))
    prior_source = json.loads((TASK/'input-manifest.json').read_text())
    approved = {'docs/voice-qa-pipeline-spec.md', str((PLANNING/'scope.md').relative_to(ROOT)),
                str((PLANNING/'candidate-manifest.json').relative_to(ROOT))}
    drift = [r['path'] for r in prior_source['files'] if r['path'] not in approved and
             sha(ROOT/r['path']) != r['sha256']]
    check('Prior product/source files unchanged', not drift, drift)
    weights = json.loads((OUT/'weight-source-relationship.json').read_text())
    check('Exact source/int8 weight relationship', weights['quantized_initializers']==75 and
          weights['all_equal'] and not weights['nonquant_source_mismatches'])
    baseline = json.loads((OUT/'baseline-comparison.json').read_text())['summary']
    check('Frozen Python baseline 138/138', baseline['passed']==138 and baseline['skipped']==0 and
          baseline['max_e5_score_abs']==0 and baseline['max_rrf_score_abs']==0)
    result = json.loads((OUT/'coreml-comparison.json').read_text())['summary']
    check('CoreML probe all 138 accounted without skips', result['expected']==138 and result['inferred']==138 and
          result['passed']+result['failed']==138 and result['skipped']==0 and result['not_run']==0,
          'This checks evidence completeness, not numerical success')
    check('Actual simulator Intel architecture', (OUT/'simulator-arch.log').read_text().strip()=='x86_64')
    check('Simulator compile/link exit0', json.loads((OUT/'swift-simulator-exit.json').read_text())['exit']==0)
    check('Device cross compile/link exit0', json.loads((OUT/'swift-device-exit.json').read_text())['exit']==0)
    binary_info = (OUT/'native-binary-inspection.log').read_text()
    check('Actual Mach-O platforms/minOS', 'platform IOS\n' in binary_info and
          'platform IOSSIMULATOR\n' in binary_info and binary_info.count('minos 16.0')==2)
    derived = json.loads((OUT/'derived-manifest.json').read_text())
    mismatches = []
    for tree in derived['derived']:
        for r in tree['files']:
            p = OUT/tree['root']/r['path']
            if not p.is_file() or sha(p)!=r['sha256'] or p.stat().st_size!=r['bytes']:
                mismatches.append(str(p))
    check('Derived/compiled asset file hashes', not mismatches, mismatches)
    cleanup = json.loads((OUT/'resource-release.json').read_text())
    check('Owned simulator/process resources released', cleanup['owned_app_terminated'] and cleanup['shutdown_exit']==0
          and cleanup['delete_exit']==0 and cleanup['no_owned_processes'])

    # Fixed product/source set plus evidence; exclude caches and simulator user state.
    paths = {ROOT/r['path'] for r in prior_source['files']}
    paths |= {ROOT/r['path'] for r in planned['files'] if r['path'] not in stage_outputs}
    paths |= {OUT/('prior-'+name) for name in ['design.md','handoff.md','candidate-manifest.json','final-validation.json']}
    paths.add(ROOT/'build/models/multilingual-e5-small/model.onnx')
    source_pin = {'kind':'Architecture attempt3 fixed source/input pin, not product PASS',
                  'files':[pin(p) for p in sorted(paths)]}
    (OUT/'input-manifest.json').write_text(json.dumps(source_pin,indent=2)+'\n')
    for p in OUT.iterdir():
        if p.is_file() and p.name not in {'candidate-manifest.json','final-validation.json','candidate-sha256.txt'}:
            paths.add(p)
    for tree in ['e5-exact-graph.mlpackage','CoreMLProbe.app']:
        paths |= {p for p in (OUT/tree).rglob('*') if p.is_file()}
    paths |= {TASK/'design.md',TASK/'handoff.md'}
    outcome = json.loads((OUT/'outcome.json').read_text())
    manifest = {'kind':'Architecture attempt3 CoreML feasibility candidate; not product candidate',
                'task':'carefull-voice-qa-m0-m1-2026-11-25','stage':'M0 Architecture','attempt':3,
                'agent':'/root/coreml_architecture','role':'carefull_architecture',
                'model':'gpt-6.1-sol','effort':'high','status':outcome['stage_status'],
                'planning_manifest_sha256':sha(PLANNING/'candidate-manifest.json'),
                'excluded':['conversion-venv','swift-module-cache','swift-device-module-cache',
                            'simulator-devices','candidate-manifest.json','final-validation.json','candidate-sha256.txt'],
                'files':[pin(p) for p in sorted(paths)]}
    encoded = json.dumps(manifest,indent=2)+'\n'
    (OUT/'candidate-manifest.json').write_text(encoded)
    (TASK/'candidate-manifest.json').write_text(encoded)
    (OUT/'candidate-sha256.txt').write_text(sha(OUT/'candidate-manifest.json')+'\n')
    mismatches = [r['path'] for r in manifest['files'] if sha(ROOT/r['path'])!=r['sha256']]
    check('Frozen candidate file manifest matches', not mismatches, {'files':len(manifest['files']),'drift':mismatches})
    report = {'kind':'Architecture evidence/integrity verification, not numerical/product PASS',
              'stage_status':outcome['stage_status'],'checks':checks,'total':len(checks),
              'passed':sum(r['status']=='PASS' for r in checks),'failed':sum(r['status']=='FAIL' for r in checks),
              'skipped':0,'candidate_manifest_sha256':sha(OUT/'candidate-manifest.json')}
    report['exit_code'] = 0 if report['failed']==0 else 1
    (OUT/'final-validation.json').write_text(json.dumps(report,indent=2)+'\n')
    (TASK/'final-validation.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps({k:v for k,v in report.items() if k!='checks'},indent=2))
    return report['exit_code']


if __name__ == '__main__':
    raise SystemExit(main())
