"""Conservative primitives for verification evidence.

This module does not confer qualification or accept manually authored receipts.
"""
import hashlib
import json
import math
import os
import pathlib
import stat


class InvalidEvidence(ValueError):
    pass


def _pairs(pairs):
    out = {}
    for key, value in pairs:
        if key in out:
            raise InvalidEvidence('duplicate JSON key: ' + key)
        out[key] = value
    return out


def _finite_float(value):
    number = float(value)
    if not math.isfinite(number):
        raise InvalidEvidence('non-finite number')
    return number


def strict_json(data):
    if len(data.encode('utf-8')) > 4 * 1024 * 1024:
        raise InvalidEvidence('metadata too large')
    try:
        result = json.loads(data, object_pairs_hook=_pairs, parse_float=_finite_float,
                            parse_constant=lambda value: (_ for _ in ()).throw(InvalidEvidence('non-finite number')))
    except (ValueError, RecursionError) as exc:
        raise InvalidEvidence('invalid JSON') from exc
    stack = [(result, 0)]
    while stack:
        item, depth = stack.pop()
        if depth > 32:
            raise InvalidEvidence('metadata too deep')
        if isinstance(item, dict):
            stack.extend((x, depth + 1) for x in item.values())
        elif isinstance(item, list):
            stack.extend((x, depth + 1) for x in item)
    return result


def read_metadata(path):
    """Bound metadata reads before parsing; raw artifacts use streaming hashes."""
    with open(path, 'rb') as source:
        data = source.read(4 * 1024 * 1024 + 1)
    if len(data) > 4 * 1024 * 1024:
        raise InvalidEvidence('metadata too large')
    return data


def digest(data):
    return hashlib.sha256(data).hexdigest()


def digest_file(path):
    h = hashlib.sha256()
    with open(path, 'rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False, allow_nan=False).encode('utf-8')


DEFAULT_EXCLUSIONS = ('.git', '.gradle', '.kotlin', 'build', 'composeApp/build',
                      '.codex', '.agents', '.aws', 'local.properties',
                      'harness/03-implementation/carefull-verification-evidence-2026-11-18',
                      'harness/02-architecture/carefull-offline-storage-2026-10-10/probe/scratch',
                      'harness/05-basic-qa/carefull-offline-storage-2026-10-10/evidence')


def _excluded(path, exclusions):
    return any(path == part or path.startswith(part + '/') for part in exclusions) or '__pycache__' in path.split('/') or 'xcuserdata' in path.split('/')


def inventory(root, exclusions=(), *, skip_generated=True):
    """Record all paths and logical modes; refuse links outside the root."""
    root = pathlib.Path(root).resolve(strict=True)
    entries = []
    for parent, dirs, files in os.walk(root, followlinks=False):
        dirs[:] = [name for name in dirs if not (skip_generated and _excluded((pathlib.Path(parent) / name).relative_to(root).as_posix(), exclusions))]
        files = [name for name in files if not (skip_generated and _excluded((pathlib.Path(parent) / name).relative_to(root).as_posix(), exclusions))]
        for name in sorted(dirs + files):
            path = pathlib.Path(parent) / name
            rel = path.relative_to(root).as_posix()
            st = path.lstat()
            item = {'path': rel, 'mode': stat.S_IMODE(st.st_mode)}
            if stat.S_ISLNK(st.st_mode):
                target = os.readlink(path)
                if os.path.isabs(target):
                    raise InvalidEvidence('absolute symlink: ' + rel)
                try:
                    resolved = path.resolve(strict=True)
                    resolved_rel = resolved.relative_to(root).as_posix()
                    if skip_generated and _excluded(resolved_rel, exclusions):
                        raise InvalidEvidence('symlink targets excluded input: ' + rel)
                except (ValueError, OSError, RuntimeError) as exc:
                    raise InvalidEvidence('unsafe symlink: ' + rel) from exc
                item.update(type='symlink', target=target)
            elif stat.S_ISDIR(st.st_mode):
                item['type'] = 'directory'
            elif stat.S_ISREG(st.st_mode):
                h = hashlib.sha256()
                with path.open('rb') as f:
                    for chunk in iter(lambda: f.read(1024 * 1024), b''):
                        h.update(chunk)
                item.update(type='file', size=st.st_size, sha256=h.hexdigest())
            else:
                raise InvalidEvidence('unsupported file type: ' + rel)
            entries.append(item)
    return sorted(entries, key=lambda x: x['path'])


def _artifact_path(root, relative):
    if not isinstance(relative, str) or not relative or pathlib.PurePosixPath(relative).is_absolute():
        raise InvalidEvidence('invalid artifact path')
    parts = pathlib.PurePosixPath(relative).parts
    if any(x in ('.', '..') for x in parts):
        raise InvalidEvidence('unsafe artifact path')
    path = root
    for part in parts:
        path = path / part
        if path.is_symlink():
            raise InvalidEvidence('artifact symlink forbidden')
    return path


def validate_receipt(path, context=None):
    """Validate a probe receipt. Product and qualification receipts remain blocked."""
    context = context or {}
    root = pathlib.Path(path)
    try:
        data = read_metadata(_artifact_path(root, 'receipt.json'))
        doc = strict_json(data.decode('utf-8'))
        seal = strict_json(read_metadata(_artifact_path(root, 'SEALED.json')).decode('utf-8'))
        if seal != {'schema': 1, 'receipt_sha256': digest(data)}:
            raise InvalidEvidence('seal mismatch')
        fields = {'schema', 'task', 'stage', 'attempt', 'run_id', 'receipt_id', 'candidate_id',
                  'policy_digest', 'rule_digest', 'purpose', 'inputs', 'execution', 'results',
                  'artifacts', 'completion'}
        if not isinstance(doc, dict) or set(doc) != fields or doc['schema'] != 1:
            raise InvalidEvidence('receipt schema mismatch')
        if doc['purpose'] != 'probe':
            raise InvalidEvidence('product and qualification receipt validation is incomplete')
        for key in ('candidate_id', 'policy_digest', 'rule_digest'):
            if not isinstance(doc[key], str) or doc[key] != context.get(key):
                raise InvalidEvidence('receipt context mismatch: ' + key)
        if type(doc['attempt']) is not int or doc['attempt'] < 1:
            raise InvalidEvidence('invalid attempt')
        inputs = doc['inputs']
        if not isinstance(inputs, dict) or set(inputs) != {'closure_complete', 'digest', 'before', 'after'} or inputs['closure_complete'] is not True or not isinstance(inputs['digest'], str) or inputs['digest'] != inputs['before'] or inputs['digest'] != inputs['after']:
            raise InvalidEvidence('input closure incomplete or changed')
        execution = doc['execution']
        if not isinstance(execution, dict) or set(execution) != {'executed', 'exit_code', 'cleanup', 'duration_seconds'} or execution['executed'] is not True or execution['cleanup'] is not True or type(execution['exit_code']) is not int or type(execution['duration_seconds']) not in (int, float) or execution['duration_seconds'] < 0:
            raise InvalidEvidence('execution incomplete')
        results = doc['results']
        if not isinstance(results, dict) or set(results) != {'status', 'gates'} or results['status'] not in ('PASS', 'FAIL', 'BLOCKED', 'NOT_RUN') or not isinstance(results['gates'], list) or not results['gates']:
            raise InvalidEvidence('invalid result')
        names = set()
        for gate in results['gates']:
            if not isinstance(gate, dict) or set(gate) != {'id', 'status', 'exit_code'} or not isinstance(gate['id'], str) or gate['id'] in names or gate['status'] not in ('PASS', 'FAIL', 'BLOCKED', 'NOT_RUN') or type(gate['exit_code']) is not int:
                raise InvalidEvidence('invalid gate')
            names.add(gate['id'])
            if gate['status'] == 'PASS' and gate['exit_code'] != 0:
                raise InvalidEvidence('gate exit contradiction')
        if results['status'] == 'PASS' and (execution['exit_code'] != 0 or any(g['status'] != 'PASS' for g in results['gates'])):
            raise InvalidEvidence('result exit contradiction')
        if doc['completion'] != {'complete': True} or not isinstance(doc['artifacts'], list) or not doc['artifacts']:
            raise InvalidEvidence('incomplete receipt')
        paths = set()
        for artifact in doc['artifacts']:
            if not isinstance(artifact, dict) or set(artifact) != {'path', 'size', 'sha256'} or type(artifact['size']) is not int or artifact['size'] < 0 or artifact['path'] in paths:
                raise InvalidEvidence('invalid artifact')
            paths.add(artifact['path'])
            artifact_path = _artifact_path(root, artifact['path'])
            h = hashlib.sha256()
            size = 0
            with artifact_path.open('rb') as f:
                for chunk in iter(lambda: f.read(1024 * 1024), b''):
                    size += len(chunk)
                    h.update(chunk)
            if size != artifact['size'] or h.hexdigest() != artifact['sha256']:
                raise InvalidEvidence('artifact mismatch')
        return {'valid': True, **doc, 'status': results['status'], 'gates': results['gates'],
                'receipt_sha256': digest(data), 'profile': None}
    except (OSError, UnicodeError, KeyError, TypeError, ValueError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid receipt') from exc


def seal_receipt(path, receipt):
    """Write a probe receipt atomically; production sealing is not enabled."""
    if not isinstance(receipt, dict) or receipt.get('purpose') != 'probe':
        raise InvalidEvidence('only probe sealing is implemented')
    root = pathlib.Path(path)
    data = canonical(receipt)
    temp = root / 'receipt.tmp'
    with temp.open('xb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    target = root / 'receipt.json'
    # Hard link refuses an existing target; no sealed result can be overwritten.
    os.link(temp, target)
    temp.unlink()
    seal = canonical({'schema': 1, 'receipt_sha256': digest(data)})
    with (root / 'SEALED.json').open('xb') as f:
        f.write(seal)
        f.flush()
        os.fsync(f.fileno())


def aggregate_status(statuses, mandatory):
    """Return gate priority without treating a summary as a validated receipt."""
    if any(v == 'FAIL' for v in statuses.values()):
        return 1
    # Summary strings alone are never proof of complete, validated evidence.
    return 3


def snapshot(root, destination, exclusions=()):
    """Copy an inventoried tree; detect changes while copying and freeze source bytes.

    This primitive alone is not a complete candidate capture: callers must first
    define the approved input inventory and record the original git diff check.
    """
    import shutil
    root = pathlib.Path(root).resolve(strict=True)
    destination = pathlib.Path(destination).absolute()
    if destination == root or (root in destination.parents and not _excluded(destination.relative_to(root).as_posix(), exclusions)):
        raise InvalidEvidence('snapshot destination must be outside inventoried source')
    before = inventory(root, exclusions)
    destination.mkdir(parents=True, exist_ok=False)
    try:
        for entry in before:
            src, dst = root / entry['path'], destination / entry['path']
            if entry['type'] == 'directory':
                dst.mkdir()
            elif entry['type'] == 'symlink':
                os.symlink(entry['target'], dst)
            else:
                with src.open('rb') as source, dst.open('xb') as out:
                    shutil.copyfileobj(source, out)
                dst.chmod(entry['mode'] & ~0o222)
        if inventory(root, exclusions) != before:
            raise InvalidEvidence('source changed during snapshot')
        for entry in before:
            if entry['type'] == 'file':
                path = destination / entry['path']
                h = hashlib.sha256()
                with path.open('rb') as source:
                    for chunk in iter(lambda: source.read(1024 * 1024), b''):
                        h.update(chunk)
                if h.hexdigest() != entry['sha256']:
                    raise InvalidEvidence('snapshot bytes differ: ' + entry['path'])
        # These are the only mutable locations inside a frozen execution tree.
        for output in ('build', '.gradle', '.kotlin'):
            (destination / output).mkdir(exist_ok=True)
        if (destination / 'composeApp').is_dir():
            (destination / 'composeApp/build').mkdir(exist_ok=True)
        for entry in reversed(before):
            if entry['type'] == 'directory':
                (destination / entry['path']).chmod(entry['mode'] & ~0o222)
        destination.chmod(0o555)
        return before
    except BaseException:
        # The incomplete tree is deliberately not represented as a candidate.
        raise


def check_qualification(matrix, context):
    from .qualification import check_qualification as check
    return check(matrix, context)


def activate_qualification(record, context):
    from .qualification import activate_qualification as activate
    return activate(record, context)


def candidate_bindings(entries, task):
    """Bind known policy and verifier inputs; missing inputs stay unbound."""
    if not isinstance(entries, list) or not isinstance(task, str) or not task or '/' in task or task in ('.', '..'):
        raise InvalidEvidence('invalid candidate binding inputs')
    policy_paths = {'harness/01-planning/' + task + '/scope.md',
                    'harness/02-architecture/' + task + '/design.md'}
    rule_paths = {'scripts/verification/__init__.py', 'scripts/verification/evidence.py',
                  'scripts/verification/stages.py', 'scripts/verification/cli.py',
                  'scripts/verification/supervisor.py', 'scripts/verify.py',
                  'scripts/qualify-verification.py'}
    if any(not isinstance(entry, dict) or not isinstance(entry.get('path'), str) for entry in entries):
        raise InvalidEvidence('invalid candidate inventory entry')
    by_path = {entry['path']: entry for entry in entries}
    if len(by_path) != len(entries):
        raise InvalidEvidence('duplicate candidate inventory path')
    def bound(paths, selected):
        if any(path not in by_path or by_path[path].get('type') != 'file' for path in paths):
            return None
        return digest(canonical(sorted(selected, key=lambda item: item['path'])))
    policy_entries = [entry for entry in entries if entry['path'] in policy_paths]
    rule_entries = [entry for entry in entries if entry['path'] in rule_paths or
                    (entry['path'].startswith('scripts/verification/') and entry.get('type') != 'directory')]
    return {'policy_digest': bound(policy_paths, policy_entries), 'rule_digest': bound(rule_paths, rule_entries)}


def capture(root, store, task):
    """Capture a frozen source tree; environment/dependency closure remains unqualified."""
    import subprocess
    import tempfile
    root = pathlib.Path(root).resolve(strict=True)
    store = pathlib.Path(store).resolve()
    if root in store.parents and not _excluded(store.relative_to(root).as_posix(), DEFAULT_EXCLUSIONS):
        raise InvalidEvidence('store must be outside inventoried inputs')
    if not isinstance(task, str) or not task:
        raise InvalidEvidence('task required')
    def git(*args):
        return subprocess.run(['git', '-C', str(root), *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    check = git('diff', '--check')
    staged_check = git('diff', '--cached', '--check')
    if check.returncode or staged_check.returncode:
        raise InvalidEvidence('original git diff --check failed')
    patch = git('diff', '--binary', 'HEAD')
    # An unborn repository has no HEAD; diff against the index is still explicit.
    if patch.returncode:
        patch = git('diff', '--binary')
    if patch.returncode:
        raise InvalidEvidence('cannot capture original diff')
    store.mkdir(parents=True, exist_ok=True)
    scratch = pathlib.Path(tempfile.mkdtemp(prefix='capture-', dir=store))
    tree = scratch / 'snapshot'
    entries = snapshot(root, tree, DEFAULT_EXCLUSIONS)
    after = git('diff', '--check')
    after_staged = git('diff', '--cached', '--check')
    after_patch = git('diff', '--binary', 'HEAD')
    if after_patch.returncode:
        after_patch = git('diff', '--binary')
    if after.returncode or after_staged.returncode or after_patch.returncode or patch.stdout != after_patch.stdout:
        raise InvalidEvidence('git diff changed during capture')
    content = {'schema': 2, 'task': task, 'inventory': entries,
               'inventory_sha256': digest(canonical(entries)), 'git_diff_sha256': digest(patch.stdout),
               'git_diff_check_exit': check.returncode, 'closure_complete': False,
               **candidate_bindings(entries, task)}
    candidate_id = digest(canonical(content))
    dest = store / 'candidates' / candidate_id
    dest.parent.mkdir(parents=True, exist_ok=True)
    content.update(candidate_id=candidate_id, snapshot=str(dest / 'snapshot'))
    (scratch / 'candidate.json').write_bytes(canonical(content))
    (scratch / 'git.diff').write_bytes(patch.stdout)
    try:
        os.rename(scratch, dest)
    except FileExistsError as exc:
        raise InvalidEvidence('candidate already exists; no overwrite') from exc
    return content


def validate_candidate(path):
    path = pathlib.Path(path).absolute()
    try:
        if path.parent.is_symlink():
            raise InvalidEvidence('candidate directory symlink forbidden')
        doc = strict_json(read_metadata(_artifact_path(path.parent, path.name)).decode('utf-8'))
        expected_keys = {'schema', 'task', 'inventory', 'inventory_sha256', 'git_diff_sha256',
                         'git_diff_check_exit', 'closure_complete', 'candidate_id', 'snapshot'}
        if not isinstance(doc, dict) or type(doc.get('schema')) is not int or doc['schema'] not in (1, 2):
            raise InvalidEvidence('invalid candidate schema')
        if doc['schema'] == 2:
            expected_keys |= {'policy_digest', 'rule_digest'}
        if set(doc) != expected_keys:
            raise InvalidEvidence('invalid candidate schema')
        if doc['schema'] == 2 and candidate_bindings(doc['inventory'], doc['task']) != {key: doc[key] for key in ('policy_digest', 'rule_digest')}:
            raise InvalidEvidence('candidate policy or rule mismatch')
        if type(doc['git_diff_check_exit']) is not int or doc['git_diff_check_exit'] != 0 or doc['closure_complete'] is not False:
            raise InvalidEvidence('invalid candidate state')
        body = {k: v for k, v in doc.items() if k not in ('candidate_id', 'snapshot')}
        if digest(canonical(body)) != doc['candidate_id'] or path.parent.name != doc['candidate_id']:
            raise InvalidEvidence('candidate digest mismatch')
        if digest(canonical(doc['inventory'])) != doc['inventory_sha256']:
            raise InvalidEvidence('inventory digest mismatch')
        if digest_file(_artifact_path(path.parent, 'git.diff')) != doc['git_diff_sha256']:
            raise InvalidEvidence('diff digest mismatch')
        tree = _artifact_path(path.parent, 'snapshot').resolve(strict=True)
        if str(tree) != doc['snapshot']:
            raise InvalidEvidence('snapshot path mismatch')
        actual = inventory(tree, DEFAULT_EXCLUSIONS)
        expected = doc['inventory']
        if len(actual) != len(expected):
            raise InvalidEvidence('snapshot path set changed')
        for old, new in zip(expected, actual):
            expected_entry = dict(old)
            if expected_entry['type'] != 'symlink':
                expected_entry['mode'] &= ~0o222
            if expected_entry != new:
                raise InvalidEvidence('snapshot changed: ' + str(old.get('path')))
        return doc
    except (OSError, KeyError, TypeError, ValueError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid candidate') from exc


def decide_reuse(stage, candidate, source, context):
    """Reject unless the source and current inputs can be independently verified.

    Stage input and qualification validation are not yet complete, so even a
    structurally valid probe is never promoted to a product reuse decision.
    """
    from .stages import PARENTS
    current = validate_candidate(context['candidate_path'])
    if stage not in PARENTS or current != candidate or current['candidate_id'] != context.get('candidate_id'):
        raise InvalidEvidence('decision candidate or stage mismatch')
    source = pathlib.Path(source)
    source_hash = None
    try:
        source_hash = digest((source / 'receipt.json').read_bytes())
        receipt = validate_receipt(source, context)
        reason = 'QUALIFICATION_UNAVAILABLE' if receipt['valid'] else 'SOURCE_INVALID'
    except (OSError, InvalidEvidence):
        reason = 'SOURCE_INVALID'
    return {'schema': 1, 'executed': False, 'stage': stage,
            'candidate_id': current['candidate_id'], 'policy_digest': context.get('policy_digest'),
            'rule_digest': context.get('rule_digest'), 'source_receipt_sha256': source_hash,
            'decision': 'REJECT', 'reason': reason}


def validate_decision(path, context):
    """No decision can qualify until stage input and execution binding are complete."""
    raise InvalidEvidence('reuse decision binding is not implemented')


def import_legacy(report, store):
    """Record a reference only; never turn legacy claims into a receipt."""
    report = pathlib.Path(report).resolve(strict=True)
    if not report.is_file():
        raise InvalidEvidence('legacy report is not a file')
    h = hashlib.sha256()
    with report.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    index = {'schema': 1, 'classification': 'LEGACY_REFERENCE', 'acceptable': False,
             'report_path': str(report), 'report_sha256': h.hexdigest(),
             'missing': ['verified candidate', 'execution provenance', 'raw binding']}
    store = pathlib.Path(store) / 'legacy'
    store.mkdir(parents=True, exist_ok=True)
    data = canonical(index)
    with (store / (digest(data) + '.json')).open('xb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    return index


def aggregate(candidate, ledger, profile, context=None):
    """Validate an explicitly selected ledger; unqualified evidence stays blocked."""
    from .stages import profile as stage_profile
    context = dict(context or {})
    required = stage_profile(profile)
    fields = {'schema', 'candidate_id', 'profile', 'attempts', 'selection'}
    if not isinstance(ledger, dict) or set(ledger) != fields or type(ledger['schema']) is not int or ledger['schema'] != 1:
        raise InvalidEvidence('invalid ledger schema')
    if ledger['candidate_id'] != candidate.get('candidate_id') or ledger['profile'] != profile:
        raise InvalidEvidence('ledger candidate or profile mismatch')
    if not isinstance(ledger['attempts'], list) or not isinstance(ledger['selection'], list):
        raise InvalidEvidence('invalid ledger entries')
    seen = set()
    attempts = {}
    for entry in ledger['attempts']:
        if not isinstance(entry, dict) or set(entry) != {'stage', 'receipt'} or entry['stage'] not in required or not isinstance(entry['receipt'], str) or not entry['receipt']:
            raise InvalidEvidence('invalid attempt entry')
        key = (entry['stage'], entry['receipt'])
        if key in attempts:
            raise InvalidEvidence('duplicate attempt')
        attempts[key] = entry
    selected = {}
    for entry in ledger['selection']:
        if not isinstance(entry, dict) or set(entry) != {'stage', 'receipt'} or entry['stage'] not in required or not isinstance(entry['receipt'], str) or not entry['receipt']:
            raise InvalidEvidence('invalid selection entry')
        if entry['stage'] in selected:
            raise InvalidEvidence('duplicate selected stage')
        if (entry['stage'], entry['receipt']) not in attempts:
            raise InvalidEvidence('selected receipt absent from ledger')
        selected[entry['stage']] = entry['receipt']
    missing = [stage for stage in required if stage not in selected]
    invalid, retained = [], []
    for stage, receipt in attempts:
        try:
            checked = validate_attempt(receipt, candidate['candidate_id'])
            if checked['stage'] != stage:
                raise InvalidEvidence('attempt stage mismatch')
            retained.append({'stage': stage, 'receipt': receipt, 'status': checked['status'],
                             'acceptable': False, 'attempt': checked['attempt']})
        except (InvalidEvidence, OSError, KeyError) as exc:
            invalid.append({'stage': stage, 'receipt': receipt, 'reason': str(exc)})
    # Diagnostics cannot prove a retry fixed a failure; retain every observed failure.
    unresolved = [{'stage': item['stage'], 'receipt': item['receipt'], 'attempt': item['attempt']}
                  for item in retained if item['status'] == 'FAIL']
    return {'candidate_id': candidate['candidate_id'], 'profile': profile, 'missing': missing,
            'invalid': invalid, 'attempts': retained, 'unresolved_failures': unresolved,
            'selected': selected, 'exit_code': 3, 'status': 'BLOCKED',
            'reason': 'product receipt and failure lineage validation incomplete'}


def aggregate_chained(candidate, ledger_path, expected_head, profile):
    """Validate an anchored diagnostic ledger before aggregating any entries."""
    from .cli import Ledger as chain
    if not isinstance(expected_head, dict):
        raise InvalidEvidence('external ledger head required')
    head, events = chain.read(ledger_path, expected_head)
    if head['candidate_id'] != candidate.get('candidate_id') or head['profile'] != profile:
        raise InvalidEvidence('ledger candidate or profile mismatch')
    result = aggregate(candidate, chain.export(ledger_path, expected_head), profile)
    result['retry_links'] = [{'stage': event['stage'], 'receipt': event['receipt'],
                              'retry_of': event['retry_of']} for event in events
                             if event['kind'] == 'attempt' and event['retry_of'] is not None]
    return result



def fingerprint_roots(roots):
    if not isinstance(roots, dict) or not roots:
        raise InvalidEvidence('dependency roots required')
    if any(not isinstance(label, str) or not label for label in roots):
        raise InvalidEvidence('invalid dependency root label')
    manifests = {}
    for label, value in sorted(roots.items()):
        if not isinstance(label, str) or not label or not isinstance(value, str) or not value:
            raise InvalidEvidence('invalid dependency root')
        path = pathlib.Path(value)
        if not path.is_absolute() or path.is_symlink():
            raise InvalidEvidence('dependency root must be absolute and not a symlink')
        try:
            path = path.resolve(strict=True)
            mode = path.stat().st_mode
            if stat.S_ISDIR(mode):
                manifest = {'path': str(path), 'type': 'directory', 'mode': stat.S_IMODE(mode),
                            'entries': inventory(path, skip_generated=False)}
            elif stat.S_ISREG(mode):
                h = hashlib.sha256()
                size = 0
                with path.open('rb') as f:
                    for chunk in iter(lambda: f.read(1024 * 1024), b''):
                        size += len(chunk)
                        h.update(chunk)
                manifest = {'path': str(path), 'type': 'file', 'mode': stat.S_IMODE(mode),
                            'size': size, 'sha256': h.hexdigest()}
            else:
                raise InvalidEvidence('unsupported dependency root')
        except (OSError, ValueError, RuntimeError) as exc:
            raise InvalidEvidence('dependency root unavailable') from exc
        manifests[label] = manifest
    return {'roots': manifests, 'sha256': hashlib.sha256(canonical(manifests)).hexdigest(),
            'closure_complete': False}


def verify_roots(roots, before):
    """Re-read selected roots; unchanged roots do not imply complete closure."""
    after = fingerprint_roots(roots)
    if before != after:
        raise InvalidEvidence('dependency roots changed')
    return after


def validate_contracts_diagnostic(candidate_path, attempt_path):
    """Recompute raw contracts observations without granting product acceptance."""
    from . import stages
    from .cli import verifier_rules_match
    candidate = validate_candidate(candidate_path)
    if not verifier_rules_match(candidate):
        raise InvalidEvidence('live verifier differs from candidate rules')
    attempt = validate_attempt(attempt_path, candidate['candidate_id'])
    if attempt['stage'] != 'contracts':
        raise InvalidEvidence('wrong diagnostic stage')
    result = attempt['result']
    commands = result.get('commands')
    if not isinstance(commands, list) or len(commands) != 2:
        raise InvalidEvidence('contracts commands incomplete')
    expected = [['python3', '-c', stages.CONTRACT_PREFLIGHT], list(stages.STAGE_COMMANDS['contracts'][0])]
    root = pathlib.Path(candidate['snapshot']).resolve(strict=True)
    for command, argv in zip(commands, expected):
        if (command.get('argv') != argv or command.get('cwd') != str(root) or
                not command.get('status_path') or command.get('cleanup') is not True or
                command.get('timeout') is not False or type(command.get('exit_code')) is not int):
            raise InvalidEvidence('contracts command provenance incomplete')
    if commands[0]['exit_code'] != 0:
        raise InvalidEvidence('contracts Python preflight failed')
    roots, current = stages.inspect_contract_python(commands[0]['log'])
    dependency = result.get('python_dependencies')
    if not isinstance(dependency, dict) or dependency.get('closure_complete') is not False or dependency.get('before') != current or dependency.get('after') != current:
        raise InvalidEvidence('contracts Python dependencies changed or unavailable')
    verify_roots(roots, current)
    report = stages.inspect_contract_report(root, commands[1]['log'], commands[1]['exit_code'])
    clock = stages._clock_gate(root)
    if clock.get('status') not in ('PASS', 'FAIL'):
        raise InvalidEvidence('contracts clock check incomplete')
    if not verifier_rules_match(candidate):
        raise InvalidEvidence('live verifier changed during raw revalidation')
    validate_candidate(candidate_path)
    return {'candidate_id': candidate['candidate_id'], 'stage': 'contracts',
            'status': 'FAIL' if report['failures'] or clock['status'] == 'FAIL' else 'PASS',
            'report': report, 'clock': clock, 'acceptable': False, 'closure_complete': False}


def stage_projection(stage, entries):
    """Conservative preliminary input projection; no reuse closure is claimed."""
    from .stages import PARENTS
    if stage not in PARENTS:
        raise InvalidEvidence('unknown stage')
    android = stage.startswith('android-') or stage == 'jvm'
    ios = stage.startswith('ios-') or stage.startswith('ac05-')
    selected, unknown = [], []
    for entry in entries:
        path = entry.get('path') if isinstance(entry, dict) else None
        if not isinstance(path, str) or not path or path.startswith('/') or '..' in pathlib.PurePosixPath(path).parts:
            raise InvalidEvidence('invalid inventory path')
        if entry.get('type') == 'directory':
            continue
        include = False
        if path.startswith('scripts/') or path in ('.gitignore', 'build.gradle.kts', 'settings.gradle.kts', 'gradle.properties', 'gradlew', 'gradlew.bat', 'composeApp/build.gradle.kts') or path.startswith('gradle/'):
            include = True
        elif path.startswith('composeApp/src/common'):
            include = android or ios or stage == 'contracts'
        elif path.startswith('composeApp/src/android'):
            include = android
        elif path.startswith(('composeApp/src/ios', 'composeApp/src/nativeInterop')):
            include = ios
        elif path.startswith('iosApp/'):
            include = ios or stage == 'android-static'
        elif path.startswith(('contracts/', 'docs/', 'data/')):
            include = True
        elif path.startswith(('product/', 'research/', 'harness/', 'orca_plan/')) or path in ('AGENTS.md', 'CLAUDE.md', 'MVP-개요.md'):
            include = False
        else:
            unknown.append(path)
        if include:
            selected.append(entry)
    selected.sort(key=lambda e: e['path'])
    return {'stage': stage, 'entries': selected, 'sha256': digest(canonical(selected)),
            'unknown': sorted(unknown), 'closure_complete': False}


def _check_supervisor_status(path, command):
    doc = strict_json(read_metadata(path).decode('utf-8'))
    if (not isinstance(doc, dict) or set(doc) != {'exit_code', 'cleanup', 'pid'} or
            type(doc['exit_code']) is not int or type(doc['cleanup']) is not bool or
            type(doc['pid']) is not int or doc['pid'] < 1 or
            any(doc[key] != command.get(key) for key in ('exit_code', 'cleanup', 'pid'))):
        raise InvalidEvidence('supervisor status contradicts command')


def seal_attempt(path, candidate, stage, attempt, result):
    """Preserve a diagnostic attempt without conferring a product receipt."""
    from datetime import datetime, timezone
    from .stages import PARENTS
    root = pathlib.Path(path).absolute()
    if stage not in PARENTS or type(attempt) is not int or attempt < 1 or result.get('status') not in ('BLOCKED', 'FAIL', 'NOT_RUN'):
        raise InvalidEvidence('attempt cannot be sealed as a diagnostic')
    artifacts = []
    seen = set()
    for command in result.get('commands', []):
        if command.get('cleanup') is False or command.get('timeout') is True:
            raise InvalidEvidence('attempt cleanup incomplete; do not seal')
        for key in ('log', 'status_path'):
            value = command.get(key)
            if key == 'status_path' and value is None:
                continue
            if not isinstance(value, str) or not value:
                raise InvalidEvidence('invalid attempt command artifact')
            artifact = pathlib.Path(value)
            try:
                rel = artifact.relative_to(root).as_posix()
            except ValueError as exc:
                raise InvalidEvidence('attempt command artifact outside root') from exc
            if rel in seen:
                raise InvalidEvidence('duplicate attempt command artifact')
            seen.add(rel)
            safe = _artifact_path(root, rel)
            if key == 'status_path':
                _check_supervisor_status(safe, command)
            h = hashlib.sha256()
            size = 0
            with safe.open('rb') as f:
                for chunk in iter(lambda: f.read(1024 * 1024), b''):
                    h.update(chunk)
                    size += len(chunk)
            artifacts.append({'path': rel, 'size': size, 'sha256': h.hexdigest()})
    outputs = result.get('artifacts', [])
    if not isinstance(outputs, list):
        raise InvalidEvidence('invalid output list')
    if outputs:
        snapshot = pathlib.Path(candidate['snapshot']).absolute()
        output_dir = root / 'artifacts'
        output_dir.mkdir(exist_ok=False)
        for index, output in enumerate(outputs):
            source = pathlib.Path(output)
            try:
                rel_source = source.relative_to(snapshot).as_posix()
            except ValueError as exc:
                raise InvalidEvidence('output outside snapshot') from exc
            safe_source = _artifact_path(snapshot, rel_source)
            if not safe_source.is_file():
                raise InvalidEvidence('unsupported diagnostic output type')
            target = output_dir / str(index)
            before = hashlib.sha256()
            with safe_source.open('rb') as src, target.open('xb') as dest:
                for chunk in iter(lambda: src.read(1024 * 1024), b''):
                    before.update(chunk)
                    dest.write(chunk)
                dest.flush()
                os.fsync(dest.fileno())
            after = hashlib.sha256()
            with safe_source.open('rb') as src:
                for chunk in iter(lambda: src.read(1024 * 1024), b''):
                    after.update(chunk)
            if before.digest() != after.digest():
                raise InvalidEvidence('output changed while preserving evidence')
            artifacts.append({'path': target.relative_to(root).as_posix(), 'size': target.stat().st_size,
                              'sha256': before.hexdigest()})
    doc = {'schema': 1, 'kind': 'diagnostic_attempt', 'candidate_id': candidate['candidate_id'],
           'stage': stage, 'attempt': attempt, 'sealed_at': datetime.now(timezone.utc).isoformat(),
           'status': result['status'], 'acceptable': False, 'closure_complete': False,
           'result': result, 'artifacts': artifacts}
    data = canonical(doc)
    strict_json(data.decode('utf-8'))
    temp = root / 'attempt.tmp'
    with temp.open('xb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.link(temp, root / 'attempt.json')
    temp.unlink()
    with (root / 'ATTEMPT_SEAL.json').open('xb') as f:
        f.write(canonical({'schema': 1, 'attempt_sha256': digest(data)}))
        f.flush()
        os.fsync(f.fileno())
    return doc


def validate_attempt(path, candidate_id):
    """Verify diagnostic raw bytes and binding; this can never authorize reuse."""
    lexical_root = pathlib.Path(path).absolute()
    root = lexical_root.resolve(strict=True)
    try:
        data = read_metadata(_artifact_path(root, 'attempt.json'))
        doc = strict_json(data.decode('utf-8'))
        seal = strict_json(read_metadata(_artifact_path(root, 'ATTEMPT_SEAL.json')).decode('utf-8'))
        if seal != {'schema': 1, 'attempt_sha256': digest(data)}:
            raise InvalidEvidence('attempt seal mismatch')
        fields = {'schema', 'kind', 'candidate_id', 'stage', 'attempt', 'sealed_at', 'status', 'acceptable', 'closure_complete', 'result', 'artifacts'}
        if not isinstance(doc, dict) or set(doc) != fields or doc['schema'] != 1 or doc['kind'] != 'diagnostic_attempt' or doc['candidate_id'] != candidate_id or doc['acceptable'] is not False or doc['closure_complete'] is not False or doc['status'] not in ('BLOCKED', 'FAIL', 'NOT_RUN'):
            raise InvalidEvidence('invalid diagnostic attempt')
        from .stages import PARENTS
        if doc['stage'] not in PARENTS or type(doc['attempt']) is not int or doc['attempt'] < 1:
            raise InvalidEvidence('invalid diagnostic attempt identity')
        if not isinstance(doc['result'], dict) or doc['result'].get('status') != doc['status'] or not isinstance(doc['artifacts'], list):
            raise InvalidEvidence('invalid attempt result')
        commands = doc['result'].get('commands', [])
        outputs = doc['result'].get('artifacts', [])
        if not isinstance(commands, list) or not isinstance(outputs, list):
            raise InvalidEvidence('invalid attempt evidence lists')
        expected_paths = []
        for command in commands:
            if not isinstance(command, dict) or not isinstance(command.get('log'), str):
                raise InvalidEvidence('invalid attempt command')
            for key in ('log', 'status_path'):
                value = command.get(key)
                if key == 'status_path' and value is None:
                    continue
                if not isinstance(value, str) or not value:
                    raise InvalidEvidence('invalid attempt command artifact')
                try:
                    relative = pathlib.Path(value).absolute().relative_to(lexical_root).as_posix()
                except ValueError as exc:
                    raise InvalidEvidence('command artifact outside attempt') from exc
                expected_paths.append(relative)
                if key == 'status_path':
                    _check_supervisor_status(_artifact_path(root, relative), command)
        expected_paths.extend('artifacts/' + str(i) for i in range(len(outputs)))
        if len(expected_paths) != len(doc['artifacts']) or set(expected_paths) != {item.get('path') for item in doc['artifacts'] if isinstance(item, dict)}:
            raise InvalidEvidence('attempt evidence coverage mismatch')
        seen = set()
        for item in doc['artifacts']:
            if not isinstance(item, dict) or set(item) != {'path', 'size', 'sha256'} or item['path'] in seen or type(item['size']) is not int or item['size'] < 0:
                raise InvalidEvidence('invalid attempt artifact')
            seen.add(item['path'])
            h, size = hashlib.sha256(), 0
            with _artifact_path(root, item['path']).open('rb') as f:
                for chunk in iter(lambda: f.read(1024 * 1024), b''):
                    h.update(chunk)
                    size += len(chunk)
            if size != item['size'] or h.hexdigest() != item['sha256']:
                raise InvalidEvidence('attempt artifact mismatch')
        return doc
    except (OSError, UnicodeError, ValueError, TypeError, KeyError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid attempt') from exc
