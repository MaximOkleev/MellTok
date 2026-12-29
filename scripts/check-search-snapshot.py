"""End-to-end V3 snapshot/restore with generated silent videos and pinned local models."""
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import tempfile

import av
import numpy as np
from encoder import Encoder
from indexer import Index
from index_format import fingerprint
from index_snapshot import export, install
from models import prepare


def clip(path, variant):
    with av.open(str(path), mode="w") as output:
        stream = output.add_stream("libx264", rate=8)
        stream.width, stream.height, stream.pix_fmt = 96, 128, "yuv420p"
        for tick in range(24):
            pixels = np.zeros((128,96,3), dtype=np.uint8)
            pixels[:, :, variant] = 180
            pixels[32:64, tick:tick+24, (variant+1)%3] = 255
            frame = av.VideoFrame.from_ndarray(pixels, format="rgb24")
            for packet in stream.encode(frame):
                output.mux(packet)
        for packet in stream.encode():
            output.mux(packet)


def main():
    prepare()  # Verify pinned local files; the test container has no network.
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        media = root / "media"
        media.mkdir()
        catalog = []
        for i in range(2):
            video = media / f"synthetic-{i}.mp4"
            clip(video, i)
            digest, info = fingerprint(video)
            catalog.append(dict(id=i+1,name=video.name,sha256=digest,sizeBytes=info.st_size))
        catalog_path = root / "catalog.json"
        catalog_path.write_text(json.dumps(catalog), encoding="utf-8")
        source = root / "source.sqlite"
        index = Index(Encoder(), media, str(source), enable_evidence=False)
        with closing(sqlite3.connect(source)) as db:
            index.sync(db)
        assert index.coverage() == "READY" and len(index.rows) == 2, (index.coverage(), len(index.rows))
        expected = [index.checked_search(q, include_moments=True) for q in ("red video", "зелёный цвет", "шахматы")]
        snapshot = root / "snapshot"
        assert export(source, catalog_path, snapshot) == 2
        target = root / "restored.sqlite"
        assert install(snapshot, catalog_path, media, target) == 2
        text = Encoder(with_vision=False)
        assert text.vision is None
        restored = Index(text, media, str(target), enable_evidence=False, allow_reindex=False)
        with closing(sqlite3.connect(target.resolve().as_uri() + "?mode=ro", uri=True)) as db:
            restored.sync(db)
            assert restored.coverage() == "READY"
            for name in index.timelines:
                np.testing.assert_array_equal(index.timelines[name][0], restored.timelines[name][0])
                np.testing.assert_array_equal(index.timelines[name][1], restored.timelines[name][1])
            assert expected == [restored.checked_search(q, include_moments=True) for q in ("red video", "зелёный цвет", "шахматы")]
            clip(media / "new-clip.mp4", 2)
            restored.sync(db)
            assert restored.coverage() == "PARTIAL"
            assert len(restored.rows) == 2
            assert restored.classify("new-clip.mp4", fresh=True) is None
            (media / "new-clip.mp4").unlink()
            restored.sync(db)
            assert restored.coverage() == "READY"
        print("PASS real ONNX V3: generate, index, SQLite snapshot, text-only restore, matching vectors, partial and recovery")


if __name__ == "__main__":
    main()
