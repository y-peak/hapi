import unittest
from quota import counters


class QuotaTest(unittest.TestCase):
    def test_only_counters_are_shared(self):
        data = dict(accountId="private", rateLimits=dict(primary=dict(usedPercent=42)),
                    rateLimitsByLimitId=dict(codex=dict(
                        primary=dict(usedPercent=88, windowDurationMins=10080, resetsAt=300),
                        secondary=dict(usedPercent=3, windowDurationMins=300, resetsAt=250),
                        credits=dict(balance="private"))))
        self.assertEqual(counters(data, 100), dict(ok=True, fetched=100, windows=[
            dict(remaining=12, minutes=10080, reset=300), dict(remaining=97, minutes=300, reset=250)]))

    def test_invalid_or_expired_data_does_not_look_full(self):
        self.assertFalse(counters({}, 100)["ok"])
        for raw in (None, -1, float("nan"), "88"):
            self.assertFalse(counters(dict(rateLimits=dict(primary=dict(usedPercent=raw))), 100)["ok"])
        self.assertFalse(counters(dict(rateLimits=dict(primary=dict(usedPercent=0, resetsAt=90))), 100)["ok"])
        self.assertEqual(counters(dict(rateLimits=dict(primary=dict(usedPercent=100))), 100)["windows"][0]["remaining"], 0)
