import json
from pathlib import Path
import tempfile
import time
import unittest

from monitor import Monitor, Rollout, duration


class MonitorTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.tid = "12345678-0000-0000-0000-000000000000"
        self.file = self.root / "2026/12/25" / ("rollout-day-" + self.tid + ".jsonl")
        self.file.parent.mkdir(parents=True)
        self.log = Rollout(self.tid)
        self.payload = dict(thread_id=self.tid, turn_id="a", response_id="r1", model="sample",
                            usage=dict(input_tokens=100, cached_input_tokens=40,
                                       output_tokens=50, reasoning_output_tokens=20))

    def test_incremental_duplicate_incomplete_replaced(self):
        record = json.dumps(dict(type="token_usage_record", payload=self.payload,
                                 timestamp="2026-12-24T17:10:02.021Z")) + "\n"
        self.file.write_text(record + record + record.replace("r1", "r2")[:-1])
        self.log.read(self.file)
        row = self.log.report(time.time(), "")["days"][0]
        self.assertEqual((row["day"], row["counts"]), ("2026-12-25", [100,40,50,20,1]))
        with self.file.open("a") as f:
            f.write("\n" + record.replace(self.tid, "other") + "invalid\n")
        self.log.read(self.file)
        self.assertEqual(self.log.report(time.time(), "")["days"][0]["counts"][-1], 2)
        self.file.write_text(record)
        self.log.read(self.file)
        self.assertEqual(self.log.report(time.time(), "")["days"][0]["counts"][-1], 1)

    def test_measurements_and_privacy(self):
        add = self.log.add
        add("event_msg", dict(type="thread_settings_applied", thread_settings=dict(service_tier="priority")), 1)
        add("event_msg", dict(type="task_started", turn_id="a"), 2)
        add("turn_context", dict(turn_id="a", model="sample", effort="high"), 2)
        add("response_item", dict(type="function_call", call_id="x", arguments="PRIVATE"), 3)
        self.assertTrue(self.log.report(3, "")["latest"]["working"])
        add("response_item", dict(type="function_call_output", call_id="x", output="PRIVATE"), 4)
        add("event_msg", dict(type="item_completed", item={"type":"CommandExecution"},
                              started_at_ms=3000, completed_at_ms=4000), 4)
        add("token_usage_record", self.payload, 8)
        add("event_msg", dict(type="task_complete", time_to_first_token_ms=515), 8)
        report = self.log.report(9, "")
        self.assertNotIn("PRIVATE", json.dumps(report))
        self.assertEqual(report["latest"]["first"], 515)
        self.assertFalse(report["latest"]["working"])
        self.assertEqual(report["latest"]["samples"], [10])
        self.assertEqual(report["timings"], [[8,"sample","high","fast",10,515]])
        self.assertEqual(duration([(1,8),(4,9),(9,11)], 2, 10), 8)

    def test_scope(self):
        self.file.touch()
        service = Monitor(self.root)
        self.addCleanup(service.executor.shutdown)
        self.assertEqual(set(service.scan({self.tid})["reports"]), {self.tid})
        self.assertFalse(service.scan(set())["reports"])
        self.assertFalse(service.cache)
