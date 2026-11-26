"""Qualification mutation primitives. No fixture constitutes qualification."""
import base64
import binascii
from pathlib import Path, PurePosixPath
import shutil

from . import evidence


def mutation_snapshot(source, destination, mutation):
    """Create and mutate an isolated tree, retaining inventories as evidence.

    This is preparation only. Qualification requires trusted fresh execution and
    independent report validation, neither of which is supplied by this helper.
    """
    source = Path(source).resolve(strict=True)
    destination = Path(destination).absolute()
    if destination == source or source in destination.parents:
        raise evidence.InvalidEvidence('mutation destination inside source')
    if not isinstance(mutation, dict) or set(mutation) != {'operation', 'path', 'value'}:
        raise evidence.InvalidEvidence('invalid mutation')
    rel = mutation['path']
    if not isinstance(rel, str) or not rel or '\\' in rel:
        raise evidence.InvalidEvidence('invalid mutation path')
    parts = PurePosixPath(rel).parts
    if rel.startswith('/') or any(p in ('.', '..') for p in parts) or '/'.join(parts) != rel:
        raise evidence.InvalidEvidence('unsafe mutation path')
    before = evidence.inventory(source)
    shutil.copytree(source, destination, symlinks=True)
    if evidence.inventory(source) != before or evidence.inventory(destination) != before:
        raise evidence.InvalidEvidence('snapshot changed during copy')
    path = destination.joinpath(*parts)
    for parent in [destination.joinpath(*parts[:i]) for i in range(1, len(parts))]:
        if parent.is_symlink() or not parent.is_dir():
            raise evidence.InvalidEvidence('unsafe mutation parent')
    if path.is_symlink():
        raise evidence.InvalidEvidence('mutation target is symlink')
    op, value = mutation['operation'], mutation['value']
    if op in ('replace', 'add'):
        if not isinstance(value, str):
            raise evidence.InvalidEvidence('mutation bytes must be base64')
        try:
            data = base64.b64decode(value, validate=True)
        except (ValueError, binascii.Error) as exc:
            raise evidence.InvalidEvidence('invalid mutation bytes') from exc
        if op == 'replace':
            if not path.is_file():
                raise evidence.InvalidEvidence('replace requires a file')
            with path.open('wb') as out:
                out.write(data)
        else:
            with path.open('xb') as out:
                out.write(data)
    elif op == 'delete':
        if value is not None or not path.is_file():
            raise evidence.InvalidEvidence('delete requires a file and null value')
        path.unlink()
    elif op == 'mode':
        if type(value) is not int or value < 0 or value > 0o777 or not path.is_file():
            raise evidence.InvalidEvidence('invalid mode mutation')
        path.chmod(value)
    else:
        raise evidence.InvalidEvidence('unknown mutation operation')
    after = evidence.inventory(destination)
    if after == before or evidence.inventory(source) != before:
        raise evidence.InvalidEvidence('mutation had no effect or source changed')
    return {'before': before, 'after': after,
            'before_sha256': evidence.digest(evidence.canonical(before)),
            'after_sha256': evidence.digest(evidence.canonical(after))}


CASE_KINDS = frozenset(('same-candidate', 'unaffected', 'affected', 'environment',
                        'artifact', 'raw', 'interruption', 'failure-lineage'))


def _object(value, keys):
    if not isinstance(value, dict) or set(value) != set(keys):
        raise evidence.InvalidEvidence('qualification fields do not match schema')
    return value


def _text(value):
    if not isinstance(value, str) or not value.strip():
        raise evidence.InvalidEvidence('missing qualification value')
    return value


def _sha(value):
    if not isinstance(value, str) or len(value) != 64 or any(c not in '0123456789abcdef' for c in value):
        raise evidence.InvalidEvidence('invalid SHA-256')
    return value


def _file(ref, context):
    _object(ref, ('path', 'sha256'))
    root = Path(context['store']).resolve(strict=True)
    path = Path(_text(ref['path']))
    if path.is_absolute() or '..' in path.parts:
        raise evidence.InvalidEvidence('unsafe evidence reference')
    path = (root / path).resolve(strict=True)
    if root not in path.parents or not path.is_file():
        raise evidence.InvalidEvidence('evidence outside store')
    data = path.read_bytes()
    if evidence.digest(data) != _sha(ref['sha256']):
        raise evidence.InvalidEvidence('evidence hash mismatch')
    return path, data


def _receipt(ref, context, stage, candidate, policy, rule):
    path, _ = _file(ref, context)
    validator = context.get('validate_receipt')
    if not callable(validator) or path.name != 'receipt.json':
        raise evidence.InvalidEvidence('trusted receipt validator unavailable')
    receipt_context = dict(context, candidate_id=candidate, policy_digest=policy, rule_digest=rule)
    result = validator(path.parent, receipt_context)
    if not isinstance(result, dict) or result.get('valid') is not True or result.get('purpose') != 'qualification' or result.get('stage') != stage or result.get('candidate_id') != candidate or result.get('receipt_sha256') != ref['sha256'] or result.get('policy_digest') != policy or result.get('rule_digest') != rule:
        raise evidence.InvalidEvidence('receipt identity or provenance mismatch')
    execution = result.get('execution')
    if not isinstance(execution, dict) or execution.get('executed') is not True:
        raise evidence.InvalidEvidence('receipt is not a completed real execution')
    return result


def _decision(ref, context, stage, candidate, policy, rule, kind, source_hash):
    path, _ = _file(ref, context)
    validator = context.get('validate_decision')
    if not callable(validator):
        raise evidence.InvalidEvidence('trusted decision validator unavailable')
    result = validator(path, dict(context, candidate_id=candidate,
                                  policy_digest=policy, rule_digest=rule))
    expected = {'valid': True, 'stage': stage, 'candidate_id': candidate,
                'policy_digest': policy, 'rule_digest': rule, 'matrix_case': kind,
                'source_receipt_sha256': source_hash}
    if not isinstance(result, dict) or any(result.get(k) != v for k, v in expected.items()):
        raise evidence.InvalidEvidence('decision identity or source binding mismatch')
    return result


def check_qualification(matrix, context):
    _object(matrix, ('schema', 'capability', 'stage', 'policy_digest', 'rule_digest',
                     'candidate_id', 'scope_digest', 'command_digest', 'selector_digest', 'baseline', 'cases'))
    if type(matrix['schema']) is not int or matrix['schema'] != 1 or matrix['capability'] not in ('SAME_CANDIDATE_AGGREGATION', 'CROSS_CANDIDATE_REUSE'):
        raise evidence.InvalidEvidence('unsupported matrix schema or capability')
    stage, candidate = _text(matrix['stage']), _text(matrix['candidate_id'])
    policy, rule = _sha(matrix['policy_digest']), _sha(matrix['rule_digest'])
    for key in ('policy_digest', 'rule_digest', 'scope_digest', 'command_digest', 'selector_digest'):
        _sha(matrix[key])
        if matrix[key] != context.get('current_' + key):
            raise evidence.InvalidEvidence('current qualification rule binding unavailable or changed: ' + key)
    baseline = _object(matrix['baseline'], ('runner', 'legacy', 'fresh'))
    runner, _ = _file(baseline['runner'], context)
    legacy, _ = _file(baseline['legacy'], context)
    baseline_validator = context.get('validate_baseline')
    if not callable(baseline_validator):
        raise evidence.InvalidEvidence('trusted legacy baseline validator unavailable')
    old = baseline_validator(legacy, runner, dict(context, stage=stage, candidate_id=candidate))
    fresh = _receipt(baseline['fresh'], context, stage, candidate, policy, rule)
    if not isinstance(old, dict) or old.get('valid') is not True or old.get('profile') != 'full' or old.get('candidate_id') != candidate or old.get('status') != 'PASS':
        raise evidence.InvalidEvidence('legacy full baseline is invalid')
    for key in ('gates', 'artifacts', 'coverage', 'exit_code'):
        if key not in old or key not in fresh or old[key] != fresh[key]:
            raise evidence.InvalidEvidence('baseline parity mismatch: ' + key)
    if fresh.get('profile') != 'full' or fresh.get('status') != 'PASS':
        raise evidence.InvalidEvidence('fresh full baseline is invalid')
    cases = matrix['cases']
    if not isinstance(cases, list) or len(cases) != len(CASE_KINDS):
        raise evidence.InvalidEvidence('incomplete matrix')
    seen = set()
    for case in cases:
        _object(case, ('kind', 'candidate_id', 'fresh', 'source', 'comparison'))
        kind = case['kind']
        if kind not in CASE_KINDS or kind in seen:
            raise evidence.InvalidEvidence('duplicate or unknown matrix case')
        seen.add(kind)
        case_candidate = _text(case['candidate_id'])
        a = _receipt(case['fresh'], context, stage, case_candidate, policy, rule)
        _receipt(case['source'], context, stage, candidate, policy, rule)
        b = _decision(case['comparison'], context, stage, case_candidate, policy, rule, kind, case['source']['sha256'])
        # These observations must be returned by the trusted validator after it
        # verifies raw evidence, rather than supplied as matrix assertions.
        if a.get('profile') != 'full' or a.get('execution', {}).get('mode') != 'fresh' or b.get('matrix_case') != kind:
            raise evidence.InvalidEvidence('missing verified case provenance')
        if kind in ('affected', 'unaffected') and (not a.get('mutation_sha256') or a.get('mutation_sha256') != b.get('mutation_sha256')):
            raise evidence.InvalidEvidence('mutation is not bound to both executions')
        expected = 'ACCEPT' if kind in ('same-candidate', 'unaffected') else 'REJECT'
        if b.get('decision') != expected:
            raise evidence.InvalidEvidence('incorrect matrix decision')
        for key in ('gates', 'coverage', 'exit_code'):
            if key not in a or key not in b or a[key] != b[key]:
                raise evidence.InvalidEvidence('matrix fresh/comparison mismatch: ' + key)
    return {'valid': True, 'matrix_sha256': evidence.digest(evidence.canonical(matrix)),
            'capability': matrix['capability'], 'stage': stage, 'candidate_id': candidate,
            'policy_digest': policy, 'rule_digest': rule,
            'scope_digest': matrix['scope_digest'], 'command_digest': matrix['command_digest'],
            'selector_digest': matrix['selector_digest']}


def _report(ref, context, identity, role):
    _, data = _file(ref, context)
    report = evidence.strict_json(data.decode('utf-8'))
    _object(report, ('schema', 'role', 'agent_id', 'verdict', 'capability', 'stage',
                     'candidate_id', 'policy_digest', 'rule_digest', 'scope_digest', 'command_digest',
                     'selector_digest', 'matrix_sha256'))
    if type(report['schema']) is not int or report['schema'] != 1 or report['role'] != role or report['verdict'] != 'PASS':
        raise evidence.InvalidEvidence('independent report is not a PASS')
    for field in ('capability', 'stage', 'candidate_id', 'policy_digest', 'rule_digest', 'scope_digest', 'command_digest', 'selector_digest', 'matrix_sha256'):
        if report[field] != identity[field]:
            raise evidence.InvalidEvidence('independent report binding mismatch: ' + field)
    _text(report['agent_id'])
    return report


def activate_qualification(record, context):
    _object(record, ('schema', 'matrix', 'implementation_agent', 'review', 'qa', 'parent_acceptance'))
    if type(record['schema']) is not int or record['schema'] != 1:
        raise evidence.InvalidEvidence('unsupported activation schema')
    _, matrix_data = _file(record['matrix'], context)
    matrix = evidence.strict_json(matrix_data.decode('utf-8'))
    identity = check_qualification(matrix, context)
    review = _report(record['review'], context, identity, 'Code Review')
    qa = _report(record['qa'], context, identity, 'Basic QA')
    if len({_text(record['implementation_agent']), review['agent_id'], qa['agent_id']}) != 3:
        raise evidence.InvalidEvidence('review and QA must be independent')
    acceptance = _report(record['parent_acceptance'], context, identity, 'Parent')
    if acceptance['agent_id'] in (record['implementation_agent'], review['agent_id'], qa['agent_id']):
        raise evidence.InvalidEvidence('parent acceptance identity conflict')
    # Store the exact input and all report hashes; write exclusively and fsync.
    import os
    store = Path(context['store']).resolve(strict=True)
    ledger = store / 'qualifications'
    ledger.mkdir(exist_ok=True)
    if ledger.is_symlink() or not ledger.is_dir():
        raise evidence.InvalidEvidence('invalid qualification ledger')
    sealed = {'schema': 1, 'identity': identity, 'activation': record}
    data = evidence.canonical(sealed)
    target = ledger / (evidence.digest(data) + '.json')
    import tempfile
    temporary = None
    try:
        fd, temporary = tempfile.mkstemp(prefix='.activation-', dir=str(ledger))
        with os.fdopen(fd, 'wb') as out:
            out.write(data)
            out.flush()
            os.fsync(out.fileno())
            os.fchmod(out.fileno(), 0o444)
        os.link(temporary, target)
        os.unlink(temporary)
        temporary = None
        fd = os.open(str(ledger), os.O_RDONLY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
    except OSError as exc:
        raise evidence.InvalidEvidence('cannot append qualification record') from exc
    finally:
        if temporary is not None:
            os.unlink(temporary)
    return {'valid': True, 'record': str(target), 'sha256': evidence.digest(data)}
