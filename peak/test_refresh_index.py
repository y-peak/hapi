"""Index-only replacement is atomic per file. Never run service managers in these tests."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock

from deploy.refresh_index import refresh


class RefreshIndexTest(unittest.TestCase):
    def setUp(self):
        d = TemporaryDirectory()
        self.addCleanup(d.cleanup)
        root = Path(d.name).resolve()
        self.root = root / "live"
        self.root.mkdir()
        self.src = root / "new"
        self.src.mkdir()
        self.live = self.root / "main.py"
        self.live.write_text("old = True")
        self.files = {}
        for name in ("new.py", "main.py"):
            source = self.src / name
            source.write_text("new = True")
            self.files[name] = (source, 0o600)

    def test_switches_without_mutating_original_open_file_or_unrelated_data(self):
        keep = self.root / "other"
        keep.write_text("untouched")
        reload = Mock()
        with self.live.open() as current:
            save = refresh(self.root, self.files, reload)
            self.assertEqual(current.read(), "old = True")
        reload.assert_called_once()
        self.assertEqual((save/"main.py").read_text(), "old = True")
        self.assertEqual(keep.read_text(), "untouched")
        self.assertEqual(self.live.read_text(), "new = True")
        self.assertEqual(self.live.stat().st_mode & 0o777, 0o600)

    def test_failed_reload_restores_files_and_removes_new_module(self):
        restart = Mock(side_effect=[ValueError("test"), None])
        with self.assertRaises(ValueError):
            refresh(self.root, self.files, restart)
        self.assertEqual(restart.call_count, 2)
        self.assertFalse((self.root/"new.py").exists())
        self.assertEqual(self.live.read_text(), "old = True")

    def test_rejects_invalid_source_before_any_change(self):
        (self.src/"main.py").write_text("syntax_error =")
        reload = Mock()
        with self.assertRaises(SyntaxError):
            refresh(self.root, self.files, reload)
        reload.assert_not_called()
        self.assertFalse((self.root/"new.py").exists())
        self.assertEqual(self.live.read_text(), "old = True")
