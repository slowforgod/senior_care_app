#!/usr/bin/env python3
"""Adapter probes; these do not constitute native device qualification."""
import pathlib
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import android_installed_flow as flow


class AndroidAdapterTests(unittest.TestCase):
    def test_explicit_serial_is_used_for_adb(self):
        proc = type('Result', (), {'returncode': 0, 'stdout': '', 'stderr': ''})()
        with mock.patch.object(flow, 'SERIAL', 'emulator-5554'), mock.patch.object(flow.subprocess, 'run', return_value=proc) as run:
            flow.adb('shell', 'getprop')
        self.assertEqual(run.call_args.args[0][1:3], ['-s', 'emulator-5554'])

    def test_unknown_split_cannot_pass_installed_identity(self):
        with tempfile.TemporaryDirectory() as d:
            apk = pathlib.Path(d) / 'app.apk'
            apk.write_bytes(b'fixture')
            paths = 'package:/data/app/a/base.apk\npackage:/data/app/a/split.apk\n'
            with mock.patch.object(flow, 'adb', return_value=paths), self.assertRaises(SystemExit) as error:
                flow.verify_installed_apk(str(apk))
            self.assertEqual(error.exception.code, 3)

    def test_offline_restores_original_state_on_interruption(self):
        for original in ('0', '1'):
            with self.subTest(original=original):
                calls = []
                def shell(command, **kwargs):
                    return original if command == 'settings get global airplane_mode_on' else ''
                def airplane(on):
                    calls.append(on)
                    return '1' if on else '0'
                def stop():
                    raise SystemExit(3)
                with mock.patch.object(sys, 'argv', ['flow', '--offline', 'restart']), \
                     mock.patch.object(flow, 'shell', side_effect=shell), \
                     mock.patch.object(flow, 'set_airplane', side_effect=airplane), \
                     mock.patch.object(flow, 'connectivity_state', return_value=('fixture', 'fixture')), \
                     mock.patch.dict(flow.SCENARIOS, {'restart': stop}), self.assertRaises(SystemExit):
                    flow.main()
                self.assertEqual(calls, [True, original == '1'])


if __name__ == '__main__':
    unittest.main()
