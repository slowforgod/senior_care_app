#!/usr/bin/env python3
"""Freeze the M0 design inputs, not an executable product acceptance candidate."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

OUT = Path(__file__).resolve().parent
ROOT = OUT.parents[2]
PLANNING = ROOT / 'harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25'


def sha(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def main():
    destination = OUT / 'input-manifest.json'
    if destination.exists():
        raise SystemExit('Input pin already exists; validate it, do not refresh it.')
    paths = set()
    for base in ('composeApp/src', 'iosApp/iosApp', 'iosApp/iosAppTests',
                 'iosApp/iosAppUITests', 'scripts', 'contracts/mvp-v1', 'gradle'):
        for p in (ROOT / base).rglob('*'):
            if p.is_file() and not p.is_symlink() and '__pycache__' not in p.parts:
                paths.add(p)
    for rel in ('build.gradle.kts', 'composeApp/build.gradle.kts', 'settings.gradle.kts',
                'gradle.properties', 'gradlew', 'iosApp/iosApp.xcodeproj/project.pbxproj',
                'iosApp/iosApp.xcodeproj/xcshareddata/xcschemes/iosApp.xcscheme',
                'docs/voice-qa-pipeline-spec.md', 'product/MVP-요구사항.md',
                'docs/third-party-notices.md', 'harness/02-architecture/SKILL.md',
                'harness/02-architecture/sections/review-sections.md', 'harness/codex-workflow.md',
                '.codex/config.toml', '.codex/agents/carefull_architecture.toml',
                'research/데이터-모델-RAG-실험-구현-순서.md',
                'research/정보-출처-레지스트리.md', 'research/연구윤리-및-동의-절차.md'):
        paths.add(ROOT / rel)
    paths.update((ROOT / 'docs/third-party').glob('*'))
    paths.update((ROOT / 'build/app-assets/rag').glob('*'))
    paths.add(ROOT / 'build/app-assets/rag-golden.json')
    paths.update(PLANNING / rel for rel in ('scope.md', 'candidate-manifest.json', 'baseline-manifest.json'))
    for name in ('onnxruntime', 'onnx', 'tokenizers', 'numpy'):
        paths.update((ROOT / '.venv/lib/python3.11/site-packages').glob(name + '-*.dist-info/METADATA'))
    records = []
    for p in sorted(paths):
        if not p.is_file() or p.is_symlink():
            raise SystemExit('Missing/non-regular design input: ' + str(p))
        rel = p.relative_to(ROOT).as_posix()
        record = {'path': rel, 'bytes': p.stat().st_size, 'sha256': sha(p)}
        # Large public assets stay in place and are pinned. Code/config get immutable review copies.
        if not rel.startswith(('build/', '.venv/')):
            copy = OUT / 'input-snapshot' / rel
            copy.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(p, copy)
            record['snapshot'] = copy.relative_to(OUT).as_posix()
        records.append(record)
    result = {'kind': 'M0 Architecture source/config/resource input pin; NOT product PASS',
              'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
              'planning_manifest_sha256': sha(PLANNING / 'candidate-manifest.json'),
              'files': records}
    destination.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'input_files': len(records), 'snapshots': sum('snapshot' in x for x in records), 'exit': 0}))


if __name__ == '__main__':
    main()
