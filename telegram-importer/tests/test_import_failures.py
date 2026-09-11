import asyncio
import os
from pathlib import Path
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

# Keep module initialization, sessions and SQLite out of the real installation.
_SANDBOX = tempfile.TemporaryDirectory()
for name in ('VIDEO_DIR', 'SESSION_DIR', 'DATA_DIR'):
    os.environ[name] = str(Path(_SANDBOX.name) / name)
os.environ['IMPORT_TOKEN'] = 'test-only-import-token-at-least-24-chars'
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import common
import importer


class ImportFailureTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.root = Path(self.directory.name)
        self.conn = common.db()
        self.conn.execute('DELETE FROM imported_messages')
        self.conn.execute('DELETE FROM import_jobs')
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
