import hashlib
import sys
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'android' / 'native' / 'site'))
import termux_fetch as fetch

GOOD = b'locked package'
BAD = b'<html>invalid</html>'
RECORD = {'path': 'pool/example.deb', 'sha256': hashlib.sha256(GOOD).hexdigest()}

class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.cache = root / 'local'
        self.cache.mkdir()
        self.dest = self.cache / 'example.deb'
        self.archive = root / 'archive'
        self.archive.mkdir()
        self.stored = self.archive / RECORD['sha256']
        self.marker = root / 'changed'
        env = patch.dict(os.environ, {'TERMUX_PACKAGE_CACHE': str(self.archive), 'TERMUX_CACHE_CHANGED': str(self.marker)})
        env.start()
        self.addCleanup(env.stop)

    def run_fetch(self, responses):
        replies = iter(responses)
        def curl(args):
            status, content = next(replies)
            if content is not None:
                Path(args[-1]).write_bytes(content)
            return subprocess.CompletedProcess(args, status)
        with patch.object(fetch.subprocess, 'run', side_effect=curl) as mock:
            result = fetch.download(RECORD, self.cache)
            self.assertEqual(result.read_bytes(), GOOD)
            self.assertEqual(mock.call_count, len(responses))
            for origin, call in zip(fetch.ORIGINS, mock.call_args_list):
                args = call.args[0]
                self.assertIn(origin + RECORD['path'], args)
                for flag in ('--proto', '--proto-redir'):
                    self.assertEqual(args[args.index(flag) + 1], '=https')

    def test_valid_local(self):
        self.dest.write_bytes(GOOD)
        self.run_fetch([])
        self.assertFalse(self.marker.exists())

    def test_valid_archive(self):
        self.stored.write_bytes(GOOD)
        self.run_fetch([])
        self.assertFalse(self.marker.exists())

    def test_bad_local_valid_archive(self):
        self.dest.write_bytes(BAD)
        self.stored.write_bytes(GOOD)
        self.run_fetch([])

    def test_bad_archive(self):
        self.stored.write_bytes(BAD)
        self.run_fetch([(0, GOOD)])
        self.assertEqual(self.stored.read_bytes(), GOOD)
        self.assertTrue(self.marker.exists())

    def test_bad_both_bad_primary(self):
        self.dest.write_bytes(BAD)
        self.stored.write_bytes(BAD)
        self.run_fetch([(0, BAD), (0, GOOD)])
        self.assertEqual(self.stored.read_bytes(), GOOD)

    def test_bad_primary(self):
        self.run_fetch([(0, BAD), (0, GOOD)])

    def test_failed_primary(self):
        self.run_fetch([(22, BAD), (0, GOOD)])

    def test_missing_candidate(self):
        self.run_fetch([(0, None), (0, GOOD)])

    def test_repaired_archive_works_offline(self):
        self.stored.write_bytes(BAD)
        self.run_fetch([(0, BAD), (0, GOOD)])
        self.dest.unlink()
        self.marker.unlink()
        self.run_fetch([])
        self.assertFalse(self.marker.exists())

    def test_failed_transfer_cannot_supply_next_response(self):
        # Even correct bytes from a failed curl must not survive the next attempt.
        with self.assertRaises(RuntimeError):
            self.run_fetch([(18, GOOD), (0, None)])
        self.assertFalse(self.dest.exists())
        self.assertFalse(self.stored.exists())
        self.assertFalse(self.marker.exists())

    def test_without_shared_cache(self):
        os.environ.pop('TERMUX_PACKAGE_CACHE')
        self.run_fetch([(0, BAD), (0, GOOD)])
        self.assertFalse(self.marker.exists())

    def test_all_invalid(self):
        def curl(args):
            Path(args[-1]).write_bytes(BAD)
            return subprocess.CompletedProcess(args, 0)
        with patch.object(fetch.subprocess, 'run', side_effect=curl) as mock:
            with self.assertRaises(RuntimeError):
                fetch.download(RECORD, self.cache)
            self.assertEqual(mock.call_count, 2)
        self.assertFalse(self.dest.exists())
        self.assertFalse(self.stored.exists())
        self.assertFalse(self.marker.exists())

if __name__ == '__main__':
    unittest.main()
