import asyncio
import os
from pathlib import Path
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

# Keep module initialization, sessions and SQLite out of the real installation.
_SANDBOX = tempfile.TemporaryDirectory()
for name in ('VIDEO_DIR', 'SESSION_DIR', 'DATA_DIR'):
    os.environ[name] = str(Path(_SANDBOX.name) / name)
os.environ['IMPORT_TOKEN'] = 'test-only-import-token-at-least-24-chars'
os.environ['AUTO_IMPORT_ENABLED'] = 'false'
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import common
import importer
import server
import analysis
import storage


class SharedStorageTests(unittest.TestCase):
    def test_publication_never_replaces_existing_bytes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "tg_5.mp4"
            with storage.reserve(root, 4, 0, 0) as first, storage.reserve(root, 4, 0, 0) as second:
                first.path.write_bytes(b"AAAA")
                second.path.write_bytes(b"BBBB")
                self.assertTrue(first.publish(target))
                with self.assertRaises(storage.PublicationConflict):
                    second.publish(target)
            self.assertEqual(b"AAAA", target.read_bytes())
            self.assertEqual([b"BBBB"], [p.read_bytes() for p in root.glob(".conflict-*")])
            with storage.reserve(root, 4, 0, 0) as repeat:
                repeat.path.write_bytes(b"AAAA")
                self.assertFalse(repeat.publish(target))
            self.assertEqual(b"AAAA", target.read_bytes())
            self.assertEqual(8, storage.status(root, 0, 0)["usedBytes"])

    def test_occupied_empty_name_is_not_replaced(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "tg_5.mp4"
            target.touch()
            with storage.reserve(root, 4, 0, 0) as lease:
                lease.path.write_bytes(b"AAAA")
                with self.assertRaises(storage.PublicationConflict):
                    lease.publish(target)
            self.assertEqual(b"", target.read_bytes())
            self.assertEqual([b"AAAA"], [p.read_bytes() for p in root.glob(".conflict-*")])
    def test_partial_bytes_not_double_counted_and_stale_lease_reclaimed(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".trash").mkdir()
            (root / ".trash" / "old.jpg").write_bytes(b"xyz")
            with storage.reserve(root, 8, 12, 0) as lease:
                lease.path.write_bytes(b"123")
                state = storage.status(root, 12, 0)
                self.assertEqual((6, 5, 1), (state["usedBytes"], state["reservedBytes"], state["availableBytes"]))
                with self.assertRaisesRegex(storage.StoragePaused, "quota"), storage.reserve(root, 2, 12, 0):
                    self.fail("overbooking")
                os.utime(lease.marker, (1, 1))
                self.assertEqual(0, storage.status(root, 12, 0)["reservedBytes"])
                with self.assertRaises(RuntimeError):
                    lease.publish(root / "too-late.mp4")
            self.assertEqual([".trash"], [p.name for p in root.iterdir()])

    def test_disk_reserve_even_when_quota_disabled(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(storage.shutil, "disk_usage") as usage:
            root = Path(tmp)
            usage.return_value = SimpleNamespace(free=100)
            with self.assertRaisesRegex(storage.StoragePaused, "disk_reserve"), storage.reserve(root, 11, 0, 90):
                self.fail("disk reserve consumed")
            self.assertEqual(10, storage.status(root, 0, 90)["availableBytes"])

    def test_health_reports_pause_and_recovery(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(server, "VIDEO_DIR", Path(tmp)), \
                patch.object(common, "STATE_DB", Path(tmp) / "state.sqlite3"):
            with common.db() as conn:
                common.begin_job(conn, 7, "tg_7.mp4")
                common.pause_job(conn, 7, 100, "quota")
            conn.close()
            client = server.app.test_client()
            with patch.object(server, "MAX_STORAGE_BYTES", 10):
                body = client.get("/health").json
                self.assertEqual((1, 100, "quota"), (body["pausedJobs"], body["requiredBytes"], body["pauseReason"]))
            with patch.object(server, "MAX_STORAGE_BYTES", 0):
                self.assertIsNone(client.get("/health").json["pauseReason"])


class AnalysisTests(unittest.TestCase):
    def test_internal_import_redirect_is_not_followed_or_treated_as_definitive_rejection(self):
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}), \
                patch.object(importer.requests, "post", return_value=SimpleNamespace(is_redirect=True)) as post:
            with self.assertRaises(RuntimeError):
                importer.send_to_backend(7, "tg_7.mp4", {"original_name":"example.mp4"}, None, None,
                                         {"title":"fixture","category":None,"tags":None,"confidence":None},
                                         "a"*64, 10)
            self.assertFalse(post.call_args.kwargs["allow_redirects"])

    def test_cloud_import_does_not_invoke_analysis_or_claim_failure(self):
        with patch.dict(os.environ, {"IMPORT_AI_ENABLED": "false"}), patch.object(importer, "analyze_preview") as analyze:
            metadata = importer.import_metadata(Path("a.mp4"), 7, 3)
            analyze.assert_not_called()
            self.assertIsNone(metadata["confidence"])
            self.assertIsNone(metadata.get("aiStatus"))
            self.assertIsNone(metadata.get("aiError"))

    def test_upload_review_never_uses_remote_model_proxy_or_redirect(self):
        with patch.object(analysis, "OLLAMA_URL", "https://external.invalid"), patch.object(analysis.requests, "Session") as session:
            self.assertEqual("UNCERTAIN", analysis.review_media(Path("video.mp4"), 2))
            session.assert_not_called()
        with patch.object(analysis, "OLLAMA_URL", "http://host.docker.internal:11434"), \
                patch.object(analysis, "OLLAMA_MODEL", "local"), patch.object(analysis, "montage", return_value=b"frames"), \
                patch.object(analysis.requests, "Session") as session:
            wire = session.return_value.__enter__.return_value
            wire.get.return_value.status_code = 200
            wire.get.return_value.json.return_value = {"models": [{"name": "local:latest"}]}
            wire.post.return_value.status_code = 200
            wire.post.return_value.json.return_value = {"response": '"SENSITIVE"'}
            self.assertEqual("SENSITIVE", analysis.review_media(Path("video.mp4"), 2))
            self.assertFalse(wire.trust_env)
            self.assertFalse(wire.post.call_args.kwargs["allow_redirects"])
            wire.post.reset_mock()
            wire.get.return_value.json.return_value = {"models": [{"name": "local:latest", "remote_model": "cloud"}]}
            self.assertEqual("UNCERTAIN", analysis.review_media(Path("video.mp4"), 2))
            wire.post.assert_not_called()

    def test_disabled_ollama_does_not_open_network_connection(self):
        with patch.object(analysis, "OLLAMA_URL", ""), patch.object(analysis.requests, "get") as get:
            self.assertFalse(analysis.model_health()["available"])
            get.assert_not_called()


    def test_health_is_protected_and_checks_the_configured_local_model(self):
        client = server.app.test_client()
        self.assertEqual(401, client.get("/ai/health").status_code)
        with patch.object(analysis, "OLLAMA_MODEL", "local"), patch.object(analysis.requests, "get") as get:
            get.return_value.json.return_value = {"models": [{"name": "other:latest"}]}
            self.assertEqual("MODEL_MISSING", analysis.model_health()["error"])
            get.return_value.json.return_value = {"models": [{"name": "local:latest"}]}
            self.assertTrue(client.get("/ai/health", headers={"X-Import-Token": common.IMPORT_TOKEN}).json["available"])
            get.return_value.json.return_value["models"][0]["remote_host"] = "remote"
            self.assertFalse(analysis.model_health()["available"])

    @patch.object(analysis, "model_health")
    @patch.object(analysis, "indexed_topic")
    def test_fast_path_does_not_require_ollama(self, indexed, health):
        indexed.return_value = dict(category="Игры", tags="игры, геймплей", confidence=0.7, margin=0.05)
        data = analysis.analyze(Path("a.mp4"), 2, 1)
        health.assert_not_called()
        self.assertEqual(("READY", "Игры"), (data["aiStatus"], data["category"]))
        indexed.return_value = None
        health.return_value = dict(available=False, error="MODEL_UNAVAILABLE")
        self.assertEqual("FAILED", analysis.analyze(Path("a.mp4"), 2, 1)["aiStatus"])

    @patch.object(analysis, "montage", return_value=b"frames")
    @patch.object(analysis, "model_health", return_value=dict(available=True))
    @patch.object(analysis, "indexed_topic")
    @patch.object(analysis.requests, "post")
    def test_uncertainty_disagreement_and_invalid_reply_are_distinct(self, post, indexed, *_):
        indexed.return_value = dict(category="Игры", tags="игры", confidence=0.55, margin=0.02)
        for answer, expected in (("K", "UNKNOWN"), ("A", "UNKNOWN"), ("B", "READY"), ("bad", "FAILED")):
            post.return_value.json.return_value = {"response": answer}
            result = analysis.analyze(Path("a.mp4"), 10, 1)
            self.assertEqual(expected, result["aiStatus"])
            self.assertEqual(expected == "FAILED", bool(result["aiError"]))

    def test_model_uses_the_same_frames_as_the_index(self):
        clip = {"category": "Другое", "margin": 0, "montage": "ZW5jb2RlZA==", "sceneTags": ["школа", "школа", "!"]}
        with patch.object(analysis, "indexed_topic", return_value=clip), \
                patch.object(analysis, "model_health", return_value={"available": True}), \
                patch.object(analysis, "montage") as fallback, patch.object(analysis.requests, "post") as post:
            post.return_value.json.return_value = {"response": "B"}
            data = analysis.analyze(Path("a.mp4"), 2, 1)
            self.assertEqual("Игры", data["category"])
            self.assertEqual("игры, школа", data["tags"])
            self.assertEqual([clip["montage"]], post.call_args.kwargs["json"]["images"])
            fallback.assert_not_called()


class ReprocessTests(unittest.TestCase):
    def test_reprocess_generates_fresh_media_names_every_time(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'video.mp4').write_bytes(b'video')
            item = {'id': 1, 'storedFileName': 'video.mp4', 'previewFileName': 'old.jpg', 'thumbnailSheetFileName': 'old-sheet.jpg'}
            with patch.object(importer, 'VIDEO_DIR', root), \
                 patch.object(importer, 'make_preview', return_value='new.jpg') as preview, \
                 patch.object(importer, 'make_thumbnail_sheet', return_value='new-sheet.jpg') as sheet, \
                 patch.object(importer, 'probe_duration', return_value=10), \
                 patch.object(importer, 'analyze_preview', return_value={'category': 'Другое', 'tags': 'видео', 'confidence': 0.3}):
                importer.analyze_existing_items([item], reprocess=True)
                importer.analyze_existing_items([item], reprocess=True)
                self.assertNotEqual(preview.call_args_list[0].args[1], preview.call_args_list[1].args[1])
                self.assertNotEqual(sheet.call_args_list[0].args[1], sheet.call_args_list[1].args[1])


class ImportApiTests(unittest.TestCase):
    def test_malformed_analysis_batch_is_rejected_before_processing(self):
        client = server.app.test_client()
        headers = {'X-Import-Token': common.IMPORT_TOKEN}
        for endpoint in ('/analyze-existing', '/reprocess-existing'):
            for body in ([], {'videos': 'invalid'}, {'videos': [{'id': 'invalid'}]}):
                with patch.object(server, 'analyze_existing_items') as analyze:
                    response = client.post(endpoint, json=body, headers=headers)
                    self.assertEqual(response.status_code, 400)
                    analyze.assert_not_called()

    def test_invalid_retry_limit_and_non_object_body_return_bad_request(self):
        client = server.app.test_client()
        headers = {'X-Import-Token': common.IMPORT_TOKEN}
        for body in ({'limit': 'invalid'}, ['invalid']):
            response = client.post('/retry-failed', json=body, headers=headers)
            self.assertEqual(response.status_code, 400)

    def test_unknown_route_preserves_not_found_status(self):
        response = server.app.test_client().get('/missing', headers={'X-Import-Token': common.IMPORT_TOKEN})
        self.assertEqual(response.status_code, 404)


class ImportFailureTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.root = Path(self.directory.name)
        self.conn = common.db()
        self.conn.execute('DELETE FROM imported_messages')
        self.conn.execute('DELETE FROM import_jobs')
        self.conn.execute('DELETE FROM paused_imports')
        self.conn.commit()
        self.counters = dict(downloaded=0, registered=0, skipped=0, previewed=0)
        self.meta = dict(size=3, original_name='clip.mp4', duration=10)
        self.message = SimpleNamespace(id=123, download_media=AsyncMock())
        self.patches = [
            patch.object(importer, 'VIDEO_DIR', self.root),
            patch.object(importer, 'get_video_meta', return_value=self.meta),
            patch.object(importer, 'MAX_STORAGE_BYTES', 0),
            patch.object(importer, 'MAX_VIDEO_SIZE_BYTES', 100),
            patch.object(importer, 'make_preview', return_value=None),
            patch.object(importer, 'make_thumbnail_sheet', return_value=None),
            patch.object(importer, 'analyze_preview', return_value={}),
            patch.object(importer, 'send_to_backend', return_value={'saved': True}),
        ]
        for p in self.patches:
            p.start()

    def tearDown(self):
        for p in reversed(self.patches):
            p.stop()
        self.conn.close()
        self.directory.cleanup()

    async def run_message(self):
        return await importer.process_message(self.conn, self.message, self.counters)

    async def test_strict_cloud_import_never_decodes_or_invokes_ai_before_registration(self):
        async def download(file):
            file.write(b"123")
        self.message.download_media.side_effect = download
        response = {"saved": True, "video": {"previewUrl": "/api/videos/7/preview"}}
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true", "IMPORT_AI_ENABLED": "true"}), \
                patch.object(importer, "send_to_backend", return_value=response) as send, \
                patch.object(importer, "probe_duration") as probe, \
                patch.object(importer, "import_metadata") as metadata:
            await self.run_message()
            probe.assert_not_called()
            metadata.assert_not_called()
            importer.make_preview.assert_not_called()
            importer.make_thumbnail_sheet.assert_not_called()
            self.assertEqual((None, None), send.call_args.args[3:5])
            self.assertEqual(1, self.counters["previewed"])
            self.assertTrue(common.is_imported(self.conn, 123))

    async def test_strict_cloud_rejection_cleans_new_file_but_timeout_preserves_it(self):
        async def download(file):
            file.write(b"123")
        self.message.download_media.side_effect = download
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}), \
                patch.object(importer, "send_to_backend", side_effect=importer.ImportRejected("INVALID_MEDIA")):
            with self.assertRaises(importer.ImportRejected):
                await self.run_message()
            self.assertFalse((self.root / "tg_123.mp4").exists())
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}), \
                patch.object(importer, "send_to_backend", side_effect=TimeoutError()):
            with self.assertRaises(TimeoutError):
                await self.run_message()
            self.assertEqual(b"123", (self.root / "tg_123.mp4").read_bytes())

    async def test_backend_redirect_does_not_authorize_file_cleanup(self):
        async def download(file):
            file.write(b"123")
        self.message.download_media.side_effect = download
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}), \
                patch.object(importer, "send_to_backend", side_effect=RuntimeError("Unexpected backend redirect")):
            with self.assertRaisesRegex(RuntimeError, "Unexpected backend redirect"):
                await self.run_message()
            self.assertEqual(b"123", (self.root / "tg_123.mp4").read_bytes())

    async def test_strict_cloud_rejects_truncated_download(self):
        async def download(file):
            file.write(b"12")
        self.message.download_media.side_effect = download
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}):
            with self.assertRaisesRegex(ValueError, "length differs"):
                await self.run_message()
            self.assertFalse((self.root / "tg_123.mp4").exists())
            importer.send_to_backend.assert_not_called()

    async def test_preview_quota_failure_releases_only_new_media(self):
        async def download(file):
            file.write(b"123")
        self.message.download_media.side_effect = download
        (self.root / "preview_123.jpg").write_bytes(b"existing")
        with patch.object(importer, "make_thumbnail_sheet", side_effect=storage.StoragePaused("quota", 20)):
            with self.assertRaises(storage.StoragePaused) as error:
                await self.run_message()
        self.assertEqual(23, error.exception.required)
        self.assertEqual(["preview_123.jpg"], [p.name for p in self.root.iterdir()])

    async def test_pause_stops_batch_and_regular_import_resumes_deferred_first(self):
        async def download(file):
            file.write(b"123")
        self.message.download_media.side_effect = download
        attempted = []

        async def messages(*args, **kwargs):
            attempted.append(123)
            yield self.message
            attempted.append(124)
            yield SimpleNamespace(id=124)

        telegram = MagicMock()
        telegram.__aenter__.return_value = telegram
        telegram.get_entity = AsyncMock(return_value=1)
        telegram.iter_messages = messages
        telegram.get_messages = AsyncMock(return_value=[self.message])
        with patch.object(importer, "client", return_value=telegram), patch.object(importer, "chat_ref", return_value=1):
            with patch.object(importer, "MAX_STORAGE_BYTES", 2):
                paused = await importer.run_import(limit=2)
                self.assertEqual("paused", (await importer.run_import(limit=2))["status"])
                self.assertEqual(1, telegram.get_entity.await_count)
            self.assertEqual(("paused", "quota", 3, 0), (paused["status"], paused["pauseReason"],
                                                        paused["requiredBytes"], paused["errors"]))
            self.assertEqual([123], attempted)
            self.assertEqual([123], common.paused_message_ids(self.conn, 10))
            self.message.download_media.assert_not_called()
            resumed = await importer.run_import(limit=1)
            self.assertEqual("done", resumed["status"])
            self.assertEqual(1, resumed["registered"])
            self.assertFalse(common.paused_message_ids(self.conn, 10))
            telegram.get_messages.assert_awaited_once_with(1, ids=[123])

    async def test_verified_duplicate_drops_only_new_files_and_keeps_canonical_name(self):
        async def download(file):
            Path(file).write_bytes(b'abc')
        self.message.download_media.side_effect = download
        (self.root / 'original.mp4').write_bytes(b'abc')
        (self.root / 'thumbs_123.jpg').write_bytes(b'prior')
        def preview(*args):
            (self.root / 'preview_123.jpg').write_bytes(b'new')
            args[-1].add("preview_123.jpg")
            return 'preview_123.jpg'
        with patch.object(importer, 'make_preview', side_effect=preview), \
             patch.object(importer, 'make_thumbnail_sheet', return_value='thumbs_123.jpg'), \
             patch.object(importer, 'send_to_backend', return_value={'saved': False, 'duplicateOfFile': 'original.mp4'}):
            await self.run_message()
        self.assertEqual({p.name for p in self.root.iterdir()}, {'original.mp4', 'thumbs_123.jpg'})
        self.assertEqual(self.conn.execute('SELECT file_name FROM import_jobs WHERE message_id=123').fetchone()[0], 'original.mp4')
        self.assertEqual(self.counters['skipped'], 1)

    async def test_repeat_or_legacy_registration_keeps_download(self):
        async def download(file):
            Path(file).write_bytes(b'abc')
        self.message.download_media.side_effect = download
        with patch.object(importer, 'send_to_backend', return_value={'saved': False}):
            await self.run_message()
        self.assertEqual((self.root / 'tg_123.mp4').read_bytes(), b'abc')
        (self.root / 'other.mp4').write_bytes(b'abc')
        with patch.object(importer, 'send_to_backend', return_value={'saved': False, 'duplicateOfFile': 'other.mp4'}):
            await self.run_message()
        self.assertEqual((self.root / 'tg_123.mp4').read_bytes(), b'abc')

    async def test_racing_same_bytes_are_not_owned_by_import_attempt(self):
        async def download(file):
            file.write(b"abc")
            (self.root / "tg_123.mp4").write_bytes(b"abc")
        self.message.download_media.side_effect = download
        with patch.dict(os.environ, {"IMPORT_STRICT_MEDIA": "true"}), \
                patch.object(importer, "send_to_backend", side_effect=importer.ImportRejected("INVALID_MEDIA")):
            with self.assertRaises(importer.ImportRejected):
                await self.run_message()
        self.assertEqual(b"abc", (self.root / "tg_123.mp4").read_bytes())

    async def test_interrupted_download_cleans_part(self):
        async def download(file):
            Path(file).write_bytes(b'partial')
            raise OSError('network interrupted')
        self.message.download_media.side_effect = download
        with self.assertRaises(OSError):
            await self.run_message()
        self.assertEqual(list(self.root.iterdir()), [])

    async def test_cancelled_download_cleans_part(self):
        async def download(file):
            Path(file).write_bytes(b'partial')
            raise asyncio.CancelledError()
        self.message.download_media.side_effect = download
        with self.assertRaises(asyncio.CancelledError):
            await self.run_message()
        self.assertEqual(list(self.root.iterdir()), [])

    async def test_oversize_validation_is_recordable_and_retryable(self):
        self.meta['size'] = 101
        with self.assertRaises(ValueError):
            await self.run_message()
        common.update_job(self.conn, 123, 'FAILED', last_error='too large')
        self.assertEqual(common.failed_message_ids(self.conn), [123])
        self.message.download_media.assert_not_called()

    async def test_actual_size_checks_quota_when_metadata_understates_size(self):
        async def download(file):
            Path(file).write_bytes(b'123456')
        self.message.download_media.side_effect = download
        with patch.object(importer, 'MAX_STORAGE_BYTES', 5):
            with self.assertRaisesRegex(ValueError, 'quota'):
                await self.run_message()
        self.assertEqual(list(self.root.iterdir()), [])

    async def test_retry_reuses_file_at_full_quota(self):
        (self.root / 'tg_123.mp4').write_bytes(b'123')
        with patch.object(importer, 'MAX_STORAGE_BYTES', 3):
            self.assertTrue(await self.run_message())
        self.message.download_media.assert_not_called()
        self.assertTrue(common.is_imported(self.conn, 123))
        self.assertEqual(self.counters['registered'], 1)

    async def test_stale_download_cannot_publish(self):
        import import_lease
        async def download(file):
            file.write(b'abc')
            with self.conn:
                self.conn.execute("UPDATE import_lock SET owner_token='successor'")
        self.message.download_media.side_effect = download
        try:
            with self.assertRaises(import_lease.LeaseLost):
                await self.run_message()
            self.assertEqual(list(self.root.iterdir()), [])
            importer.send_to_backend.assert_not_called()
            self.assertEqual('DOWNLOADING', self.conn.execute(
                "SELECT status FROM import_jobs WHERE message_id=123").fetchone()[0])
            self.assertIsNone(import_lease.acquire(self.conn))
        finally:
            with self.conn:
                self.conn.execute("UPDATE import_lock SET locked=0, owner_token=NULL, expires_at=NULL")

    async def test_recover_after_lost_registration_response(self):
        async def download(file):
            file.write(b'abc')
        self.message.download_media.side_effect = download
        common.begin_job(self.conn, 123, "tg_123.mp4")
        (self.root / "tg_123.mp4").write_bytes(b"abc")
        import hashlib
        common.update_job(self.conn, 123, "PROCESSING", file_hash=hashlib.sha256(b"abc").hexdigest(), size_bytes=3)
        telegram = MagicMock()
        telegram.__aenter__.return_value = telegram
        telegram.get_entity = AsyncMock(return_value=1)
        telegram.get_messages = AsyncMock(return_value=[self.message])
        with patch.object(importer, "client", return_value=telegram), patch.object(importer, "chat_ref", return_value=1), \
                patch.object(importer, "send_to_backend", return_value={"saved": False}) as post:
            self.assertEqual(1, (await importer.run_import(limit=1))["recovered"])
            await self.run_message()
            post.assert_called_once()
            self.message.download_media.assert_not_called()
            self.assertTrue(common.is_imported(self.conn, 123))
            self.assertEqual(b"abc", (self.root / "tg_123.mp4").read_bytes())

    async def test_success_publishes_file_and_marks_job_ready(self):
        async def download(file):
            Path(file).write_bytes(b'123')
        self.message.download_media.side_effect = download
        await self.run_message()
        self.assertEqual((self.root / 'tg_123.mp4').read_bytes(), b'123')
        self.assertFalse((self.root / '.tg_123.mp4.part').exists())
        self.assertTrue(common.is_imported(self.conn, 123))
        self.assertEqual(self.counters['downloaded'], 1)


if __name__ == '__main__':
    unittest.main()
