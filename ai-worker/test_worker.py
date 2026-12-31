"""Offline tests, no model, external files or live network required."""
from datetime import datetime, timedelta, timezone
import hashlib
import io
import json
import subprocess
import sys
import select
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch
import uuid

import worker
from local_model import Ollama
from runtime_limits import execution_slot
from transport import Client, Lost, Offline, SKIPPED, WorkerError, download_budget_seconds, endpoint, validate


def assignment(data=b"video"):
    ticket = dict(jobId=str(uuid.uuid4()), videoId=12, attempt=1, sha256=hashlib.sha256(data).hexdigest())
    expiry = datetime.now(timezone.utc) + timedelta(seconds=90)
    return dict(ticket=ticket, sizeBytes=len(data), leaseUntil=expiry.isoformat(), operation="ANALYZE")


def response(body, job):
    stream = io.BytesIO(body)
    stream.status = 200
    stream.getheader = {"Content-Type": "application/octet-stream", "Content-Length": str(job["sizeBytes"]),
                        "X-Media-SHA256": job["ticket"]["sha256"]}.get
    return stream


class WorkerTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.path = self.root / "current.part"
        self.job = assignment()
        self.delays = []
        self.client = Client("https://worker.invalid", "synthetic", self.delays.append)

    @patch("transport.connect")
    def test_pause_and_health_report(self, connect):
        online = io.BytesIO(b'{"status":"ONLINE"}')
        online.status = 200
        paused = Mock(status=204)
        paused.getheader.side_effect = {"X-Worker-Paused": "1"}.get
        wire = connect.return_value
        wire.getresponse.side_effect = [online, paused]
        self.client.send("check", {}, model_available=False)
        headers = wire.request.call_args.args[-1]
        self.assertEqual(headers["X-Worker-Version"], "1.3.0")
        self.assertEqual(headers["X-Model-Available"], "false")
        model = Mock()
        self.assertEqual(worker.drain(self.client, model, self.root, threading.Event()), 0)
        model.analyze.assert_not_called()
        self.assertEqual(wire.request.call_count, 2)

    def test_content_review_is_advisory_and_fails_uncertain(self):
        model = Ollama("http://127.0.0.1", "moondream", "ffmpeg")
        with patch.object(model, "frames", return_value=b"synthetic"), patch.object(model, "request") as ask:
            ask.return_value = {"response": '"VIOLENCE"'}
            self.assertEqual("VIOLENCE", model.review(self.path))
            ask.return_value = {"response": '"unexpected"'}
            self.assertEqual("UNCERTAIN", model.review(self.path))
            ask.return_value = {"response": "malformed"}
            self.assertEqual("UNCERTAIN", model.review(self.path))

    def test_connections(self):
        for url in ["http://example.org", "https://a:b@example.org", "https://a/?key=x", "https://a/api"]:
            with self.assertRaises(WorkerError):
                endpoint(url)
        with self.assertRaises(WorkerError):
            endpoint("https://example.org", local=True)
        for name in ["remote-cloud", "vendor:cloud"]:
            with self.assertRaises(WorkerError):
                Ollama("http://127.0.0.1", name, "ffmpeg")

    @patch("transport.connect")
    def test_redirect_is_never_followed(self, connection):
        connection.return_value.getresponse.return_value.status = 307
        with self.assertRaises(WorkerError):
            self.client.send("check", {})
        self.assertEqual(1, connection.call_count)

    @patch("transport.connect")
    def test_bounded_outage(self, connection):
        connection.return_value.request.side_effect = TimeoutError()
        with self.assertRaises(Offline):
            self.client.send("claim", {})
        self.assertEqual([1, 2, 4, 8], self.delays)

    def test_download_size_budget(self):
        mib = 1024**2
        self.assertEqual(135, download_budget_seconds(1))
        self.assertEqual(173, download_budget_seconds(64 * mib))
        self.assertEqual(1045, download_budget_seconds(500 * mib))
        for size in (0, -1, 500 * mib + 1):
            with self.assertRaises(WorkerError):
                download_budget_seconds(size)

    def test_large_download_exceeds_old_deadline(self):
        # Synthetic 64 MiB response; advance the fake clock without sleeping.
        block = bytes(65536)
        count = 1024
        size = len(block) * count
        digest = hashlib.sha256()
        for _ in range(count):
            digest.update(block)
        wire = Mock()
        wire.getheader.side_effect = {
            "Content-Length": str(size),
            "Content-Type": "application/octet-stream",
            "X-Media-SHA256": digest.hexdigest(),
        }.get
        wire.read.side_effect = lambda amount: block[:amount]
        timestamps = iter([0.0] + [i * 0.14 for i in range(1, count + 1)])
        with patch("transport.time.monotonic", side_effect=lambda: next(timestamps)):
            self.client.download(wire, self.path, size, digest.hexdigest())
        self.assertEqual(size, self.path.stat().st_size)
        self.assertEqual(count, wire.read.call_count)

    def test_download_remains_time_bounded(self):
        wire = response(b"video", self.job)
        with patch("transport.time.monotonic", side_effect=[0.0, 136.0]):
            with self.assertRaises(ConnectionError):
                self.client.download(wire, self.path, 5, self.job["ticket"]["sha256"])

    @patch("transport.connect")
    def test_restart_partial_transfer(self, connection):
        connection.return_value.getresponse.side_effect = [response(b"vi", self.job), response(b"video", self.job)]
        self.client.send("download", self.job["ticket"], self.path, 5)
        self.assertEqual([1], self.delays)
        self.assertEqual(b"video", self.path.read_bytes())

    @patch("transport.connect")
    def test_invalid_checksum_cleans_up_without_model_failure(self, connection):
        connection.return_value.getresponse.return_value = response(b"other", self.job)
        model = Mock()
        with self.assertRaises(WorkerError):
            worker.process(self.client, model, self.job, self.path)
        self.assertFalse(self.path.exists())
        model.analyze.assert_not_called()
        self.assertEqual(1, connection.call_count)

    def test_resume_from_sleep_requires_original_lease(self):
        for changed in [assignment(), {**self.job, "sizeBytes": 123},
                        {**self.job, "ticket": dict(self.job["ticket"], attempt=2)}]:
            api, model = Mock(), Mock()
            api.send.side_effect = [None, changed]
            model.analyze.return_value = ("complete", {})
            with self.assertRaises(Lost):
                worker.process(api, model, self.job, self.path)
            self.assertEqual(["download", "status"], [c.args[0] for c in api.send.call_args_list])
        with self.assertRaises(Lost):
            validate(dict(self.job, leaseUntil="2020-01-01T00:00:00Z"))

    def test_stale_heartbeat_stops_completion(self):
        api = Mock()
        api.send.side_effect = Lost("stale")
        lease = worker.Lease(api, self.job)
        with patch.object(lease.stop, "wait", return_value=False):
            lease.renew()
        with self.assertRaises(Lost):
            lease.check()
        api.send.assert_called_once_with("heartbeat", self.job["ticket"])

    def test_skip_then_stop_preserves_unowned_files(self):
        self.path.write_bytes(b"partial")
        api, model = Mock(), Mock()
        api.send.side_effect = [SKIPPED, self.job, None, self.job, {"status": "ALREADY_APPLIED"}]
        def run(*_):
            (self.root / "stop").touch()
            return "complete", {"result": "READY"}
        model.analyze.side_effect = run
        worker.drain(api, model, self.root, threading.Event())
        self.assertEqual(5, api.send.call_count)
        self.assertEqual(b"partial", self.path.read_bytes())
        self.assertEqual({self.path, self.root / "stop"}, set(self.root.iterdir()))

    @patch("transport.connect")
    def test_good_corrupt_good(self, connect):
        def reply(data):
            wire = io.BytesIO(json.dumps(data).encode())
            wire.status = 200
            return wire
        replies = []
        jobs = [assignment() for _ in range(3)]
        for job, data in zip(jobs, [b"video", b"other", b"video"]):
            replies.extend([reply(job), response(data, job), reply(job), reply({"status": "APPLIED"})])
        replies.append(Mock(status=204, getheader=Mock(return_value=None)))
        connect.return_value.getresponse.side_effect = replies
        model = Mock()
        model.analyze.return_value = ("complete", {"result": "READY"})
        self.assertEqual(1, worker.drain(self.client, model, self.root, threading.Event()))
        self.assertEqual([jobs[i]["ticket"] for i in [0, 2]], [c.args[1] for c in model.analyze.call_args_list])
        self.assertEqual({"error": "MEDIA_INVALID", "ticket": jobs[1]["ticket"]},
                         json.loads(connect.return_value.request.call_args_list[7].args[2]))
        self.assertFalse(list(self.root.iterdir()))
        model.health.assert_not_called()

    @unittest.skipUnless(sys.platform == "linux" and Path("/proc/self/fd").is_dir(), "Linux /proc required")
    def test_killed_linux_attempt_leaves_no_named_directory(self):
        # Exercise the actual attempt entry point in a child, not a cleanup mock.
        # The child deliberately dies while its anonymous media bytes are open.
        code = """
import sys, time
from pathlib import Path
import worker

def process(client, model, job, path, *, anonymous=False, volume=None):
    assert anonymous
    path.write_bytes(b"synthetic")
    print("ready", flush=True)
    time.sleep(60)

worker.process = process
worker.attempt(None, None, {}, Path(sys.argv[1]))
"""
        child = subprocess.Popen([sys.executable, "-B", "-c", code, str(self.root)],
                                 cwd=Path(worker.__file__).parent, stdout=subprocess.PIPE,
                                 stderr=subprocess.PIPE, text=True)
        try:
            self.assertTrue(select.select([child.stdout], [], [], 10)[0], "Child never entered attempt")
            self.assertEqual("ready", child.stdout.readline().strip())
            child.kill()
            child.communicate(timeout=10)
            self.assertEqual([], list(self.root.iterdir()))
        finally:
            if child.poll() is None:
                child.kill()
            child.communicate(timeout=10)

    def test_named_fallback_is_cleaned(self):
        def process(client, model, job, path):
            self.assertTrue(path.parent.name.startswith("attempt-"))
            path.write_bytes(b"synthetic")
            return "complete"
        with patch.object(worker.sys, "platform", "win32"), patch.object(worker, "process", side_effect=process):
            self.assertEqual("complete", worker.attempt(None, None, {}, self.root))
        self.assertEqual([], list(self.root.iterdir()))

    def test_single_process(self):
        with execution_slot(self.root):
            with self.assertRaises(WorkerError), execution_slot(self.root):
                self.fail("double start")

    def test_bad_assignments(self):
        for size in (-1, 0, True, 524288001):
            with self.assertRaises(WorkerError):
                validate(dict(self.job, sizeBytes=size))

    def test_model_contract(self):
        model = Ollama("http://127.0.0.1", "moondream", "ffmpeg")
        model.frames = Mock(return_value=b"frames")
        model.request = Mock(return_value={"models": [{"name": "moondream:latest", "remote_host": "external"}]})
        self.assertFalse(model.health()["available"])
        model.health = Mock(return_value={"available": True})
        for letter, expected in [("A", "READY"), ("K", "UNKNOWN"), ("!", "INVALID_RESPONSE")]:
            model.request.return_value = {"response": json.dumps(letter)}
            _, dto = model.analyze(self.path, self.job["ticket"])
            self.assertEqual(expected, dto.get("result") or dto.get("error"))


if __name__ == "__main__":
    unittest.main()
