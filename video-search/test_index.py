import base64
import time
import os
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import numpy as np
from PIL import Image
from indexer import Index, rank
from evidence import merge_hits, text_tags, load_evidence
from scenes import select
from topics import PROMPTS, SCENES, Topics


class SearchTests(unittest.TestCase):
    def test_health_distinguishes_startup_index_and_scan_without_exposing_terms(self):
        with patch.dict("os.environ", IMPORT_TOKEN="test"), patch("threading.Thread.start"):
            import server
        client = server.app.test_client()
        index = Index(Mock())
        with patch.object(server, "index", index):
            self.assertEqual("starting", client.get("/health").json["textIndexMode"])
            self.assertFalse(client.get('/health').json['ready'])
            index.last_sync = time.time()
            index.sync_ms = 81
            self.assertEqual("scan", client.get("/health").json["textIndexMode"])
            index.postings = {"private": {"clip"}}
            result = client.get("/health")
            self.assertEqual(81, result.json["syncMs"])
            self.assertEqual("postings", result.json["textIndexMode"])
            self.assertNotIn(b"private", result.data)
            self.assertEqual('READY', result.json['indexState'])
            index.errors = 1
            self.assertEqual('PARTIAL', client.get('/health').json['indexState'])
            index.last_sync = time.time() - 181
            self.assertEqual(503, client.get('/health').status_code)

    def test_search_endpoint_exposes_partial_coverage_and_never_uses_stale_index(self):
        with patch.dict("os.environ", IMPORT_TOKEN="test"), patch("threading.Thread.start"):
            import server
        client = server.app.test_client()
        index = Mock()
        index.coverage.return_value = "STARTING"
        with patch.object(server, "index", index):
            def query():
                return client.post("/search", json={"query":"synthetic"}, headers={"X-Import-Token":"test"})
            self.assertEqual(503, query().status_code)
            index.checked_search.assert_not_called()
            index.coverage.return_value = "READY"
            index.checked_search.return_value = (["clip.mp4"], False)
            self.assertEqual("EXTENDED", query().headers["X-MellTok-Search-Coverage"])
            index.checked_search.return_value = ([], True)
            self.assertEqual("PARTIAL", query().headers["X-MellTok-Search-Coverage"])
            index.coverage.return_value = "STALE"
            self.assertEqual(503, query().status_code)

    def test_postings_preserve_phrase_order_fallback_and_removal(self):
        from evidence import build_postings, candidates
        data = {str(i): [dict(source="frame", text=text, start=i)]
                for i, text in enumerate(["мой полёт домой", "домой полёт", "мой полет"])}
        postings = build_postings(data)
        for q in ["мой полет", "ПОЛЁТ домой", "домой", "нет здесь", "мой"]:
            self.assertEqual(merge_hits(q, data, []), merge_hits(q, candidates(q, data, postings), []))
        self.assertIsNone(build_postings(data, limit=1))
        self.assertEqual(data, candidates("полёт", data, None))
        del data["0"]
        self.assertEqual(["1"], [hit["name"] for hit in merge_hits(
            "домой", candidates("домой", data, postings), [])])
        self.assertEqual({}, candidates("другой", data, postings))

    def test_exact_quote_uses_word_time_without_unrelated_visual_hits(self):
        index = Index(Mock())
        part = dict(source="speech", text="а потом матч", start=1.0, end=3.0, starts=[1, 1.5, 2.4])
        index.evidence = {"clip": [part]}
        self.assertEqual(2.4, index.search("«матч»", include_moments=True)[0]["atSec"])
        self.assertEqual([], index.search('"другой матч"'))
        index.encoder.query.assert_not_called()
        part["starts"] = [10, 4, 2]
        self.assertEqual(1, index.search("«матч»", include_moments=True)[0]["atSec"])

    def test_topic_provenance_preserves_uncertainty_and_omits_raw_text(self):
        model = Topics(None)
        model.queries = np.eye(len(PROMPTS)*2)
        model.scenes = np.zeros((len(SCENES), len(PROMPTS)*2))
        result = model.classify(np.zeros((2, len(PROMPTS)*2)), [
            dict(source="frame", text="учитель футбол private"),
            dict(source="speech", text="футбол")])
        self.assertTrue(result["reviewNeeded"])
        self.assertEqual("Другое", result["category"])
        self.assertIn("спорт", result["tags"])
        self.assertEqual("спорт", result["sceneTags"][0])
        self.assertEqual(["спорт"], result["tagSources"]["speech"])
        self.assertNotIn("private", str(result))

    def test_phrase_seek_and_fusion_do_not_cross_pauses(self):
        parts = [dict(source="speech", text="Люблю", start=4, end=5),
                 dict(source="speech", text="футбол!", start=5.1, end=6),
                 dict(source="frame", text="Футбол", start=5)]
        self.assertEqual(["спорт"], text_tags(parts))
        frames = [dict(name="clip", source="frame", atSec=12)]
        self.assertEqual([dict(name="clip", source="speech", atSec=4)],
                         merge_hits("люблю футбол", {"clip": parts}, frames))
        self.assertEqual("both", merge_hits("футбол", {"clip": parts}, frames)[0]["source"])
        parts[1]["start"] = 8
        self.assertFalse(merge_hits("люблю футбол", {"clip": parts}, []))
        self.assertFalse(merge_hits("футбольный", {"clip": parts}, []))

    def test_stale_or_invalid_text_is_ignored(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "evidence.json"
            path.write_text('{"a":{"stamp":"1","parts":[]}}')
            self.assertEqual({}, load_evidence(temp, {"a":"2"}))
            self.assertEqual({"a":[]}, load_evidence(temp, {"a":"1"}))
            path.write_text("{")
            self.assertEqual({}, load_evidence(temp, {"a":"1"}))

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
        rows = [("b", (np.array([[0.05], [0.1], [0.2], [0.35]]), [0, 3.456])),
                ("a", (np.array([[0.35], [0.25]]), [0])),
                ("c", (np.array([[0.15], [0.1]]), [1]))]
        self.assertEqual(["a", "b"], rank(rows, np.array([1.0])))
        self.assertEqual([dict(name="a", atSec=0.0, source="frame"),
                          dict(name="b", atSec=3.456, source="frame")],
                         rank(rows, np.ones(1), include_moments=True))

    def test_scene_selection_respects_anchors_spacing_and_budget(self):
        changes = [(0.01, 0, None), (0.25, 1, None), (0.4, 1.1, None), (0.2, 2, None),
                   (0.3, 3, None), (0.1, 4, None), (0.09, 5, None)]
        self.assertEqual([1.1, 3, 4], [at for at, _ in select(changes, [2.05], 6)])

    def test_no_forced_results(self):
        for scores in ([], [0.1], [0.25] * 6, [0.27] * 250):
            rows = [(str(i), (np.array([[v]]), [0])) for i, v in enumerate(scores)]
            self.assertEqual([], rank(rows, np.ones(1)))

    def test_large_catalog_keeps_distinctive_matches(self):
        rows = [(str(i), (np.array([[s]]), [0])) for i, s in enumerate([0.3, 0.29] + [0.22] * 248)]
        self.assertEqual(["0", "1"], rank(rows, np.ones(1)))

    def test_calibrated_search_rejects_weak_outlier_in_large_catalog(self):
        rows = [(str(i), (np.array([[v]]), [0])) for i, v in enumerate([0.143] + [0.12] * 249)]
        self.assertEqual([], rank(rows, np.ones(1), calibrated=True))
        rows[0] = ("0", (np.array([[0.16]]), [0]))
        self.assertEqual(["0"], rank(rows, np.ones(1), calibrated=True))

    @patch("indexer.encode")
    def test_cache_survives_restart_and_tracks_file_changes(self, encode):
        with tempfile.TemporaryDirectory() as folder, sqlite3.connect(":memory:") as conn:
            path = Path(folder) / "clip.mp4"
            path.write_bytes(b"first")
            encoder = Mock()
            vectors = np.ones((8, 512), dtype=np.float32)
            ticks = np.array([1.5, 3.0, 4.5, 0.0], dtype=np.float32)
            encode.return_value = vectors[:3], ticks, vectors
            index = Index(encoder, Path(folder))
            index.sync(conn)
            index = Index(encoder, Path(folder))
            index.sync(conn)
            self.assertEqual(1, encode.call_count)
            np.testing.assert_array_equal(index.timelines[path.name][1], ticks)
            with conn:
                conn.execute("update clips set ticks=x'00'")
            index = Index(encoder, Path(folder))
            index.sync(conn)
            self.assertEqual(2, encode.call_count)
            self.assertEqual((3, 512), index.rows[path.name].shape)
            self.assertGreater(index.last_sync, 0)
            index.topics = Mock()
            index.classify("clip.mp4")
            index.topics.classify.assert_called_once()
            self.assertIsNone(index.classify("../clip.mp4", fresh=True))
            path.write_bytes(b"second")
            self.assertIsNone(index.classify("clip.mp4"))
            encode.side_effect = ValueError()
            index.sync(conn)
            self.assertEqual(1, index.errors)
            self.assertNotIn(path.name, index.rows)
            self.assertNotIn(path.name, index.timelines)
            encode.side_effect = None
            index.sync(conn)
            self.assertIn(path.name, index.rows)
            path.unlink()
            index.sync(conn)
            self.assertEqual({}, index.rows)
            self.assertEqual({}, index.timelines)
            self.assertEqual(0, conn.execute("select count(*) from clips").fetchone()[0])

    @patch("indexer.encode")
    def test_same_size_and_mtime_changed_media_never_returns_stale_hit(self, encode):
        with tempfile.TemporaryDirectory() as folder, sqlite3.connect(":memory:") as conn:
            path = Path(folder) / "clip.mp4"
            path.write_bytes(b"first")
            vector = np.ones((2,512), dtype=np.float32)
            encode.return_value = vector[:1], np.array([0.0], dtype=np.float32), vector
            index = Index(Mock(), Path(folder))
            index.sync(conn)
            index.encoder.query.return_value = np.ones(512, dtype=np.float32)
            index.topics.queries = np.zeros((2,512), dtype=np.float32)
            hits, stale = index.checked_search("query")
            self.assertEqual(["clip.mp4"], hits)
            self.assertFalse(stale)
            old = path.stat()
            time.sleep(0.03)  # Ensure the filesystem clock advances before restoring mtime.
            path.write_bytes(b"other")
            os.utime(path, ns=(old.st_atime_ns, old.st_mtime_ns))
            self.assertEqual(([], True), index.checked_search("query"))
            index.sync(conn)
            self.assertEqual(2, encode.call_count)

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
