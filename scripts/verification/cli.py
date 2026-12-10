"""Executor resource primitives. Public verifier commands are not implemented."""
import fcntl
import os
import pathlib
import signal
import subprocess
import time

from .evidence import InvalidEvidence, canonical, digest, strict_json, read_metadata, _artifact_path
from .stages import profile as stage_profile
from pathlib import Path



def _ledger_write_new(path, data):
    with path.open('xb') as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())


def _ledger_sync_dir(path):
    fd = os.open(path, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def _ledger_create(path, candidate_id, profile):
    if not isinstance(candidate_id, str) or not candidate_id:
        raise InvalidEvidence('candidate required')
    stage_profile(profile)
    root = Path(path)
    root.mkdir(exist_ok=False)
    (root / 'events').mkdir()
    head = {'schema': 1, 'candidate_id': candidate_id, 'profile': profile,
            'length': 0, 'last_sha256': None}
    _ledger_write_new(root / 'head.json', canonical(head))
    _ledger_sync_dir(root / 'events')
    _ledger_sync_dir(root)
    return head


def _ledger_read(path, expected_head=None):
    root = Path(path)
    try:
        if root.is_symlink() or (root / 'events').is_symlink():
            raise InvalidEvidence('ledger symlink')
        head = strict_json(read_metadata(_artifact_path(root, 'head.json')).decode('utf-8'))
        if not isinstance(head, dict) or set(head) != {'schema', 'candidate_id', 'profile', 'length', 'last_sha256'} or type(head['schema']) is not int or head['schema'] != 1 or not isinstance(head['candidate_id'], str) or not head['candidate_id'] or type(head['length']) is not int or not 0 <= head['length'] <= 100000:
            raise InvalidEvidence('invalid ledger head')
        if expected_head is not None and head != expected_head:
            raise InvalidEvidence('ledger head changed')
        allowed = stage_profile(head['profile'])
        events_dir = root / 'events'
        names = sorted(p.name for p in events_dir.iterdir())
        if names != [f'{n:08d}.json' for n in range(1, head['length'] + 1)]:
            raise InvalidEvidence('ledger incomplete or has extra events')
        previous, events = None, []
        attempts, selected = set(), set()
        for index, name in enumerate(names, 1):
            data = read_metadata(_artifact_path(events_dir, name))
            event = strict_json(data.decode('utf-8'))
            if not isinstance(event, dict) or set(event) != {'schema', 'sequence', 'previous_sha256', 'kind', 'stage', 'receipt', 'retry_of'} or type(event['schema']) is not int or event['schema'] != 1 or type(event['sequence']) is not int or event['sequence'] != index or event['previous_sha256'] != previous or event['kind'] not in ('attempt', 'selection') or event['stage'] not in allowed or not isinstance(event['receipt'], str) or not event['receipt']:
                raise InvalidEvidence('invalid ledger event')
            key = (event['stage'], event['receipt'])
            retry = event['retry_of']
            if retry is not None and (not isinstance(retry, str) or not retry or event['kind'] != 'attempt' or (event['stage'], retry) not in attempts):
                raise InvalidEvidence('invalid retry lineage')
            if event['kind'] == 'attempt':
                if key in attempts:
                    raise InvalidEvidence('duplicate attempt')
                attempts.add(key)
            else:
                if key not in attempts or event['stage'] in selected:
                    raise InvalidEvidence('invalid selection')
                selected.add(event['stage'])
            previous = digest(data)
            events.append(event)
        if previous != head['last_sha256']:
            raise InvalidEvidence('ledger head mismatch')
        return head, events
    except (OSError, UnicodeError, TypeError, KeyError, ValueError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid ledger') from exc


def _ledger_append(path, kind, stage, receipt, retry_of=None):
    root = Path(path)
    head, events = _ledger_read(root)
    allowed = stage_profile(head['profile'])
    if kind not in ('attempt', 'selection') or stage not in allowed or not isinstance(receipt, str) or not receipt:
        raise InvalidEvidence('invalid ledger event')
    key = (stage, receipt)
    attempts = {(event['stage'], event['receipt']) for event in events if event['kind'] == 'attempt'}
    selections = {event['stage'] for event in events if event['kind'] == 'selection'}
    if (kind == 'attempt' and key in attempts) or (kind == 'selection' and (key not in attempts or stage in selections)):
        raise InvalidEvidence('duplicate or unbound ledger event')
    if retry_of is not None and (not isinstance(retry_of, str) or not retry_of or kind != 'attempt' or (stage, retry_of) not in attempts):
        raise InvalidEvidence('invalid retry lineage')
    event = {'schema': 1, 'sequence': head['length'] + 1, 'previous_sha256': head['last_sha256'],
             'kind': kind, 'stage': stage, 'receipt': receipt, 'retry_of': retry_of}
    data = canonical(event)
    _ledger_write_new(root / 'events' / f"{event['sequence']:08d}.json", data)
    _ledger_sync_dir(root / 'events')
    new_head = dict(head, length=event['sequence'], last_sha256=digest(data))
    temporary = root / 'head.next'
    _ledger_write_new(temporary, canonical(new_head))
    os.replace(temporary, root / 'head.json')
    _ledger_sync_dir(root)
    return new_head


def _ledger_export(path, expected_head):
    head, events = _ledger_read(path, expected_head)
    return {'schema': 1, 'candidate_id': head['candidate_id'], 'profile': head['profile'],
            'attempts': [{'stage': e['stage'], 'receipt': e['receipt']} for e in events if e['kind'] == 'attempt'],
            'selection': [{'stage': e['stage'], 'receipt': e['receipt']} for e in events if e['kind'] == 'selection']}


class Ledger:
    create = staticmethod(_ledger_create)
    read = staticmethod(_ledger_read)
    append = staticmethod(_ledger_append)
    export = staticmethod(_ledger_export)


class Lease:
    def __init__(self, path):
        self.path = pathlib.Path(path)
        self.fd = None

    def __enter__(self):
        self.fd = os.open(self.path, os.O_CREAT | os.O_RDWR | getattr(os, 'O_NOFOLLOW', 0), 0o600)
        stat = os.fstat(self.fd)
        if stat.st_uid != os.getuid() or stat.st_mode & 0o022:
            os.close(self.fd)
            self.fd = None
            raise InvalidEvidence('unsafe resource lease file')
        try:
            fcntl.flock(self.fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            os.close(self.fd)
            self.fd = None
            raise InvalidEvidence('resource lease unavailable') from exc
        return self

    def __exit__(self, *_):
        if self.fd is not None:
            os.close(self.fd)
            self.fd = None


def environment_fingerprint(env):
    """Bind inspected host facts without claiming complete dependency closure."""
    import hashlib
    import platform
    import shutil
    import sys
    from .evidence import canonical
    from .evidence import fingerprint_roots
    selected_roots = {}
    facts = {'system': list(platform.uname()), 'python_version': sys.version, 'variables': {}, 'executables': {}, 'closure_complete': False}
    for key in ('PATH', 'JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT', 'DEVELOPER_DIR', 'LANG', 'LC_ALL', 'TZ'):
        if key in env:
            facts['variables'][key] = env[key]
    for name in ('python3', 'java', 'xcodebuild', 'xcrun'):
        selected = shutil.which(name, path=env.get('PATH', ''))
        if selected is None:
            facts['executables'][name] = None
            continue
        resolved = pathlib.Path(selected).resolve(strict=True)
        selected_roots[name] = str(resolved)
        h = hashlib.sha256()
        with resolved.open('rb') as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b''):
                h.update(chunk)
        facts['executables'][name] = {'path': str(resolved), 'sha256': h.hexdigest()}
    selected_roots['supervisor_python'] = str(pathlib.Path(sys.executable).resolve(strict=True))
    facts['selected_roots'] = fingerprint_roots(selected_roots)
    if any(facts['executables'][name]['sha256'] != facts['selected_roots']['roots'][name]['sha256'] for name in selected_roots if name != 'supervisor_python'):
        raise InvalidEvidence('executable changed during fingerprint')
    return {'facts': facts, 'sha256': hashlib.sha256(canonical(facts)).hexdigest(), 'closure_complete': False}


def stage_environment(env, archive=None):
    """Fingerprint available inputs without asserting consumed-file closure."""
    from .evidence import fingerprint_roots
    result = {'host': environment_fingerprint(env), 'dependencies': None,
              'closure_complete': False}
    if archive:
        result['dependencies'] = fingerprint_roots({'sqlcipher_archive': archive})
    return result


def finish_environment(before, env, archive, result):
    """Preserve changes and prevent the diagnostic from presenting a success."""
    try:
        after = stage_environment(env, archive)
        changed = before != after
        result['environment'] = {'before': before, 'after': after, 'changed': changed,
                                 'closure_complete': False}
        if changed:
            if result['status'] != 'FAIL':
                result['status'] = 'BLOCKED'
            result['reason'] = 'environment or dependency changed during execution'
    except (InvalidEvidence, OSError, ValueError) as exc:
        result['environment'] = {'before': before, 'after': None, 'changed': None,
                                 'closure_complete': False, 'error': str(exc)}
        if result['status'] != 'FAIL':
            result['status'] = 'BLOCKED'
        result['reason'] = 'environment or dependency recheck failed'
    return result


def verifier_rules_match(candidate):
    """Reject executing a candidate with different live verifier code."""
    from .evidence import candidate_bindings, inventory
    expected = candidate.get('rule_digest')
    if not isinstance(expected, str) or not expected:
        return False
    root = Path(__file__).resolve().parents[2]
    entries = inventory(root / 'scripts')
    for entry in entries:
        entry['path'] = 'scripts/' + entry['path']
    return candidate_bindings(entries, candidate['task'])['rule_digest'] == expected


def stage_inputs(candidate, stage, environment):
    """Record a conservative stage projection, never a complete input key."""
    from . import evidence, stages
    projection = evidence.stage_projection(stage, candidate['inventory'])
    body = {'candidate_id': candidate['candidate_id'], 'stage': stage,
            'policy_digest': candidate.get('policy_digest'), 'rule_digest': candidate.get('rule_digest'),
            'projection_sha256': projection['sha256'], 'unknown': projection['unknown'],
            'environment_sha256': digest(canonical(environment)),
            'commands': stages.STAGE_COMMANDS[stage],
            'required_suites': stages.REQUIRED_SUITES.get(stage, ())}
    return {'preliminary_sha256': digest(canonical(body)), 'description': body,
            'closure_complete': False}


def run_command(argv, cwd, log_path, lease, timeout=None):
    if lease.fd is None or not argv or not all(isinstance(x, str) for x in argv):
        raise InvalidEvidence('valid lease and argv required')
    from datetime import datetime, timezone
    start_wall = datetime.now(timezone.utc).isoformat()
    start = time.monotonic()
    timed_out = False
    home = pathlib.Path(log_path).parent / 'executor-home'
    home.mkdir(exist_ok=True)
    allowed = ('PATH', 'JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT', 'DEVELOPER_DIR', 'LANG', 'LC_ALL', 'TZ')
    env = {key: os.environ[key] for key in allowed if key in os.environ}
    env.update(HOME=str(home), GRADLE_USER_HOME=str(home / '.gradle'), KONAN_DATA_DIR=str(home / '.konan'))
    import sys
    import json
    status_path = str(log_path) + '.process.json'
    supervisor = pathlib.Path(__file__).with_name('supervisor.py')
    with open(log_path, 'xb') as log:
        proc = subprocess.Popen([sys.executable, '-I', str(supervisor), status_path, str(lease.fd), *argv],
                                cwd=cwd, stdout=log, stderr=subprocess.STDOUT, env=env,
                                start_new_session=True, pass_fds=(lease.fd,))
        try:
            proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            timed_out = True
            try:
                os.kill(proc.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                # The separate supervisor still owns the lease until its group dies.
                return {'exit_code': -1, 'timeout': True, 'cleanup': False, 'pid': proc.pid,
                        'started_at': start_wall, 'ended_at': datetime.now(timezone.utc).isoformat(),
                        'pid_birth_identity': None, 'process_provenance_complete': False,
                        'duration_seconds': time.monotonic() - start, 'log': str(log_path)}
        except BaseException:
            try:
                os.kill(proc.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                pass  # Supervisor keeps the lease even if this process exits.
            raise
    try:
        with open(status_path, encoding='utf-8') as f:
            outcome = json.load(f)
        if not isinstance(outcome, dict) or set(outcome) != {'exit_code', 'cleanup', 'pid'} or type(outcome['exit_code']) is not int or type(outcome['cleanup']) is not bool or type(outcome['pid']) is not int:
            raise ValueError('invalid supervisor output')
    except (OSError, ValueError):
        outcome = {'exit_code': -1, 'cleanup': False, 'pid': proc.pid}
    return {**outcome, 'timeout': timed_out, 'started_at': start_wall,
            'ended_at': datetime.now(timezone.utc).isoformat(), 'pid_birth_identity': None,
            'process_provenance_complete': False, 'duration_seconds': time.monotonic() - start,
            'log': str(log_path), 'status_path': status_path}


def run_full_diagnostic(candidate, candidate_path, profile, sim, serial, sqlcipher_archive=None):
    """Run currently connected independent stages; never claim full acceptance."""
    import uuid
    from . import evidence, stages
    ledger = Ledger
    store = pathlib.Path(candidate_path).resolve().parent.parent.parent
    run_dir = store / 'runs' / uuid.uuid4().hex
    run_dir.mkdir(parents=True, exist_ok=False)
    lock = pathlib.Path('/private/tmp') / ('carefull-verification-' + str(os.getuid()) + '.lock')
    if not lock.parent.exists():
        lock = pathlib.Path('/tmp') / lock.name
    results = []
    with Lease(lock) as lease:
        ledger_path = run_dir / 'ledger'
        ledger_head = ledger.create(ledger_path, candidate['candidate_id'], profile)
        for stage in stages.profile(profile):
            evidence.validate_candidate(candidate_path)
            archive = sqlcipher_archive if stage == 'dependencies' else None
            try:
                env_fingerprint = stage_environment(os.environ, archive)
                env_error = None
            except (InvalidEvidence, OSError, ValueError) as exc:
                env_fingerprint, env_error = None, str(exc)
            parents = stages.missing_parents(stage, {})
            attempt = run_dir / stage / '1'
            attempt.mkdir(parents=True, exist_ok=False)
            if not verifier_rules_match(candidate):
                result = {'status': 'BLOCKED', 'reason': 'live verifier differs from candidate rules',
                          'gates': [], 'commands': [], 'cleanup': 'not started'}
            elif env_error is not None:
                result = {'status': 'BLOCKED', 'reason': 'environment preflight failed',
                          'environment': {'error': env_error, 'closure_complete': False},
                          'gates': [], 'commands': [], 'cleanup': 'not started'}
            elif parents:
                result = {'status': 'NOT_RUN', 'reason': 'missing validated parents', 'parents': parents,
                          'gates': [], 'commands': [], 'cleanup': 'not started'}
            else:
                context = {'root': candidate['snapshot'], 'attempt_dir': str(attempt),
                           'isolated_snapshot': True, 'sim': sim, 'serial': serial,
                           'sqlcipher_archive': sqlcipher_archive,
                           'capture_git_diff_check_exit': candidate['git_diff_check_exit'],
                           'run_command': lambda command, cwd, log: run_command(command, cwd, log, lease)}
                result = stages.execute(stage, context, {})
            if env_fingerprint is not None:
                result['inputs'] = stage_inputs(candidate, stage, env_fingerprint)
                finish_environment(env_fingerprint, os.environ, archive, result)
            if not verifier_rules_match(candidate):
                if result['status'] != 'FAIL':
                    result['status'] = 'BLOCKED'
                result['reason'] = 'live verifier differs from candidate rules'
            evidence.validate_candidate(candidate_path)
            evidence.seal_attempt(attempt, candidate, stage, 1, result)
            ledger_head = ledger.append(ledger_path, 'attempt', stage, str(attempt))
            results.append({'stage': stage, 'attempt_dir': str(attempt), **result})
        for item in results:
            ledger_head = ledger.append(ledger_path, 'selection', item['stage'], item['attempt_dir'])
        ledger_data = ledger.export(ledger_path, ledger_head)
    with (run_dir / 'ledger.json').open('xb') as f:
        f.write(evidence.canonical(ledger_data))
        f.flush()
        os.fsync(f.fileno())
    exit_code = 1 if any(x['status'] == 'FAIL' for x in results) else 3
    return {'status': 'BLOCKED' if exit_code == 3 else 'FAIL', 'exit_code': exit_code,
            'candidate_id': candidate['candidate_id'], 'profile': profile, 'run_dir': str(run_dir),
            'ledger_head': ledger_head, 'ledger_dir': str(ledger_path),
            'reason': 'diagnostic only: validated receipts, parent artifacts and full acceptance incomplete',
            'stages': results}


def main(argv=None):
    """Expose capture and diagnostic runs; acceptance remains unavailable."""
    import argparse
    import json
    import uuid
    from . import evidence, stages

    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest='action', required=True)
    capture_parser = sub.add_parser('capture')
    capture_parser.add_argument('--task', required=True)
    capture_parser.add_argument('--store', required=True)
    plan_parser = sub.add_parser('plan')
    plan_parser.add_argument('--candidate', required=True)
    plan_parser.add_argument('--profile', choices=('local', 'full'), required=True)
    run_parser = sub.add_parser('run')
    run_parser.add_argument('stage', choices=list(stages.PARENTS))
    run_parser.add_argument('--candidate', required=True)
    run_parser.add_argument('--attempt', type=int, required=True)
    run_parser.add_argument('--parent', action='append', default=[])
    run_parser.add_argument('--sim')
    run_parser.add_argument('--serial')
    run_parser.add_argument('--sqlcipher-archive')
    run_parser.add_argument('--reuse', action='store_true')
    legacy_parser = sub.add_parser('import-legacy')
    legacy_parser.add_argument('--report', required=True)
    legacy_parser.add_argument('--store', required=True)
    aggregate_parser = sub.add_parser('aggregate')
    aggregate_parser.add_argument('--candidate', required=True)
    aggregate_parser.add_argument('--ledger', required=True)
    aggregate_parser.add_argument('--ledger-head')
    aggregate_parser.add_argument('--profile', choices=('local', 'full'), required=True)
    aggregate_parser.add_argument('--shadow', action='store_true')
    full_parser = sub.add_parser('full')
    full_parser.add_argument('--candidate', required=True)
    full_parser.add_argument('--profile', choices=('local', 'full'), required=True)
    modes = full_parser.add_mutually_exclusive_group(required=True)
    modes.add_argument('--fresh', action='store_true')
    modes.add_argument('--reuse', action='store_true')
    full_parser.add_argument('--sim')
    full_parser.add_argument('--serial')
    full_parser.add_argument('--sqlcipher-archive')
    args = parser.parse_args(argv)
    try:
        if args.action == 'capture':
            result = evidence.capture(pathlib.Path.cwd(), args.store, args.task)
            print(json.dumps({'candidate': str(pathlib.Path(result['snapshot']).parent / 'candidate.json'),
                              'candidate_id': result['candidate_id'], 'closure_complete': False}))
            return 0
        if args.action == 'import-legacy':
            print(json.dumps(evidence.import_legacy(args.report, args.store)))
            return 0
        candidate = evidence.validate_candidate(args.candidate)
        if args.action == 'aggregate':
            if args.ledger_head:
                head = evidence.strict_json(evidence.read_metadata(args.ledger_head).decode('utf-8'))
                result = evidence.aggregate_chained(candidate, args.ledger, head, args.profile)
            else:
                ledger = evidence.strict_json(evidence.read_metadata(args.ledger).decode('utf-8'))
                result = evidence.aggregate(candidate, ledger, args.profile)
            print(json.dumps(result))
            return result['exit_code']
        if args.action == 'full':
            if args.reuse:
                raise InvalidEvidence('full reuse is not qualified')
            result = run_full_diagnostic(candidate, args.candidate, args.profile, args.sim, args.serial, args.sqlcipher_archive)
            print(json.dumps(result))
            return result['exit_code']
        if args.action == 'plan':
            print(json.dumps({'candidate_id': candidate['candidate_id'], 'profile': args.profile,
                              'policy_digest': candidate.get('policy_digest'),
                              'rule_digest': candidate.get('rule_digest'),
                              'stages': [{'id': stage, 'parents': list(stages.PARENTS[stage]),
                                          'state': 'NEEDS_PREFLIGHT',
                                          'projection': {k: v for k, v in evidence.stage_projection(stage, candidate['inventory']).items() if k != 'entries'}}
                                         for stage in stages.profile(args.profile)]}))
            return 0
        if args.attempt < 1:
            raise InvalidEvidence('attempt must be positive')
        if args.parent or args.reuse:
            raise InvalidEvidence('parent/reuse validation is not implemented')
        missing = stages.missing_parents(args.stage, {})
        if missing:
            print(json.dumps({'status': 'NOT_RUN', 'reason': 'missing explicit parents', 'parents': missing}))
            return 3
        # The candidate store is candidates/<id>; diagnostic results are separate.
        store = pathlib.Path(args.candidate).resolve().parent.parent.parent
        attempt_dir = store / 'runs' / uuid.uuid4().hex / args.stage / str(args.attempt)
        attempt_dir.mkdir(parents=True, exist_ok=False)
        lock = pathlib.Path('/private/tmp') / ('carefull-verification-' + str(os.getuid()) + '.lock')
        if not lock.parent.exists():
            lock = pathlib.Path('/tmp') / lock.name
        with Lease(lock) as lease:
            evidence.validate_candidate(args.candidate)
            archive = args.sqlcipher_archive if args.stage == 'dependencies' else None
            env_fingerprint = stage_environment(os.environ, archive)
            if not verifier_rules_match(candidate):
                raise InvalidEvidence('live verifier differs from candidate rules')
            context = {'root': candidate['snapshot'], 'attempt_dir': str(attempt_dir),
                       'isolated_snapshot': True, 'sim': args.sim, 'serial': args.serial,
                       'sqlcipher_archive': args.sqlcipher_archive,
                       'capture_git_diff_check_exit': candidate['git_diff_check_exit'],
                       'run_command': lambda command, cwd, log: run_command(command, cwd, log, lease)}
            result = stages.execute(args.stage, context, {})
            result['inputs'] = stage_inputs(candidate, args.stage, env_fingerprint)
            finish_environment(env_fingerprint, os.environ, archive, result)
            if not verifier_rules_match(candidate):
                if result['status'] != 'FAIL':
                    result['status'] = 'BLOCKED'
                result['reason'] = 'live verifier differs from candidate rules'
            evidence.validate_candidate(args.candidate)
        evidence.seal_attempt(attempt_dir, candidate, args.stage, args.attempt, result)
        print(json.dumps({'candidate_id': candidate['candidate_id'], 'attempt_dir': str(attempt_dir), **result}))
        return 1 if result['status'] == 'FAIL' else 3
    except (InvalidEvidence, OSError, ValueError) as exc:
        print(json.dumps({'status': 'BLOCKED', 'reason': str(exc)}))
        return 3
