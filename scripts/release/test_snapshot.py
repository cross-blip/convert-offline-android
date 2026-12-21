import unittest
from pathlib import Path
from unittest.mock import Mock, patch
import snapshot


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.latest = Mock(return_value={"latest": True})
        self.lock = Mock(spec=Path)
        self.lock.read_bytes.return_value = b"""{
  "revision": "15462552c4728f86f3044abd51c1ef4f191ef78f",
  "layer": "f05476c87a43e6fd44168545685f5fdadf7794031bed5d181aa5d938d71e1823",
  "archive": "f4f261ab0efe1dfbfc25f4b024514667aff2a17afe215916a4488c896710c4b3",
  "catalog": "e4de0ae89e41d21637e0837e27e0242b630d76eca2f47b77c53a89e878e3f48c"
}
"""

    def choose(self, event="push", tag="native-v0.21"):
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
            self.assertEqual(lock["revision"], "15462552c4728f86f3044abd51c1ef4f191ef78f")
        self.latest.assert_not_called()

    def test_changed_lock(self):
        self.lock.read_bytes.return_value += b" "
        with patch("snapshot.git", side_effect=[snapshot.REQUEST, snapshot.BASE, snapshot.CANDIDATE, ""]):
            with self.assertRaises(ValueError):
                self.choose()
        self.latest.assert_not_called()

    def test_reject(self):
        for args in [["Native-Engine: arbitrary"], [snapshot.REQUEST, "other"],
                     [snapshot.REQUEST, snapshot.BASE, "other"],
                     [snapshot.REQUEST, snapshot.BASE, snapshot.CANDIDATE, "android/change"]]:
            with patch("snapshot.git", side_effect=args), self.assertRaises(ValueError):
                self.choose()
        with patch("snapshot.git", return_value=snapshot.REQUEST), self.assertRaises(ValueError):
            self.choose(tag="native-v0.22")
        self.latest.assert_not_called()


if __name__ == "__main__":
    unittest.main()
