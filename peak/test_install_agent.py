"""Only temporary paths and mocked launchctl calls. No live service changes."""
from pathlib import Path
import hashlib
import json
import os
import plistlib
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import install_agent as agent
from deploy import mac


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
                agent.install(path, agent.spec(self.base, self.dest), True, previous=b"prior")
        self.assertEqual(path.read_bytes(), b"prior")
        self.assertEqual(run.call_args.args[0][1], "bootstrap")


class SharedIndexTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.umask, os.umask(0o077))
        self.home = Path(tmp.name).resolve()
        self.live = self.home / ".hapi/peak"
        self.live.mkdir(parents=True)
        (self.live / "worker.py").touch()
        (self.live / "worker.key").touch()
        self.exe = self.home / "Library/Application Support/PeakRuntime/3.12.16/bin/PeakStudioPython"
        self.exe.parent.mkdir(parents=True)
        self.exe.touch(mode=0o700)
        self.job = self.home / "Library/LaunchAgents" / (agent.NAME + ".plist")
        self.job.parent.mkdir(parents=True)
        self.config = agent.spec(self.home, self.live)
        self.config["ProgramArguments"][0] = str(self.exe)
        self.job.write_bytes(plistlib.dumps(self.config))

    def invoke(self, *args):
        with patch.object(Path, "home", return_value=self.home), \
                patch.object(agent.sys, "argv", ["install_agent.py", *args]), \
                patch.object(agent, "prepare", side_effect=AssertionError("unexpected private copy")), \
                patch.object(agent, "install") as install, patch.object(agent, "verify") as verify:
            agent.main()
        return install, verify

    def test_shared_reinstall_preserves_exact_entry_and_worker_flags(self):
        install, verify = self.invoke("--source", str(self.home / "unused"))
        verify.assert_called_once_with(self.exe.parents[1], self.live / "libs", Path("bin/PeakStudioPython"))
        install.assert_called_once_with(self.job, self.config, True, previous=self.job.read_bytes())
        self.assertFalse((self.live / agent.RUNTIME).exists())

    def test_shared_check_is_read_only_and_never_copies(self):
        before = self.job.read_bytes()
        install, verify = self.invoke("--check")
        install.assert_not_called()
        verify.assert_called_once_with(self.exe.parents[1], self.live / "libs", Path("bin/PeakStudioPython"))
        self.assertEqual(self.job.read_bytes(), before)

    def test_stage_preserves_existing_shared_interpreter_and_uses_staged_worker(self):
        stage = self.home / "stage"
        stage.mkdir()
        (stage / "worker.py").touch()
        install, verify = self.invoke("--stage", str(stage))
        verify.assert_called_once_with(self.exe.parents[1], stage / "libs", Path("bin/PeakStudioPython"))
        staged = install.call_args.args
        self.assertEqual(staged[0], stage / self.job.name)
        self.assertEqual(staged[1]["ProgramArguments"], [str(self.exe), *agent.FLAGS, str(stage / "worker.py")])
        self.assertFalse(staged[2])
        self.assertFalse((stage / agent.RUNTIME).exists())

    def test_invalid_shared_configuration_never_executes_or_falls_back(self):
        for bad in (str(self.exe).replace("3.12.16", "3.13.0"), str(self.exe.parent / "python3.12"),
                    str(self.home / "Downloads/PeakStudioPython"), str(self.exe).replace("3.12.16", "../other")):
            with self.subTest(path=bad):
                self.config["ProgramArguments"][0] = bad
                self.job.write_bytes(plistlib.dumps(self.config))
                with self.assertRaises(ValueError):
                    self.invoke()
        self.config["ProgramArguments"][0] = str(self.exe)
        self.config["Program"] = "/usr/bin/python3"
        self.job.write_bytes(plistlib.dumps(self.config))
        with self.assertRaises(ValueError):
            self.invoke("--check")

    def test_missing_or_redirected_shared_binary_leaves_config_untouched(self):
        before = self.job.read_bytes()
        replacement = self.home / "elsewhere"
        self.exe.rename(replacement)
        with self.assertRaises(ValueError):
            self.invoke()
        self.exe.symlink_to(replacement)
        with self.assertRaises(ValueError):
            self.invoke()
        self.assertEqual(self.job.read_bytes(), before)

    def test_private_default_and_existing_install_are_unchanged(self):
        self.job.unlink()
        with patch.object(Path, "home", return_value=self.home), \
                patch.object(agent.sys, "argv", ["install_agent.py"]), \
                patch.object(agent, "prepare") as prepare, patch.object(agent, "install") as install:
            for _ in range(2):
                agent.main()
                self.assertEqual(install.call_args.args[1], agent.spec(self.home, self.live))
                self.job.write_bytes(plistlib.dumps(install.call_args.args[1]))
        self.assertEqual(prepare.call_count, 2)

    def test_no_check_can_launch_an_old_private_binary_without_a_job(self):
        self.job.unlink()
        with patch.object(Path, "home", return_value=self.home), \
                patch.object(agent.sys, "argv", ["install_agent.py", "--check"]), \
                patch.object(agent, "verify") as verify, self.assertRaises(ValueError):
            agent.main()
        verify.assert_not_called()

    def test_untrusted_agent_or_shared_executable_fails_closed(self):
        before = self.job.read_bytes()
        self.exe.chmod(0o722)
        with self.assertRaises(ValueError):
            self.invoke()
        self.exe.chmod(0o700)
        self.job.chmod(0o622)
        with self.assertRaises(ValueError):
            self.invoke()
        self.assertEqual(self.job.read_bytes(), before)

    def full_update(self, invalid=False):
        # Exercise the real activation branch against a fake home. No live launchctl or pip.
        bridge = self.home / "build"
        binary = Path("bun-darwin-arm64/hapi")
        (bridge / binary).parent.mkdir(parents=True)
        (bridge / binary).write_bytes(b"fixture")
        (bridge / "bridge-manifest.txt").write_text(hashlib.sha256(b"fixture").hexdigest() + "  " + str(binary))
        (self.live / "worker.key").write_text("0" * 64)
        (self.live.parent / "settings.json").write_text(json.dumps(
            dict(cliApiToken="test-only", apiUrl="https://example.invalid")))
        with patch.object(Path, "home", return_value=self.home), \
                patch.object(agent.sys, "argv", ["mac.py", str(bridge), "--activate"]), \
                patch.object(subprocess, "run") as run:
            if invalid:
                with self.assertRaises((ValueError, subprocess.CalledProcessError)):
                    mac.main()
            else:
                mac.main()
        return [call.args[0] for call in run.call_args_list]

    def test_full_upgrade_does_not_reinstall_verified_packages(self):
        existing = self.live / "cli/bun-darwin-arm64/hapi"
        existing.parent.mkdir(parents=True)
        existing.write_bytes(b"fixture")
        existing.chmod(0o700)
        before = existing.stat().st_ino
        commands = self.full_update()
        self.assertFalse(any("pip" in command for command in commands))
        self.assertEqual(plistlib.loads(self.job.read_bytes()), self.config)
        self.assertFalse((self.live / agent.RUNTIME).exists())
        self.assertFalse(any(str(mac.ROOT / "install_agent.py") in cmd for cmd in commands))
        self.assertEqual(existing.stat().st_ino, before)

    def test_full_upgrade_replaces_a_changed_bridge_at_the_original_path(self):
        existing = self.live / "cli/bun-darwin-arm64/hapi"
        existing.parent.mkdir(parents=True)
        existing.write_bytes(b"old bridge")
        existing.chmod(0o700)
        self.full_update()
        self.assertEqual(existing.read_bytes(), b"fixture")

    def test_full_upgrade_stops_before_replacing_files_when_entry_is_missing(self):
        self.exe.unlink()
        before = self.job.read_bytes()
        self.assertFalse(self.full_update(invalid=True))
        self.assertEqual(self.job.read_bytes(), before)
        self.assertEqual((self.live / "worker.py").read_bytes(), b"")
        self.assertFalse((self.live / "cli").exists())

    def test_simultaneous_change_during_lint_does_not_overwrite_the_other_job(self):
        before = self.job.read_bytes()
        def change(*args, **kwargs):
            self.job.write_bytes(b"edited by another task")
        with patch.object(subprocess, "run", side_effect=change) as run:
            with self.assertRaises(RuntimeError):
                agent.install(self.job, self.config, True, previous=before)
        self.assertEqual(run.call_count, 1)
        self.assertEqual(self.job.read_bytes(), b"edited by another task")

    def test_full_upgrade_aborts_if_the_verified_job_disappears(self):
        with patch.object(agent, "verify", side_effect=lambda *args: self.job.unlink(missing_ok=True)), \
                patch.object(agent, "prepare", side_effect=AssertionError("unexpected private copy")), \
                self.assertRaises(RuntimeError):
            self.full_update()
        self.assertFalse(self.job.exists())
        self.assertFalse((self.live / agent.RUNTIME).exists())
