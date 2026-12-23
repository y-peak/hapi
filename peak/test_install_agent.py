"""Only temporary paths and mocked launchctl calls. No live service changes."""
from pathlib import Path
import plistlib
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import install_agent as agent


class InstallAgentTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.base = Path(folder.name).resolve()
        self.dest = self.base / "runtime"
        self.dest.mkdir()
        self.source = self.base / "disposable"
        self.binary = self.source / agent.BINARY
        self.binary.parent.mkdir(parents=True)
        self.binary.write_bytes(b"executable")
        stdlib = self.source / "lib/python3.12"
        (stdlib / "site-packages").mkdir(parents=True)
        (stdlib / "os.py").touch()
        (stdlib / "site-packages/unrelated.py").touch()

    def test_source_removed_and_reinstall_reuses_runtime(self):
        with patch.object(agent, "verify"):
            binary = agent.prepare(self.dest, self.source)
            inode = binary.stat().st_ino
            self.source.rename(self.base / "old")
            self.assertEqual(binary.read_bytes(), b"executable")
            self.assertTrue((binary.parents[1]/"lib/python3.12/os.py").exists())
            self.assertFalse((binary.parents[1]/"lib/python3.12/site-packages").exists())
            self.assertEqual(agent.prepare(self.dest, self.source).stat().st_ino, inode)
        args = agent.spec(self.base, self.dest)["ProgramArguments"]
        self.assertEqual(args[0], str(binary))
        self.assertIn("-S", args)
        self.assertIn("-E", args)

    def test_rejected_build_is_not_installed(self):
        with patch.object(agent, "verify", side_effect=ValueError):
            with self.assertRaises(ValueError):
                agent.prepare(self.dest, self.source)
        self.assertEqual(list(self.dest.iterdir()), [])

    def test_reject_link_back_to_cache(self):
        (self.dest / agent.RUNTIME).symlink_to(self.source)
        with self.assertRaises(ValueError):
            agent.prepare(self.dest, self.source)

    def test_staging_does_not_load_agent(self):
        job = self.dest / "test.plist"
        with patch.object(subprocess, "run") as run:
            agent.install(job, agent.spec(self.base, self.dest), False)
        self.assertEqual(run.call_count, 1)
        self.assertEqual(plistlib.loads(job.read_bytes())["Label"], agent.NAME)

    def test_failed_bootstrap_restores_old_file_and_job(self):
        path = self.dest / "agent.plist"
        path.write_bytes(b"prior")
        failed = subprocess.CalledProcessError(5, "bootstrap")
        with patch.object(subprocess, "run", side_effect=[None, None, failed, None]) as run:
            with self.assertRaises(subprocess.CalledProcessError):
                agent.install(path, agent.spec(self.base, self.dest), True)
        self.assertEqual(path.read_bytes(), b"prior")
        self.assertEqual(run.call_args.args[0][1], "bootstrap")
