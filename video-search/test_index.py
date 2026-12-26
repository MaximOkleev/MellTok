import base64
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import numpy as np
from PIL import Image
from indexer import Index, rank
from topics import PROMPTS, SCENES, Topics


class SearchTests(unittest.TestCase):
    @patch("indexer.sample")
    def test_only_ambiguous_clips_request_a_three_frame_montage(self, sample):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "clip.mp4"
            path.write_bytes(b"stub")
            index = Index(Mock(), Path(folder))
            index.rows[path.name] = np.ones((3, 512))
            index.stamps[path.name] = f"4:{path.stat().st_mtime_ns}"
            index.topics = Mock()
            index.topics.classify.return_value = {"category": "Мемы", "margin": 0.1}
            index.classify(path.name, include_frames=True)
            index.topics.classify.return_value = {"category": "Другое", "margin": 0}
            self.assertNotIn("montage", index.classify(path.name))
            sample.assert_not_called()
            sample.return_value = [Image.new("RGB", (100, 200), color) for color in ("red", "green", "blue")]
            result = index.classify(path.name, include_frames=True)
            self.assertTrue(base64.b64decode(result["montage"]).startswith(b"\xff\xd8"))
            sample.assert_called_once_with(path)

    def test_best_frame_and_stable_ties(self):
        rows = [("b", np.array([[0.05], [0.35]])), ("a", np.array([[0.35]])),
                ("c", np.array([[0.15]]))]
        self.assertEqual(["a", "b"], rank(rows, np.array([1.0])))

    def test_no_forced_results(self):
        for scores in ([], [0.1], [0.25] * 6, [0.27] * 250):
            self.assertEqual([], rank([(str(i), np.array([[v]])) for i, v in enumerate(scores)], np.ones(1)))

    def test_large_catalog_keeps_distinctive_matches(self):
        rows = [(str(i), np.array([[s]])) for i, s in enumerate([0.3, 0.29] + [0.22] * 248)]
        self.assertEqual(["0", "1"], rank(rows, np.ones(1)))

    @patch("indexer.sample")
    def test_cache_survives_restart_and_tracks_file_changes(self, sample):
        with tempfile.TemporaryDirectory() as folder, sqlite3.connect(":memory:") as conn:
            conn.execute("create table clips(name text primary key, stamp text, vectors blob)")
            path = Path(folder) / "clip.mp4"
            path.write_bytes(b"first")
            encoder = Mock()
            encoder.frames.return_value = np.ones((3, 512), dtype=np.float32)
            index = Index(encoder, Path(folder))
            index.sync(conn)
            index = Index(encoder, Path(folder))
            index.sync(conn)
            self.assertEqual(1, sample.call_count)
            self.assertEqual((3, 512), index.rows[path.name].shape)
            self.assertGreater(index.last_sync, 0)
            index.topics = Mock()
            index.classify("clip.mp4")
            index.topics.classify.assert_called_once()
            self.assertIsNone(index.classify("../clip.mp4", fresh=True))
            path.write_bytes(b"second")
            self.assertIsNone(index.classify("clip.mp4"))
            sample.side_effect = ValueError()
            index.sync(conn)
            self.assertEqual(1, index.errors)
            self.assertNotIn(path.name, index.rows)
            sample.side_effect = None
            index.sync(conn)
            self.assertIn(path.name, index.rows)
            path.unlink()
            index.sync(conn)
            self.assertEqual({}, index.rows)
            self.assertEqual(0, conn.execute("select count(*) from clips").fetchone()[0])

    def test_only_stable_multiframe_matches_have_topics(self):
        model = Topics(None)
        model.queries = np.eye(len(PROMPTS)*2)
        model.scenes = np.zeros((len(SCENES), len(PROMPTS)*2))
        frames = np.zeros((3, len(PROMPTS)*2))
        self.assertEqual("Другое", model.classify(frames)["category"])
        frames[0, 0] = 0.9
        frames[1:, 2] = 0.1
        self.assertEqual("Другое", model.classify(frames)["category"])
        frames[:, 0] = 0.3
        self.assertEqual("Мемы", model.classify(frames)["category"])
        frames[:, 2] = 0.299
        self.assertEqual("Другое", model.classify(frames)["category"])
