#!/usr/bin/env python3
"""Fail-closed evidence contract tests; these do not qualify native stages."""
import json
import pathlib
import tempfile
import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import unittest

from verification import evidence


class EvidenceTests(unittest.TestCase):
    def test_inventory_detects_add_delete_and_mode(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            p = root / 'source'
            p.write_text('one')
            first = evidence.inventory(root)
            p.chmod(0o755)
            self.assertNotEqual(first, evidence.inventory(root))
            p.unlink()
            (root / 'new').write_text('one')
            self.assertNotEqual(first, evidence.inventory(root))

    def test_snapshot_is_read_only_and_detects_source_change(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'source'
            root.mkdir()
            (root / 'script').write_text('original')
            dest = pathlib.Path(d) / 'snapshot'
            manifest = evidence.snapshot(root, dest)
            self.assertEqual((dest / 'script').read_text(), 'original')
            self.assertEqual((dest / 'script').stat().st_mode & 0o222, 0)
            (root / 'script').write_text('changed')
            self.assertNotEqual(manifest, evidence.inventory(root))

    def test_candidate_policy_and_rule_binding_changes_with_source(self):
        entries = [
            {'path': 'harness/01-planning/task/scope.md', 'type': 'file', 'mode': 420, 'sha256': 'a', 'size': 1},
            {'path': 'harness/02-architecture/task/design.md', 'type': 'file', 'mode': 420, 'sha256': 'b', 'size': 1},
        ]
        for name in ('verification/__init__.py', 'verification/evidence.py', 'verification/stages.py',
                     'verification/cli.py', 'verification/supervisor.py', 'verify.py', 'qualify-verification.py'):
            entries.append({'path': 'scripts/' + name, 'type': 'file', 'mode': 420, 'sha256': 'x', 'size': 1})
        first = evidence.candidate_bindings(entries, 'task')
        self.assertIsNotNone(first['policy_digest'])
        self.assertIsNotNone(first['rule_digest'])
        changed = [dict(entry) for entry in entries]
        changed[-1]['sha256'] = 'different'
        self.assertNotEqual(first['rule_digest'], evidence.candidate_bindings(changed, 'task')['rule_digest'])
        self.assertIsNone(evidence.candidate_bindings(entries[:1], 'task')['policy_digest'])

    def test_capture_tracks_untracked_files_and_freezes_bytes(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('untracked')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            self.assertEqual((pathlib.Path(candidate['snapshot']) / 'source').read_text(), 'untracked')
            self.assertIn('source', [entry['path'] for entry in candidate['inventory']])
            path = pathlib.Path(candidate['snapshot']).parent / 'candidate.json'
            self.assertEqual(evidence.validate_candidate(path)['candidate_id'], candidate['candidate_id'])
            (pathlib.Path(candidate['snapshot']) / 'source').chmod(0o644)
            (pathlib.Path(candidate['snapshot']) / 'source').write_text('tampered')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_candidate(path)
            (root / 'source').write_text('changed')
            self.assertNotEqual(candidate['inventory'], evidence.inventory(root, evidence.DEFAULT_EXCLUSIONS))

    def test_candidate_rejects_boolean_git_exit(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('fixture')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            path = pathlib.Path(candidate['snapshot']).parent / 'candidate.json'
            doc = json.loads(path.read_text())
            doc['git_diff_check_exit'] = False
            path.write_bytes(evidence.canonical(doc))
            with self.assertRaisesRegex(evidence.InvalidEvidence, 'invalid candidate state'):
                evidence.validate_candidate(path)

    def test_candidate_rejects_symlinked_metadata_and_diff(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('fixture')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            store = pathlib.Path(candidate['snapshot']).parent
            for name in ('candidate.json', 'git.diff'):
                original = store / name
                saved = store / (name + '.saved')
                original.rename(saved)
                original.symlink_to(saved.name)
                with self.subTest(name=name), self.assertRaises(evidence.InvalidEvidence):
                    evidence.validate_candidate(store / 'candidate.json')
                original.unlink()
                saved.rename(original)

    def test_capture_rejects_staged_whitespace_errors(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('bad trailing space \n')
            subprocess.run(['git', '-C', str(root), 'add', 'source'], check=True)
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.capture(root, root / 'build' / 'verification', 'task')

    def test_duplicate_and_deep_json_rejected(self):
        for data in ('{"a":1,"a":2}', '[' * 34 + '0' + ']' * 34, '{"duration":1e999}'):
            with self.subTest(data=data), self.assertRaises(evidence.InvalidEvidence):
                evidence.strict_json(data)

    def test_metadata_read_is_bounded(self):
        with tempfile.TemporaryDirectory() as d:
            path = pathlib.Path(d) / 'metadata.json'
            path.write_bytes(b' ' * (4 * 1024 * 1024 + 1))
            with self.assertRaisesRegex(evidence.InvalidEvidence, 'metadata too large'):
                evidence.read_metadata(path)

    def test_external_symlink_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'escape').symlink_to('/etc/passwd')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.inventory(root)

    def test_unsealed_or_mutated_receipt_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'receipt.json').write_text(json.dumps({'status': 'PASS'}))
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_receipt(root)
            (root / 'SEALED.json').write_text('{}')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_receipt(root)

    def test_owned_command_preserves_execution_times_without_claiming_pid_birth(self):
        from datetime import datetime
        from verification.cli import Lease, run_command
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            with Lease(root / 'lock') as lease:
                result = run_command([sys.executable, '-c', 'print("ok")'], d, root / 'log', lease)
            self.assertEqual(result['exit_code'], 0)
            self.assertGreater(result['pid'], 0)
            self.assertLessEqual(datetime.fromisoformat(result['started_at']), datetime.fromisoformat(result['ended_at']))
            self.assertGreaterEqual(result['duration_seconds'], 0)
            self.assertFalse(result['process_provenance_complete'])
            self.assertIsNone(result['pid_birth_identity'])

    def test_lease_excludes_other_runner_and_child_timeout_is_blocked(self):
        from verification.cli import Lease, run_command
        with tempfile.TemporaryDirectory() as d:
            lock = pathlib.Path(d) / 'lease'
            with Lease(lock) as lease:
                with self.assertRaises(evidence.InvalidEvidence):
                    with Lease(lock):
                        pass
                result = run_command([sys.executable, '-c', 'import time; time.sleep(30)'], d,
                                     pathlib.Path(d) / 'log', lease, timeout=0.1)
                self.assertTrue(result['timeout'])
                self.assertNotEqual(result['exit_code'], 0)

    def test_lease_survives_executor_sigkill_until_child_exits(self):
        import subprocess
        import time
        from verification.cli import Lease
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            lock, marker_path, log = root / 'lock', root / 'started', root / 'log'
            child = "import pathlib,time; pathlib.Path(%r).write_text('started'); time.sleep(1.0)" % str(marker_path)
            script_dir = str(pathlib.Path(__file__).resolve().parent)
            launcher = ("import sys;sys.path.insert(0,%r);from verification.cli import Lease,run_command;"
                        "lease=Lease(%r);lease.__enter__();run_command([sys.executable,'-c',%r],%r,%r,lease)" %
                        (script_dir, str(lock), child, d, str(log)))
            proc = subprocess.Popen([sys.executable, '-I', '-c', launcher])
            try:
                deadline = time.monotonic() + 5
                while not marker_path.exists() and time.monotonic() < deadline:
                    time.sleep(0.01)
                self.assertTrue(marker_path.exists())
                proc.kill()
                proc.wait(timeout=5)
                with self.assertRaises(evidence.InvalidEvidence):
                    with Lease(lock):
                        pass
                deadline = time.monotonic() + 5
                while True:
                    try:
                        with Lease(lock):
                            break
                    except evidence.InvalidEvidence:
                        if time.monotonic() >= deadline:
                            self.fail('lease did not return after child exit')
                        time.sleep(0.05)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait()

    def test_runner_cleans_up_descendant_after_leader_exits(self):
        from verification.cli import Lease, run_command
        with tempfile.TemporaryDirectory() as d:
            code = "import subprocess,sys; subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(0.5)'])"
            with Lease(pathlib.Path(d) / 'lease') as lease:
                result = run_command([sys.executable, '-c', code], d, pathlib.Path(d) / 'log', lease)
            self.assertFalse(result['cleanup'])

    def test_runner_incomplete_cleanup_cannot_pass_gate(self):
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'composeApp/src/commonMain').mkdir(parents=True)
            (root / 'composeApp/src/commonMain/a.kt').write_text('class A')
            def run(argv, cwd, log):
                pathlib.Path(log).write_text('probe')
                return {'exit_code': 0, 'cleanup': False, 'timeout': False}
            result = stages.execute('ac05-harness', {'root': d, 'attempt_dir': d, 'run_command': run}, {})
            self.assertEqual(result['gates'][0]['status'], 'BLOCKED')

    def test_legacy_evaluate_rejects_duplicate_marks_without_overwrite(self):
        import ios_ac05_session as session
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            marks = root / 'marks.json'
            marks.write_text('{"controls":[],"controls":[]}')
            verdict = root / 'verdict.json'
            verdict.write_text('original')
            args = SimpleNamespace(marks=str(marks), session=d, flow=None,
                                   evidence_dir=str(root / 'derived'), audit_exit=0, identity_bad=False)
            self.assertEqual(session.cmd_evaluate(args), 3)
            self.assertEqual(verdict.read_text(), 'original')

    def test_wrong_typed_final_is_rejected_before_judgement(self):
        import ios_ac05_session as session
        with tempfile.TemporaryDirectory() as d:
            path = pathlib.Path(d) / 'FINAL.json'
            for value in ({'stats': ['not an object']}, {'started_epoch': 'yesterday'}, {'capture_lines': True}):
                path.write_text(json.dumps(value))
                self.assertIsNone(session.read_final(str(path)))

    def test_delayed_final_waits_for_an_actual_parse_failure(self):
        import ios_ac05_session as session
        import threading
        from unittest import mock
        with tempfile.TemporaryDirectory() as d:
            final = pathlib.Path(d) / 'FINAL.json'
            final.write_text('{')
            observed = threading.Event()
            real_read = session.read_final
            def read(path):
                value = real_read(path)
                if value is None:
                    observed.set()
                return value
            def writer():
                if observed.wait(2):
                    final.write_text('{"complete":true}')
            worker = threading.Thread(target=writer)
            worker.start()
            with mock.patch.object(session, 'read_final', side_effect=read):
                result = session.wait_for_final(d, timeout=2, poll_s=0.01)
            worker.join()
            self.assertTrue(observed.is_set())
            self.assertEqual(result, {'complete': True})
            self.assertEqual(json.loads(final.read_text()), result)

    def test_final_duplicate_or_deep_metadata_is_incomplete(self):
        import ios_ac05_session as session
        with tempfile.TemporaryDirectory() as d:
            path = pathlib.Path(d) / 'FINAL.json'
            for value in ('{"result":1,"result":2}', '{"nested":' + '[' * 40 + '0' + ']' * 40 + '}'):
                path.write_text(value)
                self.assertIsNone(session.read_final(str(path)))

    def test_android_build_collects_exact_nonempty_artifacts(self):
        import zipfile
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            def runner(argv, cwd, log):
                pathlib.Path(log).write_text('ok')
                apks = ('composeApp/build/outputs/apk/debug/composeApp-debug.apk', 'composeApp/build/outputs/apk/release/composeApp-release-unsigned.apk', 'composeApp/build/outputs/apk/androidTest/debug/composeApp-debug-androidTest.apk')
                for rel in apks:
                    path = root / rel
                    path.parent.mkdir(parents=True, exist_ok=True)
                    with zipfile.ZipFile(path, 'w') as apk:
                        apk.writestr('AndroidManifest.xml', b'fixture')
                for rel in ('composeApp/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml', 'composeApp/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml', 'composeApp/build/reports/lint-results-debug.xml'):
                    path = root / rel
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text('<root/>')
                return {'exit_code': 0, 'timeout': False, 'cleanup': True}
            result = stages.execute('android-build', {'root': d, 'attempt_dir': d, 'isolated_snapshot': True, 'run_command': runner}, {})
            self.assertEqual(result['status'], 'BLOCKED')
            self.assertEqual(len(result['artifacts']), 6)

    def test_android_build_does_not_accept_missing_test_apk(self):
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            def runner(argv, cwd, log):
                pathlib.Path(log).write_text('build returned 0')
                for rel in ('composeApp/build/outputs/apk/debug/composeApp-debug.apk', 'composeApp/build/outputs/apk/release/composeApp-release-unsigned.apk'):
                    path = root / rel
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_bytes(b'apk')
                return {'exit_code': 0, 'timeout': False, 'cleanup': True}
            result = stages.execute('android-build', {'root': d, 'attempt_dir': d, 'isolated_snapshot': True, 'run_command': runner}, {})
            self.assertEqual(result['status'], 'BLOCKED')
            self.assertTrue(any(g['name'] == 'android-build-artifacts' and g['status'] == 'BLOCKED' for g in result['gates']))

    def test_dependencies_refuses_wrong_archive_before_running_commands(self):
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'build').mkdir()
            archive = root / 'wrong.tar.gz'
            archive.write_bytes(b'wrong')
            commands = []
            context = {'root': d, 'attempt_dir': d, 'isolated_snapshot': True,
                       'sqlcipher_archive': str(archive), 'run_command': lambda *args: commands.append(args)}
            result = stages.execute('dependencies', context, {})
            self.assertEqual(result['status'], 'BLOCKED')
            self.assertIn('archive hash', result['reason'])
            self.assertEqual(commands, [])

    def test_native_stage_needs_explicit_parents(self):
        from verification.stages import missing_parents
        self.assertEqual(missing_parents('ios-native', {}), ['dependencies'])
        self.assertEqual(missing_parents('android-offline', {}), ['android-build'])
        with self.assertRaises(evidence.InvalidEvidence):
            missing_parents('unknown', {})

    def test_plan_profiles_keep_android_runtime_required_only_in_full(self):
        from verification.stages import profile
        self.assertIn('android-offline', profile('full'))
        self.assertNotIn('android-offline', profile('local'))
        self.assertIn('ac05-observe', profile('local'))

    def test_cli_missing_parent_is_blocked_without_executing(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('fixture')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            candidate_path = pathlib.Path(candidate['snapshot']).parent / 'candidate.json'
            runner = pathlib.Path(__file__).parent / 'verify.py'
            result = subprocess.run([sys.executable, '-I', str(runner), 'run', 'ios-native',
                                     '--candidate', str(candidate_path), '--attempt', '1'],
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 3, result.stderr)
            self.assertIn('dependencies', result.stdout)

    def test_legacy_index_never_becomes_pass(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            report = root / 'report.md'
            report.write_text('PASS')
            index = evidence.import_legacy(report, root / 'store')
            self.assertEqual(index['classification'], 'LEGACY_REFERENCE')
            self.assertEqual(report.read_text(), 'PASS')
            self.assertFalse(index['acceptable'])

    def test_reuse_rejection_is_bound_and_cannot_be_promoted(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            (root / 'source').write_text('fixture')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            path = pathlib.Path(candidate['snapshot']).parent / 'candidate.json'
            context = {'candidate_path': str(path), 'candidate_id': candidate['candidate_id'],
                       'stage': 'contracts', 'policy_digest': 'policy', 'rule_digest': 'rules'}
            result = evidence.decide_reuse('contracts', candidate, pathlib.Path(d) / 'missing', context)
            self.assertEqual(result['decision'], 'REJECT')
            self.assertFalse(result['executed'])
            self.assertEqual(result['reason'], 'SOURCE_INVALID')

    def test_dependency_roots_recheck_bytes_paths_and_modes_without_claiming_closure(self):
        from verification.evidence import fingerprint_roots, verify_roots
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'library').write_bytes(b'one')
            roots = {'sdk': str(root)}
            before = fingerprint_roots(roots)
            self.assertFalse(before['closure_complete'])
            self.assertEqual(verify_roots(roots, before), before)
            (root / 'library').write_bytes(b'two')
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)
            (root / 'library').write_bytes(b'one')
            (root / 'new').write_text('extra')
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)
            (root / 'new').unlink()
            (root / '__pycache__').mkdir()
            (root / '__pycache__' / 'cached').write_text('bytecode')
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)
            (root / '__pycache__' / 'cached').unlink()
            (root / '__pycache__').rmdir()
            (root / 'library').chmod(0o755)
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)

    def test_dependency_roots_reject_missing_and_symlink_roots(self):
        from verification.evidence import fingerprint_roots
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'file').write_bytes(b'a')
            (root / 'link').symlink_to('file')
            for path in (root / 'link', root / 'missing'):
                with self.subTest(path=path), self.assertRaises(evidence.InvalidEvidence):
                    fingerprint_roots({'dependency': str(path)})

    def test_unittest_raw_results_reject_duplicate_and_skips(self):
        from verification.stages import inspect_unittest_report
        with tempfile.TemporaryDirectory() as d:
            log = pathlib.Path(d) / 'test.log'
            first = 'test_a (__main__.Suite.test_a) ... ok\n'
            second = 'test_b (__main__.Suite.test_b) ... warning\nok\n'
            log.write_text(first + second + 'Ran 2 tests in 0.001s\n\nOK\n')
            result = inspect_unittest_report(log, 0)
            self.assertEqual(result['test_ids'], ['__main__.Suite.test_a', '__main__.Suite.test_b'])
            for content in (first + first + 'Ran 2 tests in 0.001s\nOK\n',
                            first + 'Ran 2 tests in 0.001s\nOK\n',
                            first + 'Ran 1 test in 0.001s\nOK (skipped=1)\n'):
                log.write_text(content)
                with self.subTest(content=content), self.assertRaises(evidence.InvalidEvidence):
                    inspect_unittest_report(log, 0)

    def test_unittest_report_detects_unexecuted_declared_test(self):
        from verification.stages import inspect_unittest_report
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            source = root / 'tests.py'
            source.write_text('import unittest\nclass Suite(unittest.TestCase):\n def test_a(self): pass\n def test_b(self): pass\n')
            log = root / 'test.log'
            log.write_text('test_a (__main__.Suite.test_a) ... ok\nRan 1 test in 0.001s\nOK\n')
            with self.assertRaises(evidence.InvalidEvidence):
                inspect_unittest_report(log, 0, source)
            log.write_text('test_a (__main__.Suite.test_a) ... ok\ntest_b (__main__.Suite.test_b) ... ok\nRan 2 tests in 0.001s\nOK\n')
            self.assertEqual(inspect_unittest_report(log, 0, source)['total'], 2)

    def test_contract_python_dependencies_track_selected_packages(self):
        from verification.stages import inspect_contract_python
        from verification.evidence import verify_roots
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            packages = {}
            for name in ('jsonschema', 'referencing', 'jsonschema_specifications', 'rpds', 'attrs'):
                package = root / name
                package.mkdir()
                module = package / '__init__.py'
                module.write_text(name)
                packages[name] = str(module)
            timezone = root / 'timezone'
            timezone.write_bytes(b'tzif')
            packages['timezone'] = str(timezone)
            log = root / 'preflight.log'
            log.write_text(json.dumps(packages))
            roots, before = inspect_contract_python(log)
            self.assertFalse(before['closure_complete'])
            self.assertEqual(verify_roots(roots, before), before)
            (root / 'attrs' / '__init__.py').write_text('changed')
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)
            (root / 'attrs' / '__init__.py').write_text('attrs')
            timezone.write_bytes(b'changed')
            with self.assertRaises(evidence.InvalidEvidence):
                verify_roots(roots, before)

    def test_contract_raw_report_matches_fixture_inventory_and_exit(self):
        from verification.stages import inspect_contract_report
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            base = root / 'contracts/mvp-v1'
            for kind in ('valid', 'invalid'):
                (base / 'fixtures' / kind).mkdir(parents=True)
                (base / 'fixtures' / kind / 'one.json').write_text('{}')
            (base / 'sync-event.schema.json').write_text('{}')
            log = root / 'report.log'
            log.write_text('schemas=1 valid=1 invalid=1 failures=0\n')
            result = inspect_contract_report(root, log, 0)
            self.assertEqual(result['fixture_ids'], ['invalid/one.json', 'valid/one.json'])
            for text, code in (('schemas=1 valid=2 invalid=1 failures=0\n', 0),
                               ('schemas=1 valid=1 invalid=1 failures=0\n', 1),
                               ('schemas=1 valid=1 invalid=1 failures=0\n' * 2, 0),
                               ('schemas=1 valid=1 invalid=1 failures=1\n', 1)):
                log.write_text(text)
                with self.subTest(text=text, code=code), self.assertRaises(evidence.InvalidEvidence):
                    inspect_contract_report(root, log, code)

    def test_contract_raw_log_is_not_limited_as_metadata(self):
        from verification.stages import inspect_contract_report
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            base = root / 'contracts/mvp-v1'
            for kind in ('valid', 'invalid'):
                (base / 'fixtures' / kind).mkdir(parents=True)
                (base / 'fixtures' / kind / 'one.json').write_text('{}')
            (base / 'sync-event.schema.json').write_text('{}')
            log = root / 'report.log'
            with log.open('w') as f:
                for _ in range(5000):
                    f.write('diagnostic ' + 'x' * 1024 + '\n')
                f.write('schemas=1 valid=1 invalid=1 failures=0\n')
            self.assertEqual(inspect_contract_report(root, log, 0)['failures'], 0)

    def test_contract_failure_report_is_preserved_after_nonzero_exit(self):
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            base = root / 'contracts/mvp-v1'
            for kind in ('valid', 'invalid'):
                (base / 'fixtures' / kind).mkdir(parents=True)
                (base / 'fixtures' / kind / 'one.json').write_text('{}')
            (base / 'sync-event.schema.json').write_text('{}')
            common = root / 'composeApp/src/commonMain/kotlin'
            common.mkdir(parents=True)
            (common / 'source.kt').write_text('package fixture')
            attempt = root / 'attempt'
            attempt.mkdir()
            packages = {}
            for name in ('jsonschema', 'referencing', 'jsonschema_specifications', 'rpds', 'attrs'):
                package = root / 'packages' / name
                package.mkdir(parents=True)
                module = package / '__init__.py'
                module.write_text(name)
                packages[name] = str(module)
            timezone = root / 'timezone'
            timezone.write_bytes(b'tzif')
            packages['timezone'] = str(timezone)
            def runner(argv, cwd, log):
                contract = argv[-1].endswith('/verify-contracts.py')
                pathlib.Path(log).write_text('schemas=1 valid=1 invalid=1 failures=1\nFAIL: invalid fixture accepted\n' if contract else json.dumps(packages))
                return {'exit_code': 1 if contract else 0, 'cleanup': True, 'timeout': False}
            result = stages.execute('contracts', {'root': d, 'attempt_dir': str(attempt),
                'run_command': runner, 'capture_git_diff_check_exit': 0}, {})
            self.assertEqual(result['status'], 'FAIL')
            gate = next(item for item in result['gates'] if item['name'] == 'contract-raw-results')
            self.assertEqual(gate['failures'], 1)

    def test_contract_diagnostic_revalidates_raw_and_dependency_bytes(self):
        import subprocess
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            outer = pathlib.Path(d)
            root = outer / 'repo'
            root.mkdir()
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            base = root / 'contracts/mvp-v1'
            for kind in ('valid', 'invalid'):
                (base / 'fixtures' / kind).mkdir(parents=True)
                (base / 'fixtures' / kind / 'one.json').write_text('{}')
            (base / 'sync-event.schema.json').write_text('{}')
            common = root / 'composeApp/src/commonMain/kotlin'
            common.mkdir(parents=True)
            (common / 'source.kt').write_text('package fixture')
            candidate = evidence.capture(root, root / 'build' / 'verification', 'task')
            candidate_path = pathlib.Path(candidate['snapshot']).parent / 'candidate.json'
            attempt = outer / 'attempt'
            attempt.mkdir()
            attempt = attempt.resolve()
            modules = {}
            for name in ('jsonschema', 'referencing', 'jsonschema_specifications', 'rpds', 'attrs'):
                package = outer / 'packages' / name
                package.mkdir(parents=True)
                module = package / '__init__.py'
                module.write_text(name)
                modules[name] = str(module)
            timezone = outer / 'timezone'
            timezone.write_bytes(b'tzif')
            modules['timezone'] = str(timezone)
            def runner(argv, cwd, log):
                contract = argv[-1].endswith('/verify-contracts.py')
                pathlib.Path(log).write_text('schemas=1 valid=1 invalid=1 failures=0\n' if contract else json.dumps(modules))
                status = log + '.process.json'
                pathlib.Path(status).write_text(json.dumps({'exit_code': 0, 'cleanup': True, 'pid': 123}))
                return {'exit_code': 0, 'cleanup': True, 'timeout': False, 'pid': 123, 'status_path': status}
            result = stages.execute('contracts', {'root': candidate['snapshot'], 'attempt_dir': str(attempt),
                                                   'run_command': runner, 'capture_git_diff_check_exit': 0}, {})
            evidence.seal_attempt(attempt, candidate, 'contracts', 1, result)
            from unittest import mock
            from verification import cli
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_contracts_diagnostic(candidate_path, attempt)
            with mock.patch.object(cli, 'verifier_rules_match', return_value=True):
                validation = evidence.validate_contracts_diagnostic(candidate_path, attempt)
                self.assertEqual(validation['status'], 'PASS')
                self.assertFalse(validation['acceptable'])
                pathlib.Path(modules['attrs']).write_text('changed')
                with self.assertRaises(evidence.InvalidEvidence):
                    evidence.validate_contracts_diagnostic(candidate_path, attempt)
                pathlib.Path(modules['attrs']).write_text('attrs')
                (attempt / 'contract-fixtures.log').write_text('tampered')
                with self.assertRaises(evidence.InvalidEvidence):
                    evidence.validate_contracts_diagnostic(candidate_path, attempt)

    def test_junit_raw_rejects_contradictory_counts_and_duplicate_ids(self):
        from verification.stages import inspect_junit
        with tempfile.TemporaryDirectory() as d:
            path = pathlib.Path(d) / 'test.xml'
            cases = '<testcase classname="pkg.Suite" name="one"/>'
            path.write_text('<testsuite name="pkg.Suite" tests="1" failures="0" errors="0" skipped="0">' + cases + '</testsuite>')
            report = inspect_junit([path], ['Suite'])
            self.assertEqual(report['test_ids'], ['pkg.Suite#one'])
            self.assertEqual(report['total'], 1)
            for content in (
                '<testsuite name="pkg.Suite" tests="1" failures="-1" errors="0" skipped="0">' + cases + '</testsuite>',
                '<testsuite name="pkg.Suite" tests="2" failures="0" errors="0" skipped="0">' + cases + cases + '</testsuite>',
                '<testsuite name="pkg.Suite" tests="1" failures="1" errors="0" skipped="0">' + cases + '</testsuite>',
                '<testsuite name="pkg.Suite" tests="1" failures="0" errors="0" skipped="0"><testcase name="one"/></testsuite>',
                '<testsuite name="pkg.Suite" tests="1" failures="1" errors="0" skipped="0"><testcase classname="pkg.Suite" name="one"><failure/><failure/></testcase></testsuite>',
            ):
                path.write_text(content)
                with self.subTest(content=content), self.assertRaises(evidence.InvalidEvidence):
                    inspect_junit([path], ['Suite'])

    def test_jvm_failure_retains_raw_result_after_nonzero_exit(self):
        from verification import stages
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            attempt = root / 'attempt'
            attempt.mkdir()
            def runner(argv, cwd, log):
                pathlib.Path(log).write_text('test failed')
                result = root / 'composeApp/build/test-results/testDebugUnitTest'
                result.mkdir(parents=True)
                (result / 'TEST-failure.xml').write_text(
                    '<testsuite name="pkg.Suite" tests="1" failures="1" errors="0" skipped="0">'
                    '<testcase classname="pkg.Suite" name="one"><failure/></testcase></testsuite>')
                return {'exit_code': 1, 'cleanup': True, 'timeout': False}
            result = stages.execute('jvm', {'root': d, 'attempt_dir': str(attempt),
                                           'isolated_snapshot': True, 'run_command': runner}, {})
            self.assertEqual(result['status'], 'FAIL')
            self.assertEqual(result['gates'][-1]['failures'], 1)
            self.assertEqual(result['gates'][-1]['test_ids'], ['pkg.Suite#one'])
            self.assertEqual(len(result['artifacts']), 1)

    def test_verifier_rules_require_live_candidate_binding(self):
        from verification.cli import verifier_rules_match
        root = pathlib.Path(__file__).resolve().parent.parent
        entries = evidence.inventory(root / 'scripts')
        for entry in entries:
            entry['path'] = 'scripts/' + entry['path']
        digest = evidence.candidate_bindings(entries, 'task')['rule_digest']
        self.assertTrue(verifier_rules_match({'task': 'task', 'rule_digest': digest}))
        self.assertFalse(verifier_rules_match({'task': 'task', 'rule_digest': '0' * 64}))
        self.assertFalse(verifier_rules_match({'task': 'task'}))

    def test_preliminary_stage_input_changes_with_environment_and_stays_unqualified(self):
        from verification.cli import stage_inputs
        candidate = {'candidate_id': 'candidate', 'inventory': [], 'policy_digest': 'policy', 'rule_digest': 'rule'}
        first = stage_inputs(candidate, 'contracts', {'digest': 'one'})
        second = stage_inputs(candidate, 'contracts', {'digest': 'two'})
        self.assertNotEqual(first['preliminary_sha256'], second['preliminary_sha256'])
        self.assertFalse(first['closure_complete'])

    def test_stage_environment_rechecks_selected_dependency(self):
        from verification.cli import stage_environment, finish_environment
        with tempfile.TemporaryDirectory() as d:
            archive = pathlib.Path(d) / 'archive'
            archive.write_bytes(b'original')
            env = {'PATH': ''}
            before = stage_environment(env, str(archive))
            result = finish_environment(before, env, str(archive), {'status': 'BLOCKED'})
            self.assertFalse(result['environment']['changed'])
            self.assertFalse(result['environment']['closure_complete'])
            archive.write_bytes(b'changed')
            result = finish_environment(before, env, str(archive), {'status': 'PASS'})
            self.assertEqual(result['status'], 'BLOCKED')
            self.assertTrue(result['environment']['changed'])
            archive.unlink()
            result = finish_environment(before, env, str(archive), {'status': 'PASS'})
            self.assertEqual(result['status'], 'BLOCKED')
            self.assertIsNone(result['environment']['after'])

    def test_environment_fingerprint_binds_executable_bytes_without_claiming_closure(self):
        from verification.cli import environment_fingerprint
        with tempfile.TemporaryDirectory() as d:
            executable = pathlib.Path(d) / 'python3'
            executable.write_bytes(b'one')
            executable.chmod(0o755)
            first = environment_fingerprint({'PATH': d})
            executable.write_bytes(b'two')
            second = environment_fingerprint({'PATH': d})
            self.assertNotEqual(first['sha256'], second['sha256'])
            self.assertFalse(first['closure_complete'])

    def test_attempt_seals_supervisor_status_with_raw_log(self):
        from verification.cli import Lease, run_command
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            with Lease(root / 'lock') as lease:
                command = run_command([sys.executable, '-c', 'print("ok")'], d, root / 'raw.log', lease)
            evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1,
                                  {'status': 'BLOCKED', 'commands': [command]})
            self.assertEqual(len(evidence.validate_attempt(root, 'candidate')['artifacts']), 2)
            pathlib.Path(command['status_path']).write_text('{}')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_attempt(root, 'candidate')

    def test_attempt_rejects_supervisor_status_contradicting_command(self):
        from verification.cli import Lease, run_command
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            with Lease(root / 'lock') as lease:
                command = run_command([sys.executable, '-c', 'print("ok")'], d, root / 'raw.log', lease)
            command['exit_code'] = 1
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1,
                                      {'status': 'BLOCKED', 'commands': [command]})

    def test_attempt_does_not_seal_while_cleanup_is_unconfirmed(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'raw.log').write_text('partial')
            result = {'status': 'BLOCKED', 'gates': [], 'commands': [{'log': str(root / 'raw.log'), 'exit_code': -1, 'cleanup': False, 'timeout': True}]}
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1, result)
            self.assertFalse((root / 'ATTEMPT_SEAL.json').exists())

    def test_attempt_copies_and_seals_consumed_file_bytes(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            snapshot = root / 'snapshot'
            snapshot.mkdir()
            artifact = snapshot / 'result.xml'
            artifact.write_text('original')
            attempt = root / 'attempt'
            attempt.mkdir()
            result = {'status': 'BLOCKED', 'gates': [], 'commands': [], 'artifacts': [str(artifact)], 'cleanup': 'complete'}
            evidence.seal_attempt(attempt, {'candidate_id': 'candidate', 'snapshot': str(snapshot)}, 'jvm', 1, result)
            artifact.write_text('changed')
            checked = evidence.validate_attempt(attempt, 'candidate')
            self.assertEqual(len(checked['artifacts']), 1)
            copied = attempt / checked['artifacts'][0]['path']
            self.assertEqual(copied.read_text(), 'original')
            copied.write_text('tampered')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_attempt(attempt, 'candidate')

    def test_incomplete_attempt_is_sealed_but_never_passes_and_detects_tampering(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'raw.log').write_text('raw')
            result = {'status': 'BLOCKED', 'gates': [], 'commands': [{'log': str(root / 'raw.log'), 'exit_code': 0}], 'cleanup': 'complete'}
            evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1, result)
            verified = evidence.validate_attempt(root, 'candidate')
            self.assertEqual(verified['status'], 'BLOCKED')
            self.assertFalse(verified['acceptable'])
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_attempt(root, 'other-candidate')
            for name in ('attempt.json', 'ATTEMPT_SEAL.json'):
                original = root / name
                copy = root / (name + '.copy')
                original.rename(copy)
                original.symlink_to(copy.name)
                with self.assertRaises(evidence.InvalidEvidence):
                    evidence.validate_attempt(root, 'candidate')
                original.unlink()
                copy.rename(original)
            (root / 'raw.log').write_text('tampered')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_attempt(root, 'candidate')

    def test_unqualified_product_receipt_cannot_be_sealed(self):
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.seal_receipt(pathlib.Path(d), {'purpose': 'product'})
            self.assertFalse((pathlib.Path(d) / 'SEALED.json').exists())

    def test_receipt_rejects_changed_raw_artifact(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'raw.log').write_text('result')
            receipt = {'schema': 1, 'task': 'task', 'stage': 'contracts', 'attempt': 1,
                       'run_id': 'run', 'receipt_id': 'receipt', 'candidate_id': 'candidate',
                       'policy_digest': 'policy', 'rule_digest': 'rules', 'purpose': 'probe',
                       'inputs': {'closure_complete': True, 'digest': 'inputs', 'before': 'inputs', 'after': 'inputs'},
                       'execution': {'executed': True, 'exit_code': 0, 'cleanup': True, 'duration_seconds': 1},
                       'results': {'status': 'PASS', 'gates': [{'id': 'one', 'status': 'PASS', 'exit_code': 0}]},
                       'artifacts': [{'path': 'raw.log', 'size': 6, 'sha256': evidence.digest(b'result')}],
                       'completion': {'complete': True}}
            evidence.seal_receipt(root, receipt)
            self.assertTrue(evidence.validate_receipt(root, {'candidate_id': 'candidate', 'policy_digest': 'policy', 'rule_digest': 'rules'})['valid'])
            (root / 'receipt.json').rename(root / 'receipt-copy.json')
            (root / 'receipt.json').symlink_to('receipt-copy.json')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_receipt(root, {'candidate_id': 'candidate', 'policy_digest': 'policy', 'rule_digest': 'rules'})
            (root / 'receipt.json').unlink()
            (root / 'receipt-copy.json').rename(root / 'receipt.json')
            (root / 'SEALED.json').rename(root / 'seal-copy.json')
            (root / 'SEALED.json').symlink_to('seal-copy.json')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_receipt(root, {'candidate_id': 'candidate', 'policy_digest': 'policy', 'rule_digest': 'rules'})
            (root / 'SEALED.json').unlink()
            (root / 'seal-copy.json').rename(root / 'SEALED.json')
            (root / 'raw.log').write_text('damage')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.validate_receipt(root, {'candidate_id': 'candidate', 'policy_digest': 'policy', 'rule_digest': 'rules'})

    def test_full_diagnostic_reports_dependencies_and_never_passes(self):
        from unittest import mock
        from verification import cli, stages
        with tempfile.TemporaryDirectory() as d:
            candidate_path = pathlib.Path(d) / 'store' / 'candidates' / 'candidate' / 'candidate.json'
            candidate_path.parent.mkdir(parents=True)
            candidate = {'candidate_id': 'candidate', 'snapshot': d, 'git_diff_check_exit': 0, 'inventory': []}
            def fake_execute(stage, context, parents):
                return {'status': 'BLOCKED', 'reason': 'probe', 'gates': []}
            with mock.patch.object(stages, 'execute', fake_execute), mock.patch.object(evidence, 'validate_candidate', return_value=candidate), mock.patch.object(cli, 'verifier_rules_match', return_value=True):
                result = cli.run_full_diagnostic(candidate, candidate_path, 'full', None, None)
            self.assertEqual(result['exit_code'], 3)
            self.assertEqual(len(result['stages']), 15)
            observer = next(x for x in result['stages'] if x['stage'] == 'ac05-observe')
            self.assertEqual(observer['status'], 'NOT_RUN')
            from verification.cli import Ledger as ledger_module
            ledger = json.loads((pathlib.Path(result['run_dir']) / 'ledger.json').read_text())
            self.assertEqual(ledger_module.export(result['ledger_dir'], result['ledger_head']), ledger)
            aggregated = evidence.aggregate(candidate, ledger, 'full')
            self.assertEqual(len(aggregated['attempts']), 15)
            self.assertFalse(aggregated['invalid'])
            self.assertEqual(aggregated['exit_code'], 3)

    def test_stage_projection_distinguishes_platform_changes(self):
        entries = [{'path': p, 'type': 'file', 'mode': 0o644, 'size': 1, 'sha256': 'x'} for p in (
            'composeApp/src/commonMain/a.kt', 'composeApp/src/androidMain/a.kt',
            'iosApp/iosApp/a.swift', 'scripts/verification/evidence.py')]
        android = evidence.stage_projection('android-build', entries)
        ios = evidence.stage_projection('ios-build', entries)
        self.assertIn('composeApp/src/androidMain/a.kt', [x['path'] for x in android['entries']])
        self.assertNotIn('iosApp/iosApp/a.swift', [x['path'] for x in android['entries']])
        self.assertIn('iosApp/iosApp/a.swift', [x['path'] for x in ios['entries']])
        self.assertNotIn('composeApp/src/androidMain/a.kt', [x['path'] for x in ios['entries']])
        self.assertFalse(android['closure_complete'])

    def test_aggregate_retains_verified_blocked_attempt_as_unqualified(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            (root / 'raw.log').write_text('raw')
            result = {'status': 'BLOCKED', 'gates': [], 'commands': [{'log': str(root / 'raw.log'), 'exit_code': 0}], 'cleanup': 'complete'}
            evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1, result)
            entry = {'stage': 'contracts', 'receipt': str(root)}
            ledger = {'schema': 1, 'candidate_id': 'candidate', 'profile': 'local', 'attempts': [entry], 'selection': [entry]}
            aggregate = evidence.aggregate({'candidate_id': 'candidate'}, ledger, 'local')
            self.assertEqual(aggregate['exit_code'], 3)
            self.assertEqual(aggregate['attempts'][0]['status'], 'BLOCKED')
            self.assertFalse(aggregate['attempts'][0]['acceptable'])

    def test_full_diagnostic_continues_when_dependency_root_missing(self):
        from unittest import mock
        from verification import cli, stages
        with tempfile.TemporaryDirectory() as d:
            candidate_path = pathlib.Path(d) / 'store' / 'candidates' / 'candidate' / 'candidate.json'
            candidate_path.parent.mkdir(parents=True)
            candidate = {'candidate_id': 'candidate', 'snapshot': d, 'git_diff_check_exit': 0, 'inventory': []}
            executed = []
            def fake_execute(stage, context, parents):
                executed.append(stage)
                return {'status': 'BLOCKED', 'reason': 'probe', 'gates': []}
            with mock.patch.object(stages, 'execute', fake_execute), mock.patch.object(evidence, 'validate_candidate', return_value=candidate), mock.patch.object(cli, 'verifier_rules_match', return_value=True):
                result = cli.run_full_diagnostic(candidate, candidate_path, 'full', None, None,
                                                 str(pathlib.Path(d) / 'missing'))
            self.assertEqual(len(result['stages']), 15)
            dependency = next(item for item in result['stages'] if item['stage'] == 'dependencies')
            self.assertEqual(dependency['reason'], 'environment preflight failed')
            self.assertIn('contracts', executed)
            self.assertIn('ac05-harness', executed)
            self.assertNotIn('dependencies', executed)

    def test_ledger_detects_mutation_truncation_and_unbound_selection(self):
        from verification.cli import Ledger as ledger
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'ledger'
            ledger.create(root, 'candidate', 'local')
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.append(root, 'selection', 'contracts', 'one')
            ledger.append(root, 'attempt', 'contracts', 'one')
            head = ledger.append(root, 'selection', 'contracts', 'one')
            exported = ledger.export(root, head)
            self.assertEqual(exported['selection'], [{'stage': 'contracts', 'receipt': 'one'}])
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.append(root, 'selection', 'contracts', 'one')
            event = root / 'events' / '00000001.json'
            original = event.read_bytes()
            event.write_bytes(original.replace(b'contracts', b'dependencies'))
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.read(root)
            event.write_bytes(original)
            (root / 'events' / '00000002.json').unlink()
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.read(root)

    def test_ledger_binds_retry_to_existing_attempt_in_same_stage(self):
        from verification.cli import Ledger as ledger
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'ledger'
            ledger.create(root, 'candidate', 'local')
            ledger.append(root, 'attempt', 'contracts', 'first')
            for stage, retry in (('dependencies', 'first'), ('contracts', 'missing')):
                with self.subTest(stage=stage, retry=retry), self.assertRaises(evidence.InvalidEvidence):
                    ledger.append(root, 'attempt', stage, 'second', retry_of=retry)
            ledger.append(root, 'attempt', 'contracts', 'second', retry_of='first')
            _, events = ledger.read(root)
            self.assertEqual(events[-1]['retry_of'], 'first')
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.append(root, 'selection', 'contracts', 'second', retry_of='first')

    def test_chained_aggregate_retains_retry_and_fails_closed(self):
        from verification.cli import Ledger as ledger
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            chain = root / 'chain'
            ledger.create(chain, 'candidate', 'local')
            entries = []
            for number, status in ((1, 'FAIL'), (2, 'BLOCKED')):
                attempt = root / str(number)
                attempt.mkdir()
                evidence.seal_attempt(attempt, {'candidate_id': 'candidate'}, 'contracts', number,
                                      {'status': status, 'commands': []})
                entries.append(str(attempt))
                ledger.append(chain, 'attempt', 'contracts', str(attempt),
                              retry_of=entries[0] if number == 2 else None)
            head = ledger.append(chain, 'selection', 'contracts', entries[1])
            result = evidence.aggregate_chained({'candidate_id': 'candidate'}, chain, head, 'local')
            self.assertEqual(result['retry_links'][0]['retry_of'], entries[0])
            self.assertEqual(result['unresolved_failures'][0]['receipt'], entries[0])
            self.assertEqual(result['exit_code'], 3)
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.aggregate_chained({'candidate_id': 'other'}, chain, head, 'local')
            with self.assertRaises(evidence.InvalidEvidence):
                evidence.aggregate_chained({'candidate_id': 'candidate'}, chain, None, 'local')

    def test_ledger_rejects_unbounded_event_count(self):
        from verification.cli import Ledger as ledger
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'ledger'
            head = ledger.create(root, 'candidate', 'local')
            head['length'] = 1000000000
            (root / 'head.json').write_bytes(evidence.canonical(head))
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.read(root)

    def test_ledger_rejects_orphan_and_changed_head(self):
        from verification.cli import Ledger as ledger
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d) / 'ledger'
            head = ledger.create(root, 'candidate', 'local')
            ledger.append(root, 'attempt', 'contracts', 'one')
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.read(root, head)
            (root / 'events' / '00000002.json').write_text('{}')
            with self.assertRaises(evidence.InvalidEvidence):
                ledger.read(root)

    def test_diagnostic_attempt_rejects_invalid_identity(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            result = {'status': 'BLOCKED', 'commands': []}
            evidence.seal_attempt(root, {'candidate_id': 'candidate'}, 'contracts', 1, result)
            path = root / 'attempt.json'
            seal = root / 'ATTEMPT_SEAL.json'
            original = json.loads(path.read_text())
            for field, value in [('stage', 'unknown'), ('attempt', True), ('attempt', 0)]:
                with self.subTest(field=field, value=value):
                    modified = dict(original, **{field: value})
                    data = evidence.canonical(modified)
                    path.write_bytes(data)
                    seal.write_bytes(evidence.canonical({'schema': 1, 'attempt_sha256': evidence.digest(data)}))
                    with self.assertRaises(evidence.InvalidEvidence):
                        evidence.validate_attempt(root, 'candidate')

    def test_diagnostic_aggregate_retains_failure_when_later_attempt_selected(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            entries = []
            for number, status in ((1, 'FAIL'), (2, 'BLOCKED')):
                attempt = root / str(number)
                attempt.mkdir()
                evidence.seal_attempt(attempt, {'candidate_id': 'candidate'}, 'contracts', number,
                                      {'status': status, 'commands': []})
                entries.append({'stage': 'contracts', 'receipt': str(attempt)})
            ledger = {'schema': 1, 'candidate_id': 'candidate', 'profile': 'local',
                      'attempts': entries, 'selection': [entries[1]]}
            result = evidence.aggregate({'candidate_id': 'candidate'}, ledger, 'local')
            self.assertEqual(result['unresolved_failures'],
                             [{'stage': 'contracts', 'receipt': entries[0]['receipt'], 'attempt': 1}])
            self.assertEqual(result['exit_code'], 3)

    def test_aggregate_rejects_duplicate_selection_and_missing_evidence(self):
        candidate = {'candidate_id': 'candidate'}
        ledger = {'schema': 1, 'candidate_id': 'candidate', 'profile': 'local', 'attempts': [], 'selection': []}
        result = evidence.aggregate(candidate, ledger, 'local')
        self.assertEqual(result['exit_code'], 3)
        self.assertIn('contracts', result['missing'])
        ledger['selection'] = [{'stage': 'contracts', 'receipt': 'a'}, {'stage': 'contracts', 'receipt': 'b'}]
        with self.assertRaises(evidence.InvalidEvidence):
            evidence.aggregate(candidate, ledger, 'local')

    def test_missing_gate_never_aggregates_to_pass(self):
        self.assertEqual(evidence.aggregate_status({'contracts': 'PASS'}, ['contracts', 'jvm']), 3)
        self.assertEqual(evidence.aggregate_status({'contracts': 'FAIL'}, ['contracts', 'jvm']), 1)
        self.assertEqual(evidence.aggregate_status({'contracts': 'PASS'}, ['contracts']), 3)


if __name__ == '__main__':
    unittest.main()
