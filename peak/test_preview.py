import base64
import hashlib
import json
from pathlib import Path
import tempfile
import unittest

from preview import PreviewStore, PreviewRelay


class PreviewTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.tid = "11111111-2222-3333-4444-555555555555"
        self.work = self.root / "work"
        self.work.mkdir()
        self.cache = self.root / "private"
        self.store = PreviewStore(self.root, self.cache)
        self.log = self.root / "sessions/2026/12/25" / ("rollout-day-" + self.tid + ".jsonl")
        self.log.parent.mkdir(parents=True)
        self.png = self.work / "预 览.png"
        self.data = b"\x89PNG\r\n\x1a\n" + b"x"*100
        self.png.write_bytes(self.data)
        self.image = hashlib.sha256((self.tid+":a:b:viewed_image").encode()).hexdigest()
        self.add("session_meta", dict(id=self.tid, cwd=str(self.work)))
        self.add("event_msg", dict(type="item_completed", thread_id=self.tid, turn_id="a",
                                   item=dict(type="ImageView", id="b", path=self.png.as_uri())))

    def add(self, kind, payload):
        with self.log.open("a") as f:
            print(json.dumps(dict(type=kind, payload=payload)), file=f)

    def test_preview_limits_and_errors_have_distinct_non_private_reasons(self):
        from preview import read, preview_failure
        with self.assertRaises(ValueError) as size:
            read(self.png, 4)
        for error, reason in [(size.exception, "large"), (PermissionError("/private"), "denied"),
                              (FileNotFoundError("/private"), "missing"), (ValueError("/private"), "unsupported")]:
            self.assertEqual(preview_failure(error), dict(ok=False, reason=reason))

    def test_unresponsive_folder_does_not_hold_the_other_session_or_all_readers(self):
        from concurrent.futures import ThreadPoolExecutor
        other = "22222222-2222-3333-4444-555555555555"
        with ThreadPoolExecutor(2) as pool:
            with self.store.lock(other):
                stalled = pool.submit(self.store.read, other, "image", "0"*64)
                healthy = pool.submit(self.store.read, self.tid, "image", self.image)
                self.assertEqual(base64.b64decode(healthy.result(1)["body"]), self.data)
                self.assertIsInstance(stalled.exception(1.5), TimeoutError)

    def test_capture_before_first_phone_request(self):
        self.store.follow([self.tid])
        self.add("event_msg", dict(type="item_completed", thread_id=self.tid, turn_id="a",
                                   item=dict(type="ImageView", id="next", path=self.png.as_uri())))
        self.store.follow([self.tid])
        self.png.write_bytes(self.data + b"changed")
        key = hashlib.sha256((self.tid+":a:next:viewed_image").encode()).hexdigest()
        result = PreviewStore(self.root, self.cache).read(self.tid, "image", key)
        self.assertEqual(base64.b64decode(result["body"]), self.data)

    def test_image_id_and_restart(self):
        self.assertRaises(ValueError, self.store.read, self.tid, "image", "0"*64)
        found = self.store.read(self.tid, "image", self.image)
        self.assertEqual(base64.b64decode(found["body"]), self.data)
        self.png.unlink()
        after = PreviewStore(self.root, self.cache)
        self.assertEqual(after.read(self.tid, "image", self.image), found)
        with self.assertRaises((ValueError, FileNotFoundError)):
            after.read("22222222-2222-3333-4444-555555555555", "image", self.image)

    def test_page(self):
        (self.work/"css").mkdir()
        (self.work/"css/ui.css").write_text('div{background:url("../预%20览.png")}')
        (self.work/"demo.js").write_text('document.title="ok"')
        html = self.work/"预览.html"
        html.write_text('<link rel="stylesheet" href="css/ui.css"><script src="./demo.js?v=1"></script>'
                        '<img src="https://example.invalid/x.png"><img src="../outside.png">'
                        '<img src="escape.png"><script src="secret.txt"></script>')
        (self.root/"outside.png").write_bytes(self.data)
        (self.work/"escape.png").symlink_to(self.root/"outside.png")
        result = self.store.read(self.tid, "html", "预览.html")
        self.assertEqual({a["path"] for a in result["assets"]}, {"css/ui.css","demo.js",self.png.name})
        self.assertGreater(result["missing"], 0)
        self.assertRaises(ValueError, self.store.read, self.tid, "html", "../outside.html")
        self.assertRaises(ValueError, self.store.read, self.tid, "html", "/etc/passwd")
        self.assertRaises(ValueError, self.store.read, self.tid, "html", "https://site.test/demo.html")

    def test_only_referenced_visualizations(self):
        page = self.root / "visualizations/2026/mock.html"
        page.parent.mkdir(parents=True)
        page.write_text("<h1>设计稿</h1>")
        self.assertRaises(ValueError, self.store.read, self.tid, "html", str(page))
        self.add("response_item", dict(type="message", role="assistant",
                 content=[dict(type="output_text", text="打开 [设计稿]("+str(page)+")")]))
        self.assertEqual(self.store.read(self.tid, "html", str(page))["html"], page.read_text())

    def test_unknown_refs_never_allow_direct_image_reads(self):
        self.assertRaises(ValueError, self.store.read, self.tid, "image", str(self.png))
        self.assertRaises(ValueError, self.store.read, "../foo", "image", self.image)
        self.assertRaises(ValueError, self.store.read, self.tid, "html", "file:///etc/passwd")

    def test_ordered_one_time_upload(self):
        from concurrent.futures import ThreadPoolExecutor
        import time
        relay = PreviewRelay()
        with ThreadPoolExecutor(1) as pool:
            result = pool.submit(relay.request, self.tid, "image", self.image, 1)
            for _ in range(100):
                jobs = relay.take()
                if jobs:
                    break
                time.sleep(.002)
            key = jobs[0]["key"]
            self.assertFalse(relay.take())
            self.assertFalse(relay.accept("bad", 0, True, b"bad"))
            self.assertFalse(relay.accept(key, 1, True, b"bad"))
            self.assertTrue(relay.accept(key, 0, False, b"one"))
            self.assertTrue(relay.accept(key, 3, True, b"two"))
            self.assertEqual(result.result(), b"onetwo")
            self.assertFalse(relay.accept(key, 6, True, b"repeat"))
        self.assertIsNone(relay.request(self.tid, "image", self.image, 0))
        self.assertFalse(relay.pending)
