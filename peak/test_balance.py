import unittest
from unittest.mock import Mock, patch

from balance import BalanceCache, normalize


class BalanceTest(unittest.TestCase):
    def setUp(self):
        self.row = dict(currency="CNY", total_balance="3.2021", topped_up_balance="3.20",
                        granted_balance="0.0021", extra="not forwarded")

    def test_currency_and_allowlist(self):
        snapshot = normalize(dict(is_available=True, balance_infos=[
            self.row, dict(self.row, currency="USD")]))
        self.assertEqual(set(snapshot["balances"]), {"CNY", "USD"})
        self.assertEqual(snapshot["balances"]["CNY"], dict(total="3.2021", paid="3.20", gift="0.0021"))
        self.assertNotIn("extra", str(snapshot))
        self.assertFalse(normalize(dict(is_available=False, balance_infos=[self.row]))["available"])

    def test_malformed_data_never_becomes_zero(self):
        for rows in [[], [self.row]*2, [dict(self.row, currency="bad")],
                     [dict(self.row, total_balance="NaN")], [dict(self.row, granted_balance=None)]]:
            with self.assertRaises(ValueError):
                normalize(dict(is_available=False, balance_infos=rows))

    def test_cache_refresh_error_and_recovery(self):
        result = normalize(dict(is_available=True, balance_infos=[self.row]))
        fetch = Mock(side_effect=[OSError("private"), result, OSError("private"), result])
        cache = BalanceCache(fetch)
        with patch("balance.time.monotonic") as now:
            now.return_value = 0
            self.assertEqual(cache.get(), dict(ok=False, snapshot=None))
            now.return_value = 5
            self.assertFalse(cache.get(True)["ok"])
            now.return_value = 12
            old = cache.get(True)
            self.assertTrue(old["ok"])
            now.return_value = 150
            self.assertEqual(old, cache.get())
            stale = cache.get(True)
            self.assertFalse(stale["ok"])
            self.assertEqual(old["snapshot"], stale["snapshot"])
            self.assertNotIn("private", str(stale))
            now.return_value = 181
            self.assertTrue(cache.get()["ok"])
            self.assertEqual(fetch.call_count, 4)
