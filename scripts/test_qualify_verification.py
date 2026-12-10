"""Fail-closed qualification CLI checks; these fixtures are not qualification."""
import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).with_name('qualify-verification.py')


class QualificationCliTest(unittest.TestCase):
    def invoke(self, command, contents):
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp) / 'input.json'
            path.write_text(contents, encoding='utf-8')
            return subprocess.run([sys.executable, '-I', str(SCRIPT), command, str(path)],
                                  capture_output=True, text=True)

    def test_self_authored_pass_never_activates(self):
        result = self.invoke('activate', '{"verdict":"PASS","review":"PASS","qa":"PASS"}')
        self.assertEqual(result.returncode, 3)
        self.assertIn('UNQUALIFIED', result.stderr)

    def test_mock_matrix_is_not_qualified(self):
        result = self.invoke('check', '{"cases":[{"status":"PASS"}]}')
        self.assertEqual(result.returncode, 3)

    def test_duplicate_keys_and_non_objects_are_rejected(self):
        for contents in ('{"status":"FAIL","status":"PASS"}', '[]', 'NaN'):
            with self.subTest(contents=contents):
                self.assertEqual(self.invoke('check', contents).returncode, 3)

    def test_missing_file_is_evidence_error(self):
        result = subprocess.run([sys.executable, '-I', str(SCRIPT), 'check',
                                 '/nonexistent/qualification-matrix.json'], capture_output=True)
        self.assertEqual(result.returncode, 3)


if __name__ == '__main__':
    unittest.main()
