import hashlib
import json
import os
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import numpy as np
from indexer import Index
from index_format import META, prepare_index
from index_snapshot import export, install, verify


class IndexFormatTests(unittest.TestCase):
    @patch("indexer.encode")
    def test_snapshot_is_consistent_and_bound_to_catalog_hash(self, encode):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            media = root / "media"
            media.mkdir()
            path = media / "clip.mp4"
            path.write_bytes(b"synthetic")
            rows = [{"id": 5, "name": path.name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                     "sizeBytes": path.stat().st_size}]
            catalog = root / "catalog.json"
            catalog.write_text(json.dumps(rows), encoding="utf-8")
            evidence = root / "evidence.json"
            evidence.write_text('{"private":"not transferred"}')
            source = root / "source.sqlite"
            vectors = np.ones((6,512), dtype=np.float32)
            ticks = np.array([0.0,1.0,2.0], dtype=np.float32)
            encode.return_value = (vectors[:3],ticks,vectors)
            with sqlite3.connect(source) as conn:
                Index(Mock(), media, str(source)).sync(conn)
            snapshot = root / "snapshot"
            self.assertEqual(1, export(source, catalog, snapshot))
            self.assertEqual({"manifest.json", "index.sqlite"}, {p.name for p in snapshot.iterdir()})
            self.assertEqual(rows, verify(snapshot, catalog))
            destination = root / "restored.sqlite"
            self.assertEqual(1, install(snapshot, catalog, media, destination))
            os.utime(path, (100, 100))  # Different timestamp, exactly the same bytes.
            with sqlite3.connect(destination) as db:
                restored = Index(Mock(), media, str(destination))
                restored.sync(db)
                self.assertIn(path.name, restored.rows)
            self.assertEqual(1, encode.call_count)
            extra = media / "new.mp4"
            extra.write_bytes(b"new")
            with sqlite3.connect(destination.resolve().as_uri()+"?mode=ro", uri=True) as db:
                prepared = Index(Mock(), media, str(destination), allow_reindex=False)
                prepared.sync(db)
                self.assertEqual("PARTIAL", prepared.coverage())
                self.assertEqual({path.name}, set(prepared.rows))
                self.assertIsNone(prepared.classify(extra.name, fresh=True))
            self.assertEqual(1, encode.call_count)
            with self.assertRaises(FileExistsError):
                install(snapshot, catalog, media, destination)
            changed = dict(rows[0], id=6)
            catalog.write_text(json.dumps([changed]), encoding="utf-8")
            with self.assertRaises(ValueError):
                verify(snapshot, catalog)
            catalog.write_text(json.dumps(rows), encoding="utf-8")
            path.write_bytes(b"changed")
            with self.assertRaises(ValueError):
                install(snapshot, catalog, media, root / "new.sqlite")
            with (snapshot / "index.sqlite").open("ab") as stream:
                stream.write(b"x")
            with self.assertRaises(ValueError):
                verify(snapshot, catalog)

    def test_legacy_or_different_model_is_rejected_without_overwrite(self):
        with sqlite3.connect(":memory:") as legacy, sqlite3.connect(":memory:") as v3:
            legacy.execute("create table clips(name text)")
            with self.assertRaises(ValueError):
                prepare_index(legacy)
            prepare_index(v3)
            v3.execute("update index_metadata set value='other' where key='model'")
            with self.assertRaises(ValueError):
                prepare_index(v3)
            self.assertEqual("other", v3.execute("select value from index_metadata where key='model'").fetchone()[0])
            v3.execute("update index_metadata set value=? where key='model'", (META['model'],))
            v3.execute("create table private_evidence(text text)")
            with self.assertRaises(ValueError):
                prepare_index(v3)
