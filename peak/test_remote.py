import unittest
from remote import DesktopRelay

class TestDesktopRelay(unittest.TestCase):
    def setUp(self):
        self.now = 100
        self.r = DesktopRelay(lambda: self.now)
        self.host = dict(share="a"*32, pin="12345678", control=True)
        self.phone = dict(share="a"*32, client="b"*32)
        self.frame = dict(frame="c"*32, image="/9j/2Q==")
        self.action = dict(op="command", frame="c"*32, id="d"*32, kind="click", x=.1, y=.5)
        self.assertFalse(self.r.mac(self.host)["watch"])
    def pair(self):
        self.assertTrue(self.r.phone(dict(self.phone, op="join",pin="12345678"), owner=True)["ok"])
        self.assertTrue(self.r.mac({**self.host,**self.frame})["watch"])
    def send(self, **values):
        return self.r.phone({**self.phone,**values}, owner=True)
    def test_owner_can_reuse_hub_login(self):
        self.assertFalse(self.r.phone(dict(self.phone,op="join",owner=True))["ok"])
        self.assertTrue(self.r.phone(dict(self.phone,op="join"), owner=True)["ok"])
        self.assertFalse(self.r.phone(dict(self.phone,op="join",share="9"*32), owner=True)["ok"])
        self.assertFalse(self.r.phone(dict(self.phone,op="join",client="e"*32), owner=True)["ok"])
        self.assertFalse(self.send(**self.action)["ok"])

    def test_no_leaks(self):
        self.assertFalse(self.send(op="join",pin="00000000")["ok"])
        self.pair()
        self.assertNotIn("image",self.send(op="read",client="e"*32))
        self.assertNotIn("pin",self.r.phone(dict(op="status")))
        self.assertNotIn("image",self.r.phone(dict(op="status")))
        self.assertTrue(self.send(op="read")["image"])
        self.assertFalse(self.send(op="join",client="e"*32,pin="12345678")["ok"])
    def test_no_replay(self):
        self.pair()
        self.assertTrue(self.send(**self.action)["ok"])
        self.assertIn("command", self.r.mac(self.host))
        self.assertNotIn("command", self.r.mac(self.host))
        self.r.mac(dict(self.host,ack="d"*32,result="done"))
        self.assertEqual(self.send(op="read")["result"], "done")
        self.send(**self.action)
        self.assertNotIn("command", self.r.mac(self.host))
    def test_expiry_and_revoke(self):
        self.pair()
        self.send(**self.action)
        self.now += 7
        self.assertNotIn("command", self.r.mac(self.host))
        self.assertNotIn("image", self.send(op="read"))
        self.r.mac(dict(self.host,stop=True))
        self.assertFalse(self.r.phone({"op":"status"})["online"])
    def test_reject_bad_or_readonly(self):
        self.pair()
        for bad in [dict(kind="shell"),dict(x=1.1),dict(x=float("nan")),dict(frame="e"*32),
                    dict(kind="type",text="bad\n")]:
            self.assertFalse(self.send(**{**self.action,**bad})["ok"])
        self.r.mac(dict(self.host,control=False))
        self.assertFalse(self.send(**self.action)["ok"])
    def test_leave_and_pair_throttle(self):
        self.pair()
        self.send(op="leave")
        self.assertFalse(self.r.mac(self.host)["watch"])
        for _ in range(5):
            self.send(op="join",pin="11111111")
        self.assertFalse(self.send(op="join",pin="12345678")["ok"])
    def test_idle_clears_on_heartbeat(self):
        self.pair()
        self.now += 18
        self.assertFalse(self.r.mac(self.host)["watch"])
        self.assertNotIn("image",self.send(op="read"))

    def test_screen_gate_is_never_a_share(self):
        self.r.mac(dict(self.host,stop=True,reason="locked"))
        self.assertEqual("locked", self.send(op="status")["reason"])
        self.assertFalse(self.send(op="status")["online"])
        self.assertFalse(self.send(op="availability",reason="permission")["ok"])
        self.assertTrue(self.r.mac(dict(op="availability", reason="permission"))["ok"])
        self.assertFalse(self.r.mac(dict(op="availability", reason="private text"))["ok"])
        self.assertEqual("permission", self.send(op="status")["reason"])
        self.assertNotIn("reason", self.r.phone(dict(op="status")))
        self.assertFalse(self.send(op="join")["ok"])
        self.now += 43201
        self.assertNotIn("reason", self.send(op="status"))

    def test_deadline_ends_view_even_before_heartbeat_timeout(self):
        self.pair()
        self.r.mac(dict(self.host, remaining=4))
        self.assertNotIn("remaining", self.r.phone(dict(op="status")))
        self.now += 3
        self.assertEqual(1, self.send(op="status")["remaining"])
        self.now += 1
        status = self.send(op="status")
        self.assertFalse(status["online"])
        self.assertEqual("expired", status["reason"])
        self.assertNotIn("remaining", status)
        self.assertNotIn("image", self.send(op="read"))
        self.assertFalse(self.send(**self.action)["ok"])

    def test_new_share_replaces_reason_and_ignores_late_failure(self):
        self.r.mac(dict(self.host,stop=True,reason="expired"))
        self.r.mac(dict(self.host,remaining=3600))
        self.assertFalse(self.r.mac(dict(op="availability", reason="permission"))["ok"])
        data = self.send(op="status")
        self.assertNotIn("reason", data)
        self.assertTrue(data["online"])
        self.now += 3
        self.assertEqual(3597,self.send(op="status")["remaining"])
        self.now += 10
        self.assertEqual("offline", self.send(op="status")["reason"])
        self.assertFalse(self.send(op="status")["online"])

if __name__ == "__main__":
    unittest.main()
