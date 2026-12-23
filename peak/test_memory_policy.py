import subprocess
import unittest
from unittest.mock import patch

from memory_policy import prepare


class MemoryPolicyTest(unittest.TestCase):
    def test_start_stays_blocked_with_actionable_timeout(self):
        with patch("memory_policy.subprocess.run", side_effect=subprocess.TimeoutExpired("policy", 5)):
            result = prepare(dict(op="start", memory="off"))
        self.assertFalse(result["ok"])
        self.assertIn("超时", result["error"])
        self.assertIn("可移动宗卷", result["error"])

    def test_permission_failure_hides_private_path(self):
        failure = subprocess.CalledProcessError(2, "policy", stderr="private/path: [Errno 1] Operation not permitted")
        with patch("memory_policy.subprocess.run", side_effect=failure):
            result = prepare(dict(op="memory-get", tid=""))
        self.assertFalse(result["ok"])
        self.assertIn("权限", result["error"])
        self.assertNotIn("private", result["error"])

    def test_invalid_output_cannot_start_thread(self):
        with patch("memory_policy.subprocess.run", return_value=subprocess.CompletedProcess([], 0, "null")):
            self.assertFalse(prepare(dict(op="start"))["ok"])
