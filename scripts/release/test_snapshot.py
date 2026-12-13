import unittest
from pathlib import Path
from unittest.mock import Mock, patch
import snapshot


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.latest = Mock(return_value={"latest": True})
        self.lock = Path("android/native/engine.lock.json")

    def choose(self, event="push", tag="native-v0.16"):
        return snapshot.select(event, "refs/heads/main", tag, self.lock, self.latest)

    def test_defaults(self):
        for event in ("schedule", "workflow_dispatch", "push"):
            with patch("snapshot.git", return_value=""):
                self.assertEqual(self.choose(event), ({"latest": True}, False))
        self.assertEqual(self.latest.call_count, 3)

    def test_explicit(self):
        with patch("snapshot.git", side_effect=[snapshot.REQUEST, snapshot.BASE, snapshot.CANDIDATE, ""]):
            lock, pinned = self.choose()
            self.assertTrue(pinned)
            self.assertEqual(lock["revision"], "a88d379a82cca0d967f556c3b58d1dd2cf7e37bc")
        self.latest.assert_not_called()

    def test_reject(self):
        for args in [["Native-Engine: arbitrary"], [snapshot.REQUEST, "other"],
                     [snapshot.REQUEST, snapshot.BASE, "other"],
                     [snapshot.REQUEST, snapshot.BASE, snapshot.CANDIDATE, "android/change"]]:
            with patch("snapshot.git", side_effect=args), self.assertRaises(ValueError):
                self.choose()
        with patch("snapshot.git", return_value=snapshot.REQUEST), self.assertRaises(ValueError):
            self.choose(tag="native-v0.17")
        self.latest.assert_not_called()


if __name__ == "__main__":
    unittest.main()
