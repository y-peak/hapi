import unittest
from quota import counters


class QuotaTest(unittest.TestCase):
    def test_plan_label_comes_from_quota_not_date_or_raw_unknown_values(self):
        for plan, expected in (("prolite", "Pro"), ("plus", "Plus"), ("pro", "Pro (More)"),
                               ("promax", "Pro (Max)"), ("free", "Free"), ("unknown", None),
                               ("unrecognized-account-data", None), (None, None)):
            result = counters(dict(rateLimits=dict(planType=plan)), 100)
            self.assertEqual(result.get("subscriptionPlan"), expected)
        fallback = dict(rateLimitsByLimitId=dict(codex=dict(planType="plus")))
        self.assertEqual(counters(fallback, 100)["subscriptionPlan"], "Plus")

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

    def test_period_is_only_a_date_for_the_matching_account(self):
        from quota import subscription_until
        import base64
        import json
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'fixture'
            result = dict(accountId="one", rateLimits=dict(planType="plus"))
            self.assertIsNone(subscription_until(result, 100, path))

            def write(end):
                auth = dict(chatgpt_account_id="one", chatgpt_plan_type="plus",
                            chatgpt_subscription_active_until=end)
                payload = json.dumps({"https://api.openai.com/auth": auth, "exp": 90}).encode()
                encoded = base64.urlsafe_b64encode(payload).decode().rstrip("=")
                path.write_text(json.dumps(dict(auth_mode="chatgpt", tokens=dict(
                    account_id="one", id_token="test." + encoded + ".fixture"))))

            write("1970-01-01T08:05:00+08:00")
            self.assertEqual(subscription_until(result, 100, path), 300)
            self.assertIsNone(subscription_until(result, 300, path))
            self.assertIsNone(subscription_until(dict(result, accountId="other"), 100, path))
            self.assertIsNone(subscription_until(dict(result, rateLimits=dict(planType="free")), 100, path))
            for value in ("invalid", None, "1970-01-01T08:05:00"):
                write(value)
                self.assertIsNone(subscription_until(result, 100, path))
            path.write_text('{"auth_mode":"chatgpt","tokens":{"account_id":"one","id_token":"broken"}}')
            self.assertIsNone(subscription_until(result, 100, path))
