"""Fixed stage catalog and provisional, fail-closed execution adapters."""
from .evidence import InvalidEvidence

import re
import ast
import hashlib
import zipfile
import json
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

PARENTS = {
    'contracts': (), 'dependencies': (), 'jvm': (),
    'ios-native': ('dependencies',), 'android-build': (),
    'android-static': ('android-build',), 'ios-build': ('dependencies',),
    'ios-static': ('ios-build',), 'ios-xctest': ('ios-build',),
    'ac05-harness': (), 'ac05-prepare': ('ios-build',),
    'ac05-observe': ('ac05-prepare', 'ac05-harness'),
    'android-instrumentation': ('android-build',),
    'android-installed': ('android-build',), 'android-offline': ('android-build',),
}
CONTRACT_PREFLIGHT = ('import sys,json,os; sys.path.insert(0,"scripts"); '
                      'import jsonschema,referencing,jsonschema_specifications,rpds,attrs,zoneinfo; '
                      'zoneinfo.ZoneInfo("Asia/Seoul"); '
                      'tz=next((os.path.realpath(os.path.join(p,"Asia/Seoul")) for p in zoneinfo.TZPATH '
                      'if os.path.isfile(os.path.join(p,"Asia/Seoul"))),None); '
                      'd={m.__name__:m.__file__ for m in '
                      '(jsonschema,referencing,jsonschema_specifications,rpds,attrs)}; '
                      'd["timezone"]=tz; print(json.dumps(d))')

_ANDROID_RUNTIME = frozenset(('android-instrumentation', 'android-installed', 'android-offline'))


def profile(name):
    if name not in ('local', 'full'):
        raise InvalidEvidence('unknown profile: ' + name)
    return [stage for stage in PARENTS if name == 'full' or stage not in _ANDROID_RUNTIME]


def missing_parents(stage, parents):
    if stage not in PARENTS:
        raise InvalidEvidence('unknown stage: ' + stage)
    return [parent for parent in PARENTS[stage] if parent not in parents]

# Commands are a reviewable inventory, not executable authority: several legacy
# scripts use shared output paths or implicit devices and need adapter changes.
# Placeholders describe required explicit inputs rather than shell substitutions.
STAGE_COMMANDS = {
    'contracts': (
        ('python3', 'scripts/verify-contracts.py'),
        ('git', 'diff', '--check'),
    ),
    'dependencies': (
        ('bash', 'scripts/setup-sqlcipher-ios.sh'),
        ('bash', 'scripts/test_setup_sqlcipher.sh'),
        ('bash', 'scripts/check-license-pin.sh'),
    ),
    'jvm': (('./gradlew', '--no-daemon', '--rerun-tasks', ':composeApp:testDebugUnitTest'),),
    'ios-native': (('./gradlew', '--no-daemon', '--rerun-tasks', ':composeApp:iosX64Test'),),
    'android-build': (('./gradlew', '--no-daemon', ':composeApp:assembleDebug',
                       ':composeApp:assembleRelease', ':composeApp:assembleDebugAndroidTest',
                       ':composeApp:lintDebug'),),
    'android-static': (
        ('bash', 'scripts/check-backup-rules.sh'),
        ('bash', 'scripts/check-network-capability.sh', 'android-manifest'),
        ('bash', 'scripts/check-network-capability.sh', 'sources'),
        ('bash', 'scripts/check-network-capability.sh', 'release-apk'),
    ),
    'ios-build': (
        ('./gradlew', '--no-daemon', ':composeApp:linkDebugFrameworkIosX64'),
        ('xcodebuild', '-project', 'iosApp/iosApp.xcodeproj', '-scheme', 'iosApp',
         '-destination', 'platform=iOS Simulator,id={sim}', '-derivedDataPath', '{derived}', 'build'),
        ('xcodebuild', '-project', 'iosApp/iosApp.xcodeproj', '-scheme', 'iosApp',
         '-destination', 'platform=iOS Simulator,id={sim}', '-derivedDataPath', '{derived}', 'build-for-testing'),
        ('xcodebuild', '-project', 'iosApp/iosApp.xcodeproj', '-scheme', 'iosApp',
         '-configuration', 'Release', '-destination', 'platform=iOS Simulator,id={sim}',
         '-derivedDataPath', '{release_derived}', 'build'),
    ),
    'ios-static': (
        ('/usr/libexec/PlistBuddy', '-c', 'Print :CADisableMinimumFrameDurationOnPhone', '{app}/Info.plist'),
        ('bash', 'scripts/check-network-capability.sh', 'ios-linkage'),
        ('bash', 'scripts/check-network-capability.sh', 'ios-symbols'),
        ('bash', 'scripts/check-network-capability.sh', 'ios-release', '{sim}'),
    ),
    'ios-xctest': (
        ('xcodebuild', '-xctestrun', '{xctestrun}', '-destination', 'platform=iOS Simulator,id={sim}',
         '-resultBundlePath', '{xcresult}', '-skip-testing:iosAppTests/NetworkControlHostedTests',
         'test-without-building'),
    ),
    'ac05-harness': (('python3', '-I', 'scripts/test_ac05_harness.py'),),
    'ac05-prepare': (('python3', '-I', 'scripts/ios_ac05_session.py', 'prepare', '--no-build',
                       '--context', '{context}', '--sim', '{sim}'),),
    'ac05-observe': (('python3', '-I', 'scripts/ios_ac05_session.py', 'run', '--context', '{context}',
                       '--sim', '{sim}', '--pid-preflight', '--wait-ready', '{wait_seconds}'),),
    'android-instrumentation': (('./gradlew', '--no-daemon', '--rerun-tasks',
                                  ':composeApp:connectedDebugAndroidTest'),),
    'android-installed': (
        ('{adb}', '-s', '{serial}', 'install', '-r', '{app_apk}'),
        ('python3', '-I', 'scripts/android_installed_flow.py', '--serial', '{serial}', '--evidence-dir', '{output}'),
    ),
    'android-offline': (
        ('{adb}', '-s', '{serial}', 'install', '-r', '{app_apk}'),
        ('python3', '-I', 'scripts/android_installed_flow.py', '--offline', '--serial', '{serial}', '--evidence-dir',
         '{output}', 'restart', 'delete'),
    ),
}

REQUIRED_SUITES = {
    'jvm': ('SqlStateCodecPlanTest', 'CareEngineRevisionTest', 'MedicationFlowHydrationTest',
            'MedicationFlowStorageStateTest', 'InMemoryCareStoreContractTest', 'StorageOwnershipTest'),
    'ios-native': ('IosSqlCareStoreContractTest', 'IosSqlNativeSuiteTest', 'IosStoreFileSecurityTest',
                   'IosBackupExclusionTest', 'SqlStateCodecPlanTest', 'IosStorageOwnerLifecycleTest',
                   'StorageOwnershipTest'),
    'android-instrumentation': ('AndroidSqlNativeSuiteTest', 'SqlCareStoreContractTest',
                                'PersistenceSecurityTest', 'AccessibilityTreeTest',
                                'AndroidStorageOwnerLifecycleTest'),
}


_CLOCK_READ = re.compile(r'Clock\.System|System\.currentTimeMillis|NSDate\(|TimeZone\.currentSystemDefault')


def _clock_gate(root):
    source = root / 'composeApp/src/commonMain'
    if not source.is_dir():
        return {'name': 'clock-adapter', 'status': 'BLOCKED', 'reason': 'commonMain missing'}
    matches = []
    files_seen = 0
    try:
        for path in sorted(source.rglob('*')):
            if path.is_symlink():
                return {'name': 'clock-adapter', 'status': 'BLOCKED', 'reason': 'symlink in source tree'}
            if path.is_file():
                files_seen += 1
                for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
                    if _CLOCK_READ.search(line):
                        matches.append(f'{path.relative_to(root)}:{number}')
    except (OSError, UnicodeError) as exc:
        return {'name': 'clock-adapter', 'status': 'BLOCKED', 'reason': str(exc)}
    if not files_seen:
        return {'name': 'clock-adapter', 'status': 'BLOCKED', 'reason': 'commonMain has no files'}
    return {'name': 'clock-adapter', 'status': 'FAIL' if matches else 'PASS', 'matches': matches}


def inspect_unittest_report(log, exit_code, source=None):
    """Extract a successful verbose unittest run without claiming discovery closure."""
    log = Path(log)
    if type(exit_code) is not int or exit_code != 0 or log.is_symlink() or not log.is_file():
        raise InvalidEvidence('unittest execution did not complete successfully')
    try:
        header = re.compile(r'^([A-Za-z_][A-Za-z0-9_]*) \((__main__\.[A-Za-z0-9_.]+)\) \.\.\. (.*)$')
        summary = re.compile(r'^Ran ([0-9]+) tests? in [0-9.]+s$')
        ids, counts = [], []
        inline_ok = standalone_ok = final_ok = 0
        failed = False
        with log.open(encoding='utf-8') as stream:
            for raw_line in stream:
                line = raw_line.rstrip('\r\n')
                match = header.fullmatch(line)
                if match:
                    name, identity, rest = match.groups()
                    if not identity.endswith('.' + name):
                        raise InvalidEvidence('unittest identity contradiction')
                    ids.append(identity)
                    inline_ok += rest == 'ok'
                count = summary.fullmatch(line)
                if count:
                    counts.append(int(count.group(1)))
                standalone_ok += line == 'ok'
                final_ok += line == 'OK'
                failed = failed or line.startswith(('FAILED (', 'OK (skipped='))
        if len(counts) != 1 or not counts[0] or counts[0] != len(ids) or len(set(ids)) != len(ids):
            raise InvalidEvidence('unittest count or identity mismatch')
        if inline_ok + standalone_ok != len(ids) or final_ok != 1 or failed:
            raise InvalidEvidence('unittest incomplete, failed or skipped')
        if source is not None:
            source = Path(source)
            if source.is_symlink() or not source.is_file():
                raise InvalidEvidence('invalid unittest source')
            tree = ast.parse(source.read_text(encoding='utf-8'))
            expected = []
            for cls in (node for node in tree.body if isinstance(node, ast.ClassDef)):
                direct = [node for node in cls.body if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name.startswith('test_')]
                nested = [node for node in ast.walk(cls) if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name.startswith('test_')]
                if not direct and not nested:
                    continue
                if len(direct) != len(nested) or len(cls.bases) != 1 or not isinstance(cls.bases[0], ast.Attribute) or not isinstance(cls.bases[0].value, ast.Name) or cls.bases[0].value.id != 'unittest' or cls.bases[0].attr != 'TestCase':
                    raise InvalidEvidence('unrecognized unittest discovery shape')
                expected.extend('__main__.' + cls.name + '.' + test.name for test in direct)
            if not expected or len(expected) != len(set(expected)) or set(expected) != set(ids):
                raise InvalidEvidence('unittest source discovery mismatch')
        return {'test_ids': sorted(ids), 'total': len(ids), 'skipped': 0}
    except (OSError, UnicodeError, ValueError, SyntaxError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid unittest report') from exc


def inspect_contract_python(log):
    """Identify selected package directories; these are not full closure."""
    from .evidence import fingerprint_roots, strict_json, read_metadata
    try:
        path = Path(log)
        if path.is_symlink() or not path.is_file():
            raise InvalidEvidence('invalid Python preflight log')
        doc = strict_json(read_metadata(path).decode('utf-8'))
        names = {'jsonschema', 'referencing', 'jsonschema_specifications', 'rpds', 'attrs', 'timezone'}
        if not isinstance(doc, dict) or set(doc) != names:
            raise InvalidEvidence('incomplete Python package inventory')
        roots = {}
        for name, value in doc.items():
            if not isinstance(value, str) or not Path(value).is_absolute():
                raise InvalidEvidence('invalid Python module path')
            module = Path(value).resolve(strict=True)
            if not module.is_file():
                raise InvalidEvidence('Python module unavailable')
            roots[name] = str(module if name == 'timezone' else module.parent)
        return roots, fingerprint_roots(roots)
    except (OSError, UnicodeError, ValueError, TypeError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid Python package inventory') from exc


def inspect_contract_report(root, log, exit_code):
    """Bind the contracts summary to the frozen fixture inventory."""
    root, log = Path(root), Path(log)
    if type(exit_code) is not int or log.is_symlink() or not log.is_file():
        raise InvalidEvidence('invalid contract report')
    try:
        pattern = re.compile(r'schemas=([0-9]+) valid=([0-9]+) invalid=([0-9]+) failures=([0-9]+)')
        summary = None
        failure_lines = 0
        with log.open(encoding='utf-8') as source:
            for raw_line in source:
                line = raw_line.rstrip('\r\n')
                match = pattern.fullmatch(line)
                if match:
                    if summary is not None:
                        raise InvalidEvidence('duplicate contracts summary')
                    summary = tuple(map(int, match.groups()))
                failure_lines += line.startswith('FAIL: ')
        if summary is None:
            raise InvalidEvidence('missing contracts summary')
        schemas, valid, invalid, failures = summary
        contract_root = root / 'contracts'
        schema_paths = sorted(contract_root.rglob('*.schema.json'))
        fixture_root = contract_root / 'mvp-v1' / 'fixtures'
        fixture_paths = {kind: sorted((fixture_root / kind).glob('*.json')) for kind in ('valid', 'invalid')}
        expected = [len(schema_paths), len(fixture_paths['valid']), len(fixture_paths['invalid'])]
        if [schemas, valid, invalid] != expected or not valid or not invalid:
            raise InvalidEvidence('contract inventory count mismatch')
        if failures != failure_lines or (failures == 0) != (exit_code == 0) or exit_code not in (0, 1):
            raise InvalidEvidence('contract result contradiction')
        return {'schemas': schemas, 'valid': valid, 'invalid': invalid, 'failures': failures,
                'fixture_ids': sorted(kind + '/' + path.name for kind, paths in fixture_paths.items() for path in paths),
                'schema_ids': sorted(path.relative_to(root).as_posix() for path in schema_paths)}
    except (OSError, UnicodeError, ValueError) as exc:
        if isinstance(exc, InvalidEvidence):
            raise
        raise InvalidEvidence('invalid contract report') from exc


def inspect_junit(paths, required_suites):
    """Recompute test identity and counts from raw XML; never confer acceptance."""
    if not paths:
        raise InvalidEvidence('no test results')
    ids, suites = set(), set()
    total = skipped = failures = errors = 0
    try:
        for path in paths:
            path = Path(path)
            if path.is_symlink() or not path.is_file():
                raise InvalidEvidence('invalid test result path')
            tree = ET.parse(path).getroot()
            if tree.tag != 'testsuite' or not tree.attrib.get('name'):
                raise InvalidEvidence('invalid testsuite')
            cases = tree.findall('testcase')
            declared = {}
            for field in ('tests', 'skipped', 'failures', 'errors'):
                value = tree.attrib.get(field)
                if value is None or not re.fullmatch(r'[0-9]+', value):
                    raise InvalidEvidence('invalid test count')
                declared[field] = int(value)
            actual = {'tests': len(cases), 'skipped': 0, 'failures': 0, 'errors': 0}
            suites.add(tree.attrib['name'].split('.')[-1])
            for case in cases:
                classname, name = case.attrib.get('classname'), case.attrib.get('name')
                if not classname or not name:
                    raise InvalidEvidence('missing testcase identity')
                identity = classname + '#' + name
                if identity in ids:
                    raise InvalidEvidence('duplicate testcase identity')
                ids.add(identity)
                suites.add(classname.split('.')[-1])
                outcomes = []
                for field, tag in (('skipped', 'skipped'), ('failures', 'failure'), ('errors', 'error')):
                    count = len(case.findall(tag))
                    if count > 1:
                        raise InvalidEvidence('duplicate testcase outcome')
                    if count:
                        outcomes.append(field)
                if len(outcomes) > 1:
                    raise InvalidEvidence('conflicting testcase outcomes')
                for outcome in outcomes:
                    actual[outcome] += 1
            if declared != actual:
                raise InvalidEvidence('test count mismatch')
            total += actual['tests']
            skipped += actual['skipped']
            failures += actual['failures']
            errors += actual['errors']
    except (OSError, ET.ParseError) as exc:
        raise InvalidEvidence('invalid test results') from exc
    return {'test_ids': sorted(ids), 'total': total, 'skipped': skipped,
            'failures': failures, 'errors': errors,
            'missing_suites': sorted(set(required_suites) - suites)}


def execute(spec, context, parents):
    """Execute safe host gates through the caller's owned process runner.

    Gate results are provisional: snapshot provenance, input closure and raw
    receipt validation must be established by the integration layer before any
    stage can be accepted. Native adapters remain blocked until their explicit
    artifact and device contracts are implemented.
    """
    if spec not in PARENTS:
        raise InvalidEvidence('unknown stage: ' + str(spec))
    missing = missing_parents(spec, parents)
    result = {'status': 'NOT_RUN' if missing else 'BLOCKED',
              'reason': ('missing explicit parents: ' + ', '.join(missing)) if missing else
                        'isolated executor and raw evidence validation are not implemented',
              'gates': [], 'artifacts': [], 'commands': [], 'cleanup': 'not started'}
    if missing or spec not in ('contracts', 'dependencies', 'ac05-harness', 'jvm', 'android-build', 'ios-build', 'android-installed', 'android-offline', 'ac05-prepare'):
        return result
    runner = context.get('run_command')
    root_value, attempt_value = context.get('root'), context.get('attempt_dir')
    if not callable(runner) or not root_value or not attempt_value:
        result['reason'] = 'root, attempt_dir and owned run_command callback required'
        return result
    root, attempt = Path(root_value).resolve(), Path(attempt_value).resolve()
    if not root.is_dir() or not attempt.is_dir():
        result['reason'] = 'root and attempt_dir must exist'
        return result

    def run_gate(name, argv, cwd):
        log = attempt / (name + '.log')
        if log.exists() or log.is_symlink():
            result['gates'].append({'name': name, 'status': 'BLOCKED', 'reason': 'log already exists'})
            return
        try:
            outcome = runner(list(argv), str(cwd), str(log))
            if not isinstance(outcome, dict) or type(outcome.get('exit_code')) is not int:
                raise ValueError('runner did not return an integer exit_code')
            rc = outcome['exit_code']
            if not log.is_file() or log.is_symlink():
                raise ValueError('runner did not preserve a regular log file')
            result['commands'].append({'argv': list(argv), 'cwd': str(cwd), 'log': str(log),
                                       'exit_code': rc, 'timeout': outcome.get('timeout'),
                                       'cleanup': outcome.get('cleanup'), 'status_path': outcome.get('status_path'),
                                       'pid': outcome.get('pid'), 'pid_birth_identity': outcome.get('pid_birth_identity'),
                                       'process_provenance_complete': outcome.get('process_provenance_complete', False),
                                       'started_at': outcome.get('started_at'), 'ended_at': outcome.get('ended_at'),
                                       'duration_seconds': outcome.get('duration_seconds')})
            if outcome.get('cleanup') is not True or outcome.get('timeout') is not False:
                status, reason = 'BLOCKED', 'timeout or resource cleanup not verified'
            elif rc == 0:
                status, reason = 'PASS', None
            else:
                # A process failure alone cannot distinguish test failure from environment/tool error.
                status, reason = 'BLOCKED', 'nonzero exit; failure origin unclassified'
            result['gates'].append({'name': name, 'status': status, 'reason': reason,
                                    'exit_code': rc, 'log': str(log)})
        except (OSError, ValueError) as exc:
            result['gates'].append({'name': name, 'status': 'BLOCKED', 'reason': str(exc)})

    if spec == 'contracts':
        run_gate('contracts-preflight', ['python3', '-c', CONTRACT_PREFLIGHT], root)
        preflight = result['gates'][-1]
        dependency_roots = dependency_before = None
        if preflight['status'] == 'PASS':
            try:
                dependency_roots, dependency_before = inspect_contract_python(preflight['log'])
            except InvalidEvidence as exc:
                preflight['status'] = 'BLOCKED'
                preflight['reason'] = 'Python package fingerprint unavailable: ' + str(exc)
        if preflight['status'] != 'PASS':
            preflight['status'] = 'BLOCKED'
            if not preflight.get('reason') or not preflight['reason'].startswith('Python package fingerprint unavailable:'):
                preflight['reason'] = 'required Python dependency or timezone data unavailable'
            result['gates'].append({'name': 'contract-fixtures', 'status': 'NOT_RUN',
                                    'reason': 'preflight did not succeed'})
        else:
            run_gate('contract-fixtures', STAGE_COMMANDS[spec][0], root)
            command = result['commands'][-1] if result['commands'] else None
            if command and command['cleanup'] is True and command['timeout'] is False:
                try:
                    report = inspect_contract_report(root, command['log'], command['exit_code'])
                    result['gates'].append({'name': 'contract-raw-results',
                                            'status': 'FAIL' if report['failures'] else 'PASS', **report})
                except InvalidEvidence as exc:
                    result['gates'].append({'name': 'contract-raw-results', 'status': 'BLOCKED',
                                            'reason': str(exc)})
            try:
                from .evidence import verify_roots
                dependency_after = verify_roots(dependency_roots, dependency_before)
                result['python_dependencies'] = {'before': dependency_before, 'after': dependency_after,
                                                 'closure_complete': False}
            except InvalidEvidence as exc:
                result['python_dependencies'] = {'before': dependency_before, 'after': None,
                                                 'closure_complete': False, 'error': str(exc)}
                result['gates'].append({'name': 'contract-python-recheck', 'status': 'BLOCKED',
                                        'reason': str(exc)})
        result['gates'].append(_clock_gate(root))
        git_root = context.get('git_root')
        if git_root and Path(git_root).resolve().is_dir():
            run_gate('git-diff-check', STAGE_COMMANDS[spec][1], Path(git_root).resolve())
        elif context.get('capture_git_diff_check_exit') == 0:
            result['gates'].append({'name': 'git-diff-check', 'status': 'PASS',
                                    'reason': 'original workspace checked before and after capture'})
        else:
            result['gates'].append({'name': 'git-diff-check', 'status': 'BLOCKED',
                                    'reason': 'original candidate diff-check evidence required'})
    elif spec == 'dependencies':
        archive = Path(context.get('sqlcipher_archive', ''))
        if context.get('isolated_snapshot') is not True or not archive.is_absolute() or archive.is_symlink() or not archive.is_file():
            result['reason'] = 'explicit regular SQLCipher archive and isolated snapshot required'
            return result
        pin = '99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98'
        h = hashlib.sha256()
        with archive.open('rb') as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b''):
                h.update(chunk)
        if h.hexdigest() != pin:
            result['reason'] = 'SQLCipher archive hash mismatch'
            return result
        cache = root / 'build' / 'third-party'
        if (root / 'build').is_symlink() or cache.exists() or cache.is_symlink():
            result['reason'] = 'fresh snapshot dependency output required'
            return result
        cache.mkdir()
        copied = cache / 'SQLCipher.swift-4.10.0.tar.gz'
        with archive.open('rb') as source, copied.open('xb') as destination:
            shutil.copyfileobj(source, destination)
        copied_hash = hashlib.sha256(copied.read_bytes()).hexdigest()
        if copied_hash != pin:
            result['reason'] = 'SQLCipher archive changed during copy'
            return result
        for name, command in zip(('sqlcipher-setup', 'sqlcipher-tamper-controls', 'license-pin'), STAGE_COMMANDS[spec]):
            run_gate(name, command, root)
            if result['gates'][-1]['status'] != 'PASS':
                break
        result['artifacts'].append(str(copied))
    elif spec == 'ac05-harness':
        run_gate('ac05-harness', STAGE_COMMANDS[spec][0], root)
        if result['commands']:
            command = result['commands'][-1]
            if command['cleanup'] is True and command['timeout'] is False:
                try:
                    report = inspect_unittest_report(command['log'], command['exit_code'], root / 'scripts/test_ac05_harness.py')
                    result['gates'].append({'name': 'ac05-harness-raw', 'status': 'PASS', **report})
                except InvalidEvidence as exc:
                    result['gates'].append({'name': 'ac05-harness-raw', 'status': 'BLOCKED',
                                            'reason': str(exc)})
    elif spec == 'jvm':
        if context.get('isolated_snapshot') is not True:
            result['reason'] = 'jvm requires a verified isolated_snapshot'
            return result
        tests = root / 'composeApp/build/test-results/testDebugUnitTest'
        # Never follow an attacker-controlled output symlink while clearing stale XML.
        if any(p.is_symlink() for p in (root / 'composeApp', root / 'composeApp/build',
                                        root / 'composeApp/build/test-results', tests)):
            result['gates'].append({'name': 'jvm-results', 'status': 'BLOCKED',
                                    'reason': 'symlink in results path'})
        else:
            try:
                if tests.exists():
                    shutil.rmtree(tests)
                run_gate('jvm-tests', STAGE_COMMANDS[spec][0], root)
                command = result['commands'][-1] if result['commands'] else None
                if command and command['cleanup'] is True and command['timeout'] is False:
                    xmls = sorted(tests.glob('*.xml'))
                    report = inspect_junit(xmls, REQUIRED_SUITES[spec])
                    status = 'PASS' if report['total'] and not report['skipped'] and not report['failures'] and not report['errors'] and not report['missing_suites'] else 'FAIL'
                    result['gates'].append({'name': 'jvm-results', 'status': status, **report})
                    result['artifacts'].extend(str(path) for path in xmls)
            except (OSError, ValueError, KeyError, ET.ParseError) as exc:
                result['gates'].append({'name': 'jvm-results', 'status': 'BLOCKED', 'reason': str(exc)})
    elif spec == 'ac05-prepare':
        sim, ios_context = context.get('sim'), context.get('ios_context')
        if (context.get('isolated_snapshot') is not True or not isinstance(sim, str) or
                not re.fullmatch(r'[A-Za-z0-9-]+', sim) or not ios_context or
                not Path(ios_context).is_absolute() or not Path(ios_context).is_file()):
            result['reason'] = 'verified snapshot, explicit simulator and iOS context required'
            return result
        parent = parents['ios-build']
        artifacts = parent.get('artifacts', {}) if isinstance(parent, dict) else {}
        try:
            with open(ios_context, encoding='utf-8') as source:
                prepared_context = json.load(source)
            if (not isinstance(artifacts, dict) or not isinstance(prepared_context, dict) or
                    not all(isinstance(artifacts.get(k), str) and
                            artifacts[k] == prepared_context.get(k) for k in ('app', 'xctestrun'))):
                raise ValueError('context does not match explicit parent artifacts')
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            result['reason'] = str(exc)
            return result
        run_gate('ac05-prepare', ['python3', '-I', 'scripts/ios_ac05_session.py', 'prepare',
                                  '--no-build', '--sim', sim, '--context', str(ios_context)], root)
    elif spec in ('android-installed', 'android-offline'):
        serial, adb = context.get('serial'), context.get('adb')
        parent = parents['android-build']
        artifacts = parent.get('artifacts', {}) if isinstance(parent, dict) else {}
        apk = artifacts.get('debug_apk') if isinstance(artifacts, dict) else None
        if (context.get('isolated_snapshot') is not True or not isinstance(serial, str) or
                not re.fullmatch(r'[A-Za-z0-9_.:-]+', serial) or not adb or
                not Path(adb).is_absolute() or not Path(adb).is_file() or not apk or
                not Path(apk).is_absolute() or not Path(apk).is_file()):
            result['reason'] = 'verified snapshot, explicit serial, adb and parent debug APK required'
            return result
        run_gate('android-install', [str(adb), '-s', serial, 'install', '-r', str(apk)], root)
        if result['gates'][-1]['status'] == 'PASS':
            argv = ['python3', '-I', 'scripts/android_installed_flow.py', '--adb', str(adb),
                    '--serial', serial, '--expected-apk', str(apk), '--evidence-dir',
                    str(attempt / 'flow')]
            if spec == 'android-offline':
                argv.extend(['--offline', 'restart', 'delete'])
            run_gate('android-flow', argv, root)
    else:
        if context.get('isolated_snapshot') is not True:
            result['reason'] = 'build requires a verified isolated_snapshot'
            return result
        if spec == 'ios-build' and not context.get('sim'):
            result['reason'] = 'explicit simulator UDID required'
            return result
        for index, command in enumerate(STAGE_COMMANDS[spec]):
            values = {'sim': str(context.get('sim', '')),
                      'derived': str(root / 'build/ios-derived'),
                      'release_derived': str(root / 'build/ios-release-derived')}
            argv = [arg.format(**values) for arg in command]
            run_gate(f'{spec}-{index + 1}', argv, root)
            if result['gates'][-1]['status'] != 'PASS':
                break
        if spec == 'android-build' and result['gates'] and all(g['status'] == 'PASS' for g in result['gates']):
            required = ('composeApp/build/outputs/apk/debug/composeApp-debug.apk',
                        'composeApp/build/outputs/apk/release/composeApp-release-unsigned.apk',
                        'composeApp/build/outputs/apk/androidTest/debug/composeApp-debug-androidTest.apk',
                        'composeApp/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml',
                        'composeApp/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml',
                        'composeApp/build/reports/lint-results-debug.xml')
            try:
                paths = [root / name for name in required]
                for path in paths:
                    if any(part.is_symlink() for part in [path, *list(path.parents)[:len(path.relative_to(root).parts)-1]]) or not path.is_file() or path.stat().st_size == 0:
                        raise ValueError('missing or empty artifact: ' + str(path))
                for path in paths[:3]:
                    with zipfile.ZipFile(path) as apk:
                        if 'AndroidManifest.xml' not in apk.namelist() or apk.testzip() is not None:
                            raise ValueError('invalid APK: ' + str(path))
                for path in paths[3:]:
                    ET.parse(path)
                result['gates'].append({'name': 'android-build-artifacts', 'status': 'PASS'})
                result['artifacts'].extend(str(path) for path in paths)
            except (OSError, ValueError, ET.ParseError, zipfile.BadZipFile) as exc:
                result['gates'].append({'name': 'android-build-artifacts', 'status': 'BLOCKED', 'reason': str(exc)})
        # Full resolved dependency and producer provenance remain required for acceptance.
    result['cleanup'] = 'owned by run_command callback'
    if any(gate['status'] == 'FAIL' for gate in result['gates']):
        result['status'], result['reason'] = 'FAIL', 'one or more host gates failed'
    else:
        result['reason'] = 'host gates are provisional; closure and receipt validation are not implemented'
    return result
