import base64
import json
from unittest import mock
import pathlib
import tempfile
import unittest

from scripts.verification import evidence, qualification


class MutationSnapshotTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = pathlib.Path(self.temp.name)
        self.source = self.root / 'source'
        self.source.mkdir()
        (self.source / 'input').write_bytes(b'original')

    def test_replace_is_isolated_and_records_changed_inventory(self):
        result = qualification.mutation_snapshot(self.source, self.root / 'copy',
            {'operation': 'replace', 'path': 'input', 'value': base64.b64encode(b'changed').decode()})
        self.assertEqual((self.source / 'input').read_bytes(), b'original')
        self.assertEqual((self.root / 'copy' / 'input').read_bytes(), b'changed')
        self.assertNotEqual(result['before_sha256'], result['after_sha256'])

    def test_escape_and_symlink_targets_are_rejected(self):
        (self.source / 'link').symlink_to('input')
        for index, path in enumerate(('../input', '/input', 'link')):
            with self.subTest(path=path), self.assertRaises(evidence.InvalidEvidence):
                qualification.mutation_snapshot(self.source, self.root / ('copy' + str(index)),
                    {'operation': 'delete', 'path': path, 'value': None})
        self.assertEqual((self.source / 'input').read_bytes(), b'original')

    def test_add_delete_and_mode_change_are_isolated(self):
        operations = (
            {'operation': 'add', 'path': 'new', 'value': 'eA=='},
            {'operation': 'delete', 'path': 'input', 'value': None},
            {'operation': 'mode', 'path': 'input', 'value': 0o600},
        )
        (self.source / 'input').chmod(0o644)
        for index, mutation in enumerate(operations):
            with self.subTest(operation=mutation['operation']):
                result = qualification.mutation_snapshot(self.source, self.root / ('tree' + str(index)), mutation)
                self.assertNotEqual(result['before_sha256'], result['after_sha256'])
        self.assertEqual((self.source / 'input').read_bytes(), b'original')
        self.assertFalse((self.source / 'new').exists())

    def test_decision_must_bind_source_receipt(self):
        path = self.root / 'decision.json'
        path.write_text('{}')
        ref = {'path': 'decision.json', 'sha256': evidence.digest(path.read_bytes())}
        decision = {'valid': True, 'stage': 'contracts', 'candidate_id': 'new',
                    'policy_digest': 'p', 'rule_digest': 'r', 'matrix_case': 'affected',
                    'source_receipt_sha256': 'other'}
        context = {'store': str(self.root), 'validate_decision': lambda path, context: decision}
        with self.assertRaises(evidence.InvalidEvidence):
            qualification._decision(ref, context, 'contracts', 'new', 'p', 'r', 'affected', 'source')

    def test_missing_matrix_fields_are_rejected(self):
        with self.assertRaises(evidence.InvalidEvidence):
            qualification.check_qualification({'schema': 1}, {'store': str(self.root)})

    def test_unchanged_mutation_is_rejected(self):
        with self.assertRaises(evidence.InvalidEvidence):
            qualification.mutation_snapshot(self.source, self.root / 'copy',
                {'operation': 'replace', 'path': 'input', 'value': base64.b64encode(b'original').decode()})


class ActivationContractTest(unittest.TestCase):
    def test_independent_reports_and_exclusive_ledger(self):
        # Tests only the activation mechanics; the mocked matrix is not evidence.
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            identity = {'valid': True, 'matrix_sha256': 'a' * 64,
                        'capability': 'CROSS_CANDIDATE_REUSE', 'stage': 'contracts',
                        'candidate_id': 'candidate', 'policy_digest': 'b' * 64,
                        'rule_digest': 'c' * 64, 'scope_digest': 'd' * 64,
                        'command_digest': 'e' * 64, 'selector_digest': 'f' * 64}
            def put(name, value):
                data = evidence.canonical(value)
                (root / name).write_bytes(data)
                return {'path': name, 'sha256': evidence.digest(data)}
            matrix = put('matrix.json', {'schema': 1})
            def report(name, role, agent):
                doc = {key: identity[key] for key in ('capability', 'stage', 'candidate_id',
                                                       'policy_digest', 'rule_digest', 'scope_digest', 'command_digest',
                                                       'selector_digest', 'matrix_sha256')}
                doc.update(schema=1, role=role, agent_id=agent, verdict='PASS')
                return put(name, doc)
            record = {'schema': 1, 'matrix': matrix, 'implementation_agent': 'impl',
                      'review': report('review.json', 'Code Review', 'reviewer'),
                      'qa': report('qa.json', 'Basic QA', 'qa'),
                      'parent_acceptance': report('parent.json', 'Parent', 'parent')}
            with mock.patch.object(qualification, 'check_qualification', return_value=identity):
                result = qualification.activate_qualification(record, {'store': temp})
                self.assertTrue(pathlib.Path(result['record']).is_file())
                with self.assertRaises(evidence.InvalidEvidence):
                    qualification.activate_qualification(record, {'store': temp})
                record['qa'] = report('qa2.json', 'Basic QA', 'impl')
                with self.assertRaises(evidence.InvalidEvidence):
                    qualification.activate_qualification(record, {'store': temp})
                (root / 'review.json').write_text('{}')
                with self.assertRaises(evidence.InvalidEvidence):
                    qualification.activate_qualification(record, {'store': temp})


if __name__ == '__main__':
    unittest.main()
